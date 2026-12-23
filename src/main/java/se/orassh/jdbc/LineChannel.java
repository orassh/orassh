package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.List;

/**
 * The seam between the sqlplus protocol and the transport: lines go to sqlplus and lines come
 * back. In production it is an SSH channel; in tests it replays recorded sqlplus output.
 */
interface LineChannel {

    /** Handed out by {@link #poll} when the connection has ended and everything has been read. */
    String EOF = new String("\u0000eof");

    void send(String line) throws SQLException;

    /** Sends text as it is, without a line break. */
    void sendRaw(String text) throws SQLException;

    /**
     * Reads non-empty, trimmed lines up to and including {@code marker}, or until the stream
     * ends or {@code timeoutNanos} have passed.
     */
    List<String> readUntil(String marker, long timeoutNanos) throws SQLException;

    /**
     * The next line as it came; {@code null} when the deadline (in {@code System.nanoTime} terms)
     * passes, a negative deadline waits for ever, and {@link #EOF} when the connection has ended.
     */
    String poll(long deadlineNanos) throws SQLException;

    /** How many lines sqlplus may get ahead of the reader. */
    void setWindow(int count);

    /** Drops what has been read but not used. */
    void discardPending();

    /** True if the last {@link #readUntil} returned because time ran out. */
    boolean timedOut();

    /** Exit status of the remote command, or -1 while it is unknown. */
    int exitStatus();
}
