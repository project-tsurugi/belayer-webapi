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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.WatchKey;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tsurugidb.belayer.webapi.dto.ExecStatus;
import com.tsurugidb.belayer.webapi.exception.IORuntimeException;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;

/**
 * Watcher of a single monitoring file.
 *
 * Each line appended to the file is parsed as JSON into an ExecStatus. A line is read once it
 * ends with a newline. A line that is not an ExecStatus is logged and skipped.
 */
@Data
@Slf4j
public class FileWatcher {

    private final AtomicLong lineCounter = new AtomicLong(0);

    private WatchKey watchKey;

    private Path targetFilePath;

    private ExecStatus execStatus;

    private Consumer<ExecStatus> callback;

    private Consumer<Path> consumer = this::consumeLines;

    private MonitoringManager monitoringManager;

    /**
     * Constructor.
     *
     * @param targetFile path of the monitoring file to watch.
     */
    public FileWatcher(Path targetFile) {
        this.targetFilePath = targetFile;
    }

    /**
     * Wait until the latest ExecStatus satisfies the condition.
     *
     * The status is checked every 500 milliseconds, and the wait gives up after about 5 seconds.
     *
     * @param p condition to wait for.
     * @return the latest ExecStatus (may not satisfy the condition, or may be null, if the wait gave up).
     */
    public ExecStatus waitForExecStatus(Predicate<ExecStatus> p) {
        int count = 0;
        while (true) {
            count++;
            synchronized (this) {
                if (p.test(this.execStatus) || count > 10) {
                    return this.execStatus;
                }
            }
            try {
                Thread.sleep(500L);
            } catch (InterruptedException ex) {
                // ignore
            }
        }

    }

    /**
     * Wait until the first ExecStatus is read.
     *
     * @return the latest ExecStatus (may be null if the wait gave up).
     * @see #waitForExecStatus(Predicate)
     */
    public ExecStatus waitForExecStatus() {

        return waitForExecStatus(status -> status != null);
    }

    /**
     * Stop watching, and remove this watcher from the monitoring manager.
     */
    public void close() {
        log.debug("close watcher");
        if (watchKey != null) {
            watchKey.cancel();
        }
        monitoringManager.removeFileWatcher(this);
    }

    void consumeLines(Path filePath) {
        // note: use absolute path instead of file path.
        String content;
        try {
            content = new String(Files.readAllBytes(targetFilePath), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IORuntimeException("I/O Exception occurred while file watching.", ex);
        }

        // Only the text up to the last newline is complete. A line without its newline yet is
        // still being written: leave it to a later notification instead of parsing a part of it.
        int end = content.lastIndexOf('\n');
        if (end < 0) {
            return;
        }
        String[] lines = content.substring(0, end).split("\n", -1);

        synchronized (this) {
            for (int i = (int) lineCounter.get(); i < lines.length; i++) {
                if (this.execStatus != null && this.execStatus.isFreezed()) {
                    return;
                }
                lineCounter.incrementAndGet();
                consumeLine(stripCarriageReturn(lines[i]));
            }
        }
    }

    // Must be called while holding the lock of this watcher.
    private void consumeLine(String line) {
        log.debug("monitor file line:" + line);
        if (line.isBlank()) {
            return;
        }

        // A line that cannot be read must not stop the watching: the monitoring manager has a
        // single thread for every watcher, so an exception here would stop the other jobs too.
        ExecStatus status;
        try {
            status = parseLine(line);
        } catch (IORuntimeException ex) {
            log.warn("Skipped a line of the monitoring file that is not an ExecStatus. file:{}, line:{}",
                    targetFilePath, line, ex);
            return;
        }

        this.execStatus = status;
        if (callback != null) {
            try {
                callback.accept(status);
            } catch (RuntimeException ex) {
                log.warn("Failed to handle a line of the monitoring file. file:{}, line:{}", targetFilePath, line, ex);
            }
        }
    }

    private static String stripCarriageReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    ExecStatus parseLine(String line) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            ExecStatus status = objectMapper.readValue(line, ExecStatus.class);

            return status;
        } catch (JsonProcessingException ex) {
            throw new IORuntimeException("Failed to parse JSON line", ex);
        }
    }
}
