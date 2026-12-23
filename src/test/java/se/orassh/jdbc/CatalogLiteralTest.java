package se.orassh.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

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
        assertEquals("'a' || CHR(10) || 'host id' || CHR(13) || ''", CatalogLiteral.of("a\nhost id\r"));
    }

    @Test
    void controlCharactersNeverReachSqlplus() {
        String literal = CatalogLiteral.of("x\u0003y\u0004z\u001b\u007f\t");
        for (char c : literal.toCharArray()) {
            assertFalse(c < 0x20 || c == 0x7f, "control character in " + literal);
        }
    }

    @Test
    void emptyIsEmptyLiteral() {
        assertEquals("''", CatalogLiteral.of(""));
    }
}
