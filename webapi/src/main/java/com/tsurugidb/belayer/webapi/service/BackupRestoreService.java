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
package com.tsurugidb.belayer.webapi.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipOutputStream;

import javax.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import com.tsurugidb.belayer.webapi.dto.BackupJob;
import com.tsurugidb.belayer.webapi.dto.BackupRestoreRequestParam;
import com.tsurugidb.belayer.webapi.dto.ExecStatus;
import com.tsurugidb.belayer.webapi.dto.Job;
import com.tsurugidb.belayer.webapi.dto.Job.JobStatus;
import com.tsurugidb.belayer.webapi.dto.RestoreJob;
import com.tsurugidb.belayer.webapi.exception.BadRequestException;
import com.tsurugidb.belayer.webapi.exception.IORuntimeException;
import com.tsurugidb.belayer.webapi.exception.InternalServerErrorException;
import com.tsurugidb.belayer.webapi.exception.NotFoundException;
import com.tsurugidb.belayer.webapi.exec.DbQuiesceExec;
import com.tsurugidb.belayer.webapi.exec.DbRestoreExec;
import com.tsurugidb.belayer.webapi.exec.OfflineBackupExec;
import com.tsurugidb.belayer.webapi.model.Constants;
import com.tsurugidb.belayer.webapi.model.JobManager;
import com.tsurugidb.belayer.webapi.model.ZipFileUtil;
import com.tsurugidb.belayer.webapi.util.FileUtil;
import com.tsurugidb.tsubakuro.common.Session;
import com.tsurugidb.tsubakuro.exception.ServerException;

import lombok.extern.slf4j.Slf4j;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Service for backup and restore jobs.
 */
@Slf4j
@Component
public class BackupRestoreService {

  @Autowired
  private JobManager jobManager;

  @Autowired
  ThreadPoolTaskExecutor threadPoolTaskExecutor;

  @Autowired
  TsubakuroService tsubakuroService;

  @Autowired
  FileSystemService fileSystemService;

  @Autowired
  DbControlService dbControlService;

  @Autowired
  DbQuiesceExec dbQuiesceExec;

  @Autowired
  OfflineBackupExec offlineBackupExec;

  @Autowired
  DbRestoreExec dbRestoreExec;

  @Value("${webapi.tsurugi.session_timeout}")
  private long sessionTimeout;

  @Value("${webapi.backup.zipcompresslevel}")
  private int zipCompressLevel;

  /**
   * Validate the configured properties.
   *
   * @throws IllegalArgumentException if the zip compress level is not between 0 and 9 or -1.
   */
  @PostConstruct
  public void validateProperties() {
    if (zipCompressLevel < -1 || zipCompressLevel > 9) {
      throw new IllegalArgumentException("zipCompressLevel must be between 0 and 9 or -1.");
    }
  }

  /**
   * Execute backup.
   *
   * @param param backup request parameter
   * @return Job
   */
  public Mono<BackupJob> startBackup(BackupRestoreRequestParam param) {

    // determine online or offline and call each service
    boolean isOnline = dbControlService.isOnline(param.getJobId(), (String)param.getCredentials());
    log.debug("online? :" + isOnline);
    if (isOnline) {
      return backupOnline(param);
    }

    return backupOffline(param);

  }

