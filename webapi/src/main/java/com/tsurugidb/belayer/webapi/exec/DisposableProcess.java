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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;
import reactor.core.Disposable;

/**
 * Disposable that stops a process together with all of its descendants, and returns when they
 * have ended.
 *
 * <p>Stopping only the process is not enough: the command Belayer runs (such as tgctl_w) starts
 * tgctl as its child, which would keep running without its parent. The descendants are listed
 * before any of them is stopped, since a child whose parent has ended is no longer a descendant.
 * Each process is sent SIGTERM first, and SIGKILL if it is still alive after the grace period.</p>
 */
@Slf4j
public class DisposableProcess implements Disposable {

  /** Default time to wait after SIGTERM before SIGKILL. */
  public static final Duration DEFAULT_GRACE_PERIOD = Duration.ofSeconds(10);

  /** Time to wait for the processes to end after SIGKILL. */
  private static final Duration KILL_WAIT = Duration.ofSeconds(5);

  private final Process process;

  private final Duration gracePeriod;

  private final List<ProcessHandle> stopped = new ArrayList<>();

  /**
   * Constructor.
   *
   * @param process process to dispose
   */
  public DisposableProcess(Process process) {
    this(process, DEFAULT_GRACE_PERIOD);
  }

  /**
   * Constructor.
   *
   * @param process     process to dispose
   * @param gracePeriod time to wait after SIGTERM before SIGKILL
   */
  public DisposableProcess(Process process, Duration gracePeriod) {
    this.process = process;
    this.gracePeriod = gracePeriod;
  }

  /**
   * Stop the process and its descendants, and wait until they have ended (at most the grace period
   * and a few seconds more).
   *
   * <p>Concurrent calls wait for the first one to finish.</p>
   */
  @Override
  public synchronized void dispose() {
    List<ProcessHandle> targets = new ArrayList<>();
    if (process.isAlive()) {
      // the descendants first, and the process itself last.
      targets.addAll(process.descendants().collect(Collectors.toList()));
      targets.add(process.toHandle());
    }
    if (targets.isEmpty()) {
      return;
    }
    stopped.addAll(targets);

    log.debug("stop processes: {}", pids(targets));
    targets.forEach(ProcessHandle::destroy);

    List<ProcessHandle> remaining = waitForExit(targets, gracePeriod);
    if (!remaining.isEmpty()) {
      log.warn("processes still alive {} after SIGTERM, sending SIGKILL: {}", gracePeriod, pids(remaining));
      remaining.forEach(ProcessHandle::destroyForcibly);
      remaining = waitForExit(remaining, KILL_WAIT);
      if (!remaining.isEmpty()) {
        log.error("processes still alive after SIGKILL: {}", pids(remaining));
      }
    }
  }

  @Override
  public synchronized boolean isDisposed() {
    return !process.isAlive() && stopped.stream().noneMatch(ProcessHandle::isAlive);
  }

  private static List<ProcessHandle> waitForExit(List<ProcessHandle> targets, Duration timeout) {
    var exits = targets.stream()
        .map(ProcessHandle::onExit)
        .toArray(CompletableFuture[]::new);
    try {
      CompletableFuture.allOf(exits).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException | ExecutionException ex) {
      // some are still alive. the caller looks at them.
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
    return targets.stream().filter(ProcessHandle::isAlive).collect(Collectors.toList());
  }

  private static List<Long> pids(List<ProcessHandle> handles) {
    return handles.stream().map(ProcessHandle::pid).collect(Collectors.toList());
  }
}
