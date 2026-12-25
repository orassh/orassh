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
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PreparedStatement through the driver, over SSH and sqlplus: parameters become literals in the SQL text. */
class PreparedStatementE2E {

    private static final String DB_USER = "ORASSH_PS";
    private static final String DB_PASSWORD = "Pw_ps_e2e1";
    private static final String SERVICE = "FREEPDB1";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    private Connection conn;

    @BeforeAll
    static void setUp() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-ps-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\" quota unlimited on users;\n"
                + "grant create session, create table to " + DB_USER + ";\n"
                + "grant select_catalog_role to " + DB_USER + ";\n"
                + "grant select any dictionary to " + DB_USER + ";\n");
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
                    s.executeUpdate("drop table t_ps purge");
                } catch (SQLException ignored) {
                    // the test made no table
                }
            }
            conn.close();
        }
    }

    private void update(String sql) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.executeUpdate(sql);
        }
    }

    private String one(String sql) throws SQLException {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private void table() throws SQLException {
        update("create table t_ps (id number, name varchar2(200), d date, ts timestamp, n number)");
    }

    // ---- the permission query IntelliJ sends ----------------------------------------------------

    @Test
    void intellijPermissionQueryVerbatimThroughPrepareStatementReturnsBothRows() throws Exception {
        String sql = "select 'C' as permission\n"
                + "from sys.session_roles\n"
                + "where role = 'SELECT_CATALOG_ROLE'\n"
                + "union\n"
                + "select 'D' as permission\n"
                + "from sys.session_privs\n"
                + "where privilege = 'SELECT ANY DICTIONARY'";
        try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            assertEquals("PERMISSION", rs.getMetaData().getColumnLabel(1).toUpperCase());
            assertTrue(rs.next());
            assertEquals("C", rs.getString("PERMISSION"));
            assertTrue(rs.next());
            assertEquals("D", rs.getString(1));
            assertFalse(rs.next());
        }
    }

    @Test
    void permissionQueryThroughPrepareStatementReturnsRows() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "select privilege from user_sys_privs where privilege = ?")) {
            ps.setString(1, "CREATE SESSION");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("CREATE SESSION", rs.getString(1));
                assertFalse(rs.next());
            }
        }
    }

    // ---- parameter types ------------------------------------------------------------------------

    @Test
    void textParameterIsReadBackAndQuotesAreKept() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            ps.setString(1, "it's a \"test\", ok");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("it's a \"test\", ok", rs.getString(1));
            }
        }
    }

    @Test
    void numberParametersOfEveryJavaTypeAreReadBack() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ?, ?, ?, ?, ? from dual")) {
            ps.setInt(1, -7);
            ps.setLong(2, 9_000_000_000L);
            ps.setDouble(3, 1.25);
            ps.setBigDecimal(4, new BigDecimal("12345678901234567890.123"));
            ps.setBoolean(5, true);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(-7, rs.getInt(1));
                assertEquals(9_000_000_000L, rs.getLong(2));
                assertEquals(new BigDecimal("1.25"), rs.getBigDecimal(3));
                assertEquals(new BigDecimal("12345678901234567890.123"), rs.getBigDecimal(4));
                assertEquals(1, rs.getInt(5));
            }
        }
    }

    @Test
    void dateAndTimestampParametersAreReadBackAsTheSameValue() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ?, ? from dual")) {
            ps.setDate(1, Date.valueOf("2024-03-05"));
            ps.setTimestamp(2, Timestamp.valueOf("2024-03-05 14:15:16.25"));
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(Timestamp.valueOf("2024-03-05 00:00:00"), rs.getTimestamp(1));
                assertEquals(Timestamp.valueOf("2024-03-05 14:15:16.25"), rs.getTimestamp(2));
            }
        }
    }

    @Test
    void nullParameterIsReadBackAsNull() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ?, ? from dual")) {
            ps.setNull(1, Types.VARCHAR);
            ps.setString(2, null);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertNull(rs.getString(1));
                assertTrue(rs.wasNull());
                assertNull(rs.getString(2));
            }
        }
    }

    @Test
    void setObjectPicksTheLiteralFromTheJavaType() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ?, ?, ? from dual")) {
            ps.setObject(1, "abc");
            ps.setObject(2, 42);
            ps.setObject(3, "17", Types.INTEGER);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("abc", rs.getString(1));
                assertEquals(42, rs.getInt(2));
                assertEquals(17, rs.getInt(3));
            }
        }
    }

    // ---- updates --------------------------------------------------------------------------------

    @Test
    void insertWithParametersStoresTheValuesAndReportsTheRowCount() throws Exception {
        table();
        try (PreparedStatement ps = conn.prepareStatement("insert into t_ps values (?, ?, ?, ?, ?)")) {
            ps.setInt(1, 1);
            ps.setString(2, "Ö'Brien");
            ps.setDate(3, Date.valueOf("2020-02-29"));
            ps.setTimestamp(4, Timestamp.valueOf("2020-02-29 23:59:58.5"));
            ps.setNull(5, Types.NUMERIC);
            assertEquals(1, ps.executeUpdate());
        }
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select * from t_ps")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt("ID"));
            assertEquals("Ö'Brien", rs.getString("NAME"));
            assertEquals(Timestamp.valueOf("2020-02-29 00:00:00"), rs.getTimestamp("D"));
            assertEquals(Timestamp.valueOf("2020-02-29 23:59:58.5"), rs.getTimestamp("TS"));
            assertNull(rs.getBigDecimal("N"));
            assertFalse(rs.next());
        }
    }

    @Test
    void updateAndDeleteWithParametersReportTheRowCount() throws Exception {
        table();
        update("insert into t_ps (id, name) select level, 'n' || level from dual connect by level <= 5");
        try (PreparedStatement up = conn.prepareStatement("update t_ps set name = ? where id >= ?");
             PreparedStatement del = conn.prepareStatement("delete from t_ps where id = ?")) {
            up.setString(1, "x");
            up.setInt(2, 4);
            assertEquals(2, up.executeUpdate());
            del.setInt(1, 1);
            assertEquals(1, del.executeUpdate());
            del.setInt(1, 99);
            assertEquals(0, del.executeUpdate());
        }
        assertEquals("4", one("select count(*) from t_ps"));
    }

    @Test
    void sameStatementRunManyTimesWithNewValuesEachTime() throws Exception {
        table();
        try (PreparedStatement ins = conn.prepareStatement("insert into t_ps (id, name) values (?, ?)");
             PreparedStatement sel = conn.prepareStatement("select name from t_ps where id = ?")) {
            for (int i = 1; i <= 5; i++) {
                ins.setInt(1, i);
                ins.setString(2, "name" + i);
                assertEquals(1, ins.executeUpdate());
            }
            for (int i = 5; i >= 1; i--) {
                sel.setInt(1, i);
                try (ResultSet rs = sel.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals("name" + i, rs.getString(1));
                    assertFalse(rs.next());
                }
            }
        }
    }

    @Test
    void executeBatchRunsEveryAddedRow() throws Exception {
        table();
        try (PreparedStatement ps = conn.prepareStatement("insert into t_ps (id, name) values (?, ?)")) {
            for (int i = 1; i <= 3; i++) {
                ps.setInt(1, i);
                ps.setString(2, "b" + i);
                ps.addBatch();
            }
            assertEquals(3, ps.executeBatch().length);
        }
        assertEquals("3", one("select count(*) from t_ps"));
    }

    @Test
    void parametersAreKeptAfterExecuteUntilClearParameters() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            ps.setInt(1, 5);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(5, rs.getInt(1));
            }
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals(5, rs.getInt(1));
            }
            ps.clearParameters();
            SQLException e = assertThrows(SQLException.class, ps::executeQuery);
            assertEquals("07001", e.getSQLState());
        }
    }

    // ---- hostile and awkward text ---------------------------------------------------------------

    @Test
    void textWithSqlInjectionIsStoredAsPlainText() throws Exception {
        table();
        String evil = "x'; drop table t_ps; --";
        try (PreparedStatement ps = conn.prepareStatement("insert into t_ps (id, name) values (1, ?)")) {
            ps.setString(1, evil);
            assertEquals(1, ps.executeUpdate());
        }
        assertEquals(evil, one("select name from t_ps"));
    }

    @Test
    void textWithNewlineAndSqlplusHostCommandIsStoredAsPlainText() throws Exception {
        table();
        String evil = "line1\nhost id\nline3";
        try (PreparedStatement ps = conn.prepareStatement("insert into t_ps (id, name) values (1, ?)")) {
            ps.setString(1, evil);
            assertEquals(1, ps.executeUpdate());
        }
        assertEquals(evil, one("select name from t_ps"));
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void ampersandInTextIsNotTreatedAsASubstitutionVariable() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            ps.setString(1, "a&b &c");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("a&b &c", rs.getString(1));
            }
        }
    }

    @Test
    void questionMarksInsideStringsQuotedNamesAndCommentsAreNotParameters() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "select 'what?' as \"why?\", q'[a?b]' q, ? p from dual -- really?")) {
            assertEquals(1, ps.getParameterMetaData().getParameterCount());
            ps.setString(1, "yes");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("what?", rs.getString("why?"));
                assertEquals("a?b", rs.getString("Q"));
                assertEquals("yes", rs.getString("P"));
            }
        }
    }

    @Test
    void textParameterWithAOnlySlashLineComesBackUnchanged() throws Exception {
        assertEquals("a\n/\nb", echo("a\n/\nb"));
    }

    @Test
    void textParameterLongerThan4000CharactersIsRefusedAndTheConnectionWorksAfter() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            ps.setString(1, "a".repeat(4100));
            assertThrows(SQLException.class, ps::executeQuery);
        }
        assertEquals("1", one("select 1 from dual"));
    }

    // ---- line breaks and control characters in a parameter ----------------------------------------

    private static final String PROOF_FILE = "/tmp/orassh_ps_injected";

    private String echo(String value) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            ps.setString(1, value);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getString(1);
            }
        }
    }

    @Test
    void textThatWouldStartACommandOnAnotherLineComesBackUnchangedAndRunsNothing() throws Exception {
        env.shell("rm -f " + PROOF_FILE);
        String cmd = "host touch " + PROOF_FILE;
        for (String evil : new String[] {"abc;\n" + cmd + "\n", "a\n.\n" + cmd, "a\n#" + cmd, "a\r" + cmd + "\r"}) {
            assertEquals(evil, echo(evil));
        }
        String found = env.shell("test -e " + PROOF_FILE + " && echo CREATED || echo absent").trim();
        assertEquals("absent", found, "a parameter made sqlplus run a command on the server");
    }

    @Test
    void textWithLineBreaksComesBackUnchanged() throws Exception {
        for (String value : new String[] {"a\nb", "a\r\nb", "\n", "x\n\ny\n", "tab\there"}) {
            assertEquals(value, echo(value));
        }
    }

    @Test
    void longTextWithManyLineBreaksComesBackUnchanged() throws Exception {
        // 3500 characters: Oracle limits a text value to 4000 bytes, however it is written.
        String value = "line\n".repeat(700);
        assertEquals(value, echo(value));
    }

    // ---- errors ---------------------------------------------------------------------------------

    @Test
    void unsetParameterGivesSqlState07001AndNothingIsSent() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ?, ? from dual")) {
            ps.setInt(1, 1);
            SQLException e = assertThrows(SQLException.class, ps::executeQuery);
            assertEquals("07001", e.getSQLState());
        }
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void parameterIndexOutsideTheStatementGivesSqlState07009() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            assertEquals("07009", assertThrows(SQLException.class, () -> ps.setInt(0, 1)).getSQLState());
            assertEquals("07009", assertThrows(SQLException.class, () -> ps.setInt(2, 1)).getSQLState());
        }
    }

    @Test
    void streamsAndLobsAreNotSupported() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select ? from dual")) {
            assertThrows(SQLFeatureNotSupportedException.class, () -> ps.setBytes(1, new byte[]{1}));
            assertThrows(SQLFeatureNotSupportedException.class,
                    () -> ps.setBinaryStream(1, new java.io.ByteArrayInputStream(new byte[0])));
            assertThrows(SQLFeatureNotSupportedException.class, () -> ps.setClob(1, (java.sql.Clob) null));
        }
    }

    @Test
    void databaseErrorInAPreparedQueryGivesTheOraCodeAndTheConnectionWorksAfter() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select * from no_such_table where id = ?")) {
            ps.setInt(1, 1);
            SQLException e = assertThrows(SQLException.class, ps::executeQuery);
            assertEquals(942, e.getErrorCode());
            assertEquals("42000", e.getSQLState());
        }
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void preparedStatementDoesNotTakeOtherSqlText() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("select 1 from dual")) {
            SQLException e = assertThrows(SQLException.class, () -> ps.executeQuery("select 2 from dual"));
            assertEquals("07009", e.getSQLState());
        }
    }

    @Test
    void sqlplusCommandsCannotBePreparedAndRun() throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("host id")) {
            SQLException e = assertThrows(SQLException.class, ps::execute);
            assertEquals("42000", e.getSQLState());
        }
        assertEquals("1", one("select 1 from dual"));
    }

    @Test
    void useOfAClosedPreparedStatementIsRefused() throws Exception {
        PreparedStatement ps = conn.prepareStatement("select ? from dual");
        ps.close();
        assertEquals("HY010", assertThrows(SQLException.class, () -> ps.setInt(1, 1)).getSQLState());
    }
}
