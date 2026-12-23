package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.List;

/**
 * The seam between the sqlplus protocol and the transport: lines go to sqlplus and lines come
 * back. In production it is an SSH channel; in tests it replays recorded sqlplus output.
 */
interface LineChannel {

    void send(String line) throws SQLException;

    /**
     * Reads non-empty, trimmed lines up to and including {@code marker}, or until the stream
     * ends or {@code timeoutNanos} have passed.
     */
    List<String> readUntil(String marker, long timeoutNanos) throws SQLException;

    /** True if the last {@link #readUntil} returned because time ran out. */
    boolean timedOut();

    /** Exit status of the remote command, or -1 while it is unknown. */
    int exitStatus();
}
