package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqlLiteralsTest {

    @Test
    void textWritesLineBreaksAsChr() {
        assertEquals("'abc;' || CHR(10) || 'host id'", SqlLiterals.text("abc;\nhost id"));
        assertEquals("'a' || CHR(13) || 'b'", SqlLiterals.text("a\rb"));
    }

    @Test
    void textDoublesQuotes() {
        assertEquals("'it''s'", SqlLiterals.text("it's"));
        assertEquals("'''; drop table t; --'", SqlLiterals.text("'; drop table t; --"));
        assertEquals("''", SqlLiterals.text(""));
    }

    @Test
    void numbers() throws Exception {
        assertEquals("1000000000000", SqlLiterals.number(new BigDecimal("1E+12")));
        assertEquals("1.5", SqlLiterals.number(1.5d));
        assertEquals("0.000010", SqlLiterals.number(1e-5d));
        assertEquals("2.5", SqlLiterals.number(2.5f));
        assertThrows(SQLException.class, () -> SqlLiterals.number(Double.NaN));
        assertThrows(SQLException.class, () -> SqlLiterals.number(Double.POSITIVE_INFINITY));
        assertThrows(SQLException.class, () -> SqlLiterals.number(Float.NEGATIVE_INFINITY));
    }

    @Test
    void datesAndTimes() {
        assertEquals("DATE '2024-02-29'", SqlLiterals.date(java.sql.Date.valueOf("2024-02-29")));
        assertEquals("TIMESTAMP '2024-02-29 13:04:05.0'",
                SqlLiterals.timestamp(java.sql.Timestamp.valueOf("2024-02-29 13:04:05")));
        assertEquals("TIMESTAMP '2024-02-29 13:04:05.123'",
                SqlLiterals.timestamp(java.sql.Timestamp.valueOf("2024-02-29 13:04:05.123")));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlLiterals.time(java.sql.Time.valueOf("07:08:09")));
    }

    @Test
    void objectsPickTheLiteralByType() throws Exception {
        assertEquals("NULL", SqlLiterals.literal(null));
        assertEquals("'a'", SqlLiterals.literal("a"));
        assertEquals("7", SqlLiterals.literal(7));
        assertEquals("7", SqlLiterals.literal(7L));
        assertEquals("1", SqlLiterals.literal(true));
        assertEquals("0", SqlLiterals.literal(false));
        assertEquals("12.50", SqlLiterals.literal(new BigDecimal("12.50")));
        assertEquals("DATE '2020-01-02'", SqlLiterals.literal(java.time.LocalDate.of(2020, 1, 2)));
    }

    @Test
    void targetTypeConvertsTheValue() throws Exception {
        assertEquals("'5'", SqlLiterals.literal(5, Types.VARCHAR));
        assertEquals("5", SqlLiterals.literal("5", Types.INTEGER));
        assertEquals("1", SqlLiterals.literal("true", Types.BOOLEAN));
        assertEquals("DATE '2020-01-02'", SqlLiterals.literal("2020-01-02", Types.DATE));
        assertEquals("NULL", SqlLiterals.literal(null, Types.VARCHAR));
        assertThrows(SQLException.class, () -> SqlLiterals.literal("abc", Types.INTEGER));
    }

    @Test
    void targetTypeText() throws Exception {
        for (int type : new int[] {Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR,
                Types.LONGNVARCHAR}) {
            assertEquals("'it''s'", SqlLiterals.literal("it's", type));
            assertEquals("'12'", SqlLiterals.literal(12, type));
        }
    }

    @Test
    void targetTypeWholeAndDecimalNumbers() throws Exception {
        for (int type : new int[] {Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL,
                Types.NUMERIC}) {
            assertEquals("7", SqlLiterals.literal(7, type));
            assertEquals("1.5", SqlLiterals.literal(1.5d, type));
            assertEquals("1", SqlLiterals.literal(true, type));
            assertEquals("0", SqlLiterals.literal(false, type));
            assertEquals("12.50", SqlLiterals.literal(" 12.50 ", type));
            assertEquals("1000", SqlLiterals.literal("1E+3", type));
            assertThrows(SQLException.class, () -> SqlLiterals.literal("abc", type));
            assertThrows(SQLException.class, () -> SqlLiterals.literal(new Object(), type));
        }
    }

    @Test
    void targetTypeFloatingPointNumbers() throws Exception {
        for (int type : new int[] {Types.REAL, Types.FLOAT, Types.DOUBLE}) {
            assertEquals("7", SqlLiterals.literal(7, type));
            assertEquals("2.5", SqlLiterals.literal(2.5f, type));
            assertEquals("1.5", SqlLiterals.literal(" 1.5 ", type));
            assertEquals("22003", assertThrows(SQLException.class, () -> SqlLiterals.literal("NaN", type))
                    .getSQLState());
            assertEquals("22018", assertThrows(SQLException.class, () -> SqlLiterals.literal("abc", type))
                    .getSQLState());
        }
    }

    @Test
    void targetTypeBoolean() throws Exception {
        for (int type : new int[] {Types.BIT, Types.BOOLEAN}) {
            assertEquals("1", SqlLiterals.literal(true, type));
            assertEquals("0", SqlLiterals.literal(false, type));
            assertEquals("1", SqlLiterals.literal(2, type));
            assertEquals("0", SqlLiterals.literal(0, type));
            assertEquals("1", SqlLiterals.literal(" TRUE ", type));
            assertEquals("1", SqlLiterals.literal("1", type));
            assertEquals("0", SqlLiterals.literal("no", type));
        }
    }

    @Test
    void targetTypeDate() throws Exception {
        assertEquals("DATE '2020-01-02'", SqlLiterals.literal(" 2020-01-02 ", Types.DATE));
        assertEquals("DATE '2020-01-02'", SqlLiterals.literal(java.sql.Date.valueOf("2020-01-02"), Types.DATE));
        assertEquals("DATE '2020-01-02'", SqlLiterals.literal(java.time.LocalDate.of(2020, 1, 2), Types.DATE));
        assertEquals("DATE '2020-01-02'",
                SqlLiterals.literal(java.sql.Timestamp.valueOf("2020-01-02 03:04:05"), Types.DATE));
        assertEquals("22018", assertThrows(SQLException.class, () -> SqlLiterals.literal("x", Types.DATE))
                .getSQLState());
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlLiterals.literal(new Object(), Types.DATE));
    }

    @Test
    void targetTypeTime() throws Exception {
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlLiterals.literal(" 07:08:09 ", Types.TIME));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'",
                SqlLiterals.literal(java.sql.Time.valueOf("07:08:09"), Types.TIME));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'",
                SqlLiterals.literal(java.time.LocalTime.of(7, 8, 9), Types.TIME));
        assertEquals("22018", assertThrows(SQLException.class, () -> SqlLiterals.literal("x", Types.TIME))
                .getSQLState());
    }

    @Test
    void targetTypeTimestamp() throws Exception {
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.5'", SqlLiterals.literal("2020-01-02 03:04:05.5", Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlLiterals.literal(java.sql.Timestamp.valueOf("2020-01-02 03:04:05"), Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2020-01-02 00:00:00.0'",
                SqlLiterals.literal(java.sql.Date.valueOf("2020-01-02"), Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlLiterals.literal(java.time.LocalDateTime.of(2020, 1, 2, 3, 4, 5), Types.TIMESTAMP));
        assertEquals("22018", assertThrows(SQLException.class, () -> SqlLiterals.literal("x", Types.TIMESTAMP))
                .getSQLState());
    }

    @Test
    void targetTypeNullAndUnsupported() throws Exception {
        assertEquals("NULL", SqlLiterals.literal("x", Types.NULL));
        assertEquals("NULL", SqlLiterals.literal(null, Types.NULL));
        for (int type : new int[] {Types.BLOB, Types.CLOB, Types.ARRAY, Types.OTHER}) {
            assertThrows(SQLFeatureNotSupportedException.class, () -> SqlLiterals.literal("x", type));
        }
    }

    @Test
    void objectsOfEveryJavaType() throws Exception {
        assertEquals("'c'", SqlLiterals.literal('c'));
        assertEquals("'sb'", SqlLiterals.literal(new StringBuilder("sb")));
        assertEquals("123456789012345678901234567890",
                SqlLiterals.literal(new java.math.BigInteger("123456789012345678901234567890")));
        assertEquals("1", SqlLiterals.literal((byte) 1));
        assertEquals("2", SqlLiterals.literal((short) 2));
        assertEquals("1.5", SqlLiterals.literal(1.5d));
        assertEquals("2.5", SqlLiterals.literal(2.5f));
        assertThrows(SQLException.class, () -> SqlLiterals.literal(Double.NaN));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlLiterals.literal(java.sql.Timestamp.valueOf("2020-01-02 03:04:05")));
        assertEquals("DATE '2020-01-02'", SqlLiterals.literal(java.sql.Date.valueOf("2020-01-02")));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlLiterals.literal(java.sql.Time.valueOf("07:08:09")));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlLiterals.literal(new java.util.Date(java.sql.Timestamp.valueOf("2020-01-02 03:04:05").getTime())));
        assertEquals("TIMESTAMP '2020-01-02 03:04:05.0'",
                SqlLiterals.literal(java.time.LocalDateTime.of(2020, 1, 2, 3, 4, 5)));
        assertEquals("TIMESTAMP '1970-01-01 07:08:09.0'", SqlLiterals.literal(java.time.LocalTime.of(7, 8, 9)));
    }

    @Test
    void unsupportedTypesThrow() {
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlLiterals.literal(new byte[1]));
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlLiterals.literal(new Object()));
        assertThrows(SQLFeatureNotSupportedException.class, () -> SqlLiterals.literal("x", Types.BLOB));
    }
}
