package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * A queue of lines between a reader thread and the driver. It holds at most a window of lines,
 * so that the producer is held back while the driver is not reading.
 */
final class LineWindow {

    private final Object monitor = new Object();
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final LongSupplier nanoClock;
    private int window = 64;
    private boolean abandoned;
    private boolean ended;

    LineWindow(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    /** Called by the producer: waits while a whole window of lines is waiting to be read. */
    void put(String line) throws InterruptedException {
        synchronized (monitor) {
            while (lines.size() >= window && !abandoned) {
                monitor.wait();
            }
            lines.add(line);
            monitor.notifyAll();
        }
    }

    /** Called by the producer when no more lines will come. */
    void end() {
        synchronized (monitor) {
            ended = true;
            monitor.notifyAll();
        }
    }

    /**
     * The next line; {@code null} when the deadline passes (a negative deadline waits for ever)
     * and {@link LineChannel#EOF} when the producer has ended and everything has been read.
     */
    String poll(long deadlineNanos) throws SQLException {
        synchronized (monitor) {
            while (lines.isEmpty()) {
                if (ended || abandoned) {
                    return LineChannel.EOF;
                }
                waitForLine(deadlineNanos);
                if (deadlineNanos >= 0 && deadlineNanos - nanoClock.getAsLong() <= 0 && lines.isEmpty()) {
                    return null;
                }
            }
            String line = lines.poll();
            monitor.notifyAll();
            return line;
        }
    }

    private void waitForLine(long deadlineNanos) throws SQLException {
        try {
            if (deadlineNanos < 0) {
                monitor.wait();
            } else {
                long left = deadlineNanos - nanoClock.getAsLong();
                if (left > 0) {
                    TimeUnit.NANOSECONDS.timedWait(monitor, left);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for sqlplus", SqlStates.LOST, e);
        }
    }

    /** How many lines the producer may get ahead of the reader. */
    void setWindow(int count) {
        synchronized (monitor) {
            window = Math.max(1, count);
            monitor.notifyAll();
        }
    }

    /** Drops what has been read but not used. */
    void discard() {
        synchronized (monitor) {
            lines.clear();
            monitor.notifyAll();
        }
    }

    /** Stops waiting for more: readers get {@link LineChannel#EOF} and the producer is let go. */
    void abandon() {
        synchronized (monitor) {
            abandoned = true;
            monitor.notifyAll();
        }
    }

    boolean hasEnded() {
        synchronized (monitor) {
            return ended;
        }
    }
}
