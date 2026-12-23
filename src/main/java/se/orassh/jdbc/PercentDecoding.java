package se.orassh.jdbc;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/** Percent-decoding of URL parts. */
final class PercentDecoding {

    private PercentDecoding() {}

    /** Percent-decodes UTF-8; '+' is kept as is. */
    static String decode(String s) throws SQLException {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%') {
                out.write(decodeEscape(s, i));
                i += 2;
            } else {
                i += writeChar(out, s, i);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    static SQLException badEncoding(String part) {
        return ConnectionUrl.invalid("bad percent-encoding in \"" + part + "\"");
    }

    private static int decodeEscape(String s, int percentIndex) throws SQLException {
        if (percentIndex + 2 >= s.length()) {
            throw badEncoding(s);
        }
        int high = Character.digit(s.charAt(percentIndex + 1), 16);
        int low = Character.digit(s.charAt(percentIndex + 2), 16);
        if (high < 0 || low < 0) {
            throw badEncoding(s);
        }
        return high * 16 + low;
    }

    /** Writes the char (or surrogate pair) at {@code i} as UTF-8; returns how many extra chars were used. */
    private static int writeChar(ByteArrayOutputStream out, String s, int i) {
        char c = s.charAt(i);
        boolean pair = Character.isHighSurrogate(c) && i + 1 < s.length();
        String text = pair ? s.substring(i, i + 2) : String.valueOf(c);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.write(bytes, 0, bytes.length);
        return pair ? 1 : 0;
    }
}
