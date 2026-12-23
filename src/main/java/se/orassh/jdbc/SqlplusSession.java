package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.io.IOException;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;

/**
 * An SSH session with {@code sqlplus} running in a pseudo-terminal, logged in to the database.
 * The terminal (not a plain exec channel) lets a later step interrupt a running query with Ctrl-C.
 */
final class SqlplusSession implements AutoCloseable {

    private final Session ssh;
    private final JschLineChannel channel;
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

    /** True while the SSH session and the sqlplus channel are up. */
    boolean isAlive() {
        return !closed && !channel.hasEnded() && ssh.isConnected() && channel.isOpen();
    }

    /** Runs a trivial query; false when sqlplus does not answer in time. */
    boolean ping(int timeoutMillis) {
        if (!isAlive()) {
            return false;
        }
        try {
            channel.discardPending();
            channel.send("select 'ORASSH_' || 'PING' from dual;");
            channel.send("prompt " + SqlplusCommand.END_MARKER);
            java.util.List<String> out = channel.readUntil(SqlplusCommand.END_MARKER,
                    TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
            return out.contains("ORASSH_PING") && out.contains(SqlplusCommand.END_MARKER);
        } catch (SQLException e) {
            return false;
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
