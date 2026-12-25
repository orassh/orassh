package se.orassh.jdbc;

import com.jcraft.jsch.Logger;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static se.orassh.jdbc.LogTestSupport.ListSink;
import static se.orassh.jdbc.LogTestSupport.log;
import static se.orassh.jdbc.LogTestSupport.url;

class JschLogBridgeTest {

    @Test
    void levelsMapToOurs() {
        assertEquals(LogLevel.TRACE, JschLogBridge.mapped(Logger.DEBUG));
        assertEquals(LogLevel.TRACE, JschLogBridge.mapped(Logger.INFO));
        assertEquals(LogLevel.INFO, JschLogBridge.mapped(Logger.WARN));
        assertEquals(LogLevel.ERROR, JschLogBridge.mapped(Logger.ERROR));
        assertEquals(LogLevel.ERROR, JschLogBridge.mapped(Logger.FATAL));
    }

    @Test
    void jschLinesShowAtTraceAndWarningsAtInfo() throws Exception {
        ListSink sink = new ListSink();
        JschLogBridge bridge = new JschLogBridge(log(LogLevel.INFO, sink, url()), m -> { });
        bridge.log(Logger.INFO, "Connecting to dbhost port 22");
        bridge.log(Logger.WARN, "Permanently added 'dbhost'");
        assertEquals(List.of("INFO [c3f9] JSch: Permanently added 'dbhost'"), sink.lines);
    }

    @Test
    void theWorkingAuthenticationMethodIsReported() throws Exception {
        List<String> methods = new ArrayList<>();
        JschLogBridge bridge = new JschLogBridge(log(LogLevel.INFO, new ListSink(), url()), methods::add);
        bridge.log(Logger.INFO, "Authentication succeeded (publickey).");
        assertEquals(List.of("publickey"), methods);
    }
}
