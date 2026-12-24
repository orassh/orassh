package se.orassh.jdbc;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Sends lines to {@code java.util.logging}. Only errors get a level of their own: the other levels
 * all go out as INFO, because {@code log.level} (not the logger's level) decides what is written,
 * and a default logger would throw FINE away.
 */
final class JulLogSink implements LogSink {

    private final Logger logger;

    JulLogSink(Logger logger) {
        this.logger = logger;
    }

    @Override
    public void write(LogLevel level, long epochMillis, String body) {
        logger.log(level == LogLevel.ERROR ? Level.SEVERE : Level.INFO, body);
    }
}
