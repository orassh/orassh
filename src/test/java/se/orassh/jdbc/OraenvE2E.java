package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Finding sqlplus on a host like a real server: the ssh session has no ORACLE_HOME and no sqlplus in
 * PATH, so a SID is what makes oraenv set them up.
 */
class OraenvE2E {

    private static final String SERVICE = "FREEPDB1";
    private static final String DB_USER = "ORASSH_ORAENV_E2E";
    private static final String DB_PASSWORD = "Pw@d/9#x$oraenv";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    @BeforeAll
    static void start() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-e2e-oraenv-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\";\n"
                + "grant create session to " + DB_USER + ";\n");
        assertFalse(out.contains("ORA-"), "could not prepare the test user: " + out);
    }

    @AfterAll
    static void removeKey() throws IOException {
        if (keyDir != null) {
            Files.deleteIfExists(keyFile);
            Files.deleteIfExists(keyDir);
        }
    }

    private static String url(String sidPart, String service) {
        return "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + sidPart
                + (service == null ? "" : "/" + service);
    }

    private static Properties props(String user, String password) {
        Properties p = new Properties();
        p.setProperty("user", user);
        if (password != null) {
            p.setProperty("password", password);
        }
        p.setProperty("ssh.keyFile", keyFile.toString());
        p.setProperty("ssh.strictHostKey", "no");
        return p;
    }

    private static SQLException failure(String url, Properties p) {
        return assertThrows(SQLException.class, () -> DriverManager.getConnection(url, p).close());
    }

    private static String selectOne(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    @Test
    void sqlplusIsNotFoundWithoutASidOrAHome() {
        SQLException e = failure(url("", SERVICE), props(DB_USER, DB_PASSWORD));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("sqlplus was not found on " + env.sshHost), e.getMessage());
        assertTrue(e.getMessage().contains("env.ORACLE_HOME or sqlplus.path"), e.getMessage());
    }

    @Test
    void sidAndServiceLogInAnOrdinaryUserBecauseOfOraenv() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + env.sid, SERVICE), props(DB_USER, DB_PASSWORD))) {
            assertEquals("1", selectOne(c, "select 1 from dual"));
        }
    }

    @Test
    void sidAloneLogsInAsSysdba() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + env.sid, null), props("/ as sysdba", null))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void envPropertiesWinOverOraenv() throws Exception {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.setProperty("env.NLS_LANG", "SWEDISH_SWEDEN.AL32UTF8");
        try (Connection c = DriverManager.getConnection(url("|" + env.sid, SERVICE), p)) {
            assertEquals("SWEDISH_SWEDEN.AL32UTF8", selectOne(c, "select userenv('language') from dual"));
        }
    }

    @Test
    void envOracleHomeWinsOverTheHomeFromOraenv() {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.setProperty("env.ORACLE_HOME", "/no/such/home");
        SQLException e = failure(url("|" + env.sid, SERVICE), p);
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains("/etc/oratab") && e.getMessage().contains(env.sid), e.getMessage());
    }

    @Test
    void sidThatIsNotInOratabGivesAClearError() {
        SQLException e = failure(url("|NOSUCHSID", SERVICE), props(DB_USER, DB_PASSWORD));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains(env.sshHost) && e.getMessage().contains("NOSUCHSID"), e.getMessage());
        assertTrue(e.getMessage().contains("/etc/oratab"), e.getMessage());
    }

    @Test
    void envOracleSidReplacesTheSidFromTheUrl() throws Exception {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.setProperty("env.ORACLE_SID", env.sid);
        try (Connection c = DriverManager.getConnection(url("|NOSUCHSID", SERVICE), p)) {
            assertEquals("1", selectOne(c, "select 1 from dual"));
        }
    }

    @Test
    void textPrintedByOraenvDoesNotReachTheResult() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + env.sid, SERVICE), props(DB_USER, DB_PASSWORD));
             Statement s = c.createStatement(); ResultSet r = s.executeQuery("select 'x' from dual")) {
            assertTrue(r.next());
            assertEquals("x", r.getString(1));
            assertFalse(r.next(), "oraenv output must not become an extra row");
        }
    }

    @Test
    void serviceWithoutSidWorksWithEnvOracleHome() throws Exception {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.setProperty("env.ORACLE_HOME", env.oracleHome);
        try (Connection c = DriverManager.getConnection(url("", SERVICE), p)) {
            assertEquals("1", selectOne(c, "select 1 from dual"));
        }
    }

    @Test
    void serviceWithoutSidWorksWithSqlplusPath() throws Exception {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.setProperty("sqlplus.path", env.oracleHome + "/bin/sqlplus");
        p.setProperty("env.ORACLE_HOME", env.oracleHome); // sqlplus finds its message files through it
        try (Connection c = DriverManager.getConnection(url("", SERVICE), p)) {
            assertEquals("1", selectOne(c, "select 1 from dual"));
        }
    }
}
