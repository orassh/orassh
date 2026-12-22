package se.orassh.jdbc;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Logging in through the driver, over SSH and sqlplus, and every way that can fail. */
class LoginE2E {

    private static final String DB_USER = "ORASSH_E2E";
    // Characters that are awkward on a command line or in a connect string: @ / # $.
    private static final String DB_PASSWORD = "Pw@d/9#x$e2e";
    private static final String NO_SESSION_USER = "ORASSH_NOSESSION";
    private static final String SERVICE = "FREEPDB1";

    private static TestEnvironment env;
    private static Path keyFile;
    private static Path keyDir;

    @BeforeAll
    static void startEnvironment() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-e2e-key");
        keyFile = writeKey(keyDir, "id", env.privateKey);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\";\n"
                + "grant create session to " + DB_USER + ";\n"
                + "create user " + NO_SESSION_USER + " identified by \"" + DB_PASSWORD + "\";\n");
        assertFalse(out.contains("ORA-"), "could not create the test users: " + out);
    }

    @AfterAll
    static void removeKey() throws IOException {
        if (keyDir != null) {
            try (var files = Files.list(keyDir)) {
                for (Path f : (Iterable<Path>) files::iterator) {
                    Files.deleteIfExists(f);
                }
            }
            Files.deleteIfExists(keyDir);
        }
    }

    private static Path writeKey(Path dir, String name, byte[] content) throws IOException {
        Path f = dir.resolve(name);
        Files.write(f, content);
        f.toFile().setReadable(false, false);
        f.toFile().setReadable(true, true);
        return f;
    }

    private static String url(int port, String database) {
        return "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + port + "/" + database;
    }

    private static Properties props() {
        Properties p = new Properties();
        p.setProperty("user", DB_USER);
        p.setProperty("password", DB_PASSWORD);
        p.setProperty("ssh.keyFile", keyFile.toString());
        p.setProperty("ssh.strictHostKey", "no"); // throw-away container, new host key every run
        return p;
    }

    private static Connection connect(Properties p) throws SQLException {
        return DriverManager.getConnection(url(env.sshPort, SERVICE), p);
    }

    private static SQLException failure(String url, Properties p) {
        return assertThrows(SQLException.class, () -> DriverManager.getConnection(url, p).close());
    }

    // ---- success ---------------------------------------------------------------------------

    @Test
    void loginWithKeyGivesAValidConnection() throws Exception {
        try (Connection c = connect(props())) {
            assertNotNull(c);
            assertFalse(c.isClosed());
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void passwordWithSpecialCharactersLogsIn() throws Exception {
        // DB_PASSWORD holds @ / # and $, none of which may break the connect string.
        try (Connection c = connect(props())) {
            assertTrue(c.isValid(20));
        }
    }

    @Test
    void closeEndsTheConnectionAndTheSqlplusProcess() throws Exception {
        Connection c = connect(props());
        assertEquals("1", sqlplusCount());
        c.close();
        assertTrue(c.isClosed());
        assertFalse(c.isValid(5));
        waitForSqlplusCount("0");
    }

    @Test
    void closeTwiceIsHarmless() throws Exception {
        Connection c = connect(props());
        c.close();
        c.close();
        assertTrue(c.isClosed());
    }

    @Test
    void passwordIsNeverOnTheCommandLineOfAnyProcess() throws Exception {
        try (Connection c = connect(props())) {
            assertTrue(c.isValid(20));
            String hits = env.shell("for p in /proc/[0-9]*; do tr '\\0' ' ' < $p/cmdline 2>/dev/null; echo; done"
                    + " | grep -c 'Pw@d/9#x[$]e2e' || true");
            // The brackets keep this very command out of the match: only a process that carries the password counts.
            assertEquals("0", hits.trim(), "a command line contains the password");
        }
    }

    @Test
    void severalConnectionsCanBeOpenAtTheSameTime() throws Exception {
        try (Connection a = connect(props()); Connection b = connect(props())) {
            assertTrue(a.isValid(20));
            assertTrue(b.isValid(20));
        }
    }

    // ---- SSH failures ------------------------------------------------------------------------

    @Test
    void hostThatCannotBeReachedGivesSqlState08001() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        Properties p = props();
        SQLException e = failure(url(closedPort, SERVICE), p);
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains(String.valueOf(closedPort)), e.getMessage());
    }

    @Test
    void unknownHostNameGivesSqlState08001() {
        Properties p = props();
        SQLException e = failure("jdbc:orassh://oracle@no-such-host.invalid:22/" + SERVICE, p);
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void unknownHostKeyIsRefusedByDefault() {
        Properties p = props();
        p.remove("ssh.strictHostKey");
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains("host key"), e.getMessage());
    }

    @Test
    void wrongSshKeyGivesSqlState28000() throws Exception {
        KeyPair other = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 3072);
        ByteArrayOutputStream priv = new ByteArrayOutputStream();
        other.writePrivateKey(priv);
        Path wrong = writeKey(keyDir, "wrong", priv.toByteArray());
        Properties p = props();
        p.setProperty("ssh.keyFile", wrong.toString());
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
        assertFalse(e.getMessage().contains(DB_PASSWORD));
    }

    @Test
    void wrongSshPasswordGivesSqlState28000() {
        Properties p = props();
        p.remove("ssh.keyFile");
        p.setProperty("ssh.password", "not-the-password");
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
    }

    @Test
    void sshUserThatDoesNotExistGivesSqlState28000() {
        Properties p = props();
        SQLException e = failure("jdbc:orassh://nosuchuser@" + env.sshHost + ":" + env.sshPort + "/" + SERVICE, p);
        assertEquals("28000", e.getSQLState());
    }

    @Test
    void sshKeyFileThatDoesNotExistGivesSqlState28000() {
        Properties p = props();
        p.setProperty("ssh.keyFile", keyDir.resolve("missing").toString());
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
    }

    // ---- sqlplus on the host -------------------------------------------------------------------

    @Test
    void sqlplusMissingOnTheHostGivesSqlState08001AndNamesIt() {
        Properties p = props();
        p.setProperty("sqlplus.path", "/no/such/dir/sqlplus");
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains("sqlplus"), e.getMessage());
    }

    // ---- database login failures ---------------------------------------------------------------

    @Test
    void wrongDatabasePasswordGivesSqlState28000AndOra01017() {
        Properties p = props();
        p.setProperty("password", "wrong-password");
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
        assertEquals(1017, e.getErrorCode());
        assertFalse(e.getMessage().contains("wrong-password"), "the password must not be in the message");
    }

    @Test
    void unknownDatabaseUserGivesSqlState28000() {
        Properties p = props();
        p.setProperty("user", "NO_SUCH_USER");
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
        assertEquals(1017, e.getErrorCode());
    }

    @Test
    void userWithoutCreateSessionIsRefused() {
        Properties p = props();
        p.setProperty("user", NO_SESSION_USER);
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
        assertEquals(1045, e.getErrorCode());
    }

    @Test
    void missingDatabasePasswordIsRefusedBeforeAnythingIsOpened() {
        Properties p = props();
        p.remove("password");
        SQLException e = failure(url(env.sshPort, SERVICE), p);
        assertEquals("28000", e.getSQLState());
    }

    @Test
    void unknownServiceNameGivesSqlState08001() {
        Properties p = props();
        SQLException e = failure(url(env.sshPort, "NOSUCHSERVICE"), p);
        assertEquals("08001", e.getSQLState());
        assertEquals(12514, e.getErrorCode());
    }

    @Test
    void databaseThatIsDownGivesSqlState08001AndWorksAgainWhenItIsBack() throws Exception {
        try {
            String out = env.sysdba("alter pluggable database " + SERVICE + " close immediate;");
            assertFalse(out.contains("ORA-"), out);
            SQLException e = failure(url(env.sshPort, SERVICE), props());
            assertEquals("08001", e.getSQLState());
        } finally {
            env.sysdba("alter pluggable database " + SERVICE + " open;\nalter system register;");
            waitForService();
        }
        try (Connection c = connect(props())) {
            assertTrue(c.isValid(20));
        }
    }

    // ---- broken connection ---------------------------------------------------------------------

    @Test
    void connectionIsNotValidAfterSqlplusIsKilled() throws Exception {
        try (Connection c = connect(props())) {
            assertTrue(c.isValid(20));
            // The container has no pkill: find sqlplus in /proc ('nolo[g]' keeps this very command out of the match).
            env.shell("for p in /proc/[0-9]*; do if tr '\\0' ' ' < $p/cmdline 2>/dev/null"
                    + " | grep -q 'sqlplus -L -S /nolo[g]'; then kill -9 ${p#/proc/}; fi; done");
            assertFalse(c.isValid(10));
        }
    }

    @Test
    void connectionIsNotValidAfterTheSshSessionIsCut() throws Exception {
        Connection c = connect(props());
        try {
            assertTrue(c.isValid(20));
            // Kill the sshd child that serves the session: the connection drops without a goodbye.
            env.shell("for p in /proc/[0-9]*; do if tr '\\0' ' ' < $p/cmdline 2>/dev/null"
                    + " | grep -q 'sshd: oracle@pt[s]'; then kill -9 ${p#/proc/}; fi; done");
            assertFalse(c.isValid(10));
        } finally {
            c.close();
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    private static String sqlplusCount() throws Exception {
        return env.shell("n=0; for p in /proc/[0-9]*; do if tr '\\0' ' ' < $p/cmdline 2>/dev/null"
                + " | grep -q 'sqlplus -L -S /nolo[g]'; then n=$((n+1)); fi; done; echo $n").trim();
    }

    private static void waitForSqlplusCount(String expected) throws Exception {
        long deadline = System.nanoTime() + 15_000_000_000L;
        String now = sqlplusCount();
        while (!now.equals(expected) && System.nanoTime() < deadline) {
            Thread.sleep(250);
            now = sqlplusCount();
        }
        assertEquals(expected, now, "number of sqlplus processes");
    }

    private static void waitForService() throws Exception {
        long deadline = System.nanoTime() + 120_000_000_000L;
        while (System.nanoTime() < deadline) {
            String out = env.shell("lsnrctl status | grep -ci 'service \"freepdb1\"' || true").trim();
            if (!out.equals("0") && !out.isEmpty()) {
                return;
            }
            Thread.sleep(2000);
        }
        throw new IllegalStateException(SERVICE + " did not come back");
    }
}
