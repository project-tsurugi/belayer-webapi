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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.MockReset;
import org.springframework.boot.test.mock.mockito.SpyBean;

import com.tsurugidb.belayer.webapi.dto.BackupContext;
import com.tsurugidb.belayer.webapi.dto.BackupJob;
import com.tsurugidb.belayer.webapi.dto.BackupRestoreRequestParam;
import com.tsurugidb.belayer.webapi.dto.ExecStatus;
import com.tsurugidb.belayer.webapi.dto.Job;
import com.tsurugidb.belayer.webapi.dto.Job.JobStatus;
import com.tsurugidb.belayer.webapi.dto.RestoreJob;
import com.tsurugidb.belayer.webapi.exception.BadRequestException;
import com.tsurugidb.belayer.webapi.exception.IORuntimeException;
import com.tsurugidb.belayer.webapi.exception.NotFoundException;
import com.tsurugidb.belayer.webapi.exception.ProcessExecException;
import com.tsurugidb.belayer.webapi.exec.DbQuiesceExec;
import com.tsurugidb.belayer.webapi.exec.DbRestoreExec;
import com.tsurugidb.belayer.webapi.exec.OfflineBackupExec;
import com.tsurugidb.belayer.webapi.model.Constants;
import com.tsurugidb.belayer.webapi.model.SystemTime;
import com.tsurugidb.belayer.webapi.service.tsubakuro.TsubakuroServiceStub.SessionStub;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = { "webapi.storage.root=./test_tmp",
        "webapi.backup.progress_percentage_api_return=0",
        "webapi.backup.progress_percentage_filesize_sum_computed=0" })
public class BackupRestoreServiceTest {

    @Value("${webapi.storage.root}")
    private String storageRootDir;

    @Autowired
    BackupRestoreService backupRestoreService;

    @MockBean
    TsubakuroService tsubakuroService;

    @MockBean
    DbControlService dbControlService;

    @MockBean
    DbQuiesceExec dbQuiesceExec;

    @MockBean
    OfflineBackupExec offlineBackupExec;

    @MockBean
    DbRestoreExec dbRestoreExec;

    @MockBean(reset = MockReset.NONE)
    SystemTime systemTime;

    @SpyBean
    FileSystemService fileSystemService;

    String testDir = "./src/test/files/backup_restore/";
    String jobId = "jid_abcde";

    @BeforeEach
    public void setUp() throws IOException {
        // create dir for test
        Files.createDirectories(Path.of(testDir));
        Files.createDirectories(Path.of(storageRootDir));
    }

    @AfterEach
    public void tearDown() throws IOException {
        // delete dir for test
        Files.walk(Path.of(testDir))
                .sorted(Comparator.reverseOrder())
                .map(Path::toFile)
                .forEach(File::delete);

        Files.walk(Path.of(storageRootDir))
                .sorted(Comparator.reverseOrder())
                .map(Path::toFile)
                .forEach(File::delete);
    }

    @Test
    public void test_startBackup_online() throws Exception {

        var uid = "test_user";
        var dirPath = "bk1";

        var backupFiles = List.of(new BackupContext(Path.of(testDir + "file1.txt"), new SessionStub()));

        var now = Instant.parse("2022-06-30T12:00:00.000Z");
        when(systemTime.now()).thenReturn(now);

        var expectJob = new BackupJob();
        expectJob.setType(Job.TYPE_BACKUP);
        expectJob.setUid(uid);
        expectJob.setDestDir(dirPath);
        expectJob.setJobId(jobId);
        expectJob.setStatus(JobStatus.COMPLETED);
        expectJob.setStartTime(now);
        expectJob.setEndTime(now);
        expectJob.setOutput(null);
        expectJob.setWorkDir(Path.of(testDir, Constants.TEMP_DIR_PREFIX_BACKUP + jobId));
        expectJob.setZipFilePath("bk1/backup-" + jobId + ".zip");
        expectJob.setProgress(100);
        expectJob.setProgressNumerator(4);

        when(dbControlService.isOnline(any(), any())).thenReturn(true);
        for (BackupContext backupCtx : backupFiles) {
            Files.write(backupCtx.getTargetFilePath(), "test".getBytes());
        }
        when(tsubakuroService.backupOnline(any())).thenReturn(Flux.fromIterable(backupFiles));
        when(tsubakuroService.createBackupTransaction(any())).thenReturn(expectJob);
        when(fileSystemService.createTempDirectory(any())).thenAnswer(new Answer<Path>() {
            @Override
            public Path answer(InvocationOnMock invoke) {
                String dir = invoke.getArgument(0, String.class);
                try {
                    Path workDirPath = Path.of(testDir, dir);
                    Files.createDirectories(workDirPath);
                    return workDirPath;
                } catch (IOException ex) {
                    throw new IORuntimeException("I/O error", ex);
                }
            }
        });

        var param = new BackupRestoreRequestParam();
        param.setJobId(jobId);
        param.setUid(uid);
        param.setDirPath(dirPath);

        Mono<BackupJob> actualResult = backupRestoreService.startBackup(param);

        Thread.sleep(1 * 1000L);
        var actualJob = withoutDisposable(actualResult.block());
        assertEquals(expectJob, actualJob);

        var fromJobManager = backupRestoreService.getJob(Job.TYPE_BACKUP, uid, jobId);
        assertEquals(expectJob, withoutDisposable(fromJobManager.block()));

    }

