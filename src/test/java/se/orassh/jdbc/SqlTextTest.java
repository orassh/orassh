package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqlTextTest {

    private static SqlText.Kind kind(String sql) throws SQLException {
        return SqlText.parse(sql).kind;
    }

    @Test
    void classifiesTheStatementTypes() throws Exception {
        assertEquals(SqlText.Kind.QUERY, kind("select 1 from dual"));
        assertEquals(SqlText.Kind.QUERY, kind("  WITH a AS (select 1 x from dual) select * from a"));
        assertEquals(SqlText.Kind.QUERY, kind("(select 1 from dual)"));
        assertEquals(SqlText.Kind.UPDATE, kind("insert into t values (1)"));
        assertEquals(SqlText.Kind.UPDATE, kind("UPDATE t set a = 1"));
        assertEquals(SqlText.Kind.UPDATE, kind("delete from t"));
        assertEquals(SqlText.Kind.UPDATE, kind("merge into t using s on (1=1) when matched then update set a=1"));
        assertEquals(SqlText.Kind.TRANSACTION, kind("commit"));
        assertEquals(SqlText.Kind.TRANSACTION, kind("rollback"));
        assertEquals(SqlText.Kind.DDL, kind("create table t (a number)"));
        assertEquals(SqlText.Kind.DDL, kind("alter table t add b number"));
        assertEquals(SqlText.Kind.DDL, kind("alter session set nls_language = 'AMERICAN'"));
        assertEquals(SqlText.Kind.DDL, kind("drop table t"));
    }

    @Test
    void skipsCommentsBeforeTheFirstWord() throws Exception {
        assertEquals(SqlText.Kind.QUERY, kind("-- a comment\nselect 1 from dual"));
        assertEquals(SqlText.Kind.QUERY, kind("/* hint */ select 1 from dual"));
    }

    @Test
    void stripsTheClosingSemicolonOnly() throws Exception {
        assertEquals("select 1 from dual", SqlText.parse("select 1 from dual;").sql);
        assertEquals("select 1 from dual", SqlText.parse("select 1 from dual ;  \n").sql);
        assertEquals("select 'a;b' from dual", SqlText.parse("select 'a;b' from dual").sql);
        assertEquals("select 1 from dual", SqlText.parse("select 1 from dual; -- done").sql);
    }

    @Test
    void sqlplusCommandsAreBlocked() {
        for (String cmd : new String[] {"host ls", "HOST ls", "! ls", "$ dir", "spool out.txt", "exit", "quit",
                "set linesize 10", "SET SERVEROUTPUT ON", "@script.sql", "start x", "connect a/b", "define x=1",
                "describe t", "prompt hi", "column a format a10", "whenever sqlerror exit"}) {
            SQLException e = assertThrows(SQLException.class, () -> SqlText.parse(cmd), cmd);
            assertEquals(SqlText.SQLSTATE_BLOCKED, e.getSQLState(), cmd);
        }
    }

    @Test
    void aSecondStatementOrCommandIsRejected() {
        for (String sql : new String[] {"select 1 from dual; host ls", "select 1 from dual;\nselect 2 from dual",
                "select 1 from dual;;", "update t set a=1; commit"}) {
            assertThrows(SQLException.class, () -> SqlText.parse(sql), sql);
        }
    }

    @Test
    void aLineWithOnlyASlashIsRejected() {
        assertThrows(SQLException.class, () -> SqlText.parse("select 1\nfrom dual\n/\nhost ls"));
        assertThrows(SQLException.class, () -> SqlText.parse("select 1 from dual\n  /  "));
    }

    @Test
    void unclosedQuotesAndCommentsAreRejected() {
        assertThrows(SQLException.class, () -> SqlText.parse("select 'abc from dual"));
        assertThrows(SQLException.class, () -> SqlText.parse("select 1 from dual /* never closed"));
    }

    @Test
    void aDoubledQuoteDoesNotEndTheLiteral() throws Exception {
        assertEquals("select 'it''s; fine' from dual", SqlText.parse("select 'it''s; fine' from dual;").sql);
    }

    @Test
    void aTrailingLineCommentIsAllowed() throws Exception {
        assertEquals("select 1 from dual -- c", SqlText.parse("select 1 from dual -- c").sql);
    }

    @Test
    void emptySqlIsRejected() {
        assertThrows(SQLException.class, () -> SqlText.parse("   "));
        assertThrows(SQLException.class, () -> SqlText.parse(null));
    }

    @Test
    void plsqlIsNotSupportedYet() {
        for (String sql : new String[] {"begin null; end;", "DECLARE x number; begin null; end;",
                "create or replace procedure p is begin null; end;", "create function f return number is begin return 1; end;",
                "create package pk is end;", "create or replace editionable trigger tr before insert on t begin null; end;",
                "call p()"}) {
            assertThrows(SQLFeatureNotSupportedException.class, () -> SqlText.parse(sql), sql);
        }
    }

    @Test
    void aTooLongLineIsRejected() {
        String longLine = "select '" + "x".repeat(SqlText.MAX_LINE) + "' from dual";
        assertThrows(SQLException.class, () -> SqlText.parse(longLine));
    }

    @Test
    void showIsLetThroughOnOneLine() throws SQLException {
        SqlText t = SqlText.parse("  SHOW pdbs; ");
        assertEquals(SqlText.Kind.SHOW, t.kind);
        assertEquals("SHOW pdbs", t.sql);
        assertEquals(SqlText.Kind.SHOW, SqlText.parse("-- what\nshow parameter open_cursors").kind);
        for (String sql : new String[] {"show user\nhost ls", "show user; host ls", "show user\n/"}) {
            SQLException e = assertThrows(SQLException.class, () -> SqlText.parse(sql), sql);
            assertEquals(SqlText.SQLSTATE_BLOCKED, e.getSQLState(), sql);
        }
    }

    @Test
    void showOutputWithAHeaderIsKept() {
        assertEquals(java.util.List.of("\"CON_ID\",\"CON_NAME\"", "3,\"FREEPDB1\""),
                OrasshStatement.showRows(java.util.List.of("", "\"CON_ID\",\"CON_NAME\"", "3,\"FREEPDB1\"")));
    }

    @Test
    void otherShowOutputBecomesOneTextColumn() {
        assertEquals(java.util.List.of("\"OUTPUT\"", "\"USER is \"\"SYS\"\"\""),
                OrasshStatement.showRows(java.util.List.of("USER is \"SYS\"  ", "")));
        assertEquals(java.util.List.of("\"OUTPUT\"", "\"\"\"Fixed Size\"\",5079792,\"\"bytes\"\"\""),
                OrasshStatement.showRows(java.util.List.of("\"Fixed Size\",5079792,\"bytes\"")));
        assertEquals(java.util.List.of("\"OUTPUT\""), OrasshStatement.showRows(java.util.List.of()));
    }

    private static void assertBlocked(String sql) {
        SQLException e = assertThrows(SQLException.class, () -> SqlText.parse(sql), sql);
        assertEquals(SqlText.SQLSTATE_BLOCKED, e.getSQLState());
    }

    @Test
    void refusesALineInsideAStringThatSqlplusWouldTakeAsACommand() {
        assertBlocked("select 'a\n.\nhost id' from dual");
        assertBlocked("select 'a\n~host id\n' from dual");
        assertBlocked("select 'a\n  ~host id\n' from dual");
        assertBlocked("select 'a\n/\n' from dual");
    }

    @Test
    void treatsCarriageReturnAsALineBreak() {
        assertBlocked("select 'a\r.\r' from dual");
        assertBlocked("select 'a\r~host id' from dual");
        assertBlocked("select 'a\r/\r' from dual");
    }

    @Test
    void refusesControlCharacters() {
        assertBlocked("select 1 from dual\u0003");
        assertBlocked("select 1\u001b from dual");
    }

    @Test
    void aSemicolonOrHashInsideAStringIsPlainText() throws Exception {
        assertEquals("select 'a;\nb' from dual", SqlText.parse("select 'a;\nb' from dual").sql);
        assertEquals("select '#\n#x' from dual", SqlText.parse("select '#\n#x' from dual").sql);
    }
}