  private Mono<BackupJob> backupOnline(BackupRestoreRequestParam param) {

    log.debug("register job :" + param.toString());

    var job = createBackupJob(param);
    jobManager.registerJob(job);

    log.debug("backupOnline start :" + job.toString());

    Disposable disp = Mono.just(job)
        .map(tsubakuroService::createBackupTransaction)
        .flatMapMany(tsubakuroService::backupOnline)
        .parallel()
        .runOn(Schedulers.fromExecutor(threadPoolTaskExecutor))
        .map(ctx -> {
          var targetPath = ctx.getTargetFilePath();
          String downloadPath = fileSystemService.copyTo(targetPath, job.getWorkDir());
          // calculate progress
          var fileSize = FileUtil.getFileSize(targetPath);
          log.debug("file size(completed):{}", fileSize);
          job.addProgressNumerator(fileSize);

          Session session = ctx.getSession();
          try {
            log.debug("expand session timeout for {} minutes", this.sessionTimeout);
            session.updateExpirationTime(this.sessionTimeout, TimeUnit.MINUTES).await();
          } catch (IOException ex) {
            String msg = "I/O Error while update session expiration time.";
            throw new InternalServerErrorException(msg, ex);
          } catch ( ServerException | InterruptedException ex) {
            String msg = "Unexpected error occurred while update session expiration time.";
            throw new InternalServerErrorException(msg, ex);
          }
          return downloadPath;
        })
        .sequential()
        .collect(ZipFileUtil.collectAsZipFile(job.getWorkDir(), zipFilePath(job).toString(), zipCompressLevel))
        // the zip file opened by the collector is not closed by it after an error or a cancel.
        .doOnDiscard(ZipOutputStream.class, BackupRestoreService::closeQuietly)
        .flatMap(result -> setBackupResult(param.getUid(), param.getJobId(), result))
        .flatMap(this::registerCompletedResult)
        .map(j -> {
          fileSystemService.deleteDirectoryWithContent(((BackupJob)j).getWorkDir());
          return j;
        })
        .onErrorResume(ex -> registerFailedResult(job, ex))
        // canceled: the zip file made so far is not a backup to keep.
        .doOnCancel(() -> deleteZipFile(job))
        .subscribeOn(Schedulers.fromExecutor(threadPoolTaskExecutor))
        .subscribe();

    log.debug("set disposable:" + param.toString());
    job.setDisposable(disp);

    return Mono.just(job);
  }

  private BackupJob createBackupJob(BackupRestoreRequestParam param) {

    var job = new BackupJob();
    job.setType(Job.TYPE_BACKUP);
    job.setUid(param.getUid());
    job.setCredentials(param.getCredentials());
    job.setJobId(param.getJobId());
    job.setDestDir(param.getDirPath());
    job.setStatus(JobStatus.RUNNING);

    Path tmpDirPath = fileSystemService.createTempDirectory(Constants.TEMP_DIR_PREFIX_BACKUP + param.getJobId());
    job.setWorkDir(tmpDirPath);
    return job;
  }

  private Mono<BackupJob> backupOffline(BackupRestoreRequestParam param) {
    log.debug("register job :" + param.toString());

    var job = createBackupJob(param);
    jobManager.registerJob(job);

    log.debug("backupOffline start :" + param.toString());

    Mono.just(job)
        .map(this::startBackupInOffline)
        // a canceled backup is partial: do not zip it.
        .flatMap(j -> j.isCanceledOrCanceling() ? discardCanceledBackup(j) : zipOfflineBackup(j))
        .onErrorResume(ex -> registerFailedResult(job, ex))
        .subscribeOn(Schedulers.fromExecutor(threadPoolTaskExecutor))
        .subscribe();

    return Mono.just(job);
  }

  private Mono<Job> zipOfflineBackup(BackupJob job) {
    return getBackupFilePaths(job)
        .collect(ZipFileUtil.collectAsZipFile(job.getWorkDir(), zipFilePath(job).toString(), zipCompressLevel))
        .doOnDiscard(ZipOutputStream.class, BackupRestoreService::closeQuietly)
        .flatMap(result -> {
          // canceled while being zipped: the zip is not a backup to keep either.
          if (job.isCanceledOrCanceling()) {
            return discardCanceledBackup(job);
          }
          return setBackupResult(job.getUid(), job.getJobId(), result)
              .flatMap(this::registerCompletedResult)
              .map(j -> {
                fileSystemService.deleteDirectoryWithContent(((BackupJob) j).getWorkDir());
                return j;
              });
        });
  }

  /**
   * Remove what a canceled offline backup has made: the work directory, and the zip file if it has been made.
   *
   * @param job canceled job
   * @return the job
   */
  private Mono<Job> discardCanceledBackup(BackupJob job) {
    log.info("backup {} has been canceled: its files are discarded.", job.getJobId());
    deleteZipFile(job);
    fileSystemService.deleteDirectoryWithContent(job.getWorkDir());
    return Mono.just(job);
  }

