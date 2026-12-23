package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PercentDecodingTest {

    @Test
    void leavesPlainTextAndPlusAlone() throws Exception {
        assertEquals("a+b c", PercentDecoding.decode("a+b c"));
    }

    @Test
    void decodesUtf8Sequences() throws Exception {
        assertEquals("p@ss", PercentDecoding.decode("p%40ss"));
        assertEquals("å", PercentDecoding.decode("%C3%A5"));
    }

    @Test
    void keepsNonAsciiAndSurrogatePairs() throws Exception {
        assertEquals("å😀!", PercentDecoding.decode("å😀%21"));
    }

    @Test
    void rejectsTruncatedAndNonHexEscapes() {
        for (String bad : new String[] {"%", "%4", "%zz", "a%4"}) {
            SQLException e = assertThrows(SQLException.class, () -> PercentDecoding.decode(bad));
            assertEquals("Invalid orassh URL: bad percent-encoding in \"" + bad + "\"", e.getMessage());
            assertEquals("08001", e.getSQLState());
        }
    }
}
