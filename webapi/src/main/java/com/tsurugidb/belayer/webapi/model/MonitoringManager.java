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
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Manager to monitor files with a WatchService.
 *
 * When a watched file is created or modified, the consumer of its FileWatcher is called.
 */
@Slf4j
@Component
public class MonitoringManager {

    private final WatchService watchService;

    @Autowired
    ThreadPoolTaskExecutor threadPoolTaskExecutor;

    private Map<Path, Consumer<Path>> listeners = new ConcurrentHashMap<>();

    private AtomicBoolean stopping = new AtomicBoolean(false);

    /**
     * Constructor.
     *
     * @throws IOException if failed to create a WatchService.
     */
    public MonitoringManager() throws IOException {
        watchService = FileSystems.getDefault().newWatchService();
    }

    /**
     * Start watching the target file of the FileWatcher.
     *
     * @param fileWatcher FileWatcher to add.
     * @throws IOException if failed to register the directory of the target file.
     * @throws IllegalArgumentException if the parent of the target file is not a directory.
     */
    public void addFileWatcher(FileWatcher fileWatcher) throws IOException {
        Objects.requireNonNull(fileWatcher);

        fileWatcher.setMonitoringManager(this);

        Path targetFile = fileWatcher.getTargetFilePath();
        Path targetDir = targetFile.getParent();
        Path fileName = targetDir.relativize(targetFile);

        if (!Files.isDirectory(targetDir)) {
            throw new IllegalArgumentException("incorrect monitoring folder: " + targetDir);
        }

        log.debug("Add watch target dir:" + targetDir);
        var consumer = fileWatcher.getConsumer();
        if (consumer != null) {
            listeners.put(fileName, consumer);
        }

        WatchKey key = targetDir.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY);

        fileWatcher.setWatchKey(key);
        log.debug("monitor :{}", fileName);
    }

    /**
     * Remove the consumer of the FileWatcher from the listeners.
     *
     * @param fileWatcher FileWatcher to remove.
     */
    public void removeFileWatcher(FileWatcher fileWatcher) {
        var consumer = fileWatcher.getConsumer();
        if (consumer != null) {
            listeners.entrySet().removeIf(entry -> entry.getValue() == consumer);
        }
    }

    /**
     * Start the monitoring loop in a thread of the thread pool.
     */
    @PostConstruct
    public void lannch() {
        threadPoolTaskExecutor.execute(() -> launchMonitoring());
    }

    void launchMonitoring() {
        log.info("START_MONITORING");
        try {
            WatchKey key;
            while ((key = watchService.take()) != null) {
                for (WatchEvent<?> event : key.pollEvents()) {
                    log.debug("Event kind: {}; File affected: {}", event.kind(), event.context());
                    var changed = (Path) event.context();
                    var listener = listeners.get(changed);
                    if (listener != null) {
                        // Keep the loop alive whatever happens to one file: this thread serves
                        // every watcher, and nothing restarts it.
                        try {
                            listener.accept(changed);
                        } catch (RuntimeException ex) {
                            log.error("Failed to read the monitoring file: {}", changed, ex);
                        }
                    }
                }
                key.reset();
            }
        } catch (InterruptedException ex) {
            log.info("interrupted exception for monitoring service", ex);
        } catch (ClosedWatchServiceException ex) {
            if (!stopping.get()) {
                log.error("Watch Service is now closed.", ex);
            }
        }
    }

    /**
     * Stop monitoring by closing the WatchService.
     */
    @PreDestroy
    public void stopMonitoring() {

        log.info("STOP_MONITORING");
        stopping.set(true);

        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException e) {
                log.error("exception while closing the monitoring service");
            }
        }
    }
}
