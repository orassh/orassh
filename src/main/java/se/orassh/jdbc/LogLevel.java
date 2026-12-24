package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.Locale;

/** How much a connection logs. Each level includes the ones before it. */
enum LogLevel {
    OFF, ERROR, INFO, DEBUG, TRACE;

    /** The level named by the {@code log.level} property; {@code off} when it is not set. */
    static LogLevel parse(String text) throws SQLException {
        if (text == null || text.trim().isEmpty()) {
            return OFF;
        }
        for (LogLevel level : values()) {
            if (level.name().equalsIgnoreCase(text.trim())) {
                return level;
            }
        }
        throw new SQLException("Invalid value for log.level: \"" + text
                + "\". Use off, error, info, debug or trace", ConnectionUrl.SQLSTATE);
    }

    /** True if a connection at this level writes a message of the given level. */
    boolean writes(LogLevel message) {
        return message != OFF && message.ordinal() <= ordinal();
    }

    String label() {
        return name().toUpperCase(Locale.ROOT);
    }
}
