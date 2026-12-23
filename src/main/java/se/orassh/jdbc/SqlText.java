package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Looks at the SQL a client sends before it goes to {@code sqlplus}: what kind of statement it is,
 * and that it is one statement and nothing {@code sqlplus} would take as a command of its own.
 */
final class SqlText {

    enum Kind { QUERY, UPDATE, TRANSACTION, DDL, SHOW }

    /** The terminal takes at most 4095 characters on a line. */
    static final int MAX_LINE = 4000;
    /** The character that makes sqlplus run a line as a command at once; the driver sets it, and no line may start with it. */
    static final char SQLPREFIX = '~';
    static final String SQLSTATE_BLOCKED = "42000";
    static final String SQLSTATE_UNSUPPORTED = "0A000";

    private static final Pattern WORD = Pattern.compile("[A-Za-z]+");
    private static final Pattern PLSQL_CREATE = Pattern.compile(
            "(?is)^create\\s+(or\\s+replace\\s+)?(and\\s+(resolve|compile)\\s+)?(noneditionable\\s+|editionable\\s+)?"
                    + "(procedure|function|package|trigger|type|library)\\b.*");

    final Kind kind;
    /** The statement without its closing semicolon. */
    final String sql;

    private SqlText(Kind kind, String sql) {
        this.kind = kind;
        this.sql = sql;
    }

    /** Checks and classifies one statement. */
    static SqlText parse(String input) throws SQLException {
        if (input == null || input.trim().isEmpty()) {
            throw new SQLException("The SQL statement is empty", "42000");
        }
        String first = firstWord(input);
        Kind kind;
        switch (first) {
            case "select":
            case "with":
            case "(":
                kind = Kind.QUERY;
                break;
            case "insert":
            case "update":
            case "delete":
            case "merge":
                kind = Kind.UPDATE;
                break;
            case "commit":
            case "rollback":
                kind = Kind.TRANSACTION;
                break;
            case "create":
            case "alter":
            case "drop":
            case "truncate":
            case "grant":
            case "revoke":
            case "comment":
            case "rename":
            case "flashback":
            case "purge":
                kind = Kind.DDL;
                break;
            case "show":
                kind = Kind.SHOW;
                break;
            case "begin":
            case "declare":
            case "call":
            case "exec":
            case "execute":
                throw new java.sql.SQLFeatureNotSupportedException(
                        "PL/SQL blocks are not supported yet", SQLSTATE_UNSUPPORTED);
            default:
                throw new SQLException("Not allowed: sqlplus commands cannot be sent through the driver ("
                        + shorten(first.isEmpty() ? input.trim() : first) + ")", SQLSTATE_BLOCKED);
        }
        if (kind == Kind.DDL && PLSQL_CREATE.matcher(squash(withoutLeadingComments(input))).matches()) {
            throw new java.sql.SQLFeatureNotSupportedException(
                    "PL/SQL units (procedures, functions, packages, triggers, types) are not supported yet",
                    SQLSTATE_UNSUPPORTED);
        }
        String sql = stripTail(input);
        if (kind == Kind.SHOW) {
            sql = withoutLeadingComments(sql);
        }
        if (kind == Kind.SHOW && sql.indexOf('\n') >= 0) {
            // sqlplus reads a SHOW command as one line: a second line would be a command of its own
            throw new SQLException("SHOW must be on one line", SQLSTATE_BLOCKED);
        }
        return new SqlText(kind, sql);
    }

    private static String withoutLeadingComments(String s) {
        return s.substring(skipBlank(s, 0));
    }

    private static String squash(String s) {
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String shorten(String s) {
        return s.length() > 30 ? s.substring(0, 30) + "..." : s;
    }

    /** The first keyword, lower case, after comments and white space; "(" for a parenthesised query. */
    private static String firstWord(String sql) {
        int i = skipBlank(sql, 0);
        if (i >= sql.length()) {
            return "";
        }
        if (sql.charAt(i) == '(') {
            return "(";
        }
        Matcher m = WORD.matcher(sql);
        if (m.find(i) && m.start() == i) {
            return m.group().toLowerCase(Locale.ROOT);
        }
        return String.valueOf(sql.charAt(i));
    }

    private static int skipBlank(String s, int i) {
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
                int nl = s.indexOf('\n', i);
                i = nl < 0 ? n : nl + 1;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else {
                break;
            }
        }
        return i;
    }

    /**
     * Removes the closing semicolon and rejects whatever would make {@code sqlplus} run something
     * else: a second statement after a semicolon, a line with only {@code /}, an unclosed string or comment.
     */
    private static String stripTail(String input) throws SQLException {
        rejectControlCharacters(input);
        String s = input.replace("\r\n", "\n").replace('\r', '\n');
        int n = s.length();
        int end = -1; // index of the closing semicolon
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\'') {
                i = closeQuote(s, i, '\'');
            } else if (c == '"') {
                i = closeQuote(s, i, '"');
            } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
                int nl = s.indexOf('\n', i);
                i = nl < 0 ? n : nl + 1;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int close = s.indexOf("*/", i + 2);
                if (close < 0) {
                    throw new SQLException("The SQL has a comment that is never closed", SQLSTATE_BLOCKED);
                }
                i = close + 2;
            } else if (c == ';') {
                if (end >= 0 || !onlyBlankAfter(s, i + 1)) {
                    throw new SQLException("Only one SQL statement at a time can be sent", SQLSTATE_BLOCKED);
                }
                end = i;
                i++;
            } else {
                i++;
            }
        }
        for (String line : s.split("\n", -1)) {
            if (line.length() > MAX_LINE) {
                throw new SQLException("A line of SQL is longer than " + MAX_LINE
                        + " characters: break it up with line breaks", SQLSTATE_BLOCKED);
            }
            rejectCommandLine(line);
        }
        String body = end >= 0 ? s.substring(0, end) : s;
        return body.trim();
    }

    /** sqlplus reads line by line and ignores quotes, so a line inside a string can still be a command. */
    private static void rejectCommandLine(String line) throws SQLException {
        String t = line.trim();
        if (t.equals("/") || t.equals(".")) {
            throw new SQLException("A line with only " + t + " is a sqlplus command and cannot be sent", SQLSTATE_BLOCKED);
        }
        if (!t.isEmpty() && t.charAt(0) == SQLPREFIX) {
            throw new SQLException("A line cannot start with " + SQLPREFIX + ": sqlplus would run it as a command",
                    SQLSTATE_BLOCKED);
        }
    }

    /** Only tab and line breaks: other control characters (Ctrl-C, Ctrl-D, escape) act on the terminal. */
    private static void rejectControlCharacters(String s) throws SQLException {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c < 0x20 && c != '\t' && c != '\n' && c != '\r') || c == 0x7f) {
                throw new SQLException("The SQL has a control character (code " + (int) c + ")", SQLSTATE_BLOCKED);
            }
        }
    }

    /** Index just after the quote that closes the one at {@code start}; a doubled quote stays inside. */
    private static int closeQuote(String s, int start, char q) throws SQLException {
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
        throw new SQLException("The SQL has a quote that is never closed", SQLSTATE_BLOCKED);
    }

    private static boolean onlyBlankAfter(String s, int from) {
        int i = skipBlank(s, from);
        return i >= s.length();
    }
}