    @Test
    public void test_startBackup_online_error() throws Exception {

        var uid = "test_user";
        var dirPath = "bk1";

        var errorMessage = "test error";

        when(dbControlService.isOnline(any(), any())).thenReturn(true);

        var pathList = new ArrayList<Path>();
        pathList.add(Path.of("./src/test/files/backup_restore/file1.txt"));
        when(tsubakuroService.createBackupTransaction(any())).thenThrow(new RuntimeException(errorMessage));
        when(tsubakuroService.backupOnline(any())).thenThrow(new RuntimeException(errorMessage));
        when(fileSystemService.createTempDirectory(any())).thenAnswer(new Answer<Path>() {
            @Override
            public Path answer(InvocationOnMock invoke) {
                String dir = invoke.getArgument(0, String.class);
                try {
                    Path workDirPath = Path.of(testDir, dir);
                    Files.createDirectories(workDirPath);
                    return workDirPath;
                } catch (IOException ex) {
                    throw new IORuntimeException("I/O error", ex);
                }
            }
        });

        var now = Instant.parse("2022-06-30T12:00:00.000Z");
        when(systemTime.now()).thenReturn(now);

        var param = new BackupRestoreRequestParam();
        param.setJobId(jobId);
        param.setUid(uid);
        param.setDirPath(dirPath);

        Mono<BackupJob> actualResult = backupRestoreService.startBackup(param);

        var expectJob = new BackupJob();
        expectJob.setType(Job.TYPE_BACKUP);
        expectJob.setUid(uid);
        expectJob.setDestDir(dirPath);
        expectJob.setJobId(jobId);
        expectJob.setStatus(JobStatus.FAILED);
        expectJob.setStartTime(now);
        expectJob.setEndTime(now);
        expectJob.setErrorMessage(errorMessage);
        expectJob.setWorkDir(Path.of(testDir, Constants.TEMP_DIR_PREFIX_BACKUP + jobId));
        expectJob.setProgress(100);

        Thread.sleep(1 * 1000L);
        var actualJob = withoutDisposable(actualResult.block());

        assertEquals(expectJob, actualJob);

        var fromJobManager = backupRestoreService.getJob(Job.TYPE_BACKUP, uid, jobId);
        assertEquals(expectJob, withoutDisposable(fromJobManager.block()));

    }

