package se.orassh.jdbc;

/** Somewhere a log line goes: java.util.logging or a file. */
interface LogSink {

    /** @param body the line without the time: {@code LEVEL [id] text} */
    void write(LogLevel level, long epochMillis, String body);

    default void close() {
    }
}
