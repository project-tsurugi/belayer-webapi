package com.tsurugidb.belayer.webapi.exec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tsurugidb.belayer.webapi.exception.ProcessExecException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * DbStatusExec tells the status script to write its debug log only while it
 * logs at DEBUG itself.
 */
public class DbStatusExecTest {

    @TempDir
    Path tempDir;

    DbStatusExec exec;
    Logger logger;
    Level savedLevel;

    @BeforeEach
    public void setUp() throws Exception {
        // Stands in for show_db_status.sh: reports what it was given in the
        // environment as the status.
        Path script = tempDir.resolve("status.sh");
        Files.writeString(script,
                "#!/bin/bash\necho \"{\\\"status\\\": \\\"${" + ScriptDebug.ENV + ":-unset}\\\"}\"\n");
        script.toFile().setExecutable(true);

        exec = new DbStatusExec();
        exec.cmdString = script + " %s %s %s %s";
        exec.tgctl = "tgctl";
        exec.tgha = "tgha";
        exec.conf = "tsurugi.ini";
        ReflectionTestUtils.setField(exec, "mapper", new ObjectMapper());

        logger = (Logger) LoggerFactory.getLogger(DbStatusExec.class);
        savedLevel = logger.getLevel();
    }

    @AfterEach
    public void tearDown() {
        logger.setLevel(savedLevel);
    }

    @Test
    public void test_script_debug_on_when_debug() {
        logger.setLevel(Level.DEBUG);

        var status = exec.runProcess(tempDir.resolve("mon.log").toString(), "token");

        assertEquals("true", status.getStatus());
    }

    @Test
    public void test_script_debug_off_otherwise() {
        logger.setLevel(Level.INFO);

        var status = exec.runProcess(tempDir.resolve("mon.log").toString(), "token");

        assertEquals("unset", status.getStatus());
    }

    // BW-9: the monitoring file is removed after each call.

    private void useScript(String body) throws Exception {
        Path script = tempDir.resolve("status2.sh");
        Files.writeString(script, "#!/bin/bash\n" + body);
        script.toFile().setExecutable(true);
        exec.cmdString = script + " %s %s %s %s";
    }

    @Test
    public void test_monitoring_file_removed() throws Exception {
        // the monitoring file is the third argument. report its path as the status.
        useScript("touch \"$3\"\necho \"{\\\"status\\\": \\\"$3\\\"}\"\n");

        var status = exec.getStatus("job", "token");

        Path monitoringFile = Path.of(status.getStatus());
        assertTrue(monitoringFile.getFileName().toString().startsWith("monitoring-"));
        assertFalse(Files.exists(monitoringFile));
    }

    @Test
    public void test_monitoring_file_removed_on_failure() throws Exception {
        Path reported = tempDir.resolve("reported.txt");
        useScript("touch \"$3\"\necho -n \"$3\" > " + reported + "\necho 'not json'\n");

        assertThrows(ProcessExecException.class, () -> exec.getStatus("job", "token"));

        Path monitoringFile = Path.of(Files.readString(reported));
        assertFalse(Files.exists(monitoringFile));
    }

    @Test
    public void test_token_in_environment_not_in_arguments() throws Exception {
        // report the token the script sees and the number of its arguments
        useScript("echo \"{\\\"status\\\": \\\"${TSURUGI_AUTH_TOKEN:-unset} $#\\\"}\"\n");

        assertEquals("token 4", exec.runProcess(tempDir.resolve("mon.log").toString(), "token").getStatus());
    }

    // BW-48: what a command writes to the standard error does not break the JSON.

    private ListAppender<ILoggingEvent> captureLog() {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    @Test
    public void test_stderr_is_logged_not_parsed() throws Exception {
        useScript("echo 'WARNING: Logging before InitGoogleLogging()' >&2\n"
                + "echo '{\"status\": \"running\"}'\n"
                + "echo \"E1029 configuration.h:385] section 'event_log' is not in the default configuration.\" >&2\n");
        logger.setLevel(Level.INFO);
        var appender = captureLog();
        try {
            assertEquals("running", exec.runProcess(tempDir.resolve("mon.log").toString(), "token").getStatus());

            assertTrue(appender.list.stream().anyMatch(e -> e.getLevel() == Level.WARN
                    && e.getFormattedMessage().contains("section 'event_log'")));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    public void test_failure_message_has_stdout_and_stderr() throws Exception {
        useScript("echo 'broken' >&2\necho 'not json'\n");

        var ex = assertThrows(ProcessExecException.class,
                () -> exec.runProcess(tempDir.resolve("mon.log").toString(), "token"));

        assertTrue(ex.getMessage().contains("out:[not json"), ex.getMessage());
        assertTrue(ex.getMessage().contains("err:[broken"), ex.getMessage());
    }

    @Test
    public void test_status_script_prints_only_json() throws Exception {
        // the status script of the server, with a tgctl and a tgha that write to both outputs
        Path statusScript = Path.of("src/main/resources/scripts/show_db_status.sh").toAbsolutePath();
        Assumptions.assumeTrue(Files.exists(statusScript));
        Assumptions.assumeTrue(new ProcessBuilder("jq", "--version").start().waitFor() == 0);

        Path tgctl = tempDir.resolve("tgctl");
        Files.writeString(tgctl, "#!/bin/bash\n"
                + "echo 'tgctl says something'\n"
                + "echo 'tgctl warns' >&2\n"
                + "monitor=''; while [ $# -gt 0 ]; do [ \"$1\" = --monitor ] && monitor=$2; shift; done\n"
                + "echo '{\"kind\":\"data\",\"format\":\"status\",\"status\":\"running\"}' > \"$monitor\"\n");
        tgctl.toFile().setExecutable(true);
        Path tgha = tempDir.resolve("tgha");
        Files.writeString(tgha, "#!/bin/bash\n"
                + "echo 'tgha says something'\n"
                + "monitor=''; while [ $# -gt 0 ]; do [ \"$1\" = --monitor ] && monitor=$2; shift; done\n"
                + "echo '{\"kind\":\"data\",\"key\":\"mode\",\"value\":\"standalone\"}' > \"$monitor\"\n");
        tgha.toFile().setExecutable(true);

        exec.cmdString = "/bin/bash " + statusScript + " %s %s %s %s";
        exec.tgctl = tgctl.toString();
        exec.tgha = tgha.toString();
        logger.setLevel(Level.INFO);

        var status = exec.runProcess(tempDir.resolve("mon.log").toString(), "token");

        assertEquals("running", status.getStatus());
        assertEquals("standalone", status.getMode());
    }

    @Test
    public void test_monitoring_file_not_made() throws Exception {
        // the command does not create the monitoring file: nothing to delete, no error
        useScript("echo '{\"status\": \"running\"}'\n");

        assertEquals("running", exec.getStatus("job", "token").getStatus());
    }
}
