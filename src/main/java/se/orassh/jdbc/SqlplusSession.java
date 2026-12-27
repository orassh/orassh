package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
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
    private static final Pattern ORA = Pattern.compile("\\b(ORA|SP2|TNS)-(\\d{4,5}):.*");
    private static final Pattern ERROR_LINE = Pattern.compile("(ORA|SP2)-(\\d{4,5}): ?(.*)");

    private final Session ssh;
    private final JschLineChannel channel;
    /** What statements talk to: the channel itself, or the channel with its lines traced. */
    private final LineChannel lines;
    private final ConnectionLog log;
    private final StatementQueue queue = new StatementQueue();
    private final RowSpools spools;
    private final AtomicLong ids = new AtomicLong();
    /** Unguessable per session, so that data in a result cannot pose as a marker. */
    private final String nonce = Nonce.next();
    private final Execution.Host host = new Execution.Host() {
        @Override public void statementDone() { queue.release(); }
        @Override public void abandonSession() { close(); }
        @Override public boolean isSessionClosed() { return closed; }
    };
    private volatile boolean closed;

    private SqlplusSession(Session ssh, JschLineChannel channel, ConnectionLog log) {
        this.ssh = ssh;
        this.channel = channel;
        this.log = log;
        this.spools = RowSpools.standard();
        this.lines = log.enabled(LogLevel.TRACE) ? new LoggingLineChannel(channel, log) : channel;
    }

    static SqlplusSession open(ConnectionUrl url, int timeoutMillis) throws SQLException {
        return open(url, timeoutMillis, ConnectionLog.OFF);
    }

    static SqlplusSession open(ConnectionUrl url, int timeoutMillis, ConnectionLog log) throws SQLException {
        SqlplusLogin.requireSupported(url);
        String connectString = SqlplusCommand.connectString(url, url.user(), url.password());
        String command = SqlplusCommand.remoteCommand(url);
        log.debug(() -> "Shell command: " + command);

        Session ssh = new SshConnector(System.getProperty("user.home")).open(url, timeoutMillis, log);
        SqlplusSession session = null;
        try {
            JschLineChannel channel = startSqlplus(ssh, command, timeoutMillis);
            session = new SqlplusSession(ssh, channel, log);
            new SqlplusLogin(session.lines, System::nanoTime, log).run(url, connectString, timeoutMillis);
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
            session.shutDown();
        } else {
            ssh.disconnect();
        }
    }


    /** Output the driver can read: CSV with quoted text, fixed date formats, no page breaks but a header. */
    private void configureOutput(int timeoutMillis) throws SQLException {
        LineChannel channel = lines;
        channel.send("set markup csv on delimiter , quote on");
        channel.send("set heading on feedback off pagesize " + PAGE_SIZE + " newpage none numwidth 40 long 1000000 "
                + "sqlblanklines on echo off verify off autocommit on");
        channel.send("alter session set nls_date_format='YYYY-MM-DD HH24:MI:SS' nls_timestamp_format='YYYY-MM-DD HH24:MI:SS.FF9'"
                + " nls_timestamp_tz_format='YYYY-MM-DD HH24:MI:SS.FF9 TZH:TZM' nls_numeric_characters='.,';");
        // after the statements above, which end with a semicolon: every statement is sent with "/" from here on
        channel.send("set sqlterminator off blockterminator off sqlprefix " + SqlText.SQLPREFIX);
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

    /** A place in the queue for the next statement; gives up after {@code timeoutMillis} (0 waits for ever). */
    StatementQueue.Wait newWait(long timeoutMillis) {
        return queue.newWait(timeoutMillis);
    }

    /** Tells the queue that a half-read result keeps the session, so a waiting statement may ask it to read ahead. */
    void holding(StatementQueue.Holder holder) {
        queue.holding(holder);
    }

    RowSpools spools() {
        return spools;
    }

    Execution begin(SqlText text, int fetchRows, long waitMillis) throws SQLException {
        return begin(text, fetchRows, queue.newWait(waitMillis));
    }

    /**
     * Starts a statement. Only one runs at a time, in the order they asked: this waits until the
     * statement before is read to the end or closed, or until {@code wait} is cancelled or times out.
     */
    Execution begin(SqlText text, int fetchRows, StatementQueue.Wait wait) throws SQLException {
        queue.acquire(wait);
        try {
            if (!isAlive()) {
                throw new SQLException("The connection to sqlplus is closed or lost", closed ? "08003" : SqlStates.LOST);
            }
            lines.discardPending();
            lines.setWindow(rowsPerFetch(fetchRows) + 2);
            Execution e = new Execution(nonce + "_" + ids.incrementAndGet(), lines, host, System::nanoTime,
                    Sleeper.THREAD, log);
            if (text != null) {
                log.debug(() -> "SQL: " + text.sql);
            }
            e.start(text, rowsPerFetch(fetchRows));
            return e;
        } catch (SQLException | RuntimeException e) {
            queue.release();
            throw e;
        }
    }

    /** Runs a command of the driver's own (like {@code commit}) and waits for it. Errors are thrown. */
    void command(String command) throws SQLException {
        log.debug(() -> "SQL: " + command);
        Execution e = begin(null, 1, 0);
        try {
            e.run(command);
        } finally {
            e.close();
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
            queue.acquire(queue.newPatientWait(timeoutMillis));
        } catch (java.sql.SQLTimeoutException busy) {
            return isAlive();
        } catch (SQLException e) {
            return false;
        }
        try {
            channel.discardPending();
            channel.send("select 'ORASSH_' || 'PING' from dual\n/");
            channel.send("prompt " + SqlplusCommand.END_MARKER);
            List<String> out = channel.readUntil(SqlplusCommand.END_MARKER,
                    TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
            return out.contains("\"ORASSH_PING\"") && out.contains(SqlplusCommand.END_MARKER);
        } catch (SQLException e) {
            return false;
        } finally {
            queue.release();
        }
    }

    boolean isClosed() {
        return closed;
    }

    ConnectionLog log() {
        return log;
    }

    @Override
    public void close() {
        if (shutDown()) {
            log.info(() -> "Closed");
            log.close();
        }
    }

    /** Ends the session; false if it was already over. The log stays open, for the error that follows a failed login. */
    private boolean shutDown() {
        if (closed) {
            return false;
        }
        closed = true;
        queue.close();
        spools.closeAll();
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
        return true;
    }
}
