package se.orassh.jdbc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static se.orassh.jdbc.LogTestSupport.CLOCK;
import static se.orassh.jdbc.LogTestSupport.ListSink;
import static se.orassh.jdbc.LogTestSupport.log;
import static se.orassh.jdbc.LogTestSupport.url;

class ConnectionLogTest {

    @Test
    void lineHasLevelConnectionIdAndText() throws Exception {
        ListSink sink = new ListSink();
        log(LogLevel.DEBUG, sink, url()).debug(() -> "SQL: select 1 from dual");
        assertEquals(List.of("DEBUG [c3f9] SQL: select 1 from dual"), sink.lines);
    }

    @Test
    void levelsAreCumulative() throws Exception {
        ListSink sink = new ListSink();
        ConnectionLog log = log(LogLevel.INFO, sink, url());
        log.error(new SQLException("boom", "42000"));
        log.info(() -> "info");
        log.debug(() -> "debug");
        log.trace(() -> "trace");
        assertEquals(List.of("ERROR [c3f9] SQLException 42000: boom", "INFO [c3f9] info"), sink.lines);
    }

    @Test
    void errorShowsTheCause() throws Exception {
        ListSink sink = new ListSink();
        log(LogLevel.ERROR, sink, url()).error(
                new SQLException("Cannot reach dbhost", "08001", new java.io.IOException("refused")));
        assertEquals("ERROR [c3f9] SQLException 08001: Cannot reach dbhost (caused by java.io.IOException: refused)",
                sink.lines.get(0));
    }

    @Test
    void severalLinesGetOnePrefixEach() throws Exception {
        ListSink sink = new ListSink();
        log(LogLevel.DEBUG, sink, url()).debug(() -> "Output:\nORACLE_SID = [ORCL] ?\nThe Oracle base");
        assertEquals(List.of("DEBUG [c3f9] Output:", "DEBUG [c3f9] ORACLE_SID = [ORCL] ?",
                "DEBUG [c3f9] The Oracle base"), sink.lines);
    }

    @Test
    void secretsAreMaskedOnEveryLevel() throws Exception {
        for (LogLevel level : new LogLevel[] {LogLevel.ERROR, LogLevel.INFO, LogLevel.DEBUG, LogLevel.TRACE}) {
            ListSink sink = new ListSink();
            ConnectionLog log = log(level, sink, url("ssh.password", "sshsecret"));
            log.error(new SQLException("login failed for tiger", "28000"));
            log.info(() -> "password tiger");
            log.debug(() -> "Shell command: tiger sshsecret");
            log.trace(() -> "> connect scott/\"tiger\"@//localhost/PDB1");
            assertFalse(String.join("\n", sink.lines).contains("tiger"), level + " leaks the password");
            assertFalse(String.join("\n", sink.lines).contains("sshsecret"), level + " leaks the ssh password");
        }
    }

    @Test
    void textIsNotBuiltForALevelThatIsNotWritten() throws Exception {
        AtomicInteger built = new AtomicInteger();
        ConnectionLog log = log(LogLevel.INFO, new ListSink(), url());
        log.debug(() -> "x" + built.incrementAndGet());
        ConnectionLog.OFF.info(() -> "x" + built.incrementAndGet());
        assertEquals(0, built.get());
    }

    @Test
    void offUrlGivesTheSharedOffLog() throws Exception {
        assertSame(ConnectionLog.OFF, ConnectionLog.open(url(), "/nowhere", CLOCK, "0001"));
    }

    @Test
    void fileGetsTimeLevelIdAndTextAndIsAppendedTo(@TempDir Path home) throws Exception {
        Files.write(home.resolve("orassh.log"), "old line\n".getBytes());
        ConnectionUrl url = url("log.level", "info", "log.file", "~/orassh.log");

        ConnectionLog log = ConnectionLog.open(url, home.toString(), CLOCK, "c3f9");
        log.info(() -> "Closed");
        log.close();

        assertEquals(List.of("old line", "2026-12-24 10:15:03.123 INFO [c3f9] Closed"),
                Files.readAllLines(home.resolve("orassh.log")));
    }

    @Test
    void noFileIsMadeWhenTheLevelIsOff(@TempDir Path home) throws Exception {
        ConnectionLog.open(url("log.file", "~/orassh.log"), home.toString(), CLOCK, "c3f9").info(() -> "x");
        assertFalse(Files.exists(home.resolve("orassh.log")));
        ConnectionLog.open(url("log.level", "off", "log.file", "~/orassh.log"), home.toString(), CLOCK, "c3f9");
        assertFalse(Files.exists(home.resolve("orassh.log")));
    }

    @Test
    void aFileThatCannotBeOpenedDoesNotStopTheLog(@TempDir Path home) throws Exception {
        ConnectionUrl url = url("log.level", "info", "log.file", "~/missing/orassh.log");
        ConnectionLog log = ConnectionLog.open(url, home.toString(), CLOCK, "c3f9");
        log.info(() -> "still works");
        log.close();
        assertTrue(log.enabled(LogLevel.INFO));
        assertFalse(Files.exists(home.resolve("missing")));
    }

    @Test
    void tildeIsTheHomeDirectory() throws IOException {
        assertEquals("/home/me/x.log", FileLogSink.expandHome("~/x.log", "/home/me"));
        assertEquals("/home/me", FileLogSink.expandHome("~", "/home/me"));
        assertEquals("/var/x.log", FileLogSink.expandHome("/var/x.log", "/home/me"));
        assertEquals("a~/x.log", FileLogSink.expandHome("a~/x.log", "/home/me"));
    }

    @Test
    void parentLoggerIsSeOrassh() {
        assertEquals("se.orassh", new Driver().getParentLogger().getName());
    }
}
