package se.orassh.jdbc;

/**
 * Writes a name or pattern from a client as an SQL string literal for the driver's own catalog queries.
 * sqlplus reads line by line, so a line break or control character inside the literal could start a
 * command of its own. Those characters are therefore written as {@code CHR(n)} and never sent as they are.
 */
final class CatalogLiteral {

    private CatalogLiteral() {
    }

    static String of(String s) {
        StringBuilder out = new StringBuilder("'");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isControl(c)) {
                out.append("' || CHR(").append((int) c).append(") || '");
            } else if (c == '\'') {
                out.append("''");
            } else {
                out.append(c);
            }
        }
        return out.append('\'').toString();
    }

    private static boolean isControl(char c) {
        return c < 0x20 || c == 0x7f;
    }
}
