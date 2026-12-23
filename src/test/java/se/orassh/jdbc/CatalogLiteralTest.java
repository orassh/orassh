package se.orassh.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CatalogLiteralTest {

    @Test
    void plainTextIsQuoted() {
        assertEquals("'EMP'", CatalogLiteral.of("EMP"));
    }

    @Test
    void quotesAreDoubled() {
        assertEquals("'O''Brien'", CatalogLiteral.of("O'Brien"));
    }

    @Test
    void lineBreaksBecomeChr() {
        assertEquals("'a' || CHR(10) || 'host id' || CHR(13)", CatalogLiteral.of("a\nhost id\r"));
    }

    @Test
    void controlCharactersNeverReachSqlplus() {
        String literal = CatalogLiteral.of("x\u0003y\u0004z\u001b\u007f\t");
        for (char c : literal.toCharArray()) {
            assertFalse(c < 0x20 || c == 0x7f, "control character in " + literal);
        }
    }

    @Test
    void aBreakAloneIsAChrCallWithoutEmptyStrings() {
        assertEquals("CHR(10)", CatalogLiteral.of("\n"));
        assertEquals("CHR(13) || CHR(10)", CatalogLiteral.of("\r\n"));
    }

    @Test
    void theFourWaysToStartACommandAreNeverSentAsLines() throws Exception {
        for (String evil : new String[] {"abc;\nhost id\n", "a\n.\nhost id", "a\n#host id", "a\rhost id\r"}) {
            String literal = CatalogLiteral.of(evil);
            assertFalse(literal.contains("\n") || literal.contains("\r"), literal);
            assertEquals(SqlText.Kind.QUERY, SqlText.parse("select " + literal + " from dual").kind);
        }
    }

    @Test
    void aLongTextWithManyBreaksIsBrokenIntoLinesBeforeABarBar() throws Exception {
        String literal = CatalogLiteral.of("ab\n".repeat(1000));
        String[] lines = literal.split("\n", -1);
        assertTrue(lines.length > 1);
        for (int i = 0; i < lines.length; i++) {
            assertTrue(lines[i].length() <= SqlText.MAX_LINE, "line " + i + " is too long");
            if (i > 0) {
                assertTrue(lines[i].startsWith("|| "), lines[i]);
            }
        }
        assertEquals(SqlText.Kind.QUERY, SqlText.parse("select " + literal + " from dual").kind);
    }

    @Test
    void emptyIsEmptyLiteral() {
        assertEquals("''", CatalogLiteral.of(""));
    }
}
