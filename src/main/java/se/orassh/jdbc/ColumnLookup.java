package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds out which columns of a query come straight from one table, so their size and nullability can
 * be read from {@code ALL_TAB_COLUMNS}. Only {@code SELECT * | col, col FROM [schema.]table [WHERE ...]}
 * is recognised, without aliases or joins: anything else gets its sizes from the values read.
 */
final class ColumnLookup {

    private static final String IDENT = "(?:\"[^\"]+\"|[A-Za-z][\\w$#]*)";
    private static final Pattern SIMPLE = Pattern.compile(
            "(?is)^\\s*select\\s+(\\*|" + IDENT + "(?:\\s*,\\s*" + IDENT + ")*)\\s+from\\s+(?:(" + IDENT + ")\\s*\\.\\s*)?(" + IDENT + ")"
                    + "(?:\\s+(?:where|order\\s+by|fetch)\\b.*)?\\s*;?\\s*$");

    private ColumnLookup() {
    }

    /** The schema (null when not written) and table of a simple query, or null. */
    static String[] tableOf(String sql) {
        Matcher m = SIMPLE.matcher(sql);
        if (!m.matches()) {
            return null;
        }
        return new String[] {m.group(2) == null ? null : name(m.group(2)), name(m.group(3))};
    }

    /** An identifier as Oracle stores it: quoted names as written, others in capitals. */
    static String name(String ident) {
        if (ident.startsWith("\"")) {
            return ident.substring(1, ident.length() - 1);
        }
        return ident.toUpperCase(java.util.Locale.ROOT);
    }

    /** The columns of the query's table by name, or an empty map when the query is not a simple one or the lookup fails. */
    static Map<String, ColumnInfo> load(OrasshConnection connection, String sql) {
        String[] table = tableOf(sql);
        if (table == null) {
            return new HashMap<>();
        }
        String owner = table[0] == null ? "SYS_CONTEXT('USERENV','CURRENT_SCHEMA')" : literal(table[0]);
        String query = "SELECT COLUMN_NAME, DATA_TYPE, DATA_LENGTH, CHAR_LENGTH, DATA_PRECISION, DATA_SCALE, NULLABLE, OWNER"
                + " FROM ALL_TAB_COLUMNS WHERE OWNER = " + owner + " AND TABLE_NAME = " + literal(table[1]);
        Map<String, ColumnInfo> columns = new HashMap<>();
        try {
            List<String[]> rows = connection.queryRows(query);
            for (String[] r : rows) {
                columns.put(r[0], ColumnInfo.fromCatalog(r[1], intOf(r[2]), intOf(r[3]), intOf(r[4]), intOf(r[5]),
                        !"N".equals(r[6]), table[1], r[7]));
            }
        } catch (SQLException e) {
            return new HashMap<>(); // no catalog answer: the sizes come from the values
        }
        return columns;
    }

    static String literal(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    static Integer intOf(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        try {
            return new java.math.BigDecimal(s.trim()).intValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
