package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static se.orassh.jdbc.LogTestSupport.ListSink;
import static se.orassh.jdbc.LogTestSupport.log;
import static se.orassh.jdbc.LogTestSupport.url;

class LoggingLineChannelTest {

    @Test
    void linesToAndFromSqlplusAreTraced() throws Exception {
        ListSink sink = new ListSink();
        FakeLineChannel inner = new FakeLineChannel().reply("ORASSH_TTY").incoming("row 1");
        LoggingLineChannel channel = new LoggingLineChannel(inner, log(LogLevel.TRACE, sink, url()));

        channel.send("set linesize 80");
        channel.sendRaw("prompt A\nselect 1 from dual\n/\n");
        channel.sendRaw("\u0003");
        channel.readUntil("ORASSH_TTY", 1);
        channel.poll(0);

        assertEquals(List.of("TRACE [c3f9] > set linesize 80",
                "TRACE [c3f9] > prompt A", "TRACE [c3f9] > select 1 from dual", "TRACE [c3f9] > /",
                "TRACE [c3f9] > ^C", "TRACE [c3f9] < ORASSH_TTY", "TRACE [c3f9] < row 1"), sink.lines);
        assertEquals(List.of("set linesize 80"), inner.sent);
    }

    @Test
    void connectLineNeverShowsThePassword() throws Exception {
        ListSink sink = new ListSink();
        LoggingLineChannel channel = new LoggingLineChannel(new FakeLineChannel(),
                log(LogLevel.TRACE, sink, url()));

        channel.send("connect scott/\"tiger\"@//localhost/PDB1");

        assertEquals(List.of("TRACE [c3f9] > connect scott/\"***\"@//localhost/PDB1"), sink.lines);
    }
}
