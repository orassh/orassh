package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code log.level} and {@code log.file} against the test environment. */
class LogE2E {

    private static final String DB_USER = "ORASSH_LOG";
    private static final String DB_PASSWORD = "LogPw#e2e9";
    private static final String SERVICE = "FREEPDB1";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    @BeforeAll
    static void startEnvironment() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-e2e-logkey");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\";\n"
                + "grant create session to " + DB_USER + ";\n");
        assertFalse(out.contains("ORA-"), "could not create the test user: " + out);
    }

    @AfterAll
    static void removeKey() throws IOException {
        if (keyDir != null) {
            Files.deleteIfExists(keyFile);
            Files.deleteIfExists(keyDir);
        }
    }

    private static Properties props(String... nameValues) {
        Properties p = new Properties();
        p.setProperty("user", DB_USER);
        p.setProperty("password", DB_PASSWORD);
        p.setProperty("ssh.keyFile", keyFile.toString());
        p.setProperty("ssh.strictHostKey", "no");
        for (int i = 0; i < nameValues.length; i += 2) {
            p.setProperty(nameValues[i], nameValues[i + 1]);
        }
        return p;
    }

    private static Connection connect(Properties p) throws SQLException {
        return DriverManager.getConnection(
                "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + "|" + env.sid + "/" + SERVICE, p);
    }

    private static void runQuery(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("select 'LOGGED_ROW' from dual")) {
            assertTrue(rs.next());
        }
    }

    @Test
    void debugWritesTheShellCommandAndTheStatementsButNotThePassword(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection c = connect(props("log.level", "debug", "log.file", log.toString()))) {
            runQuery(c);
        }

        String text = Files.readString(log);
        assertTrue(text.contains("Shell command: "), text);
        assertTrue(text.contains("SQL: select 'LOGGED_ROW' from dual"), text);
        assertTrue(text.contains("INFO ["), text);
        assertTrue(text.contains("Closed"), text);
        assertFalse(text.contains(DB_PASSWORD), "the log holds the password");
    }

    @Test
    void traceHidesThePasswordInTheConnectLine(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection c = connect(props("log.level", "trace", "log.file", log.toString()))) {
            runQuery(c);
        }

        String text = Files.readString(log);
        assertTrue(text.contains("> connect " + DB_USER + "/\"***\"@"), text);
        assertTrue(text.contains("JSch: "), text);
        assertFalse(text.contains(DB_PASSWORD), "the log holds the password");
    }

    @Test
    void aLogFileIsAppendedToNotOverwritten(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        for (int i = 0; i < 2; i++) {
            connect(props("log.level", "info", "log.file", log.toString())).close();
        }
        assertEquals(2, Files.readAllLines(log).stream().filter(l -> l.contains("Connected in ")).count());
    }

    @Test
    void offWritesNothingAndMakesNoFile(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection c = connect(props("log.level", "off", "log.file", log.toString()))) {
            runQuery(c);
        }
        assertFalse(Files.exists(log));
    }

    @Test
    void errorLevelWritesAFailingStatementAndNothingElse(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection c = connect(props("log.level", "error", "log.file", log.toString()));
             Statement s = c.createStatement()) {
            assertThrows(SQLException.class, () -> s.executeQuery("select * from no_such_table_orassh"));
        }

        String text = Files.readString(log);
        assertTrue(text.contains("ERROR ["), text);
        assertTrue(text.contains("ORA-00942"), text);
        assertFalse(text.contains("INFO ["), text);
        assertFalse(text.contains("DEBUG ["), text);
        assertFalse(text.contains(DB_PASSWORD), "the log holds the password");
    }

    @Test
    void aFailedLoginIsLoggedWithoutThePasswordTheUserTried(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        String wrong = "WrongPw#e2e7";
        Properties p = props("log.level", "trace", "log.file", log.toString());
        p.setProperty("password", wrong);

        assertThrows(SQLException.class, () -> connect(p));

        String text = Files.readString(log);
        assertTrue(text.contains("ERROR ["), text);
        assertTrue(text.contains("ORA-01017"), text);
        assertFalse(text.contains(wrong), "the log holds the password");
        assertFalse(text.contains(DB_PASSWORD), "the log holds the password");
    }

    @Test
    void debugWritesTheRowCountAndTimeOfAStatement(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection c = connect(props("log.level", "debug", "log.file", log.toString()))) {
            runQuery(c);
        }

        String text = Files.readString(log);
        assertTrue(text.matches("(?s).*1 row in \\d+ ms.*"), text);
    }

    @Test
    void infoDoesNotWriteTheStatementsOrTheShellCommand(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection c = connect(props("log.level", "info", "log.file", log.toString()))) {
            runQuery(c);
        }

        String text = Files.readString(log);
        assertTrue(text.contains("Connected in "), text);
        assertFalse(text.contains("LOGGED_ROW"), text);
        assertFalse(text.contains("Shell command: "), text);
    }

    @Test
    void twoConnectionsHaveDifferentIdsInTheSameFile(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        try (Connection a = connect(props("log.level", "info", "log.file", log.toString()));
             Connection b = connect(props("log.level", "info", "log.file", log.toString()))) {
            runQuery(a);
            runQuery(b);
        }

        Set<String> ids = new HashSet<>();
        Matcher m = Pattern.compile("INFO \\[([0-9a-f]+)\\]").matcher(Files.readString(log));
        while (m.find()) {
            ids.add(m.group(1));
        }
        assertEquals(2, ids.size(), ids.toString());
    }

    @Test
    void logLevelInTheUrlWorksLikeTheProperty(@TempDir Path dir) throws Exception {
        Path log = dir.resolve("orassh.log");
        String url = "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + "|" + env.sid + "/" + SERVICE
                + "?log.level=info&log.file=" + log;
        try (Connection c = DriverManager.getConnection(url, props())) {
            runQuery(c);
        }
        assertTrue(Files.readString(log).contains("Connected in "));
    }

    @Test
    void anUnknownLogLevelFailsTheConnectionWithAClearMessage() {
        SQLException e = assertThrows(SQLException.class, () -> connect(props("log.level", "verbose")));
        assertTrue(e.getMessage().contains("log.level"), e.getMessage());
        assertTrue(e.getMessage().contains("verbose"), e.getMessage());
    }
}