  /**
   * Delete the zip file of a backup that is not completed, if it exists.
   *
   * @param job backup job
   */
  private void deleteZipFile(BackupJob job) {
    Path zipFile = zipFilePath(job);
    try {
      if (Files.deleteIfExists(zipFile)) {
        log.info("deleted the zip file of backup {} that is not completed: {}", job.getJobId(), zipFile);
      }
    } catch (IOException ex) {
      log.warn("failed to delete the zip file of backup {}: {}", job.getJobId(), zipFile, ex);
    }
  }

  private static void closeQuietly(ZipOutputStream zos) {
    try {
      zos.close();
    } catch (IOException ex) {
      log.debug("failed to close a zip file", ex);
    }
  }

  private Path zipFilePath(BackupJob job) {
    return fileSystemService.convertToAbsolutePath(job.getUid(),
        job.getDestDir() + String.format("/backup-%s.zip", job.getJobId()));
  }

  /**
   * Start backup offline.
   *
   * @param job Job
   * @return job
   */
  private BackupJob startBackupInOffline(BackupJob job) {

    // call "oltp quiesce"
    dbQuiesceExec.callQuiesce(job);

    // The database runs in quiesce mode only for this backup: shut it down as soon as the backup
    // command ends, whether it succeeded, failed or was canceled. When the quiesce itself failed,
    // the database is not shut down, since it may be one started by someone else in the meantime.
    try {
      // call "oltp backup"
      return offlineBackupExec.backupOffline(job);
    } finally {
      shutdownQuiescedDatabase(job);
    }
  }

  /**
   * Shut down the database started in quiesce mode for an offline backup.
   *
   * <p>A failure does not fail the job, since the backup files are complete. It is logged and left
   * in the output of the job instead.</p>
   *
   * @param job Job
   */
  private void shutdownQuiescedDatabase(BackupJob job) {
    String detail;
    try {
      ExecStatus status = dbControlService.shutdownDatabase(job.getJobId(), (String) job.getCredentials());
      if (status != null && ExecStatus.STATUS_SUCCESS.equals(status.getStatus())) {
        log.debug("shut down the database after the offline backup. jobId:" + job.getJobId());
        return;
      }
      detail = status == null ? "status:unknown"
          : "status:" + status.getStatus() + ", message:" + status.getMessage();
    } catch (RuntimeException ex) {
      log.warn("error while shutting down the database after the offline backup. jobId:" + job.getJobId(), ex);
      detail = ex.getMessage();
    }
    var msg = "failed to shut down the database after the offline backup (" + detail
        + "). it may still be running in quiesce mode.";
    log.warn(msg + " jobId:" + job.getJobId());
    synchronized (job) {
      job.setOutput(msg);
    }
  }

  private Flux<String> getBackupFilePaths(BackupJob job) {

    try {
      var stream = Files.walk(job.getWorkDir())
          .filter(p -> !Files.isDirectory(p))
          .map(p -> p.toString());

      return Flux.fromStream(stream);

    } catch (IOException ex) {
      throw new IORuntimeException("I/O Error while collect backup files.", ex);
    }
  }

  /**
   * Execute restore.
   *
   * @param param restore request parameter
   * @return Job
   */
  public Mono<RestoreJob> startRestore(BackupRestoreRequestParam param) {
    log.debug("register job :" + param.toString());

    // determine online or offline and call each service
    if (dbControlService.isOnline(param.getJobId(), (String)param.getCredentials())) {
      var msg = "DB is online.";
      throw new BadRequestException(msg, msg);
    }

    var job = createRestoreJob(param);
    jobManager.registerJob(job);

    log.debug("restore start :" + job.toString());

    Mono.just(job)
        .map(this::expandZipFile)
        .map(dbRestoreExec::startRestore)
        .flatMap(this::registerCompletedResult)
        .map(j -> {
          fileSystemService.deleteDirectoryWithContent(((RestoreJob) job).getWorkDir());
          return j;
        })
        .onErrorResume(ex -> registerFailedResult(job, ex))
        .subscribeOn(Schedulers.fromExecutor(threadPoolTaskExecutor))
        .subscribe();

    return Mono.just(job);
  }

