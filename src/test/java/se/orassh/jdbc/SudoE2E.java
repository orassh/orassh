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
import java.time.Duration;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Logging in as an ordinary user and becoming oracle with {@code sudo=oracle}, as on a real server:
 * the ssh user is not in dba and cannot run sqlplus itself. The accounts are made in the image
 * (testenv/Dockerfile): {@code orassh_sudo} may sudo to oracle with a password, {@code orassh_nopw}
 * without one and {@code orassh_nosudo} not at all.
 */
class SudoE2E {

    private static final String SERVICE = "FREEPDB1";
    private static final String DB_USER = "ORASSH_SUDO_E2E";
    /** Contains the separator of the password field, which only the sudo password may not. */
    private static final String DB_PASSWORD = "Pw|a|b#sudo9";
    private static final Duration TIME_LIMIT = Duration.ofSeconds(90);

    private static final String SUDO_ACCOUNT = "orassh_sudo";
    private static final String NOPASSWD_ACCOUNT = "orassh_nopw";
    private static final String NO_SUDO_ACCOUNT = "orassh_nosudo";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;
    private static String sudoPassword;
    private static String noSudoPassword;

    @BeforeAll
    static void start() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-e2e-sudo-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        // Random per run; letters and digits only, so that no shell or PAM step has an opinion about them.
        sudoPassword = "Sp" + UUID.randomUUID().toString().replace("-", "");
        env.openAccount(SUDO_ACCOUNT, sudoPassword);
        env.openAccount(NOPASSWD_ACCOUNT, "Np" + UUID.randomUUID().toString().replace("-", ""));
        noSudoPassword = "Ns" + UUID.randomUUID().toString().replace("-", "");
        env.openAccount(NO_SUDO_ACCOUNT, noSudoPassword);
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

    private static String url(String sshUser, String sidPart, String service) {
        return "jdbc:orassh://" + sshUser + "@" + env.sshHost + ":" + env.sshPort + sidPart
                + (service == null ? "" : "/" + service) + "?sudo=oracle";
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

    private static String selectOne(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private static String osUser(Connection c) throws SQLException {
        return selectOne(c, "select sys_context('userenv','os_user') from dual");
    }

    private static SQLException failure(String url, Properties p) {
        return assertTimeoutPreemptively(TIME_LIMIT,
                () -> assertThrows(SQLException.class, () -> DriverManager.getConnection(url, p).close()));
    }

    @Test
    void sidAndServiceWithTheRightSudoPasswordLogInAsOracle() throws Exception {
        try (Connection c = DriverManager.getConnection(url(SUDO_ACCOUNT, "|" + env.sid, SERVICE),
                props(DB_USER, sudoPassword + "|" + DB_PASSWORD))) {
            assertEquals("oracle", osUser(c));
        }
    }

    @Test
    void sidAloneLogsInAsSysdba() throws Exception {
        try (Connection c = DriverManager.getConnection(url(SUDO_ACCOUNT, "|" + env.sid, null),
                props("/ as sysdba", sudoPassword + "|"))) {
            assertEquals("SYS", selectOne(c, "select sys_context('userenv','session_user') from dual"));
        }
    }

    @Test
    void sidAndContainerAsSysdbaSwitchesContainerWithSudo() throws Exception {
        try (Connection c = DriverManager.getConnection(url(SUDO_ACCOUNT, "|" + env.sid, SERVICE),
                props("/ as sysdba", sudoPassword + "|"))) {
            assertEquals(SERVICE, selectOne(c, "select sys_context('userenv','con_name') from dual"));
        }
    }

    @Test
    void sidAloneAsSysdbaStaysInTheRootWithSudo() throws Exception {
        try (Connection c = DriverManager.getConnection(url(SUDO_ACCOUNT, "|" + env.sid, null),
                props("/ as sysdba", sudoPassword + "|"))) {
            assertEquals("CDB$ROOT", selectOne(c, "select sys_context('userenv','con_name') from dual"));
        }
    }

    @Test
    void serviceWithoutSidWorksWithEnvOracleHome() throws Exception {
        Properties p = props(DB_USER, sudoPassword + "|" + DB_PASSWORD);
        p.setProperty("env.ORACLE_HOME", env.oracleHome);
        try (Connection c = DriverManager.getConnection(url(SUDO_ACCOUNT, "", SERVICE), p)) {
            assertEquals("oracle", osUser(c));
        }
    }

    @Test
    void emptySudoPasswordLogsInWhenSudoNeedsNone() throws Exception {
        try (Connection c = DriverManager.getConnection(url(NOPASSWD_ACCOUNT, "|" + env.sid, SERVICE),
                props(DB_USER, "|" + DB_PASSWORD))) {
            assertEquals("oracle", osUser(c));
        }
    }

    @Test
    void sysdbaWithoutAnyPasswordLogsInWhenSudoNeedsNone() throws Exception {
        try (Connection c = DriverManager.getConnection(url(NOPASSWD_ACCOUNT, "|" + env.sid, null),
                props("/ as sysdba", "|"))) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void databasePasswordWithTheSeparatorWorks() throws Exception {
        assertTrue(DB_PASSWORD.contains("|"));
        try (Connection c = DriverManager.getConnection(url(SUDO_ACCOUNT, "|" + env.sid, SERVICE),
                props(DB_USER, sudoPassword + "|" + DB_PASSWORD))) {
            assertEquals(DB_USER, selectOne(c, "select user from dual"));
        }
    }

    @Test
    void wrongSudoPasswordGivesAClearErrorAndDoesNotHang() {
        SQLException e = failure(url(SUDO_ACCOUNT, "|" + env.sid, SERVICE), props(DB_USER, "wrong|" + DB_PASSWORD));
        assertEquals("28000", e.getSQLState());
        assertTrue(e.getMessage().contains("sudo password") && e.getMessage().contains("was not accepted"), e.getMessage());
    }

    @Test
    void wrongSudoPasswordIsNotPrintedInTheError() {
        SQLException e = failure(url(SUDO_ACCOUNT, "|" + env.sid, SERVICE), props(DB_USER, "wrong|" + DB_PASSWORD));
        assertFalse(e.getMessage().contains("wrong|"), e.getMessage());
        assertFalse(e.getMessage().contains(DB_PASSWORD), e.getMessage());
    }

    @Test
    void missingSudoPasswordGivesAClearError() {
        SQLException e = failure(url(SUDO_ACCOUNT, "|" + env.sid, SERVICE), props(DB_USER, "|" + DB_PASSWORD));
        assertEquals("28000", e.getSQLState());
        assertTrue(e.getMessage().contains("asks for a password") && e.getMessage().contains("none was given"), e.getMessage());
    }

    /** sudo asks for the password of the ssh user itself before it says what that user may do. */
    @Test
    void accountWithoutSudoRightsGivesAClearError() {
        SQLException e = failure(url(NO_SUDO_ACCOUNT, "|" + env.sid, SERVICE), props(DB_USER, noSudoPassword + "|" + DB_PASSWORD));
        assertEquals("28000", e.getSQLState());
        assertTrue(e.getMessage().contains("was refused"), e.getMessage());
    }

    @Test
    void accountWithoutSudoRightsAndAWrongPasswordFailsWithoutHanging() {
        SQLException e = failure(url(NO_SUDO_ACCOUNT, "|" + env.sid, SERVICE), props(DB_USER, "wrong|" + DB_PASSWORD));
        assertEquals("28000", e.getSQLState());
    }
}
