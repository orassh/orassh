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
                "show user", "describe t", "prompt hi", "column a format a10", "whenever sqlerror exit"}) {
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
}
