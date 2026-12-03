/*
 * Copyright 2026 tsurugi project.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.tsurugidb.belayer.webapi.exec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Canceling a job stops the command and all of its descendants (BW-51).
 */
@EnabledOnOs(OS.LINUX)
public class DisposableProcessTest {

    @TempDir
    Path tempDir;

    private final List<ProcessHandle> started = new ArrayList<>();

    @AfterEach
    public void tearDown() {
        // never leave a sleep behind, whatever the test did
        started.forEach(ProcessHandle::destroyForcibly);
    }

    /** start a command, and wait until it has the given number of descendants. */
    private Process start(int descendants, String... command) throws Exception {
        var process = new ProcessBuilder(command).start();
        started.add(process.toHandle());
        for (int i = 0; i < 100 && process.descendants().count() < descendants; i++) {
            Thread.sleep(50);
        }
        var listed = process.descendants().collect(Collectors.toList());
        started.addAll(listed);
        assertEquals(descendants, listed.size(), "descendants of " + String.join(" ", command));
        return process;
    }

    private static void assertAllEnded(Process process, List<ProcessHandle> descendants) {
        assertFalse(process.isAlive());
        for (var handle : descendants) {
            // a descendant reparented to a PID 1 that does not reap (a CI job container) stays a zombie
            assertFalse(DisposableProcess.isRunning(handle), "process " + handle.pid() + " is still running");
        }
    }

    @Test
    public void test_child_of_a_wrapper_that_does_not_forward_the_signal() throws Exception {
        // like tgctl_w: the wrapper waits for tgctl and ends on SIGTERM without passing it on
        var process = start(1, "bash", "-c", "sleep 1000; true");
        var descendants = process.descendants().collect(Collectors.toList());

        var disposable = new DisposableProcess(process, Duration.ofSeconds(5));
        disposable.dispose();

        assertAllEnded(process, descendants);
        assertTrue(disposable.isDisposed());
    }

    @Test
    public void test_grandchildren_through_a_wrapper_that_execs_the_delegate() throws Exception {
        // like tgctl_dispatch.sh: exec of the delegate (tgctl_w), which runs tgctl, which runs its own child
        Path delegate = tempDir.resolve("delegate.sh");
        Files.writeString(delegate, "#!/bin/bash\nbash -c 'sleep 1000; true'\ntrue\n");
        delegate.toFile().setExecutable(true);
        Path dispatch = tempDir.resolve("dispatch.sh");
        Files.writeString(dispatch, "#!/bin/bash\nexec " + delegate + " \"$@\"\n");
        dispatch.toFile().setExecutable(true);

        var process = start(2, dispatch.toString(), "backup", "create");
        var descendants = process.descendants().collect(Collectors.toList());

        new DisposableProcess(process, Duration.ofSeconds(5)).dispose();

        assertAllEnded(process, descendants);
    }

    @Test
    public void test_sigkill_after_the_grace_period() throws Exception {
        // SIGTERM is ignored by the wrapper and inherited by its child
        var process = start(1, "bash", "-c", "trap '' TERM; sleep 1000; true");
        var descendants = process.descendants().collect(Collectors.toList());

        long begin = System.nanoTime();
        new DisposableProcess(process, Duration.ofMillis(500)).dispose();
        long elapsedMillis = (System.nanoTime() - begin) / 1_000_000;

        assertAllEnded(process, descendants);
        assertTrue(elapsedMillis >= 500, "SIGKILL was sent before the grace period: " + elapsedMillis + "ms");
    }

    @Test
    public void test_zombie_is_not_running() throws Exception {
        // the exec'd sleep never reaps its background child, which becomes a zombie when it ends
        var process = start(1, "bash", "-c", "sleep 0.1 & exec sleep 1000");
        var zombie = process.descendants().findFirst().orElseThrow();
        for (int i = 0; i < 100 && DisposableProcess.isRunning(zombie); i++) {
            Thread.sleep(50);
        }

        assertTrue(zombie.isAlive(), "ProcessHandle.isAlive() reports a zombie as alive");
        assertFalse(DisposableProcess.isRunning(zombie));
        assertTrue(DisposableProcess.isRunning(process.toHandle()));
    }

    @Test
    public void test_ended_process() throws Exception {
        var process = new ProcessBuilder("true").start();
        process.waitFor();

        var disposable = new DisposableProcess(process);
        disposable.dispose();

        assertTrue(disposable.isDisposed());
    }
}
