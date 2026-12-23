package se.orassh.jdbc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds the {@code ?} markers of a SQL text and turns Java values into SQL literals. {@code sqlplus}
 * has no bind variables, so the driver puts each value into the text as a literal.
 */
final class SqlParameters {

    private SqlParameters() {
    }

    /** Positions of the {@code ?} markers outside strings, {@code q'..'} strings, quoted names and comments. */
    static List<Integer> find(String sql) {
        List<Integer> found = new ArrayList<>();
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if ((c == 'q' || c == 'Q') && i + 2 < n && sql.charAt(i + 1) == '\'' && qDelimiterOk(sql.charAt(i + 2))
                    && !identifierBefore(sql, i)) {
                char open = sql.charAt(i + 2);
                char close = closer(open);
                int end = sql.indexOf("" + close + '\'', i + 3);
                i = end < 0 ? n : end + 2;
            } else if (c == '\'') {
                i = skipQuoted(sql, i, '\'');
            } else if (c == '"') {
                i = skipQuoted(sql, i, '"');
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int nl = sql.indexOf('\n', i);
                i = nl < 0 ? n : nl + 1;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else {
                if (c == '?') {
                    found.add(i);
                }
                i++;
            }
        }
        return found;
    }

    private static boolean identifierBefore(String s, int i) {
        if (i == 0) {
            return false;
        }
        char p = s.charAt(i - 1);
        return Character.isLetterOrDigit(p) || p == '_' || p == '$' || p == '#';
    }

    private static boolean qDelimiterOk(char d) {
        return !Character.isWhitespace(d) && d != '\'';
    }

    private static char closer(char open) {
        switch (open) {
            case '[': return ']';
            case '{': return '}';
            case '(': return ')';
            case '<': return '>';
            default: return open;
        }
    }

    private static int skipQuoted(String s, int start, char q) {
        int i = start + 1;
        while (i < s.length()) {
            if (s.charAt(i) == q) {
                if (i + 1 < s.length() && s.charAt(i + 1) == q) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return s.length();
    }

    /** The SQL with every marker replaced by the literal at its index; a missing literal is an error. */
    static String insert(String sql, List<Integer> positions, String[] literals) throws SQLException {
        StringBuilder out = new StringBuilder(sql.length() + 16 * positions.size());
        int from = 0;
        for (int k = 0; k < positions.size(); k++) {
            if (literals[k] == null) {
                throw new SQLException("Parameter " + (k + 1) + " is not set", "07001");
            }
            out.append(sql, from, positions.get(k)).append(literals[k]);
            from = positions.get(k) + 1;
        }
        return out.append(sql, from, sql.length()).toString();
    }

    // ---- literals ----------------------------------------------------------------------------

    static String nullLiteral() {
        return "NULL";
    }

    static String text(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    static String number(BigDecimal d) {
        return d.toPlainString();
    }

    static String number(double d) throws SQLException {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw new SQLException("NaN and Infinity cannot be sent as a number", "22003");
        }
        return new BigDecimal(Double.toString(d)).toPlainString();
    }

    static String number(float f) throws SQLException {
        if (Float.isNaN(f) || Float.isInfinite(f)) {
            throw new SQLException("NaN and Infinity cannot be sent as a number", "22003");
        }
        return new BigDecimal(Float.toString(f)).toPlainString();
    }

    static String date(java.sql.Date d) {
        return "DATE '" + d.toLocalDate() + "'";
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

    /** The literal for a value of any supported Java type; {@code null} gives {@code NULL}. */
    static String literal(Object x) throws SQLException {
        if (x == null) {
            return nullLiteral();
        }
        if (x instanceof CharSequence || x instanceof Character) {
            return text(x.toString());
        }
        if (x instanceof BigDecimal) {
            return number((BigDecimal) x);
        }
        if (x instanceof BigInteger) {
            return x.toString();
        }
        if (x instanceof Byte || x instanceof Short || x instanceof Integer || x instanceof Long) {
            return x.toString();
        }
        if (x instanceof Double) {
            return number(((Double) x).doubleValue());
        }
        if (x instanceof Float) {
            return number(((Float) x).floatValue());
        }
        if (x instanceof Boolean) {
            return ((Boolean) x) ? "1" : "0";
        }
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
        throw new SQLFeatureNotSupportedException(
                "orassh: a parameter of type " + x.getClass().getName() + " is not supported");
    }

    /** The literal for a value converted to {@code targetSqlType} first. */
    static String literal(Object x, int targetSqlType) throws SQLException {
        if (x == null) {
            return nullLiteral();
        }
        try {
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
                    if (x instanceof Boolean) {
                        return literal(x);
                    }
                    if (x instanceof Number) {
                        return literal(x);
                    }
                    return number(new BigDecimal(x.toString().trim()));
                case Types.REAL:
                case Types.FLOAT:
                case Types.DOUBLE:
                    if (x instanceof Number) {
                        return literal(x);
                    }
                    return number(Double.parseDouble(x.toString().trim()));
                case Types.BIT:
                case Types.BOOLEAN:
                    if (x instanceof Boolean) {
                        return literal(x);
                    }
                    if (x instanceof Number) {
                        return ((Number) x).doubleValue() != 0 ? "1" : "0";
                    }
                    String b = x.toString().trim();
                    return b.equals("1") || b.equalsIgnoreCase("true") ? "1" : "0";
                case Types.DATE:
                    if (x instanceof java.sql.Timestamp) {
                        return date(new java.sql.Date(((java.sql.Timestamp) x).getTime()));
                    }
                    if (x instanceof CharSequence) {
                        return date(java.sql.Date.valueOf(x.toString().trim()));
                    }
                    return literal(x);
                case Types.TIME:
                    if (x instanceof CharSequence) {
                        return time(java.sql.Time.valueOf(x.toString().trim()));
                    }
                    return literal(x);
                case Types.TIMESTAMP:
                    if (x instanceof CharSequence) {
                        return timestamp(java.sql.Timestamp.valueOf(x.toString().trim()));
                    }
                    if (x instanceof java.sql.Date) {
                        return timestamp(new java.sql.Timestamp(((java.sql.Date) x).getTime()));
                    }
                    return literal(x);
                case Types.NULL:
                    return nullLiteral();
                default:
                    throw new SQLFeatureNotSupportedException(
                            "orassh: the parameter type " + targetSqlType + " is not supported");
            }
        } catch (IllegalArgumentException e) {
            throw new SQLException("The value cannot be converted to the parameter type " + targetSqlType, "22018", e);
        }
    }
}
