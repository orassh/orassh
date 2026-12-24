package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * One statement running in a sqlplus session, from the moment it is sent until its output is read
 * away. It owns the markers that frame the output, the Ctrl-C interruption and the draining.
 */
final class Execution implements AutoCloseable {

    /** What the execution needs from the session it runs in. */
    interface Host {
        /** The statement is over: the next one may start. Called once. */
        void statementDone();

        /** sqlplus does not answer: the session cannot be trusted any more. */
        void abandonSession();

        boolean isSessionClosed();
    }

    private static final long CANCEL_PAUSE_MILLIS = 300;
    private static final long DRAIN_TIMEOUT_SECONDS = 60;

    private final LineChannel channel;
    private final Host host;
    private final LongSupplier nanoClock;
    private final Sleeper sleeper;
    private final Pattern staleMarker;
    private final String begin;
    private final String end;
    private final String cancelMarker;
    private final ArrayDeque<String> replay = new ArrayDeque<>();
    private boolean cancelSent;
    private boolean finished;
    private boolean started;
    private boolean released;
    private volatile boolean timedOut;
    private final ConnectionLog log;
    private long startNanos;
    private boolean doneLogged;

    Execution(String id, LineChannel channel, Host host, LongSupplier nanoClock, Sleeper sleeper) {
        this(id, channel, host, nanoClock, sleeper, ConnectionLog.OFF);
    }

    Execution(String id, LineChannel channel, Host host, LongSupplier nanoClock, Sleeper sleeper,
            ConnectionLog log) {
        this.log = log;
        this.channel = channel;
        this.host = host;
        this.nanoClock = nanoClock;
        this.sleeper = sleeper;
        // only markers of this session count: a line of data cannot know the nonce in front of the number
        String sessionPart = id.substring(0, id.lastIndexOf('_') + 1);
        this.staleMarker = Pattern.compile("ORASSH_(BEGIN|END|CANCEL)_" + Pattern.quote(sessionPart) + "\\d+");
        this.begin = "ORASSH_BEGIN_" + id;
        this.end = "ORASSH_END_" + id;
        this.cancelMarker = "ORASSH_CANCEL_" + id;
    }

    // ---- sending -------------------------------------------------------------------------------

    /** Sends the statement framed by markers; {@code null} sends nothing. */
    void start(SqlText text, int rowsPerFetch) throws SQLException {
        if (text == null) {
            return;
        }
        StringBuilder b = new StringBuilder();
        b.append("set arraysize ").append(rowsPerFetch).append('\n');
        if (text.kind == SqlText.Kind.UPDATE) {
            b.append("set feedback on\n");
        }
        b.append("prompt ").append(begin).append('\n');
        // SHOW is a sqlplus command and runs as it is read; SQL runs with the "/" after it
        b.append(text.sql).append(text.kind == SqlText.Kind.SHOW ? "\n" : "\n/\n");
        if (text.kind == SqlText.Kind.UPDATE) {
            b.append("set feedback off\n");
        }
        b.append("prompt ").append(end).append('\n');
        channel.sendRaw(b.toString());
        markStarted();
    }

    /** Sends one sqlplus command and reads its output to the end, throwing the first error. */
    void run(String command) throws SQLException {
        channel.sendRaw("prompt " + begin + "\n" + command + "\nprompt " + end + "\n");
        markStarted();
        List<String> out = new ArrayList<>();
        for (String line = awaitBegin(); line != null; line = next()) {
            out.add(line);
        }
        throwError(out);
    }

    private synchronized void markStarted() {
        started = true;
        startNanos = nanoClock.getAsLong();
    }

    /** Logs how many rows the statement gave or changed and how long it took; only the first call counts. */
    void logDone(long rows) {
        synchronized (this) {
            if (doneLogged) {
                return;
            }
            doneLogged = true;
        }
        long millis = TimeUnit.NANOSECONDS.toMillis(nanoClock.getAsLong() - startNanos);
        log.debug(() -> rows + (rows == 1 ? " row in " : " rows in ") + millis + " ms");
    }

    // ---- reading -------------------------------------------------------------------------------

    /** Reads up to the start marker of this statement; the first line after it, or null at the end. */
    String awaitBegin() throws SQLException {
        for (String line = take(); line != null; line = take()) {
            if (line.trim().equals(begin)) {
                return next();
            }
        }
        return null;
    }

    /** Lines that {@link #next()} hands out again, before anything else, once the output is read. */
    synchronized void replay(List<String> lines) {
        replay.addAll(lines);
    }

