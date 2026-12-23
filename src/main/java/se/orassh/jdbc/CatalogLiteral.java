package se.orassh.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * Writes text from a client as an SQL string literal. sqlplus reads line by line, so a line break or
 * control character inside the literal could start a command of its own. Those characters are therefore
 * written as {@code CHR(n)} joined with {@code ||} and never sent as they are. A long literal is broken
 * into lines before a {@code ||}: such a line never ends in a semicolon and never starts a command.
 */
final class CatalogLiteral {

    /** Well under {@link SqlText#MAX_LINE}, which leaves room for the SQL around the literal. */
    private static final int LINE_LIMIT = 3000;

    private CatalogLiteral() {
    }

    static String of(String s) {
        List<String> parts = parts(s);
        if (parts.isEmpty()) {
            return "''";
        }
        return join(parts);
    }

    /** Quoted runs of text and {@code CHR(n)} calls, with no empty run between two of them. */
    private static List<String> parts(String s) {
        List<String> parts = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isControl(c)) {
                endRun(parts, run);
                parts.add("CHR(" + (int) c + ")");
            } else {
                run.append(c == '\'' ? "''" : String.valueOf(c));
            }
        }
        endRun(parts, run);
        return parts;
    }

    private static void endRun(List<String> parts, StringBuilder run) {
        if (run.length() > 0) {
            parts.add("'" + run + "'");
            run.setLength(0);
        }
    }

    private static String join(List<String> parts) {
        StringBuilder out = new StringBuilder(parts.get(0));
        int lineStart = 0;
        for (String part : parts.subList(1, parts.size())) {
            if (out.length() - lineStart + part.length() > LINE_LIMIT) {
                out.append('\n');
                lineStart = out.length();
            } else {
                out.append(' ');
            }
            out.append("|| ").append(part);
        }
        return out.toString();
    }

    private static boolean isControl(char c) {
        return c < 0x20 || c == 0x7f;
    }
}
