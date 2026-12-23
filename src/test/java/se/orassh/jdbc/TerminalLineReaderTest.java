package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TerminalLineReaderTest {

    private static TerminalLineReader reader(String text) {
        return new TerminalLineReader(new StringReader(text));
    }

    @Test
    void endsLinesAtCarriageReturnLineFeed() throws IOException {
        TerminalLineReader r = reader("a\r\nb\r\n");
        assertEquals("a", r.readLine());
        assertEquals("b", r.readLine());
        assertNull(r.readLine());
    }

    @Test
    void endsLinesAtBareLineFeed() throws IOException {
        TerminalLineReader r = reader("a\nb\n");
        assertEquals("a", r.readLine());
        assertEquals("b", r.readLine());
    }

    @Test
    void keepsALoneCarriageReturnInsideALine() throws IOException {
        assertEquals("a\rb", reader("a\rb\r\n").readLine());
    }

    @Test
    void keepsACarriageReturnBeforeTheTerminator() throws IOException {
        assertEquals("a\r", reader("a\r\r\n").readLine());
    }

    @Test
    void keepsEmptyLines() throws IOException {
        TerminalLineReader r = reader("\r\n\r\nx\r\n");
        assertEquals("", r.readLine());
        assertEquals("", r.readLine());
        assertEquals("x", r.readLine());
    }

    @Test
    void returnsAnUnfinishedLastLine() throws IOException {
        TerminalLineReader r = reader("a\r\nb");
        assertEquals("a", r.readLine());
        assertEquals("b", r.readLine());
        assertNull(r.readLine());
    }
}
