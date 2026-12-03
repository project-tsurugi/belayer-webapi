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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
 *
 * <p>A descendant that has ended is reparented to PID 1, which reaps it. Where PID 1 does not reap
 * (in a container whose PID 1 is not an init, such as a CI job container), it stays a zombie, which
 * {@link ProcessHandle#isAlive()} reports as alive. A zombie has ended, so it is taken as ended
 * here (see {@link #isRunning(ProcessHandle)}).</p>
 */
@Slf4j
public class DisposableProcess implements Disposable {

  /** Default time to wait after SIGTERM before SIGKILL. */
  public static final Duration DEFAULT_GRACE_PERIOD = Duration.ofSeconds(10);

  /** Time to wait for the processes to end after SIGKILL. */
  private static final Duration KILL_WAIT = Duration.ofSeconds(5);

  /** Interval to check whether the processes have ended. */
  private static final long POLL_MILLIS = 50;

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
    return !process.isAlive() && stopped.stream().noneMatch(DisposableProcess::isRunning);
  }

  /**
   * Whether the process is still running: alive and not a zombie.
   *
   * <p>{@link ProcessHandle#onExit()} of a process that is not a child of this JVM completes only
   * when {@link ProcessHandle#isAlive()} turns false, which never happens to a zombie that nobody
   * reaps. The state is read from {@code /proc/<pid>/stat} on Linux; where it cannot be read, this
   * falls back to {@link ProcessHandle#isAlive()}.</p>
   *
   * @param handle process
   * @return {@code true} if the process is running
   */
  static boolean isRunning(ProcessHandle handle) {
    if (!handle.isAlive()) {
      return false;
    }
    try {
      String stat = Files.readString(Path.of("/proc", Long.toString(handle.pid()), "stat"),
          StandardCharsets.US_ASCII);
      // "<pid> (<comm>) <state> ...": comm may contain spaces and parentheses, so look after the last ')'.
      int end = stat.lastIndexOf(')');
      if (end < 0 || end + 2 >= stat.length()) {
        return true;
      }
      char state = stat.charAt(end + 2);
      return state != 'Z' && state != 'X';
    } catch (NoSuchFileException ex) {
      // it has just ended and been reaped.
      return false;
    } catch (IOException | RuntimeException ex) {
      return true;
    }
  }

  private List<ProcessHandle> waitForExit(List<ProcessHandle> targets, Duration timeout) {
    long deadline = System.nanoTime() + timeout.toNanos();
    List<ProcessHandle> remaining = running(targets);
    while (!remaining.isEmpty() && System.nanoTime() < deadline) {
      try {
        Thread.sleep(POLL_MILLIS);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        break;
      }
      remaining = running(remaining);
    }
    return remaining;
  }

  private List<ProcessHandle> running(List<ProcessHandle> handles) {
    return handles.stream().filter(this::isRunningOrUnreaped).collect(Collectors.toList());
  }

  /**
   * Whether the process has not ended yet, or is the process itself and not yet reaped by this JVM.
   *
   * <p>The process itself is a child of this JVM, which reaps it shortly after it ends. Until then
   * it is a zombie, and {@link Process#isAlive()} still returns {@code true}: wait for the reaping,
   * so that the process is seen as ended once this disposable returns.</p>
   */
  private boolean isRunningOrUnreaped(ProcessHandle handle) {
    if (handle.pid() == process.pid()) {
      return process.isAlive();
    }
    return isRunning(handle);
  }

  private static List<Long> pids(List<ProcessHandle> handles) {
    return handles.stream().map(ProcessHandle::pid).collect(Collectors.toList());
  }
}
