package se.orassh.jdbc;

import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * What one connection writes to its log: lines of time, level, a short id for the connection and
 * text, with the secrets of the connection masked. Messages are passed as suppliers, so nothing is
 * built for a level that is not written (and nothing at all when the log is off).
 */
final class ConnectionLog {

    /** The logger of the driver, also handed out by {@code Driver.getParentLogger()}. */
    static final Logger LOGGER = Logger.getLogger("se.orassh");

    static final ConnectionLog OFF =
            new ConnectionLog(LogLevel.OFF, "0000", LogSecrets.NONE, new ArrayList<>(), Clock.systemUTC());

    private final LogLevel level;
    private final String id;
    private final LogSecrets secrets;
    private final List<LogSink> sinks;
    private final Clock clock;

    ConnectionLog(LogLevel level, String id, LogSecrets secrets, List<LogSink> sinks, Clock clock) {
        this.level = level;
        this.id = id;
        this.secrets = secrets;
        this.sinks = sinks;
        this.clock = clock;
    }

    /** The log of a connection, as {@code log.level} and {@code log.file} say. */
    static ConnectionLog open(ConnectionUrl url) {
        return open(url, System.getProperty("user.home"), Clock.systemDefaultZone(), newId());
    }

    static ConnectionLog open(ConnectionUrl url, String userHome, Clock clock, String id) {
        if (url.logLevel() == LogLevel.OFF) {
            return OFF;
        }
        List<LogSink> sinks = new ArrayList<>();
        sinks.add(new JulLogSink(LOGGER));
        if (url.logFile() != null) {
            LogSink file = FileLogSink.open(url.logFile(), userHome, clock.getZone(), LOGGER);
            if (file != null) {
                sinks.add(file);
            }
        }
        return new ConnectionLog(url.logLevel(), id, LogSecrets.of(url), sinks, clock);
    }

    /** Four hex digits: enough to tell two connections in one log apart. */
    static String newId() {
        return String.format("%04x", ThreadLocalRandom.current().nextInt(0x10000));
    }

    boolean enabled(LogLevel message) {
        return level.writes(message);
    }

    void info(Supplier<String> text) {
        log(LogLevel.INFO, text);
    }

    void debug(Supplier<String> text) {
        log(LogLevel.DEBUG, text);
    }

    void trace(Supplier<String> text) {
        log(LogLevel.TRACE, text);
    }

    /** An exception that is thrown to the application, with the cause. */
    void error(SQLException e) {
        log(LogLevel.ERROR, () -> "SQLException " + e.getSQLState() + ": " + e.getMessage()
                + (e.getCause() != null ? " (caused by " + e.getCause() + ")" : ""));
    }

    void log(LogLevel message, Supplier<String> text) {
        if (!enabled(message)) {
            return;
        }
        long now = clock.millis();
        for (String line : secrets.mask(text.get()).split("\\R")) {
            write(message, now, message.label() + " [" + id + "] " + line);
        }
    }

    private void write(LogLevel message, long now, String body) {
        for (LogSink sink : sinks) {
            sink.write(message, now, body);
        }
    }

    /** Closes the file, if there is one. Later lines are dropped there. */
    void close() {
        for (LogSink sink : sinks) {
            sink.close();
        }
    }
}
