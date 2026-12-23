package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * A {@link LineChannel} over a JSch exec channel: a reader thread feeds a queue of lines. The
 * queue holds at most a window of lines, so that sqlplus is held back while the driver is not reading.
 */
final class JschLineChannel implements LineChannel {

    /** Handed out by {@link #poll} when the connection has ended and everything has been read. */
    static final String EOF = new String("\u0000eof");

    private final ChannelExec channel;
    private final OutputStream toSqlplus;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private final Object pipe = new Object();
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private int window = 64;
    private boolean abandoned;
    private volatile boolean eof;
    private volatile boolean timedOut;

    JschLineChannel(ChannelExec channel, LongSupplier nanoClock, Sleeper sleeper) throws IOException {
        this.channel = channel;
        this.toSqlplus = channel.getOutputStream();
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
    }

    /** Opens the channel and starts reading from it. */
    void connect(int timeoutMillis) throws IOException, com.jcraft.jsch.JSchException {
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(channel.getInputStream(), StandardCharsets.UTF_8));
        channel.connect(timeoutMillis);
        startReader(reader);
    }

    private void startReader(BufferedReader reader) {
        Thread t = new Thread(() -> {
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    // The terminal turns \n into \r\n; readLine() already ate that, strip stray \r.
                    put(line.replace("\r", ""));
                }
            } catch (IOException | InterruptedException ignored) {
                // the channel was closed
            } finally {
                synchronized (pipe) {
                    eof = true;
                    pipe.notifyAll();
                }
            }
        }, "orassh-sqlplus-reader");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void send(String line) throws SQLException {
        sendRaw(line + "\n");
    }

    /** Sends text as it is, without a line break. */
    void sendRaw(String text) throws SQLException {
        try {
            synchronized (toSqlplus) {
                toSqlplus.write(text.getBytes(StandardCharsets.UTF_8));
                toSqlplus.flush();
            }
        } catch (IOException e) {
            throw new SQLException("The connection to sqlplus was lost: " + e.getMessage(), SqlStates.LOST, e);
        }
    }

    /** Called by the reader thread: waits while a whole window of lines is waiting to be read. */
    private void put(String line) throws InterruptedException {
        synchronized (pipe) {
            while (lines.size() >= window && !abandoned) {
                pipe.wait();
            }
            lines.add(line);
            pipe.notifyAll();
        }
    }

    /**
     * The next line from sqlplus; {@code null} when the deadline passes (a negative deadline waits
     * for ever) and {@link #EOF} when the connection has ended and everything has been read.
     */
    String poll(long deadlineNanos) throws SQLException {
        synchronized (pipe) {
            while (lines.isEmpty()) {
                if (eof || abandoned) {
                    return EOF;
                }
                waitForLine(deadlineNanos);
                if (deadlineNanos >= 0 && deadlineNanos - nanoClock.getAsLong() <= 0 && lines.isEmpty()) {
                    return null;
                }
            }
            String line = lines.poll();
            pipe.notifyAll();
            return line;
        }
    }

    private void waitForLine(long deadlineNanos) throws SQLException {
        try {
            if (deadlineNanos < 0) {
                pipe.wait();
            } else {
                long left = deadlineNanos - nanoClock.getAsLong();
                if (left > 0) {
                    TimeUnit.NANOSECONDS.timedWait(pipe, left);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for sqlplus", SqlStates.LOST, e);
        }
    }

    /** How many lines sqlplus may get ahead of the reader. */
    void setWindow(int count) {
        synchronized (pipe) {
            window = Math.max(1, count);
            pipe.notifyAll();
        }
    }

    @Override
    public List<String> readUntil(String marker, long timeoutNanos) throws SQLException {
        long deadline = nanoClock.getAsLong() + timeoutNanos;
        timedOut = false;
        List<String> out = new ArrayList<>();
        while (true) {
            String line = poll(deadline);
            if (line == null) {
                timedOut = true;
                return out;
            }
            if (line == EOF) {
                return out;
            }
            if (!line.isEmpty()) {
                out.add(line.trim());
            }
            if (line.trim().equals(marker)) {
                return out;
            }
        }
    }

    @Override
    public boolean timedOut() {
        return timedOut;
    }

    @Override
    public int exitStatus() {
        waitUntilClosed();
        return channel.getExitStatus();
    }

    /** Gives the channel a second to close, so that the exit status is known. */
    void waitUntilClosed() {
        for (int i = 0; i < 20 && !channel.isClosed(); i++) {
            sleeper.sleep(50);
        }
    }

    /** Drops what has been read but not used. */
    void discardPending() {
        synchronized (pipe) {
            lines.clear();
            pipe.notifyAll();
        }
    }

    /** Stops waiting for more: readers get {@link #EOF} and the reader thread is let go. */
    void abandon() {
        synchronized (pipe) {
            abandoned = true;
            pipe.notifyAll();
        }
    }

    boolean hasEnded() {
        return eof;
    }

    boolean isOpen() {
        return channel.isConnected() && !channel.isClosed();
    }

    void disconnect() {
        channel.disconnect();
    }
}
