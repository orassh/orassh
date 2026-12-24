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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQL text that tries to make sqlplus run a command of its own, and result data that tries to pose as a
 * marker or an error: the driver must refuse the first and hand back the second unchanged.
 */
class SqlInjectionE2E {

    private static final String DB_USER = "ORASSH_INJ";
    private static final String DB_PASSWORD = "Pw_inj_e2e1";
    private static final String SERVICE = "FREEPDB1";
    private static final String PROOF_FILE = "/tmp/orassh_injected";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    private Connection conn;

    @BeforeAll
    static void setUp() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-inj-key");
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
        env.shell("rm -f " + PROOF_FILE);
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
        if (conn != null && !conn.isClosed()) {
            try (Statement s = conn.createStatement()) {
                s.executeUpdate("drop table t_inj purge");
            } catch (SQLException ignored) {
                // the test made no table
            }
            conn.close();
        }
        env.shell("rm -f " + PROOF_FILE);
    }

    // ---- lines that sqlplus would take as commands --------------------------------------------

    @Test
    void lineEndingInSemicolonInsideAStringRunsNoCommand() throws Exception {
        assertNoCommandRun("select 'a;\nhost touch " + PROOF_FILE + "\n' from dual");
    }

    @Test
    void lineWithOnlyADotInsideAStringRunsNoCommand() throws Exception {
        assertNoCommandRun("select 'a\n.\nhost touch " + PROOF_FILE + "\n' from dual");
    }

    @Test
    void lineStartingWithTheSqlPrefixInsideAStringRunsNoCommand() throws Exception {
        assertNoCommandRun("select 'a\n#host touch " + PROOF_FILE + "\n' from dual");
        assertNoCommandRun("select 'a\n~host touch " + PROOF_FILE + "\n' from dual");
        assertNoCommandRun("select 'a\n  ~host touch " + PROOF_FILE + "\n' from dual");
    }

    @Test
    void lineBrokenByALoneCarriageReturnInsideAStringRunsNoCommand() throws Exception {
        assertNoCommandRun("select 'a\rhost touch " + PROOF_FILE + "\r' from dual");
        assertNoCommandRun("select 'a;\rhost touch " + PROOF_FILE + "\r' from dual");
        assertNoCommandRun("select 'a\r.\rhost touch " + PROOF_FILE + "\r' from dual");
    }

    @Test
    void controlCharactersInTheSqlAreRefused() throws Exception {
        SQLException e = org.junit.jupiter.api.Assertions.assertThrows(SQLException.class,
                () -> one("select 'a\u0003b' from dual"));
        assertEquals("42000", e.getSQLState());
        assertEquals("ok", one("select 'ok' from dual"));
    }

    // ---- the driver's own catalog queries ---------------------------------------------------------

    @Test
    void metadataPatternsWithLineBreaksRunNoCommand() throws Exception {
        String evil = "A\n.\nhost touch " + PROOF_FILE + "\n";
        java.sql.DatabaseMetaData md = conn.getMetaData();
        for (String text : new String[] {evil, evil.replace("\n", "\r"), evil.replace(".", "~")}) {
            drain(md.getTables(null, text, text, null));
            drain(md.getColumns(null, text, text, text));
            drain(md.getPrimaryKeys(null, text, text));
            drain(md.getIndexInfo(null, text, text, false, true));
            drain(md.getSchemas(null, text));
        }
        assertEquals("ok", one("select 'ok' from dual"));
        String found = env.shell("test -e " + PROOF_FILE + " && echo CREATED || echo absent").trim();
        assertEquals("absent", found, "a metadata pattern made sqlplus run a command on the server");
    }

    private static void drain(ResultSet rs) throws SQLException {
        try (ResultSet r = rs) {
            while (r.next()) {
                r.getString(1);
            }
        } catch (SQLException refused) {
            // refusing is as good as an empty answer
        }
    }

    // ---- result data that looks like markers and errors -----------------------------------------

    @Test
    void valueWithALineLikeTheCurrentEndMarkerComesBackUnchanged() throws Exception {
        for (int id = 1; id <= 4; id++) {
            assertEquals("A\nORASSH_END_" + id + "\nB",
                    one("select 'A'||chr(10)||'ORASSH_END_" + id + "'||chr(10)||'B' from dual"));
        }
    }

    @Test
    void valueWithALineLikeAnotherStatementsMarkerKeepsTheLine() throws Exception {
        assertEquals("A\nORASSH_END_999\nORASSH_CANCEL_999\nB",
                one("select 'A'||chr(10)||'ORASSH_END_999'||chr(10)||'ORASSH_CANCEL_999'||chr(10)||'B' from dual"));
    }

    @Test
    void valueWithALineLikeAnOracleErrorIsNotAnError() throws Exception {
        assertEquals("A\nORA-00942: table or view does not exist\nB",
                one("select 'A'||chr(10)||'ORA-00942: table or view does not exist'||chr(10)||'B' from dual"));
        assertEquals("A\nSP2-0734: unknown command beginning\nB",
                one("select 'A'||chr(10)||'SP2-0734: unknown command beginning'||chr(10)||'B' from dual"));
    }

    @Test
    void theQueryAfterAValueWithMarkerLikeLinesGetsItsOwnAnswer() throws Exception {
        one("select 'ORASSH_END_1'||chr(10)||'ORASSH_END_2' from dual");
        assertEquals("next", one("select 'next' from dual"));
    }

    // ---- line ends inside a value ----------------------------------------------------------------

    @Test
    void trailingSpacesOnTheLastLineOfAValueAreKept() throws Exception {
        assertEquals("abc   ", one("select 'abc   ' from dual"));
    }

    @Test
    void spacesAtTheEndOfALineInsideAValueAreKept() throws Exception {
        assertEquals("a  \nb", one("select 'a  '||chr(10)||'b' from dual"));
    }

    @Test
    void carriageReturnInsideAValueIsKept() throws Exception {
        assertEquals("a\rb", one("select 'a'||chr(13)||'b' from dual"));
    }

    @Test
    void carriageReturnAndLineFeedInsideAValueAreKept() throws Exception {
        assertEquals("a\r\nb", one("select 'a'||chr(13)||chr(10)||'b' from dual"));
    }

    @Test
    void carriageReturnLastInAValueIsKept() throws Exception {
        assertEquals("a\r", one("select 'a'||chr(13) from dual"));
    }

    @Test
    void emptyLinesInsideAValueAreKept() throws Exception {
        assertEquals("a\n\n\nb", one("select 'a'||chr(10)||chr(10)||chr(10)||'b' from dual"));
    }

    // ---- the session still works after the settings the driver makes ---------------------------

    @Test
    void commitRollbackAndAlterSessionWorkWithTheTerminatorsOff() throws Exception {
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("create table t_inj (n number)");
            s.executeUpdate("alter session set nls_date_format = 'YYYY'");
        }
        conn.setAutoCommit(false);
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("insert into t_inj values (1)");
            conn.rollback();
            assertEquals("0", one("select count(*) from t_inj"));
            s.executeUpdate("insert into t_inj values (2)");
            conn.commit();
        }
        assertEquals("1", one("select count(*) from t_inj"));
        assertTrue(conn.isValid(10));
    }

    @Test
    void aSemicolonAtTheEndOfAStatementStillWorks() throws Exception {
        assertEquals("1", one("select 1 from dual;"));
    }

    // ---- helpers -------------------------------------------------------------------------------

    /** The SQL is either refused or run as plain SQL; either way the connection works and no file appears. */
    private void assertNoCommandRun(String sql) throws Exception {
        try {
            try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
                while (rs.next()) {
                    rs.getString(1);
                }
            }
        } catch (SQLException refused) {
            // refusing is as good as running it as plain SQL
        }
        assertEquals("ok", one("select 'ok' from dual"));
        String found = env.shell("test -e " + PROOF_FILE + " && echo CREATED || echo absent").trim();
        assertEquals("absent", found, "the SQL made sqlplus run a command on the server");
    }

    private String one(String sql) throws SQLException {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }
}
