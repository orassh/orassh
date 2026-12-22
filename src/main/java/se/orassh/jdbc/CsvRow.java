package se.orassh.jdbc;

import java.util.ArrayList;
import java.util.List;

/**
 * One line of {@code sqlplus} CSV output ({@code SET MARKUP CSV ON QUOTE ON}). Text is quoted and
 * numbers are not, so an empty unquoted field is {@code NULL} and an empty quoted field is not.
 */
final class CsvRow {

    private final String[] values;
    private final boolean[] quoted;

    private CsvRow(String[] values, boolean[] quoted) {
        this.values = values;
        this.quoted = quoted;
    }

    int size() { return values.length; }

    /** The text of the field, or {@code null} for {@code NULL}. */
    String get(int index) { return values[index]; }

    /** True when the field was written in double quotes, which means text (or a date). */
    boolean isQuoted(int index) { return quoted[index]; }

    /**
     * True when {@code text} does not end inside a quoted field, so that the row is complete.
     * A text value that contains a line break continues on the next line of output.
     */
    static boolean isComplete(String text) {
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '"') {
                inQuotes = !inQuotes;
            }
        }
        return !inQuotes;
    }

    static CsvRow parse(String text) {
        List<String> values = new ArrayList<>();
        List<Boolean> quoted = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (true) {
            if (i < n && text.charAt(i) == '"') {
                StringBuilder b = new StringBuilder();
                i++;
                while (i < n) {
                    char c = text.charAt(i);
                    if (c == '"') {
                        if (i + 1 < n && text.charAt(i + 1) == '"') {
                            b.append('"');
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    b.append(c);
                    i++;
                }
                values.add(b.toString());
                quoted.add(true);
            } else {
                int end = text.indexOf(',', i);
                if (end < 0) {
                    end = n;
                }
                String raw = text.substring(i, end).trim();
                values.add(raw.isEmpty() ? null : raw);
                quoted.add(false);
                i = end;
            }
            // skip anything up to the next separator (there should be nothing)
            int comma = text.indexOf(',', i);
            if (comma < 0) {
                break;
            }
            i = comma + 1;
        }
        boolean[] q = new boolean[quoted.size()];
        for (int k = 0; k < q.length; k++) {
            q[k] = quoted.get(k);
        }
        return new CsvRow(values.toArray(new String[0]), q);
    }
}
