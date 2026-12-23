package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds the {@code ?} markers of a SQL text and puts literals in their place. {@code sqlplus}
 * has no bind variables, so the driver puts each value into the text as a literal (see {@link SqlLiterals}).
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
}
