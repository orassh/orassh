package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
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
    void sidDoesNotHaveToMatchTheServiceWhenTheListenerIsUsed() throws Exception {
        // The SID only sets ORACLE_SID for sqlplus; the login goes through the listener by service name.
        try (Connection c = DriverManager.getConnection(url("|OTHER", SERVICE), props(DB_USER, DB_PASSWORD))) {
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
        try (Connection c = DriverManager.getConnection(url("", SERVICE), props("sys as sysdba", SYS_PASSWORD))) {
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
        SQLException e = failure(url("", SERVICE), props("sys as sysdba", "wrong-password"));
        assertEquals("28000", e.getSQLState());
        assertEquals(1017, e.getErrorCode());
    }

    @Test
    void ordinaryUserAsSysdbaIsRefusedByTheDatabase() {
        SQLException e = failure(url("", SERVICE), props(DB_USER + " as sysdba", DB_PASSWORD));
        assertEquals("28000", e.getSQLState());
    }

    // ---- / as sysdba ---------------------------------------------------------------------------

    @Test
    void slashAsSysdbaLogsInOnTheHostWithoutAPassword() throws Exception {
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
    void slashAsSysdbaWithAServiceNameIsRefused() {
        SQLException e = failure(url("|" + SID, SERVICE), props("/ as sysdba", null));
        assertEquals("08001", e.getSQLState());
    }

    // ---- sudo ----------------------------------------------------------------------------------

    @Test
    void sudoIsRefusedClearlyUntilItIsSupported() {
        Properties p = props(DB_USER, DB_PASSWORD + "|sudo-password");
        p.setProperty("sudo", "oracle");
        SQLException e = failure(url("", SERVICE), p);
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().toLowerCase().contains("sudo"), e.getMessage());
    }
}
