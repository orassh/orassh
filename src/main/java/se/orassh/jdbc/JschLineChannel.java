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
import java.util.function.LongSupplier;

/**
 * A {@link LineChannel} over a JSch exec channel: a reader thread feeds a queue of lines. The
 * queue holds at most a window of lines, so that sqlplus is held back while the driver is not reading.
 */
final class JschLineChannel implements LineChannel {

    private final ChannelExec channel;
    private final OutputStream toSqlplus;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private final LineWindow window;
    private volatile boolean timedOut;

    JschLineChannel(ChannelExec channel, LongSupplier nanoClock, Sleeper sleeper) throws IOException {
        this.channel = channel;
        this.toSqlplus = channel.getOutputStream();
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
        this.window = new LineWindow(nanoClock);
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
                    window.put(line.replace("\r", ""));
                }
            } catch (IOException | InterruptedException ignored) {
                // the channel was closed
            } finally {
                window.end();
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
    @Override
    public void sendRaw(String text) throws SQLException {
        try {
            synchronized (toSqlplus) {
                toSqlplus.write(text.getBytes(StandardCharsets.UTF_8));
                toSqlplus.flush();
            }
        } catch (IOException e) {
            throw new SQLException("The connection to sqlplus was lost: " + e.getMessage(), SqlStates.LOST, e);
        }
    }

    @Override
    public String poll(long deadlineNanos) throws SQLException {
        return window.poll(deadlineNanos);
    }

    @Override
    public void setWindow(int count) {
        window.setWindow(count);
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

    @Override
    public void discardPending() {
        window.discard();
    }

    /** Stops waiting for more: readers get {@link #EOF} and the reader thread is let go. */
    void abandon() {
        window.abandon();
    }

    boolean hasEnded() {
        return window.hasEnded();
    }

    boolean isOpen() {
        return channel.isConnected() && !channel.isClosed();
    }

    void disconnect() {
        channel.disconnect();
    }
}
