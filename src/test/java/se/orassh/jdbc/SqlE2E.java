package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Running SQL through the driver, over SSH and sqlplus: queries, updates, errors, fetching, cancel and timeout. */
class SqlE2E {

    private static final String DB_USER = "ORASSH_SQL";
    private static final String DB_PASSWORD = "Pw_sql_e2e1";
    private static final String SERVICE = "FREEPDB1";
    private static final String SLOW_QUERY =
            "select count(*) from all_objects a, all_objects b, all_objects c";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    private Connection conn;

    @BeforeAll
    static void setUp() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-sql-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\" quota unlimited on users;\n"
                + "grant create session, create table to " + DB_USER + ";\n"
                + "grant select on sys.v_$parameter to " + DB_USER + ";\n");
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
                    s.executeUpdate("drop table t_sql purge");
                } catch (SQLException ignored) {
                    // the test made no table
                }
            }
            conn.close();
        }
    }

    private String one(String sql) throws SQLException {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private void update(String sql) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.executeUpdate(sql);
        }
    }

    // ---- queries and types ---------------------------------------------------------------------

    @Test
    void queryReturnsTextAndNumberColumns() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select 'abc' as txt, 42 as n, 1.5 as d from dual")) {
            assertTrue(rs.next());
            assertEquals("abc", rs.getString("TXT"));
            assertEquals(42, rs.getInt("N"));
            assertEquals(new BigDecimal("1.5"), rs.getBigDecimal("D"));
            assertFalse(rs.next());
        }
    }

    @Test
    void textWithQuotesCommasAndSpacesIsReadBack() throws Exception {
        assertEquals("a,\"b\" c", one("select 'a,\"b\" c' from dual"));
    }

    @Test
    void nullAndEmptyTextBothReadAsNullAndWasNullFollows() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select cast(null as varchar2(5)) a, '' b, 7 c from dual")) {
            assertTrue(rs.next());
            assertNull(rs.getString("A"));
            assertTrue(rs.wasNull());
            assertNull(rs.getString("B")); // Oracle: the empty string is NULL
            assertEquals(7, rs.getInt("C"));
            assertFalse(rs.wasNull());
        }
    }

    @Test
    void dateAndTimestampColumnsAreReadAsTimestamps() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select to_date('2024-03-05 14:15:16','YYYY-MM-DD HH24:MI:SS') d,"
                     + " to_timestamp('2024-03-05 14:15:16.250','YYYY-MM-DD HH24:MI:SS.FF3') t from dual")) {
            assertTrue(rs.next());
            assertEquals(Timestamp.valueOf("2024-03-05 14:15:16"), rs.getTimestamp("D"));
            assertEquals(Timestamp.valueOf("2024-03-05 14:15:16.25"), rs.getTimestamp("T"));
        }
    }

    @Test
    void metadataTypesComeFromTheFirstRow() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select 1 n, 'x' v, to_date('2024-01-02','YYYY-MM-DD') d from dual")) {
            ResultSetMetaData md = rs.getMetaData();
            assertEquals(3, md.getColumnCount());
            assertEquals(Types.NUMERIC, md.getColumnType(1));
            assertEquals(Types.VARCHAR, md.getColumnType(2));
            assertEquals(Types.TIMESTAMP, md.getColumnType(3));
            assertEquals("N", md.getColumnLabel(1));
        }
    }

    @Test
    void queryWithNoRowsGivesAnEmptyResultSet() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select 1 from dual where 1 = 0")) {
            assertFalse(rs.next());
        }
    }

    @Test
    void executeReturnsTrueForAQueryAndFalseForAnUpdate() throws Exception {
        try (Statement s = conn.createStatement()) {
            assertTrue(s.execute("select 1 from dual"));
            try (ResultSet rs = s.getResultSet()) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
            assertFalse(s.execute("create table t_sql (id number, name varchar2(20))"));
            assertFalse(s.execute("insert into t_sql values (1, 'a')"));
            assertEquals(1, s.getUpdateCount());
        }
    }

    @Test
    void trailingSemicolonIsAccepted() throws Exception {
        assertEquals("1", one("select 1 from dual;"));
    }

    // ---- updates and transactions --------------------------------------------------------------

    @Test
    void insertUpdateDeleteReportTheRowCount() throws Exception {
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("create table t_sql (id number, name varchar2(20))");
            assertEquals(3, s.executeUpdate("insert into t_sql select level, 'n' || level from dual connect by level <= 3"));
            assertEquals(2, s.executeUpdate("update t_sql set name = 'x' where id >= 2"));
            assertEquals(1, s.executeUpdate("delete from t_sql where id = 1"));
            assertEquals(0, s.executeUpdate("delete from t_sql where id = 99"));
        }
        assertEquals("2", one("select count(*) from t_sql"));
    }

    @Test
    void mergeReportsTheRowCount() throws Exception {
        update("create table t_sql (id number, name varchar2(20))");
        update("insert into t_sql values (1, 'a')");
        try (Statement s = conn.createStatement()) {
            assertEquals(2, s.executeUpdate("merge into t_sql t using (select level id, 'm' name from dual connect by level <= 2) s"
                    + " on (t.id = s.id) when matched then update set t.name = s.name"
                    + " when not matched then insert (id, name) values (s.id, s.name)"));
        }
    }

    @Test
    void ddlAndAlterSessionRun() throws Exception {
        update("create table t_sql (id number)");
        update("alter session set nls_date_format = 'DD/MM/YYYY'");
        update("truncate table t_sql");
        assertEquals("0", one("select count(*) from t_sql"));
    }

    @Test
    void autoCommitIsOnFromTheStart() throws Exception {
        assertTrue(conn.getAutoCommit());
        update("create table t_sql (id number)");
        update("insert into t_sql values (1)");
        // A second connection sees the row only if it was committed.
        Connection other = DriverManager.getConnection(urlOf(conn), propsOf());
        try (Statement s = other.createStatement(); ResultSet rs = s.executeQuery("select count(*) from t_sql")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        } finally {
            other.close();
        }
    }

    @Test
    void rollbackUndoesAndCommitKeepsWhenAutoCommitIsOff() throws Exception {
        update("create table t_sql (id number)");
        conn.setAutoCommit(false);
        update("insert into t_sql values (1)");
        conn.rollback();
        assertEquals("0", one("select count(*) from t_sql"));
        update("insert into t_sql values (2)");
        conn.commit();
        conn.rollback();
        assertEquals("1", one("select count(*) from t_sql"));
    }

    @Test
    void commitWhileAutoCommitIsOnIsRefused() {
        SQLException e = assertThrows(SQLException.class, () -> conn.commit());
        assertEquals("25000", e.getSQLState());
    }

    // ---- errors --------------------------------------------------------------------------------

    @Test
    void unknownTableGivesOra00942AndSqlState42000() {
        SQLException e = assertThrows(SQLException.class, () -> one("select * from no_such_table"));
        assertEquals(942, e.getErrorCode());
        assertEquals("42000", e.getSQLState());
        assertTrue(e.getMessage().contains("ORA-00942"), e.getMessage());
    }

    @Test
    void syntaxErrorInAnUpdateGivesAnOraCode() {
        SQLException e = assertThrows(SQLException.class, () -> update("insert into"));
        assertTrue(e.getErrorCode() > 0, "no Oracle error number: " + e);
    }

    @Test
    void connectionIsUsableAfterAnError() throws Exception {
        assertThrows(SQLException.class, () -> one("select * from no_such_table"));
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void executeQueryWithAnUpdateIsRefused() {
        SQLException e = assertThrows(SQLException.class, () -> {
            try (Statement s = conn.createStatement()) {
                s.executeQuery("create table t_sql (id number)");
            }
        });
        assertEquals("07005", e.getSQLState());
    }

    @Test
    void executeUpdateWithAQueryIsRefused() {
        SQLException e = assertThrows(SQLException.class, () -> update("select 1 from dual"));
        assertEquals("07005", e.getSQLState());
    }

    @Test
    void emptySqlIsRefused() {
        assertThrows(SQLException.class, () -> one("   "));
    }

    // ---- blocked statements --------------------------------------------------------------------

    @Test
    void sqlplusCommandsAreRefusedAndNothingIsSent() throws Exception {
        for (String cmd : new String[]{"host id", "!id", "spool /tmp/x.txt", "exit", "set linesize 10"}) {
            SQLException e = assertThrows(SQLException.class, () -> update(cmd), cmd);
            assertEquals("42000", e.getSQLState(), cmd);
        }
        assertEquals("1", one("select 1 from dual"));
    }

    // ---- SHOW ----------------------------------------------------------------------------------

    @Test
    void showWithAHeaderGivesItsColumns() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("show parameter open_cursors")) {
            ResultSetMetaData md = rs.getMetaData();
            assertEquals(3, md.getColumnCount());
            assertEquals("NAME", md.getColumnName(1));
            assertEquals("VALUE", md.getColumnName(3));
            assertTrue(rs.next());
            assertEquals("open_cursors", rs.getString("NAME"));
            assertEquals("integer", rs.getString("TYPE"));
            assertTrue(Integer.parseInt(rs.getString("VALUE")) > 0);
            assertFalse(rs.next());
        }
        assertEquals(SERVICE, one("show con_name"));
    }

    @Test
    void showWithTextGivesOneOutputColumn() throws Exception {
        try (Statement s = conn.createStatement()) {
            assertTrue(s.execute("SHOW USER;"));
            try (ResultSet rs = s.getResultSet()) {
                assertEquals(1, rs.getMetaData().getColumnCount());
                assertEquals("OUTPUT", rs.getMetaData().getColumnName(1));
                assertTrue(rs.next());
                assertEquals("USER is \"" + DB_USER + "\"", rs.getString(1));
                assertFalse(rs.next());
            }
        }
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void showErrorsBecomeExceptions() throws Exception {
        SQLException unknown = assertThrows(SQLException.class, () -> one("show nonsense"));
        assertEquals(158, unknown.getErrorCode());
        SQLException pdbs = assertThrows(SQLException.class, () -> one("show pdbs"));
        assertEquals(382, pdbs.getErrorCode());
        assertThrows(SQLException.class, () -> update("show user"));
        assertThrows(SQLException.class, () -> one("show user\nhost id"));
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void secondStatementAfterSemicolonIsRefused() throws Exception {
        SQLException e = assertThrows(SQLException.class, () -> one("select 1 from dual; select 2 from dual"));
        assertEquals("42000", e.getSQLState());
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void lineWithOnlySlashIsRefused() {
        SQLException e = assertThrows(SQLException.class, () -> one("select 1 from dual\n/\nselect 2 from dual"));
        assertEquals("42000", e.getSQLState());
    }

    @Test
    void lineLongerThan4000CharactersIsRefused() {
        String sql = "select '" + "a".repeat(4100) + "' from dual";
        assertThrows(SQLException.class, () -> one(sql));
    }

    @Test
    void plsqlBlocksAndUnitsAreNotSupportedYet() {
        assertThrows(SQLFeatureNotSupportedException.class, () -> update("begin null; end;"));
        assertThrows(SQLFeatureNotSupportedException.class,
                () -> update("create or replace procedure p_sql as begin null; end;"));
        assertThrows(SQLFeatureNotSupportedException.class, () -> conn.prepareCall("{call p()}"));
    }

    // ---- fetching ------------------------------------------------------------------------------

    @Test
    void fetchSizeIs500WithoutOneAndWith1000() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select 1 from dual")) {
            assertEquals(500, rs.getFetchSize());
        }
        try (Statement s = conn.createStatement()) {
            s.setFetchSize(1000);
            try (ResultSet rs = s.executeQuery("select 1 from dual")) {
                assertEquals(500, rs.getFetchSize());
            }
        }
    }

    @Test
    void fetchSizeOf100IsUsed() throws Exception {
        try (Statement s = conn.createStatement()) {
            s.setFetchSize(100);
            try (ResultSet rs = s.executeQuery("select 1 from dual")) {
                assertEquals(100, rs.getFetchSize());
            }
        }
    }

    @Test
    void resultLargerThanOneBatchIsReadInFull() throws Exception {
        long count = 0;
        long sum = 0;
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select level n from dual connect by level <= 5200")) {
            while (rs.next()) {
                count++;
                sum += rs.getLong(1);
            }
        }
        assertEquals(5200, count);
        assertEquals(5200L * 5201 / 2, sum);
    }

    @Test
    void hundredThousandRowsAreReadInOrder() throws Exception {
        long expected = 1;
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select level n from dual connect by level <= 120000")) {
            while (rs.next()) {
                assertEquals(expected, rs.getLong(1));
                expected++;
            }
        }
        assertEquals(120001, expected);
    }

    // ---- one statement at a time, cancel, timeout, close --------------------------------------

    @Test
    void secondQueryComesThroughWhileTheFirstResultIsHalfRead() throws Exception {
        Statement s1 = conn.createStatement();
        ResultSet rs1 = s1.executeQuery("select level n from dual connect by level <= 3000");
        assertTrue(rs1.next());
        CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> {
            try {
                return one("select 'second' from dual");
            } catch (SQLException e) {
                return "error " + e;
            }
        });
        assertEquals("second", second.get(60, TimeUnit.SECONDS));
        int rows = 1;
        while (rs1.next()) {
            rows++;
            assertEquals(rows, rs1.getInt(1));
        }
        assertEquals(3000, rows);
        s1.close();
    }

    @Test
    void cancelFromAnotherThreadStopsTheStatementAndTheConnectionWorksAfter() throws Exception {
        Statement s = conn.createStatement();
        CompletableFuture<Void> canceller = CompletableFuture.runAsync(() -> {
            try {
                Thread.sleep(3000);
                s.cancel();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        SQLException e = assertThrows(SQLException.class, () -> s.executeQuery(SLOW_QUERY));
        canceller.get(10, TimeUnit.SECONDS);
        assertEquals(1013, e.getErrorCode());
        s.close();
        assertEquals("2", one("select 2 from dual"));
    }

    @Test
    void queryTimeoutGivesSqlTimeoutExceptionAndTheConnectionWorksAfter() throws Exception {
        try (Statement s = conn.createStatement()) {
            s.setQueryTimeout(2);
            assertThrows(SQLTimeoutException.class, () -> s.executeQuery(SLOW_QUERY));
        }
        assertEquals("3", one("select 3 from dual"));
    }

    @Test
    void closingAHalfReadResultGivesTheRightAnswerToTheNextQuery() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select level n from dual connect by level <= 120000")) {
            for (int i = 0; i < 10; i++) {
                assertTrue(rs.next());
            }
        }
        assertEquals("only", one("select 'only' from dual"));
        assertEquals("4", one("select 4 from dual"));
    }

    @Test
    void statementCloseWithAnOpenResultFreesTheConnection() throws Exception {
        Statement s = conn.createStatement();
        ResultSet rs = s.executeQuery("select level n from dual connect by level <= 120000");
        assertTrue(rs.next());
        s.close();
        assertTrue(rs.isClosed());
        assertEquals("5", one("select 5 from dual"));
    }

    @Test
    void useOfAClosedStatementIsRefused() throws Exception {
        Statement s = conn.createStatement();
        s.close();
        SQLException e = assertThrows(SQLException.class, () -> s.executeQuery("select 1 from dual"));
        assertEquals("HY010", e.getSQLState());
    }

    // ---- helpers -------------------------------------------------------------------------------

    private static Properties propsOf() {
        Properties p = new Properties();
        p.setProperty("user", DB_USER);
        p.setProperty("password", DB_PASSWORD);
        p.setProperty("ssh.keyFile", keyFile.toString());
        p.setProperty("ssh.strictHostKey", "no");
        return p;
    }

    private static String urlOf(Connection ignored) {
        return "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + "|" + env.sid + "/" + SERVICE;
    }
}
