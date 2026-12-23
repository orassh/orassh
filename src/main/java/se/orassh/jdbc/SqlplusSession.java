package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An SSH session with {@code sqlplus} running in a pseudo-terminal, logged in to the database.
 * The terminal (not a plain exec channel) lets a later step interrupt a running query with Ctrl-C.
 */
final class SqlplusSession implements AutoCloseable {

    /** Lines per page: sqlplus repeats the header after this many rows. */
    static final int PAGE_SIZE = 50000;
    /** The most rows fetched at a time, whatever the fetch size says. */
    static final int MAX_FETCH = 500;
    private static final long CANCEL_PAUSE_MILLIS = 300;
    private static final Pattern STALE_MARKER = Pattern.compile("ORASSH_(BEGIN|END|CANCEL)_\\d+");
    private static final Pattern ORA = Pattern.compile("\\b(ORA|SP2|TNS)-(\\d{4,5}):.*");
    private static final Pattern ERROR_LINE = Pattern.compile("(ORA|SP2)-(\\d{4,5}): ?(.*)");

    private final Session ssh;
    private final JschLineChannel channel;
    private final Semaphore gate = new Semaphore(1, true);
    private final AtomicLong ids = new AtomicLong();
    private volatile boolean closed;

    private SqlplusSession(Session ssh, JschLineChannel channel) {
        this.ssh = ssh;
        this.channel = channel;
    }

    static SqlplusSession open(ConnectionUrl url, int timeoutMillis) throws SQLException {
        SqlplusLogin.requireSupported(url);
        String connectString = SqlplusCommand.connectString(url, url.user(), url.password());
        String command = SqlplusCommand.remoteCommand(url);

        Session ssh = new SshConnector(System.getProperty("user.home")).open(url, timeoutMillis);
        SqlplusSession session = null;
        try {
            JschLineChannel channel = startSqlplus(ssh, command, timeoutMillis);
            session = new SqlplusSession(ssh, channel);
            new SqlplusLogin(channel, System::nanoTime).run(url, connectString, timeoutMillis);
            session.configureOutput(timeoutMillis);
            return session;
        } catch (JSchException | IOException e) {
            closeAfterFailure(session, ssh);
            throw new SQLException("Could not start sqlplus on " + url.host() + ": " + e.getMessage(),
                    SqlStates.UNREACHABLE, e);
        } catch (SQLException | RuntimeException e) {
            closeAfterFailure(session, ssh);
            throw e;
        }
    }

    private static JschLineChannel startSqlplus(Session ssh, String command, int timeoutMillis)
            throws JSchException, IOException {
        ChannelExec exec = (ChannelExec) ssh.openChannel("exec");
        exec.setPty(true);
        exec.setPtyType("vt100", 32767, 24, 0, 0);
        exec.setCommand(command);
        JschLineChannel channel = new JschLineChannel(exec, System::nanoTime, Sleeper.THREAD);
        channel.connect(timeoutMillis);
        return channel;
    }

    private static void closeAfterFailure(SqlplusSession session, Session ssh) {
        if (session != null) {
            session.close();
        } else {
            ssh.disconnect();
        }
    }


