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
package com.tsurugidb.belayer.webapi.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.tsurugidb.belayer.webapi.dto.ExecStatus;

public class MonitoringManagerTest {

    private static final String PROGRESS = "{\"timestamp\":1690440399, \"kind\":\"progress\", \"progress\":\"0.20\"}";

    private ThreadPoolTaskExecutor executor;

    private MonitoringManager manager;

    @BeforeEach
    public void setUp() throws Exception {
        executor = new ThreadPoolTaskExecutor();
        executor.initialize();
        manager = new MonitoringManager();
        manager.threadPoolTaskExecutor = executor;
        manager.lannch();
    }

    @AfterEach
    public void tearDown() {
        manager.stopMonitoring();
        executor.shutdown();
    }

    private static void append(Path file, String text) throws Exception {
        Files.writeString(file, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        // The WatchService may poll (every few seconds on some platforms).
        for (int i = 0; i < 300 && !condition.getAsBoolean(); i++) {
            Thread.sleep(100L);
        }
    }

    private List<ExecStatus> watch(Path file) throws Exception {
        List<ExecStatus> received = new CopyOnWriteArrayList<>();
        var watcher = new FileWatcher(file);
        watcher.setCallback(received::add);
        manager.addFileWatcher(watcher);
        return received;
    }

    @Test
    public void testMonitoringContinuesAfterLineThatIsNotJson(@TempDir Path dir) throws Exception {
        Path fileA = dir.resolve("a.json");
        Path fileB = dir.resolve("b.json");
        List<ExecStatus> receivedA = watch(fileA);
        List<ExecStatus> receivedB = watch(fileB);

        // one job writes a line that is not JSON, and then a valid line
        append(fileB, "this is not json\n");
        append(fileB, PROGRESS + "\n");
        waitUntil(() -> receivedB.size() >= 1);
        assertEquals(1, receivedB.size());

        // the other jobs are still delivered, including one started afterwards
        Path fileC = dir.resolve("c.json");
        List<ExecStatus> receivedC = watch(fileC);
        append(fileA, PROGRESS + "\n");
        append(fileC, PROGRESS + "\n");
        waitUntil(() -> receivedA.size() >= 1 && receivedC.size() >= 1);
        assertEquals(1, receivedA.size());
        assertEquals(1, receivedC.size());
    }

    @Test
    public void testMonitoringContinuesAfterFailingCallback(@TempDir Path dir) throws Exception {
        Path fileA = dir.resolve("a.json");
        var failing = new FileWatcher(fileA);
        failing.setCallback(status -> {
            throw new IllegalStateException("callback failure");
        });
        manager.addFileWatcher(failing);
        append(fileA, PROGRESS + "\n");
        waitUntil(() -> failing.getExecStatus() != null);

        Path fileB = dir.resolve("b.json");
        List<ExecStatus> receivedB = watch(fileB);
        append(fileB, PROGRESS + "\n");
        waitUntil(() -> receivedB.size() >= 1);
        assertEquals(1, receivedB.size());
    }
}
