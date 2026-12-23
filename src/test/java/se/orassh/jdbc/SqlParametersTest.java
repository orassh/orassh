package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqlParametersTest {

    private static int count(String sql) {
        return SqlParameters.find(sql).size();
    }

    @Test
    void findsMarkersInPlainSql() {
        assertEquals(List.of(26, 36), SqlParameters.find("select * from t where a = ? and b = ?"));
        assertEquals(0, count("select 1 from dual"));
    }

    @Test
    void ignoresMarkersInStrings() {
        assertEquals(1, count("select '?' , 'it''s ?' from dual where a = ?"));
    }

    @Test
    void ignoresMarkersInQStrings() {
        assertEquals(0, count("select q'[what?]' from dual"));
        assertEquals(0, count("select q'{a ? b}' , q'(?)', q'<?>', Q'!?!' from dual"));
        assertEquals(1, count("select q'[it's ?]' from dual where a = ?"));
        assertEquals(0, count("select q'#a ? ]#' from dual"));
    }

    @Test
    void ignoresMarkersInQuotedNames() {
        assertEquals(1, count("select \"what?\", \"a\"\"?\" from t where x = ?"));
    }

    @Test
    void ignoresMarkersInComments() {
        assertEquals(1, count("select 1 -- why?\n from t /* really? */ where a = ?"));
        assertEquals(0, count("select 1 /* ? */ from dual"));
    }

    @Test
    void anIdentifierEndingInQIsNotAQString() {
        assertEquals(1, count("select a from tq where b = ?"));
    }

    @Test
    void insertsLiteralsAtTheMarkers() throws Exception {
        String sql = "select ? , '?' , ? from dual";
        String out = SqlParameters.insert(sql, SqlParameters.find(sql), new String[] {"1", "'x'"});
        assertEquals("select 1 , '?' , 'x' from dual", out);
    }

    @Test
    void anUnsetParameterIsAnError() {
        String sql = "select ? from dual";
        SQLException e = assertThrows(SQLException.class,
                () -> SqlParameters.insert(sql, SqlParameters.find(sql), new String[1]));
        assertEquals("07001", e.getSQLState());
    }

    @Test
    void aTextParameterCannotBecomeAnotherStatement() throws Exception {
        String sql = "select * from t where a = ?";
        for (String evil : Arrays.asList("'; drop table t; --", "x\nhost rm -rf /", "x\n/\nhost", "a;b")) {
            String out = SqlParameters.insert(sql, SqlParameters.find(sql), new String[] {SqlLiterals.text(evil)});
            SqlText.Kind kind = null;
            try {
                kind = SqlText.parse(out).kind;
            } catch (SQLException e) {
                // blocked is fine, too
            }
            if (kind != null) {
                assertEquals(SqlText.Kind.QUERY, kind);
            }
        }
    }
}