  private RestoreJob createRestoreJob(BackupRestoreRequestParam param) {

    var job = new RestoreJob();
    job.setType(Job.TYPE_RESTORE);
    job.setUid(param.getUid());
    job.setCredentials(param.getCredentials());
    job.setJobId(param.getJobId());
    job.setZipFilePath(param.getZipFilePath());
    job.setStatus(JobStatus.RUNNING);

    return job;
  }

  private RestoreJob expandZipFile(RestoreJob job) {
    Path workDir = fileSystemService.createTempDirectory(Constants.TEMP_DIR_PREFIX_RESTORE + job.getJobId());
    Path zipFilePath = fileSystemService.convertToAbsolutePath(job.getUid(), job.getZipFilePath());
    ZipFileUtil.extractZipFile(workDir, zipFilePath);
    job.setWorkDir(workDir);
    return job;
  }

  /**
   * Return job.
   *
   * @param type  backup or restore
   * @param uid   User ID
   * @param jobId Job ID
   * @return Job
   */
  public Mono<Job> getJob(String type, String uid, String jobId) {
    log.debug("jobId:" + uid + "-" + jobId);

    if (!(Job.TYPE_BACKUP.equals(type) || Job.TYPE_RESTORE.equals(type))) {
      throw new BadRequestException("Invalid type. type:" + type,
          "Invalid type. type:" + type, null);
    }

    var job = jobManager.getJob(type, uid, jobId)
        .orElseThrow(() -> new NotFoundException("Specified job is not found. jobId:" + jobId,
            "Specified job is not found. jobId:" + jobId, null));
    log.debug("job:" + job);

    return Mono.just(job);
  }

  /**
   * Return list of jobs.
   *
   * @param type backup or restore
   * @param uid  User ID
   * @return List of Jobs
   */
  public Flux<Job> getJobList(String type, String uid) {

    if (!(Job.TYPE_BACKUP.equals(type) || Job.TYPE_RESTORE.equals(type))) {
      throw new BadRequestException("Invalid type. type:" + type,
          "Invalid type. type:" + type, null);
    }

    List<Job> jobList = jobManager.getAllJobs();

    return Flux.fromIterable(jobList)
        .filter(job -> job.getUid().equals(uid))
        .filter(job -> job.getType().equals(type));
  }

  /**
   * Cancel Backup/Restore job.
   *
   * @param type  backup or restore
   * @param uid   User ID
   * @param jobId Job ID
   * @return Task status
   */
  public Mono<Job> cancelBackupRestoreJob(String type, String uid, String jobId) {
    log.debug("cancel jobId:" + uid + "-" + jobId);

    if (!(Job.TYPE_BACKUP.equals(type) || Job.TYPE_RESTORE.equals(type))) {
      throw new BadRequestException("Invalid type. type:" + type,
          "Invalid type. type:" + type, null);
    }

    var job = jobManager.cancelJob(type, uid, jobId);

    return Mono.justOrEmpty(job);
  }

  private Mono<Job> setBackupResult(String uid, String jobId, String savedFile) {
    var jobOp = jobManager.getJob(Job.TYPE_BACKUP, uid, jobId);
    if (jobOp.isEmpty()) {
      // very rare case
      throw new NotFoundException("Specified job is not found. jobId:" + jobId,
          "Specified job is not found. jobId:" + jobId, null);
    }

    var targetJob = (BackupJob) jobOp.get();
    Path downloadPath = fileSystemService.convertToDownloadPath(uid, savedFile);
    targetJob.setZipFilePath(downloadPath.toString());
    return Mono.just(targetJob);
  }

  private Mono<Job> registerCompletedResult(Job job) {
    log.debug("complete:" + job.toString());
    jobManager.updateJobStatus(job, JobStatus.COMPLETED, null);
    return Mono.just(job);
  }

  private Mono<Job> registerFailedResult(Job job, Throwable th) {
    log.error("error occured. jobId:" + job.getJobId(), th);
    if (Job.TYPE_BACKUP.equals(job.getType())) {
      deleteZipFile((BackupJob) job);
    }
    jobManager.updateJobStatus(job, JobStatus.FAILED, th);
    return Mono.just(job);
  }

}
