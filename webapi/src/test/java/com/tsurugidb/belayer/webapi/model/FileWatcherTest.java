/*
 * Copyright 2023 tsurugi project.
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
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.tsurugidb.belayer.webapi.dto.ExecStatus;

public class FileWatcherTest {

    private static final String PROGRESS = "{\"timestamp\":1690440399, \"kind\":\"progress\", \"progress\":\"0.20\"}";
    private static final String FINISH = "{\"timestamp\":1690440400, \"kind\":\"finish\", \"status\":\"success\"}";

    private static void append(Path file, String text) throws Exception {
        Files.writeString(file, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    @Test
    public void testExecStatus() {
        var target = new FileWatcher(null);
        var json = "{\"timestamp\":1690440399, \"kind\":\"progress\", \"progress\":\"0.20\", \"message\":\"msg1\", \"code\":\"code1\", \"arguments\":[\"arg1\"]}";
        ExecStatus status = target.parseLine(json);

        assertEquals("[2023-07-27T06:46:39]progress:20%", status.toStatusString());
    }

    @Test
    public void testLineThatIsNotJsonIsSkipped(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitor.json");
        List<ExecStatus> received = new ArrayList<>();
        var target = new FileWatcher(file);
        target.setCallback(received::add);

        append(file, "this is not json\n" + PROGRESS + "\n");
        target.consumeLines(file);
        append(file, FINISH + "\n");
        target.consumeLines(file);

        assertEquals(2, received.size());
        assertEquals("progress", received.get(0).getKind());
        assertEquals("finish", target.getExecStatus().getKind());
    }

    @Test
    public void testLineWithoutNewlineIsReadOnceCompleted(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitor.json");
        List<ExecStatus> received = new ArrayList<>();
        var target = new FileWatcher(file);
        target.setCallback(received::add);

        append(file, PROGRESS.substring(0, 20));
        target.consumeLines(file);
        assertEquals(0, received.size());

        append(file, PROGRESS.substring(20) + "\n" + FINISH.substring(0, 10));
        target.consumeLines(file);
        assertEquals(1, received.size());

        append(file, FINISH.substring(10) + "\n");
        target.consumeLines(file);
        assertEquals(2, received.size());
        assertEquals("progress", received.get(0).getKind());
        assertEquals("finish", received.get(1).getKind());
    }

    @Test
    public void testFailingCallbackDoesNotStopTheLines(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitor.json");
        List<ExecStatus> received = new ArrayList<>();
        var target = new FileWatcher(file);
        target.setCallback(status -> {
            received.add(status);
            if (received.size() == 1) {
                throw new IllegalStateException("callback failure");
            }
        });

        append(file, PROGRESS + "\n" + FINISH + "\n");
        target.consumeLines(file);

        assertEquals(2, received.size());
    }

    @Test
    public void testLinesAreReadOnlyOnce(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitor.json");
        List<ExecStatus> received = new ArrayList<>();
        var target = new FileWatcher(file);
        target.setCallback(received::add);

        append(file, PROGRESS + "\r\n\n");
        target.consumeLines(file);
        target.consumeLines(file);
        append(file, FINISH + "\n");
        target.consumeLines(file);

        assertEquals(2, received.size());
    }
}