    @Test
    public void test_startBackup_offline() throws Exception {

        when(dbControlService.isOnline(any(), any())).thenReturn(false);

        doNothing().when(dbQuiesceExec).callQuiesce(any());

        var now = Instant.parse("2022-06-30T12:00:00.000Z");
        Mockito.when(systemTime.now()).thenReturn(now);

        var uid = "test_user";
        var dirPath = "bk1";

        var expectJob = new BackupJob();
        expectJob.setType(Job.TYPE_BACKUP);
        expectJob.setUid(uid);
        expectJob.setDestDir(dirPath);
        expectJob.setJobId(jobId);
        expectJob.setStatus(JobStatus.COMPLETED);
        expectJob.setStartTime(now);
        expectJob.setEndTime(now);
        expectJob.setWorkDir(Path.of(testDir, Constants.TEMP_DIR_PREFIX_BACKUP + jobId));
        expectJob.setZipFilePath(dirPath + "/backup-" + jobId + ".zip");
        expectJob.setProgress(100);

        when(fileSystemService.createTempDirectory(any())).thenAnswer(new Answer<Path>() {
            @Override
            public Path answer(InvocationOnMock invoke) {
                String dir = invoke.getArgument(0, String.class);
                try {
                    Path workDirPath = Path.of(testDir, dir);
                    Files.createDirectories(workDirPath);
                    return workDirPath;
                } catch (IOException ex) {
                    throw new IORuntimeException("I/O error", ex);
                }
            }
        });

        when(offlineBackupExec.backupOffline(any())).thenReturn(expectJob);
        when(dbControlService.shutdownDatabase(any(), any())).thenReturn(finishStatus(ExecStatus.STATUS_SUCCESS));

        var param = new BackupRestoreRequestParam();
        param.setJobId(jobId);
        param.setUid(uid);
        param.setDirPath(dirPath);

        Mono<BackupJob> actualResult = backupRestoreService.startBackup(param);

        Thread.sleep(1 * 1000L);
        var actualJob = withoutDisposable(actualResult.block());

        assertEquals(expectJob, actualJob);

        // the database started in quiesce mode is shut down after the backup
        var inOrder = Mockito.inOrder(dbQuiesceExec, offlineBackupExec, dbControlService);
        inOrder.verify(dbQuiesceExec).callQuiesce(any());
        inOrder.verify(offlineBackupExec).backupOffline(any());
        inOrder.verify(dbControlService).shutdownDatabase(eq(jobId), any());
    }

    @Test
    public void test_startBackup_offline_shutdown_after_failed_backup() throws Exception {
        var id = "jid_offline_failed";
        prepareOfflineBackup();
        when(offlineBackupExec.backupOffline(any()))
                .thenThrow(new ProcessExecException("Process execution failed.", null));
        when(dbControlService.shutdownDatabase(any(), any())).thenReturn(finishStatus(ExecStatus.STATUS_SUCCESS));

        var job = backupRestoreService.startBackup(offlineParam(id)).block();
        Thread.sleep(1 * 1000L);

        verify(dbControlService).shutdownDatabase(eq(id), any());
        assertEquals(JobStatus.FAILED, job.getStatus());
    }

    @Test
    public void test_startBackup_offline_shutdown_after_canceled_backup() throws Exception {
        var id = "jid_offline_canceled";
        var uid = "test_user";
        prepareOfflineBackup();
        when(offlineBackupExec.backupOffline(any())).thenAnswer(invoke -> {
            // canceled while the backup command runs: the command returns without an error
            backupRestoreService.cancelBackupRestoreJob(Job.TYPE_BACKUP, uid, id);
            return invoke.getArgument(0);
        });
        when(dbControlService.shutdownDatabase(any(), any())).thenReturn(finishStatus(ExecStatus.STATUS_SUCCESS));

        var job = backupRestoreService.startBackup(offlineParam(id)).block();
        Thread.sleep(1 * 1000L);

        verify(dbControlService).shutdownDatabase(eq(id), any());
        assertEquals(JobStatus.CANCELED, job.getStatus());
    }

    @Test
    public void test_startBackup_offline_no_shutdown_after_failed_quiesce() throws Exception {
        var id = "jid_offline_quiesce_failed";
        prepareOfflineBackup();
        doThrow(new ProcessExecException("Process execution failed.", null)).when(dbQuiesceExec).callQuiesce(any());

        var job = backupRestoreService.startBackup(offlineParam(id)).block();
        Thread.sleep(1 * 1000L);

        // the database may be one started by someone else
        verify(offlineBackupExec, never()).backupOffline(any());
        verify(dbControlService, never()).shutdownDatabase(any(), any());
        assertEquals(JobStatus.FAILED, job.getStatus());
    }