    /** The next line of output; {@code null} when the statement has ended. */
    String next() throws SQLException {
        String replayed = pollReplay();
        if (replayed != null) {
            return replayed;
        }
        for (String line = take(); line != null; line = take()) {
            String t = line.trim();
            if (isMarkerOfAnother(t)) {
                continue;
            }
            if (t.equals(end)) {
                if (finishUnlessCancelled()) {
                    return null;
                }
                continue; // the cancel marker follows
            }
            if (t.equals(cancelMarker)) {
                finish();
                return null;
            }
            return line;
        }
        return null;
    }

    private synchronized String pollReplay() {
        return replay.poll();
    }

    private boolean isMarkerOfAnother(String trimmed) {
        return staleMarker.matcher(trimmed).matches() && !trimmed.equals(end) && !trimmed.equals(cancelMarker);
    }

    private String take() throws SQLException {
        if (isFinished()) {
            return null;
        }
        String line = channel.poll(-1);
        if (line == LineChannel.EOF) {
            finish();
            boolean closed = host.isSessionClosed();
            SQLException lost = new SQLException(
                    closed ? "The connection is closed" : "The connection to sqlplus was lost",
                    closed ? "08003" : SqlStates.LOST);
            log.error(lost);
            throw lost;
        }
        return line;
    }

    /** Throws the first ORA-/SP2- error found among the lines, with its code. */
    void throwError(List<String> lines) throws SQLException {
        for (String l : lines) {
            SQLException e = SqlplusSession.errorOf(l, timedOut);
            if (e != null) {
                log.error(e);
                throw e;
            }
        }
    }

    // ---- interrupting --------------------------------------------------------------------------

    void setTimedOut() { timedOut = true; }

    boolean isTimedOut() { return timedOut; }

    /**
     * Interrupts the statement with Ctrl-C and asks for a marker of its own, because the
     * terminal throws away input that is waiting when Ctrl-C comes. Safe to call from any thread
     * and when the statement is already done.
     */
    void cancel() {
        if (!markCancelSent()) {
            return;
        }
        log.debug(() -> "Cancel requested");
        try {
            channel.sendRaw("\u0003");
            // The terminal drops what arrives in the same breath as Ctrl-C, and sqlplus then
            // throws away the first line it reads: wait a moment, send an empty line to lose, then the marker.
            sleeper.sleep(CANCEL_PAUSE_MILLIS);
            channel.sendRaw("\n");
            channel.sendRaw("prompt " + cancelMarker + "\n");
        } catch (SQLException ignored) {
            // the connection is gone; reading will report it
        }
    }

    private synchronized boolean markCancelSent() {
        if (finished || cancelSent || !started) {
            return false;
        }
        cancelSent = true;
        return true;
    }

    // ---- ending --------------------------------------------------------------------------------

    /** Ends the statement: cancels it if it is half read, and lets the next statement start. */
    @Override
    public void close() {
        try {
            drain();
        } catch (SQLException ignored) {
            // the session was abandoned by drain
        } finally {
            release();
        }
    }

    /** Reads away what is left of the output; cancels first when the statement is not done. */
    void drain() throws SQLException {
        finishIfEndAlreadyArrived();
        if (isFinished()) {
            return;
        }
        cancel();
        awaitCancelMarker();
    }

    /** What has already arrived may hold the end marker: then there is nothing to interrupt. */
    private void finishIfEndAlreadyArrived() throws SQLException {
        String waiting;
        while (!isFinished() && (waiting = channel.poll(nanoClock.getAsLong())) != null && waiting != LineChannel.EOF) {
            if (waiting.trim().equals(end)) {
                finishUnlessCancelled();
            }
        }
    }

    private void awaitCancelMarker() throws SQLException {
        long deadline = nanoClock.getAsLong() + TimeUnit.SECONDS.toNanos(DRAIN_TIMEOUT_SECONDS);
        while (!isFinished()) {
            String line = channel.poll(deadline);
            if (line == null) {
                host.abandonSession();
                finish();
                throw new SQLException("sqlplus did not stop the statement; the connection was closed", SqlStates.LOST);
            }
            if (line == LineChannel.EOF || line.trim().equals(cancelMarker)) {
                finish();
            }
        }
    }

    synchronized boolean isFinished() {
        return finished;
    }

    /** Finishes the statement unless a cancel marker is still to come; true if it finished. */
    private boolean finishUnlessCancelled() {
        synchronized (this) {
            if (cancelSent) {
                return false;
            }
        }
        finish();
        return true;
    }

    private void finish() {
        synchronized (this) {
            finished = true;
        }
        release();
    }

    private void release() {
        synchronized (this) {
            if (released) {
                return;
            }
            released = true;
        }
        host.statementDone();
    }
}
