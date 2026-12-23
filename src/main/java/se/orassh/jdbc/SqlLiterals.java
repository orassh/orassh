package se.orassh.jdbc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Turns Java values into SQL literals. {@code sqlplus} has no bind variables, so the driver puts each
 * value into the SQL text as a literal. Every literal is either a quoted string with doubled quotes (line
 * breaks and other control characters written as {@code CHR(n)}, see {@link CatalogLiteral}), a plain number
 * or a {@code DATE}/{@code TIMESTAMP} literal, so a value can never become SQL.
 */
final class SqlLiterals {

    private static final String NULL = "NULL";

    private SqlLiterals() {
    }

    // ---- one literal per kind of value --------------------------------------------------------

    static String nullLiteral() {
        return NULL;
    }

    static String text(String s) {
        return CatalogLiteral.of(s);
    }

    static String number(BigDecimal d) {
        return d.toPlainString();
    }

    static String number(double d) throws SQLException {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw notFinite();
        }
        return new BigDecimal(Double.toString(d)).toPlainString();
    }

    static String number(float f) throws SQLException {
        if (Float.isNaN(f) || Float.isInfinite(f)) {
            throw notFinite();
        }
        return new BigDecimal(Float.toString(f)).toPlainString();
    }

    private static SQLException notFinite() {
        return new SQLException("NaN and Infinity cannot be sent as a number", "22003");
    }

    static String bool(boolean b) {
        return b ? "1" : "0";
    }

    static String date(java.sql.Date d) {
        return date(d.toLocalDate());
    }

    static String date(LocalDate d) {
        return "DATE '" + d + "'";
    }

    static String time(java.sql.Time t) {
        return time(t.toLocalTime());
    }

    static String time(LocalTime t) {
        return timestamp(LocalDateTime.of(LocalDate.of(1970, 1, 1), t));
    }

    static String timestamp(java.sql.Timestamp t) {
        return timestamp(t.toLocalDateTime());
    }

    static String timestamp(LocalDateTime t) {
        String nanos = String.format("%09d", t.getNano()).replaceAll("0+$", "");
        return String.format("TIMESTAMP '%04d-%02d-%02d %02d:%02d:%02d.%s'", t.getYear(), t.getMonthValue(),
                t.getDayOfMonth(), t.getHour(), t.getMinute(), t.getSecond(), nanos.isEmpty() ? "0" : nanos);
    }

    // ---- by the Java type of the value --------------------------------------------------------

    /** The literal for a value of any supported Java type; {@code null} gives {@code NULL}. */
    static String literal(Object x) throws SQLException {
        if (x == null) {
            return NULL;
        }
        if (x instanceof CharSequence || x instanceof Character) {
            return text(x.toString());
        }
        if (x instanceof Boolean) {
            return bool((Boolean) x);
        }
        if (x instanceof Number) {
            return numberLiteral(x);
        }
        return dateTimeLiteral(x);
    }

    private static String numberLiteral(Object x) throws SQLException {
        if (x instanceof BigDecimal) {
            return number((BigDecimal) x);
        }
        if (x instanceof Double) {
            return number(((Double) x).doubleValue());
        }
        if (x instanceof Float) {
            return number(((Float) x).floatValue());
        }
        if (x instanceof BigInteger || x instanceof Byte || x instanceof Short || x instanceof Integer
                || x instanceof Long) {
            return x.toString();
        }
        throw unsupported(x);
    }

    // The subclasses of java.util.Date come first: java.sql.Date, Time and Timestamp all are one.
    private static String dateTimeLiteral(Object x) throws SQLException {
        if (x instanceof java.sql.Timestamp) {
            return timestamp((java.sql.Timestamp) x);
        }
        if (x instanceof java.sql.Date) {
            return date((java.sql.Date) x);
        }
        if (x instanceof java.sql.Time) {
            return time((java.sql.Time) x);
        }
        if (x instanceof java.util.Date) {
            return timestamp(new java.sql.Timestamp(((java.util.Date) x).getTime()));
        }
        if (x instanceof LocalDate) {
            return date((LocalDate) x);
        }
        if (x instanceof LocalDateTime) {
            return timestamp((LocalDateTime) x);
        }
        if (x instanceof LocalTime) {
            return time((LocalTime) x);
        }
        throw unsupported(x);
    }

    private static SQLFeatureNotSupportedException unsupported(Object x) {
        return new SQLFeatureNotSupportedException(
                "orassh: a parameter of type " + x.getClass().getName() + " is not supported");
    }

    // ---- by the target SQL type ---------------------------------------------------------------

    /** The literal for a value converted to {@code targetSqlType} first. */
    static String literal(Object x, int targetSqlType) throws SQLException {
        if (x == null) {
            return NULL;
        }
        try {
            return convert(x, targetSqlType);
        } catch (IllegalArgumentException e) {
            throw new SQLException("The value cannot be converted to the parameter type " + targetSqlType, "22018", e);
        }
    }

    private static String convert(Object x, int targetSqlType) throws SQLException {
        switch (targetSqlType) {
            case Types.CHAR:
            case Types.VARCHAR:
            case Types.LONGVARCHAR:
            case Types.NCHAR:
            case Types.NVARCHAR:
            case Types.LONGNVARCHAR:
                return text(x.toString());
            case Types.TINYINT:
            case Types.SMALLINT:
            case Types.INTEGER:
            case Types.BIGINT:
            case Types.DECIMAL:
            case Types.NUMERIC:
                return decimalLiteral(x);
            case Types.REAL:
            case Types.FLOAT:
            case Types.DOUBLE:
                return floatingLiteral(x);
            case Types.BIT:
            case Types.BOOLEAN:
                return booleanLiteral(x);
            case Types.DATE:
                return dateLiteral(x);
            case Types.TIME:
                return timeLiteral(x);
            case Types.TIMESTAMP:
                return timestampLiteral(x);
            case Types.NULL:
                return NULL;
            default:
                throw new SQLFeatureNotSupportedException(
                        "orassh: the parameter type " + targetSqlType + " is not supported");
        }
    }

    private static String decimalLiteral(Object x) throws SQLException {
        if (x instanceof Boolean || x instanceof Number) {
            return literal(x);
        }
        return number(new BigDecimal(x.toString().trim()));
    }

    private static String floatingLiteral(Object x) throws SQLException {
        if (x instanceof Number) {
            return literal(x);
        }
        return number(Double.parseDouble(x.toString().trim()));
    }

    private static String booleanLiteral(Object x) throws SQLException {
        if (x instanceof Boolean) {
            return literal(x);
        }
        if (x instanceof Number) {
            return bool(((Number) x).doubleValue() != 0);
        }
        String s = x.toString().trim();
        return bool(s.equals("1") || s.equalsIgnoreCase("true"));
    }

    private static String dateLiteral(Object x) throws SQLException {
        if (x instanceof java.sql.Timestamp) {
            return date(new java.sql.Date(((java.sql.Timestamp) x).getTime()));
        }
        if (x instanceof CharSequence) {
            return date(java.sql.Date.valueOf(x.toString().trim()));
        }
        return literal(x);
    }

    private static String timeLiteral(Object x) throws SQLException {
        if (x instanceof CharSequence) {
            return time(java.sql.Time.valueOf(x.toString().trim()));
        }
        return literal(x);
    }

    private static String timestampLiteral(Object x) throws SQLException {
        if (x instanceof CharSequence) {
            return timestamp(java.sql.Timestamp.valueOf(x.toString().trim()));
        }
        if (x instanceof java.sql.Date) {
            return timestamp(new java.sql.Timestamp(((java.sql.Date) x).getTime()));
        }
        return literal(x);
    }
}
