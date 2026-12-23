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
    void targetTypeText() throws Exception {
        for (int type : new int[] {Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR,
                Types.LONGNVARCHAR}) {
            assertEquals("'it''s'", SqlParameters.literal("it's", type));
            assertEquals("'12'", SqlParameters.literal(12, type));
        }
    }

    @Test
    void targetTypeWholeAndDecimalNumbers() throws Exception {
        for (int type : new int[] {Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL,
                Types.NUMERIC}) {
            assertEquals("7", SqlParameters.literal(7, type));
            assertEquals("1.5", SqlParameters.literal(1.5d, type));
            assertEquals("1", SqlParameters.literal(true, type));
            assertEquals("0", SqlParameters.literal(false, type));
            assertEquals("12.50", SqlParameters.literal(" 12.50 ", type));
            assertEquals("1000", SqlParameters.literal("1E+3", type));
            assertThrows(SQLException.class, () -> SqlParameters.literal("abc", type));
            assertThrows(SQLException.class, () -> SqlParameters.literal(new Object(), type));
        }
    }

    @Test
    void targetTypeFloatingPointNumbers() throws Exception {
        for (int type : new int[] {Types.REAL, Types.FLOAT, Types.DOUBLE}) {
            assertEquals("7", SqlParameters.literal(7, type));
            assertEquals("2.5", SqlParameters.literal(2.5f, type));
            assertEquals("1.5", SqlParameters.literal(" 1.5 ", type));
            assertEquals("22003", assertThrows(SQLException.class, () -> SqlParameters.literal("NaN", type))
                    .getSQLState());
            assertEquals("22018", assertThrows(SQLException.class, () -> SqlParameters.literal("abc", type))
                    .getSQLState());
        }
    }

    @Test
    void targetTypeBoolean() throws Exception {
        for (int type : new int[] {Types.BIT, Types.BOOLEAN}) {
            assertEquals("1", SqlParameters.literal(true, type));
            assertEquals("0", SqlParameters.literal(false, type));
            assertEquals("1", SqlParameters.literal(2, type));
            assertEquals("0", SqlParameters.literal(0, type));
            assertEquals("1", SqlParameters.literal(" TRUE ", type));
            assertEquals("1", SqlParameters.literal("1", type));
            assertEquals("0", SqlParameters.literal("no", type));
        }
    }

    @Test
    void targetTypeDate() throws Exception {
        assertEquals("DATE '2020-01-02'", SqlParameters.literal(" 2020-01-02 ", Types.DATE));
        assertEquals("DATE '2020-01-02'", SqlParameters.literal(java.sql.Date.valueOf("2020-01-02"), Types.DATE));
        assertEquals("DATE '2020-01-02'", SqlParameters.literal(java.time.LocalDate.of(2020, 1, 2), Types.DATE));
        assertEquals("DATE '2020-01-02'",
                SqlParameters.literal(java.sql.Timestamp.valueOf("2020-01-02 03:04:05"), Types.DATE));
        assertEquals("22018", assertThrows(SQLException.class, () -> SqlParameters.literal("x", Types.DATE))
                .getSQLState());
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlParameters.literal(new Object(), Types.DATE));
    }

    @Test
    void targetTypeTime() throws Exception {
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlParameters.literal(" 07:08:09 ", Types.TIME));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'",
                SqlParameters.literal(java.sql.Time.valueOf("07:08:09"), Types.TIME));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'",
                SqlParameters.literal(java.time.LocalTime.of(7, 8, 9), Types.TIME));
        assertEquals("22018", assertThrows(SQLException.class, () -> SqlParameters.literal("x", Types.TIME))
                .getSQLState());
    }

    @Test
    void targetTypeTimestamp() throws Exception {
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.5'", SqlParameters.literal("2020-01-02 03:04:05.5", Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlParameters.literal(java.sql.Timestamp.valueOf("2020-01-02 03:04:05"), Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2020-01-02 00:00:00.0'",
                SqlParameters.literal(java.sql.Date.valueOf("2020-01-02"), Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlParameters.literal(java.time.LocalDateTime.of(2020, 1, 2, 3, 4, 5), Types.TIMESTAMP));
        assertEquals("22018", assertThrows(SQLException.class, () -> SqlParameters.literal("x", Types.TIMESTAMP))
                .getSQLState());
    }

    @Test
    void targetTypeNullAndUnsupported() throws Exception {
        assertEquals("NULL", SqlParameters.literal("x", Types.NULL));
        assertEquals("NULL", SqlParameters.literal(null, Types.NULL));
        for (int type : new int[] {Types.BLOB, Types.CLOB, Types.ARRAY, Types.OTHER}) {
            assertThrows(SQLFeatureNotSupportedException.class, () -> SqlParameters.literal("x", type));
        }
    }

    @Test
    void objectsOfEveryJavaType() throws Exception {
        assertEquals("'c'", SqlParameters.literal('c'));
        assertEquals("'sb'", SqlParameters.literal(new StringBuilder("sb")));
        assertEquals("123456789012345678901234567890",
                SqlParameters.literal(new java.math.BigInteger("123456789012345678901234567890")));
        assertEquals("1", SqlParameters.literal((byte) 1));
        assertEquals("2", SqlParameters.literal((short) 2));
        assertEquals("1.5", SqlParameters.literal(1.5d));
        assertEquals("2.5", SqlParameters.literal(2.5f));
        assertThrows(SQLException.class, () -> SqlParameters.literal(Double.NaN));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlParameters.literal(java.sql.Timestamp.valueOf("2020-01-02 03:04:05")));
        assertEquals("DATE '2020-01-02'", SqlParameters.literal(java.sql.Date.valueOf("2020-01-02")));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlParameters.literal(java.sql.Time.valueOf("07:08:09")));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlParameters.literal(new java.util.Date(java.sql.Timestamp.valueOf("2020-01-02 03:04:05").getTime())));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlParameters.literal(java.time.LocalDateTime.of(2020, 1, 2, 3, 4, 5)));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlParameters.literal(java.time.LocalTime.of(7, 8, 9)));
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