    @Test
    public void test_startBackup_offline_completed_when_shutdown_failed() throws Exception {
        var id = "jid_offline_shutdown_failed";
        prepareOfflineBackup();
        when(offlineBackupExec.backupOffline(any())).thenAnswer(invoke -> invoke.getArgument(0));
        when(dbControlService.shutdownDatabase(any(), any())).thenReturn(finishStatus(ExecStatus.STATUS_FAILURE));

        var job = backupRestoreService.startBackup(offlineParam(id)).block();
        Thread.sleep(1 * 1000L);

        assertEquals(JobStatus.COMPLETED, job.getStatus());
        assertTrue(job.getOutput().startsWith("failed to shut down the database after the offline backup"),
                job.getOutput());
    }

    @Test
    public void test_startBackup_offline_completed_when_shutdown_threw() throws Exception {
        var id = "jid_offline_shutdown_threw";
        prepareOfflineBackup();
        when(offlineBackupExec.backupOffline(any())).thenAnswer(invoke -> invoke.getArgument(0));
        when(dbControlService.shutdownDatabase(any(), any()))
                .thenThrow(new ProcessExecException("Process execution failed.", null));

        var job = backupRestoreService.startBackup(offlineParam(id)).block();
        Thread.sleep(1 * 1000L);

        assertEquals(JobStatus.COMPLETED, job.getStatus());
        assertTrue(job.getOutput().startsWith("failed to shut down the database after the offline backup"),
                job.getOutput());
    }

    private void prepareOfflineBackup() {
        when(dbControlService.isOnline(any(), any())).thenReturn(false);
        when(systemTime.now()).thenReturn(Instant.parse("2022-06-30T12:00:00.000Z"));
        when(fileSystemService.createTempDirectory(any())).thenAnswer(invoke -> {
            Path workDirPath = Path.of(testDir, invoke.getArgument(0, String.class));
            Files.createDirectories(workDirPath);
            return workDirPath;
        });
    }

    private static BackupRestoreRequestParam offlineParam(String id) {
        var param = new BackupRestoreRequestParam();
        param.setJobId(id);
        param.setUid("test_user");
        param.setDirPath("bk1");
        return param;
    }

    private static ExecStatus finishStatus(String status) {
        var execStatus = new ExecStatus();
        execStatus.setKind(ExecStatus.KIND_FINISH);
        execStatus.setStatus(status);
        return execStatus;
    }

    @Test
    public void test_startRestore() throws Exception {

        var uid = "test_user";
        var zipFilePath = "bk1/backup.zip";

        var zipFile = Path.of(storageRootDir, uid, zipFilePath);
        Files.createDirectories(zipFile.getParent());

        Files.copy(Path.of("./src/test/files/test.zip"), zipFile);

        var job = new RestoreJob();
        job.setType(Job.TYPE_RESTORE);
        job.setJobId(jobId);
        job.setUid(uid);

        when(dbControlService.isOnline(any(), any())).thenReturn(false);

        when(fileSystemService.createTempDirectory(any())).thenAnswer(new Answer<Path>() {
            @Override
            public Path answer(InvocationOnMock invoke) {
                String dir = invoke.getArgument(0, String.class);
                try {
                    Path workDirPath = Path.of(testDir, dir);
                    Files.createDirectories(workDirPath);
                    return workDirPath;
                } catch (IOException ex) {
                    throw new IORuntimeException("I/O error", ex);
                }
            }
        });

        when(dbRestoreExec.startRestore(any())).thenReturn(job);

        var now = Instant.parse("2022-06-30T12:00:00.000Z");
        Mockito.when(systemTime.now()).thenReturn(now);

        var param = new BackupRestoreRequestParam();
        param.setJobId(jobId);
        param.setUid(uid);
        param.setZipFilePath(zipFilePath);

        Mono<RestoreJob> actualResult = backupRestoreService.startRestore(param);

        var expectJob = new RestoreJob();
        expectJob.setType(Job.TYPE_RESTORE);
        expectJob.setUid(uid);
        expectJob.setJobId(jobId);
        expectJob.setStatus(JobStatus.COMPLETED);
        expectJob.setStartTime(now);
        expectJob.setEndTime(now);
        expectJob.setZipFilePath(zipFilePath);
        expectJob.setWorkDir(Path.of(testDir + Constants.TEMP_DIR_PREFIX_RESTORE + jobId));
        expectJob.setProgress(100);

        Thread.sleep(1 * 1000L);
        var actualJob = withoutDisposable(actualResult.block());

        assertEquals(expectJob, actualJob);
    }

