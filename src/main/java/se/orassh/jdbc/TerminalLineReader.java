package se.orassh.jdbc;

import java.io.IOException;
import java.io.Reader;

/**
 * Reads lines from a terminal. The terminal ends every line with {@code \r\n} and leaves a
 * {@code \r} inside the data as it is, so a line ends at {@code \n} and loses exactly one
 * {@code \r} before it. {@link java.io.BufferedReader#readLine()} would also split at a lone
 * {@code \r} and so change the data.
 */
final class TerminalLineReader {

    private final Reader in;

    TerminalLineReader(Reader in) {
        this.in = in;
    }

    /** The next line without its terminator, or {@code null} at the end of the stream. */
    String readLine() throws IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                dropOneCarriageReturn(line);
                return line.toString();
            }
            line.append((char) c);
        }
        return line.length() == 0 ? null : line.toString();
    }

    private static void dropOneCarriageReturn(StringBuilder line) {
        int last = line.length() - 1;
        if (last >= 0 && line.charAt(last) == '\r') {
            line.setLength(last);
        }
    }
}
