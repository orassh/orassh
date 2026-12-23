package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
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
    void textDoublesQuotes() {
        assertEquals("'it''s'", SqlParameters.text("it's"));
        assertEquals("'''; drop table t; --'", SqlParameters.text("'; drop table t; --"));
        assertEquals("''", SqlParameters.text(""));
    }

    @Test
    void numbers() throws Exception {
        assertEquals("1000000000000", SqlParameters.number(new BigDecimal("1E+12")));
        assertEquals("1.5", SqlParameters.number(1.5d));
        assertEquals("0.000010", SqlParameters.number(1e-5d));
        assertEquals("2.5", SqlParameters.number(2.5f));
        assertThrows(SQLException.class, () -> SqlParameters.number(Double.NaN));
        assertThrows(SQLException.class, () -> SqlParameters.number(Double.POSITIVE_INFINITY));
        assertThrows(SQLException.class, () -> SqlParameters.number(Float.NEGATIVE_INFINITY));
    }

    @Test
    void datesAndTimes() {
        assertEquals("DATE '2024-02-29'", SqlParameters.date(java.sql.Date.valueOf("2024-02-29")));
        assertEquals("TIMESTAMP '2024-02-29 13:04:05.0'",
                SqlParameters.timestamp(java.sql.Timestamp.valueOf("2024-02-29 13:04:05")));
        assertEquals("TIMESTAMP '2024-02-29 13:04:05.123'",
                SqlParameters.timestamp(java.sql.Timestamp.valueOf("2024-02-29 13:04:05.123")));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlParameters.time(java.sql.Time.valueOf("07:08:09")));
    }

    @Test
    void objectsPickTheLiteralByType() throws Exception {
        assertEquals("NULL", SqlParameters.literal(null));
        assertEquals("'a'", SqlParameters.literal("a"));
        assertEquals("7", SqlParameters.literal(7));
        assertEquals("7", SqlParameters.literal(7L));
        assertEquals("1", SqlParameters.literal(true));
        assertEquals("0", SqlParameters.literal(false));
        assertEquals("12.50", SqlParameters.literal(new BigDecimal("12.50")));
        assertEquals("DATE '2020-01-02'", SqlParameters.literal(java.time.LocalDate.of(2020, 1, 2)));
    }

    @Test
    void targetTypeConvertsTheValue() throws Exception {
        assertEquals("'5'", SqlParameters.literal(5, Types.VARCHAR));
        assertEquals("5", SqlParameters.literal("5", Types.INTEGER));
        assertEquals("1", SqlParameters.literal("true", Types.BOOLEAN));
        assertEquals("DATE '2020-01-02'", SqlParameters.literal("2020-01-02", Types.DATE));
        assertEquals("NULL", SqlParameters.literal(null, Types.VARCHAR));
        assertThrows(SQLException.class, () -> SqlParameters.literal("abc", Types.INTEGER));
    }

    @Test
    void unsupportedTypesThrow() {
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlParameters.literal(new byte[1]));
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlParameters.literal(new Object()));
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlParameters.literal("x", Types.BLOB));
    }

    @Test
    void aTextParameterCannotBecomeAnotherStatement() throws Exception {
        String sql = "select * from t where a = ?";
        for (String evil : Arrays.asList("'; drop table t; --", "x\nhost rm -rf /", "x\n/\nhost", "a;b")) {
            String out = SqlParameters.insert(sql, SqlParameters.find(sql), new String[] {SqlParameters.text(evil)});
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
