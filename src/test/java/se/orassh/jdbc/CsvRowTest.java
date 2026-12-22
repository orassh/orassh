package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvRowTest {

    @Test
    void quotedTextAndUnquotedNumbers() {
        CsvRow r = CsvRow.parse("\"abc\",12,-1.5,\"2020-01-01 10:00:00\"");
        assertEquals(4, r.size());
        assertEquals("abc", r.get(0));
        assertTrue(r.isQuoted(0));
        assertEquals("12", r.get(1));
        assertFalse(r.isQuoted(1));
        assertEquals("-1.5", r.get(2));
        assertEquals("2020-01-01 10:00:00", r.get(3));
    }

    @Test
    void nullIsAnEmptyFieldWithoutQuotes() {
        CsvRow r = CsvRow.parse("\"a\",,\"\",");
        assertEquals(4, r.size());
        assertNull(r.get(1));
        assertEquals("", r.get(2));
        assertTrue(r.isQuoted(2));
        assertNull(r.get(3));
    }

    @Test
    void aSingleNullColumnIsAnEmptyLine() {
        CsvRow r = CsvRow.parse("");
        assertEquals(1, r.size());
        assertNull(r.get(0));
    }

    @Test
    void commasAndDoubledQuotesInsideText() {
        CsvRow r = CsvRow.parse("\"a,b\",\"say \"\"hi\"\"\",\" sp \"");
        assertEquals("a,b", r.get(0));
        assertEquals("say \"hi\"", r.get(1));
        assertEquals(" sp ", r.get(2));
    }

    @Test
    void aValueWithALineBreakContinuesOnTheNextLine() {
        assertFalse(CsvRow.isComplete("\"multi"));
        assertTrue(CsvRow.isComplete("\"multi\nline\""));
        assertEquals("multi\nline", CsvRow.parse("\"multi\nline\"").get(0));
        assertTrue(CsvRow.isComplete("\"say \"\"hi\"\"\",1"));
    }
}
