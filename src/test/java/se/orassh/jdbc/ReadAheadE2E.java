package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A half-read result does not stop the next statement: the rest is read away and read later. */
class ReadAheadE2E {

    private static final String DB_USER = "ORASSH_AHEAD";
    private static final String DB_PASSWORD = "Pw_ahead_e2e1";
    private static final String SERVICE = "FREEPDB1";
    private static final String SLOW_QUERY =
            "select count(*) from all_objects a, all_objects b, all_objects c";

    // Long enough to still run when the second statement is cancelled, short enough to finish in the test.
    private static final String MEDIUM_QUERY =
            "select count(*) from all_objects a, all_objects b, (select level n from dual connect by level <= 30) c";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    private Connection conn;

    @BeforeAll
    static void setUp() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-ahead-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\" quota unlimited on users;\n"
                + "grant create session, create table to " + DB_USER + ";\n");
        assertFalse(out.contains("ORA-"), "could not create the test user: " + out);
    }

    @AfterAll
    static void removeKey() throws Exception {
        if (keyDir != null) {
            Files.deleteIfExists(keyFile);
            Files.deleteIfExists(keyDir);
        }
    }

    @BeforeEach
    void open() throws Exception {
        Properties p = new Properties();
        p.setProperty("user", DB_USER);
        p.setProperty("password", DB_PASSWORD);
        p.setProperty("ssh.keyFile", keyFile.toString());
        p.setProperty("ssh.strictHostKey", "no");
        conn = DriverManager.getConnection(
                "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + "|" + env.sid + "/" + SERVICE, p);
    }

    @AfterEach
    void close() throws Exception {
        if (conn != null) {
            if (!conn.isClosed()) {
                try (Statement s = conn.createStatement()) {
                    s.executeUpdate("drop table t_ahead purge");
                } catch (SQLException ignored) {
                    // the test made no table
                }
            }
            conn.close();
        }
        endLeftoverSqlplus();
    }

    // A cancelled slow query can leave its sqlplus running; other test classes count sqlplus processes.
    // The test image has no ps, pgrep or pkill, so the processes are found through /proc.
    private static final String SQLPLUS_PIDS =
            "for p in /proc/[0-9]*; do if [ \"$(cat $p/comm 2>/dev/null)\" = sqlplus ]; then echo ${p#/proc/}; fi; done";

    private static void endLeftoverSqlplus() throws Exception {
        env.shell("for pid in $(" + SQLPLUS_PIDS + "); do kill -9 $pid 2>/dev/null; done; true");
        long deadline = System.nanoTime() + 20_000_000_000L;
        while (!env.shell(SQLPLUS_PIDS).trim().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(250);
        }
        String left = env.shell("for pid in $(" + SQLPLUS_PIDS + "); do echo \"$pid $(grep -E '^(State|PPid|Uid)' /proc/$pid/status | tr '\\n\\t' '  ') $(tr '\\0' ' ' < /proc/$pid/cmdline)\"; done").trim();
        assertTrue(left.isEmpty(), "sqlplus processes left behind: " + left);
    }

    private static ResultSet numbers(Statement s, int count) throws SQLException {
        return s.executeQuery("select level n, 'row ' || level t from dual connect by level <= " + count);
    }

    @Test
    void twoOpenResultsOnOneThreadAreReadInTheRightOrder() throws Exception {
        try (Statement s1 = conn.createStatement(); Statement s2 = conn.createStatement()) {
            ResultSet first = numbers(s1, 2000);
            for (int i = 1; i <= 5; i++) {
                assertTrue(first.next());
                assertEquals(i, first.getInt(1));
            }
            ResultSet second = numbers(s2, 300);
            int rows = 0;
            while (second.next()) {
                rows++;
                assertEquals(rows, second.getInt(1));
            }
            assertEquals(300, rows);
            rows = 5;
            while (first.next()) {
                rows++;
                assertEquals(rows, first.getInt(1));
                assertEquals("row " + rows, first.getString(2));
            }
            assertEquals(2000, rows);
        }
    }

    @Test
    void metadataAndCommitWorkWhileAResultIsHalfRead() throws Exception {
        conn.setAutoCommit(false);
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("create table t_ahead (id number)");
            ResultSet rs = numbers(s, 1000);
            assertTrue(rs.next());
            try (ResultSet tables = conn.getMetaData().getTables(null, DB_USER, "T_AHEAD", null)) {
                assertTrue(tables.next());
                assertEquals("T_AHEAD", tables.getString("TABLE_NAME"));
            }
            try (Statement other = conn.createStatement()) {
                other.executeUpdate("insert into t_ahead values (1)");
            }
            conn.commit();
            int rows = 1;
            while (rs.next()) {
                rows++;
            }
            assertEquals(1000, rows);
            conn.rollback();
        }
    }

    @Test
    void aResultLargerThanTheMemoryLimitIsReadCorrectly() throws Exception {
        int total = 150_000;
        try (Statement s1 = conn.createStatement(); Statement s2 = conn.createStatement()) {
            ResultSet big = s1.executeQuery("select level n, rpad('x', 200, 'x') pad from dual connect by level <= " + total);
            assertTrue(big.next());
            try (ResultSet other = s2.executeQuery("select 'other' from dual")) {
                assertTrue(other.next());
                assertEquals("other", other.getString(1));
            }
            long sum = 1;
            int rows = 1;
            while (big.next()) {
                rows++;
                assertEquals(rows, big.getInt(1));
                sum += big.getInt(1);
            }
            assertEquals(total, rows);
            assertEquals((long) total * (total + 1) / 2, sum);
        }
    }

    @Test
    void aWaitingStatementCanBeCancelledWhileTheOneRunningFinishes() throws Exception {
        Statement running = conn.createStatement();
        Statement waiting = conn.createStatement();
        CompletableFuture<Boolean> slow = CompletableFuture.supplyAsync(() -> {
            try (ResultSet rs = running.executeQuery(MEDIUM_QUERY)) {
                return rs.next();
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(1500);
        CompletableFuture<Void> blocked = CompletableFuture.runAsync(() -> {
            try {
                waiting.executeQuery("select 1 from dual");
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(1000);
        assertFalse(blocked.isDone());
        waiting.cancel();
        ExecutionException e = assertThrows(ExecutionException.class, () -> blocked.get(30, TimeUnit.SECONDS));
        assertTrue(e.getCause().getCause() instanceof SQLException, String.valueOf(e.getCause()));
        assertTrue(slow.get(300, TimeUnit.SECONDS), "the running statement was not touched");
        running.close();
        waiting.close();
    }

    @Test
    void closingTheConnectionWakesAStatementThatWaits() throws Exception {
        Statement running = conn.createStatement();
        Statement waiting = conn.createStatement();
        CompletableFuture<Void> slow = CompletableFuture.runAsync(() -> {
            try {
                running.executeQuery(SLOW_QUERY);
            } catch (SQLException ignored) {
                // the connection closes under it
            }
        });
        Thread.sleep(1500);
        CompletableFuture<SQLException> blocked = CompletableFuture.supplyAsync(() -> {
            try {
                waiting.executeQuery("select 1 from dual");
                return null;
            } catch (SQLException e) {
                return e;
            }
        });
        Thread.sleep(1000);
        conn.close();
        SQLException e = blocked.get(30, TimeUnit.SECONDS);
        assertEquals("08003", e.getSQLState());
        slow.get(60, TimeUnit.SECONDS);
    }

    @Test
    void aQueryTimeoutCountsTheTimeTheStatementWaitsInTheQueue() throws Exception {
        Statement running = conn.createStatement();
        Statement waiting = conn.createStatement();
        CompletableFuture<Void> slow = CompletableFuture.runAsync(() -> {
            try {
                running.executeQuery(SLOW_QUERY);
            } catch (SQLException ignored) {
                // the connection closes under it
            }
        });
        Thread.sleep(1500);
        waiting.setQueryTimeout(2);
        SQLException e = assertThrows(SQLException.class, () -> waiting.executeQuery("select 1 from dual"));
        assertEquals("HYT00", e.getSQLState());
        conn.close();
        slow.get(60, TimeUnit.SECONDS);
    }

    @Test
    void maxRowsStillCutsTheResultAfterTheRestWasReadAway() throws Exception {
        try (Statement s1 = conn.createStatement(); Statement s2 = conn.createStatement()) {
            s1.setMaxRows(700);
            ResultSet first = numbers(s1, 2000);
            assertTrue(first.next());
            try (ResultSet other = s2.executeQuery("select 'other' from dual")) {
                assertTrue(other.next());
            }
            int rows = 1;
            while (first.next()) {
                rows++;
                assertEquals(rows, first.getInt(1));
            }
            assertEquals(700, rows);
        }
    }

    @Test
    void aHalfReadResultCanBeClosedAfterTheRestWasReadAwayAndTheConnectionStillWorks() throws Exception {
        try (Statement s1 = conn.createStatement(); Statement s2 = conn.createStatement()) {
            ResultSet first = numbers(s1, 5000);
            assertTrue(first.next());
            try (ResultSet other = s2.executeQuery("select 7 from dual")) {
                assertTrue(other.next());
                assertEquals(7, other.getInt(1));
            }
            first.close();
            assertTrue(first.isClosed());
            try (ResultSet again = s2.executeQuery("select 8 from dual")) {
                assertTrue(again.next());
                assertEquals(8, again.getInt(1));
            }
        }
    }
}