    @Test
    public void test_startRestore_in_online() throws Exception {

        when(dbControlService.isOnline(any(), any())).thenReturn(true);

        var uid = "test_user";
        var zipFilePath = "bk1/backup.zip";
        var param = new BackupRestoreRequestParam();
        param.setJobId(jobId);
        param.setUid(uid);
        param.setZipFilePath(zipFilePath);

        try {
            backupRestoreService.startRestore(param);
            fail("not thrown");
        } catch (BadRequestException ex) {
            assertEquals("DB is online.", ex.getDisplayMessage());
        }
    }

    @Test
    public void test_getJob_not_found() throws Exception {
        var uid = "test_user";
        var now = Instant.parse("2022-06-30T12:00:00.000Z");
        when(systemTime.now()).thenReturn(now);

        try {
            backupRestoreService.getJob(Job.TYPE_RESTORE, uid, jobId);
            fail("not thrown");
        } catch (NotFoundException ex) {
            // OK
        }
    }

    @Test
    public void test_getJobList() throws Exception {
        var uid = "test_user";

        Flux<Job> actual = backupRestoreService.getJobList(Job.TYPE_RESTORE, uid);
        StepVerifier.create(actual)
                .verifyComplete();

    }

    @Test
    public void test_cancelBackup() throws Exception {

        var uid = "test_user";
        var dirPath = "bk1";

        when(dbControlService.isOnline(any(), any())).thenReturn(true);

        var pathList = new ArrayList<Path>();
        pathList.add(Path.of("./src/test/files/backup_restore/file1.txt"));

        // this flux is never finished.
        var testFlux = Flux.defer(() -> Flux.just(new BackupContext(Path.of("file1.txt"), null)));

        when(tsubakuroService.backupOnline(any())).thenReturn(testFlux);
        when(fileSystemService.createTempDirectory(any())).thenAnswer(new Answer<Path>() {
            @Override
            public Path answer(InvocationOnMock invoke) {
                String dir = invoke.getArgument(0, String.class);
                try {
                    Path workDirPath = Path.of(dir);
                    Files.createDirectories(workDirPath);
                    return workDirPath;
                } catch (IOException ex) {
                    throw new IORuntimeException("I/O error", ex);
                }
            }
        });

        var now = Instant.parse("2022-06-30T12:00:00.000Z");
        when(systemTime.now()).thenReturn(now);

        // when(fileSystemService.copyToDir(any(), anyString(),
        // anyString())).thenReturn(dirPath + "/file1.txt");

        var param = new BackupRestoreRequestParam();
        param.setJobId(jobId);
        param.setUid(uid);
        param.setDirPath(dirPath);

        backupRestoreService.startBackup(param);
        Mono<Job> actualResult = backupRestoreService.cancelBackupRestoreJob(Job.TYPE_BACKUP,
                uid,
                jobId);

        var expectJob = new BackupJob();
        expectJob.setType(Job.TYPE_BACKUP);
        expectJob.setUid(uid);
        expectJob.setDestDir(dirPath);
        expectJob.setJobId(jobId);
        expectJob.setStatus(JobStatus.CANCELED);
        expectJob.setStartTime(now);
        expectJob.setEndTime(now);
        expectJob.setWorkDir(Path.of(Constants.TEMP_DIR_PREFIX_BACKUP + jobId));
        expectJob.setProgress(100);

        Thread.sleep(1 * 1000L);
        var actualJob = withoutDisposable(actualResult.block());

        assertEquals(expectJob, actualJob);
    }

    /**
     * Clear the disposable of a finished job before comparing it.
     *
     * The service sets the disposable after it subscribes, so a job that finishes quickly may keep it
     * after close() has cleared it (a race of the service, not checked by these tests).
     */
    private static <T extends Job> T withoutDisposable(T job) {
        if (job != null) {
            job.setDisposable(null);
        }
        return job;
    }
}
