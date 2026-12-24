package se.orassh.jdbc;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** A connection log that writes to a list, with a clock that stands still. */
final class LogTestSupport {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T10:15:03.123Z"), ZoneOffset.UTC);

    private LogTestSupport() {
    }

    /** Collects what the log writes: {@code LEVEL [id] text}. */
    static final class ListSink implements LogSink {
        final List<String> lines = new ArrayList<>();

        @Override
        public void write(LogLevel level, long epochMillis, String body) {
            lines.add(body);
        }
    }

    static ConnectionLog log(LogLevel level, ListSink sink, ConnectionUrl url) {
        List<LogSink> sinks = new ArrayList<>();
        sinks.add(sink);
        return new ConnectionLog(level, "c3f9", LogSecrets.of(url), sinks, CLOCK);
    }

    static ConnectionUrl url(String... nameValues) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        for (int i = 0; i < nameValues.length; i += 2) {
            p.setProperty(nameValues[i], nameValues[i + 1]);
        }
        return ConnectionUrl.parse("jdbc:orassh://oracle@dbhost/PDB1", p);
    }
}
