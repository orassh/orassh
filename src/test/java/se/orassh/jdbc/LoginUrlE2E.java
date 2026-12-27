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

/** Logging in with the URL forms host/service, host|SID/service, "user as sysdba" and "/ as sysdba". */
class LoginUrlE2E {

    private static final String SERVICE = "FREEPDB1";
    private static final String SID = "FREE";
    private static final String DB_USER = "ORASSH_URL_E2E";
    private static final String DB_PASSWORD = "Pw@d/9#x$url";
    private static final String SYS_PASSWORD = "Sys@d/9#x$url";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    @BeforeAll
    static void start() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-e2e-url-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        // A common user's password can only be changed from the root container, for all containers.
        String out = env.sysdba("alter user sys identified by \"" + SYS_PASSWORD + "\" container=all;\n"
                + "alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\";\n"
                + "grant create session to " + DB_USER + ";\n");
        assertFalse(out.contains("ORA-"), "could not prepare the test users: " + out);
    }

    @AfterAll
    static void removeKey() throws IOException {
        if (keyDir != null) {
            Files.deleteIfExists(keyFile);
            Files.deleteIfExists(keyDir);
        }
    }

    private static String url(String hostPart, String service) {
        return "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + hostPart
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

    /** Without a SID there is no oraenv: the host needs to be told where sqlplus is. */
    private static Properties withHome(Properties p) {
        p.setProperty("env.ORACLE_HOME", env.oracleHome);
        return p;
    }

    private static SQLException failure(String url, Properties p) {
        return assertThrows(SQLException.class, () -> DriverManager.getConnection(url, p).close());
    }

    // ---- host|SID/service ------------------------------------------------------------------

    @Test
    void hostWithSidAndServiceLogsIn() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, SERVICE), props(DB_USER, DB_PASSWORD))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void wrongPasswordWithSidAndServiceGivesSqlState28000() {
        SQLException e = failure(url("|" + SID, SERVICE), props(DB_USER, "wrong-password"));
        assertEquals("28000", e.getSQLState());
        assertEquals(1017, e.getErrorCode());
    }

    @Test
    void sidWithoutServiceIsRefusedForAnOrdinaryUser() {
        SQLException e = failure(url("|" + SID, null), props(DB_USER, DB_PASSWORD));
        assertEquals("08001", e.getSQLState());
    }

    // ---- user as sysdba ----------------------------------------------------------------------

    @Test
    void sysAsSysdbaLogsIn() throws Exception {
        try (Connection c = DriverManager.getConnection(url("", SERVICE), withHome(props("sys as sysdba", SYS_PASSWORD)))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void sysAsSysdbaWithSidLogsIn() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, SERVICE),
                props("SYS AS SYSDBA", SYS_PASSWORD))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void sysAsSysdbaWithWrongPasswordGivesSqlState28000() {
        SQLException e = failure(url("", SERVICE), withHome(props("sys as sysdba", "wrong-password")));
        assertEquals("28000", e.getSQLState());
        assertEquals(1017, e.getErrorCode());
    }

    @Test
    void ordinaryUserAsSysdbaIsRefusedByTheDatabase() {
        SQLException e = failure(url("", SERVICE), withHome(props(DB_USER + " as sysdba", DB_PASSWORD)));
        assertEquals("28000", e.getSQLState());
    }

    // ---- internal_logon=sysdba -----------------------------------------------------------------

    @Test
    void slashWithInternalLogonSysdbaLogsInWithHostAndSid() throws Exception {
        Properties p = props("/", null);
        p.setProperty("internal_logon", "sysdba");
        try (Connection c = DriverManager.getConnection(url("|" + SID, null), p)) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void sysWithInternalLogonSysdbaLogsInWithThePassword() throws Exception {
        Properties p = withHome(props("sys", SYS_PASSWORD));
        p.setProperty("internal_logon", "sysdba");
        try (Connection c = DriverManager.getConnection(url("", SERVICE), p)) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void internalLogonIsCaseInsensitive() throws Exception {
        Properties p = props("/", null);
        p.setProperty("internal_logon", "SysDBA");
        try (Connection c = DriverManager.getConnection(url("|" + SID, null), p)) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void internalLogonInTheUrlLogsInLikeTheProperty() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, null) + "?internal_logon=sysdba",
                props("/", null))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void internalLogonSysdbaTogetherWithAsSysdbaLogsIn() throws Exception {
        Properties p = props("/ as sysdba", null);
        p.setProperty("internal_logon", "sysdba");
        try (Connection c = DriverManager.getConnection(url("|" + SID, null), p)) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void emptyInternalLogonCountsAsMissingForAnOrdinaryUser() throws Exception {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.setProperty("internal_logon", "");
        try (Connection c = DriverManager.getConnection(url("|" + SID, SERVICE), p)) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void internalLogonSysoperIsRefused() {
        Properties p = withHome(props("sys", SYS_PASSWORD));
        p.setProperty("internal_logon", "sysoper");
        SQLException e = failure(url("", SERVICE), p);
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains("sysoper"), e.getMessage());
    }

    @Test
    void slashWithoutRoleIsRefusedWithAHint() {
        SQLException e = failure(url("|" + SID, null), props("/", null));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains("/ as sysdba"), e.getMessage());
    }

    @Test
    void slashWithEmptyInternalLogonIsRefused() {
        Properties p = props("/", null);
        p.setProperty("internal_logon", "");
        SQLException e = failure(url("|" + SID, null), p);
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void slashWithInternalLogonSysdbaWithoutSidIsRefused() {
        Properties p = props("/", null);
        p.setProperty("internal_logon", "sysdba");
        SQLException e = failure(url("", null), p);
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void ordinaryUserWithInternalLogonSysdbaIsRefusedByTheDatabase() {
        Properties p = withHome(props(DB_USER, DB_PASSWORD));
        p.setProperty("internal_logon", "sysdba");
        SQLException e = failure(url("", SERVICE), p);
        assertEquals("28000", e.getSQLState());
    }

    // ---- / as sysdba ---------------------------------------------------------------------------

    @Test
    void slashAsSysdbaLogsInOnTheHostWithoutAPassword()throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, null), props("/ as sysdba", null))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void slashAsSysdbaWithoutSidIsRefused() {
        SQLException e = failure(url("", null), props("/ as sysdba", null));
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void slashAsSysdbaWithoutContainerStaysInTheRoot() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, null), props("/ as sysdba", null))) {
            assertEquals("CDB$ROOT", conName(c));
        }
    }

    @Test
    void slashAsSysdbaWithContainerSwitchesToIt() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, SERVICE), props("/ as sysdba", null))) {
            assertEquals(SERVICE, conName(c));
        }
    }

    @Test
    void dateAndNumberFormatsStillApplyAfterTheSwitch() throws Exception {
        try (Connection c = DriverManager.getConnection(url("|" + SID, SERVICE), props("/ as sysdba", null));
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery("select date '2024-03-05', 1234.5 from dual")) {
            assertTrue(r.next());
            assertEquals(java.sql.Date.valueOf("2024-03-05"), r.getDate(1));
            assertEquals(1234.5, r.getDouble(2), 0.0);
        }
    }

    @Test
    void slashAsSysdbaWithAMissingContainerFailsTheLogin() {
        SQLException e = failure(url("|" + SID, "NO_SUCH_PDB"), props("/ as sysdba", null));
        assertEquals(65011, e.getErrorCode());
        assertTrue(e.getMessage().contains("NO_SUCH_PDB"), e.getMessage());
    }

    @Test
    void slashAsSysdbaWithAServiceNameAndNoSidIsRefused() {
        SQLException e = failure(url("", SERVICE), props("/ as sysdba", null));
        assertEquals("08001", e.getSQLState());
    }

    private static String conName(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("show con_name")) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }
}