    /** Output the driver can read: CSV with quoted text, fixed date formats, no page breaks but a header. */
    private void configureOutput(int timeoutMillis) throws SQLException {
        channel.send("set markup csv on delimiter , quote on");
        channel.send("set heading on feedback off pagesize " + PAGE_SIZE + " newpage none numwidth 40 long 1000000 "
                + "sqlblanklines on echo off verify off autocommit on");
        channel.send("alter session set nls_date_format='YYYY-MM-DD HH24:MI:SS' nls_timestamp_format='YYYY-MM-DD HH24:MI:SS.FF9'"
                + " nls_timestamp_tz_format='YYYY-MM-DD HH24:MI:SS.FF9 TZH:TZM' nls_numeric_characters='.,';");
        channel.send("prompt " + SqlplusCommand.END_MARKER);
        List<String> out = channel.readUntil(SqlplusCommand.END_MARKER, TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
        if (!out.contains(SqlplusCommand.END_MARKER)) {
            throw new SQLException("The connection was lost while setting up sqlplus", SqlStates.LOST);
        }
        for (String l : out) {
            if (ORA.matcher(l).find()) {
                throw new SQLException("Could not set up the session: " + l, SqlStates.REJECTED);
            }
        }
    }

    // ---- statements --------------------------------------------------------------------------

    /** Rows per fetch: the fetch size, at most {@link #MAX_FETCH}, and {@link #MAX_FETCH} when none is set. */
    static int rowsPerFetch(int fetchSize) {
        return fetchSize <= 0 ? MAX_FETCH : Math.min(fetchSize, MAX_FETCH);
    }

    /**
     * Starts a statement. Only one runs at a time: this waits (up to {@code waitMillis}, 0 for ever)
     * until the previous one is read to the end or closed.
     */
    Execution begin(SqlText text, int fetchRows, long waitMillis) throws SQLException {
        try {
            if (waitMillis > 0) {
                if (!gate.tryAcquire(waitMillis, TimeUnit.MILLISECONDS)) {
                    throw new java.sql.SQLTimeoutException(
                            "Timed out waiting for the previous statement on this connection", "HYT00");
                }
            } else {
                gate.acquire();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for the connection", SqlStates.LOST, e);
        }
        try {
            if (!isAlive()) {
                throw new SQLException("The connection to sqlplus is closed or lost", closed ? "08003" : SqlStates.LOST);
            }
            channel.discardPending();
            channel.setWindow(rowsPerFetch(fetchRows) + 2);
            Execution e = new Execution(ids.incrementAndGet());
            e.start(text, fetchRows);
            return e;
        } catch (SQLException | RuntimeException e) {
            gate.release();
            throw e;
        }
    }

    /** Runs a command of the driver's own (like {@code commit}) and waits for it. Errors are thrown. */
    void command(String command) throws SQLException {
        Execution e = begin(null, 1, 0);
        try {
            e.run(command);
        } finally {
            e.close();
        }
    }

    /** One statement running in the session, from the moment it is sent until its output is read away. */
    final class Execution implements AutoCloseable {
        private final long id;
        private final String begin;
        private final String end;
        private final String cancelMarker;
        private boolean cancelSent;
        private boolean finished;
        private boolean started;
        private volatile boolean timedOut;
        private boolean released;
        private final ArrayDeque<String> replay = new ArrayDeque<>();

        private Execution(long id) {
            this.id = id;
            this.begin = "ORASSH_BEGIN_" + id;
            this.end = "ORASSH_END_" + id;
            this.cancelMarker = "ORASSH_CANCEL_" + id;
        }

        private void start(SqlText text, int fetchRows) throws SQLException {
            if (text != null) {
                int rows = rowsPerFetch(fetchRows);
                StringBuilder b = new StringBuilder();
                b.append("set arraysize ").append(rows).append('\n');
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
                started = true;
            }
        }

        /** Sends one sqlplus command and reads its output to the end, throwing the first error. */
        private void run(String command) throws SQLException {
            channel.sendRaw("prompt " + begin + "\n" + command + "\nprompt " + end + "\n");
            started = true;
            String line = awaitBegin();
            List<String> out = new ArrayList<>();
            while (line != null) {
                out.add(line);
                line = next();
            }
            throwError(out);
        }

        /** Reads up to the start marker of this statement; the first line after it, or null at the end. */
        String awaitBegin() throws SQLException {
            while (true) {
                String line = take();
                if (line == null) {
                    return null;
                }
                if (line.trim().equals(begin)) {
                    return next();
                }
            }
        }

        /** Lines that {@link #next()} hands out again, before anything else, once the output is read. */
        void replay(List<String> lines) {
            synchronized (this) {
                replay.addAll(lines);
            }
        }

        /** The next line of output; {@code null} when the statement has ended. */
        String next() throws SQLException {
            synchronized (this) {
                if (!replay.isEmpty()) {
                    return replay.poll();
                }
            }
            while (true) {
                String line = take();
                if (line == null) {
                    return null;
                }
                String t = line.trim();
                if (STALE_MARKER.matcher(t).matches() && !t.equals(end) && !t.equals(cancelMarker)) {
                    continue;
                }
                if (t.equals(end)) {
                    boolean wait;
                    synchronized (this) {
                        wait = cancelSent;
                        if (!wait) {
                            finished = true;
                        }
                    }
                    if (!wait) {
                        release();
                        return null;
                    }
                    continue; // the cancel marker follows
                }
                if (t.equals(cancelMarker)) {
                    synchronized (this) {
                        finished = true;
                    }
                    release();
                    return null;
                }
                return line;
            }
        }

        private String take() throws SQLException {
            synchronized (this) {
                if (finished) {
                    return null;
                }
            }
            String line = channel.poll(-1);
            if (line == JschLineChannel.EOF) {
                synchronized (this) {
                    finished = true;
                }
                release();
                throw new SQLException(closed ? "The connection is closed" : "The connection to sqlplus was lost",
                        closed ? "08003" : SqlStates.LOST);
            }
            return line;
        }

        boolean isFinished() {
            synchronized (this) {
                return finished;
            }
        }

        void setTimedOut() { timedOut = true; }

        boolean isTimedOut() { return timedOut; }

        /**
         * Interrupts the statement with Ctrl-C and asks for a marker of its own, because the
         * terminal throws away input that is waiting when Ctrl-C comes. Safe to call from any thread
         * and when the statement is already done.
         */
        void cancel() {
            synchronized (this) {
                if (finished || cancelSent || !started) {
                    return;
                }
                cancelSent = true;
            }
            try {
                channel.sendRaw("\u0003");
                // The terminal drops what arrives in the same breath as Ctrl-C, and sqlplus then
                // throws away the first line it reads: wait a moment, send an empty line to lose, then the marker.
                Sleeper.THREAD.sleep(CANCEL_PAUSE_MILLIS);
                channel.sendRaw("\n");
                channel.sendRaw("prompt " + cancelMarker + "\n");
            } catch (SQLException ignored) {
                // the connection is gone; reading will report it
            }
        }

        /** Throws the first ORA-/SP2- error found among the lines, with its code. */
        void throwError(List<String> lines) throws SQLException {
            for (String l : lines) {
                SQLException e = errorOf(l, timedOut);
                if (e != null) {
                    throw e;
                }
            }
        }

        /** Reads away what is left of the output; cancels first when the statement is not done. */
        void drain() throws SQLException {
            // What has already arrived may hold the end marker: then there is nothing to interrupt.
            String waiting;
            while (!isFinished() && (waiting = channel.poll(System.nanoTime())) != null && waiting != JschLineChannel.EOF) {
                if (waiting.trim().equals(end)) {
                    synchronized (this) {
                        finished = !cancelSent;
                    }
                    if (isFinished()) {
                        release();
                    }
                }
            }
            if (isFinished()) {
                return;
            }
            cancel();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!isFinished()) {
                String line = channel.poll(deadline);
                if (line == null) {
                    // sqlplus does not answer: the session cannot be trusted any more
                    SqlplusSession.this.close();
                    synchronized (this) {
                        finished = true;
                    }
                    release();
                    throw new SQLException("sqlplus did not stop the statement; the connection was closed", SqlStates.LOST);
                }
                if (line == JschLineChannel.EOF) {
                    synchronized (this) {
                        finished = true;
                    }
                    release();
                    return;
                }
                String t = line.trim();
                if (t.equals(cancelMarker)) {
                    synchronized (this) {
                        finished = true;
                    }
                    release();
                }
            }
        }

        private void release() {
            synchronized (this) {
                if (released) {
                    return;
                }
                released = true;
            }
            gate.release();
        }

        /** Ends the statement: cancels it if it is half read, and lets the next statement start. */
        @Override
        public void close() {
            try {
                drain();
            } catch (SQLException ignored) {
                // the session was closed by drain
            } finally {
                release();
            }
        }
    }

    /** The exception for an {@code ORA-} or {@code SP2-} line, or {@code null} if the line is not one. */
    static SQLException errorOf(String line, boolean timedOut) {
        Matcher m = ERROR_LINE.matcher(line.trim());
        if (!m.matches()) {
            return null;
        }
        int code = Integer.parseInt(m.group(2));
        String text = m.group(1) + "-" + m.group(2) + ": " + m.group(3);
        if (code == 1013) {
            return timedOut
                    ? new java.sql.SQLTimeoutException(text, "HYT00", code)
                    : new SQLException(text, "72000", code);
        }
        return new SQLException(text, "ORA".equals(m.group(1)) ? "42000" : "HY000", code);
    }

    // ---- state ---------------------------------------------------------------------------------

    /** True while the SSH session and the sqlplus channel are up. */
    boolean isAlive() {
        return !closed && !channel.hasEnded() && ssh.isConnected() && channel.isOpen();
    }

    /**
     * Runs a trivial query; false when sqlplus does not answer in time. While another statement
     * holds the session the session is judged by its connection alone.
     */
    boolean ping(int timeoutMillis) {
        if (!isAlive()) {
            return false;
        }
        try {
            if (!gate.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS)) {
                return isAlive();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        try {
            channel.discardPending();
            channel.send("select 'ORASSH_' || 'PING' from dual;");
            channel.send("prompt " + SqlplusCommand.END_MARKER);
            List<String> out = channel.readUntil(SqlplusCommand.END_MARKER,
                    TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
            return out.contains("\"ORASSH_PING\"") && out.contains(SqlplusCommand.END_MARKER);
        } catch (SQLException e) {
            return false;
        } finally {
            gate.release();
        }
    }

    boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        channel.abandon();
        try {
            if (channel.isOpen() && !channel.hasEnded()) {
                channel.send("exit");
                channel.waitUntilClosed();
            }
        } catch (SQLException ignored) {
            // already gone
        }
        channel.disconnect();
        ssh.disconnect();
    }
}
