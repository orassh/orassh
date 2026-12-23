package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** A {@link LineChannel} over a JSch exec channel: a reader thread feeds a queue of lines. */
final class JschLineChannel implements LineChannel {

    private static final String EOF = new String("\u0000eof");

    private final ChannelExec channel;
    private final OutputStream toSqlplus;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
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
                    lines.add(line.replace("\r", ""));
                }
            } catch (IOException ignored) {
                // the channel was closed
            } finally {
                eof = true;
                lines.add(EOF);
            }
        }, "orassh-sqlplus-reader");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void send(String line) throws SQLException {
        try {
            toSqlplus.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            toSqlplus.flush();
        } catch (IOException e) {
            throw new SQLException("The connection to sqlplus was lost: " + e.getMessage(), SqlStates.LOST, e);
        }
    }

    @Override
    public List<String> readUntil(String marker, long timeoutNanos) throws SQLException {
        long deadline = nanoClock.getAsLong() + timeoutNanos;
        timedOut = false;
        List<String> out = new ArrayList<>();
        while (true) {
            String line = nextLine(deadline);
            if (line == null) {
                timedOut = true;
                return out;
            }
            if (line == EOF) {
                lines.add(EOF);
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

    private String nextLine(long deadline) throws SQLException {
        long left = deadline - nanoClock.getAsLong();
        try {
            return left <= 0 ? null : lines.poll(left, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for sqlplus", SqlStates.LOST, e);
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
        lines.clear();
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
