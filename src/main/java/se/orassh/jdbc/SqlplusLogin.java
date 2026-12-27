package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** The login conversation with sqlplus, over any {@link LineChannel}. */
final class SqlplusLogin {

    private final LineChannel channel;
    private final LongSupplier nanoClock;
    private final ConnectionLog log;

    SqlplusLogin(LineChannel channel, LongSupplier nanoClock) {
        this(channel, nanoClock, ConnectionLog.OFF);
    }

    SqlplusLogin(LineChannel channel, LongSupplier nanoClock, ConnectionLog log) {
        this.channel = channel;
        this.nanoClock = nanoClock;
        this.log = log;
    }

    /** Checks what can be checked before anything is opened. */
    static void requireSupported(ConnectionUrl url) throws SQLException {
        String user = url.user();
        if (user == null || user.isEmpty()) {
            throw new SQLException("Database user is missing (use the user property)", SqlStates.AUTH);
        }
        String password = url.password();
        if (!url.osAuthentication() && (password == null || password.isEmpty())) {
            throw new SQLException("Database password is missing (use the password property)", SqlStates.AUTH);
        }
    }

    void run(ConnectionUrl url, String connectString, int timeoutMillis) throws SQLException {
        long deadline = nanoClock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        List<String> before = readUntilTerminal(url, deadline);
        logOutputBeforeTty(before);
        if (!before.contains(SqlplusCommand.TTY_MARKER)) {
            throw failedStart(url, before);
        }
        // stty is done: the terminal does not echo, so the password is never written back.
        channel.send("set linesize 32767 pagesize 0 feedback off heading off trimspool on tab off define off sqlprompt \"\"");
        channel.send("connect " + connectString);
        channel.send("select '" + SqlplusCommand.READY_MARKER.substring(0, 6) + "' || '"
                + SqlplusCommand.READY_MARKER.substring(6) + "' from dual;");
        channel.send("prompt " + SqlplusCommand.END_MARKER);
        List<String> out = channel.readUntil(SqlplusCommand.END_MARKER, remaining(deadline));
        if (out.contains(SqlplusCommand.READY_MARKER) && out.contains(SqlplusCommand.END_MARKER)) {
            switchContainer(url, deadline);
            return;
        }
        if (!out.contains(SqlplusCommand.END_MARKER)) {
            throw failedStart(url, out);
        }
        throw LoginFailures.of(url, out);
    }

    /** For {@code / as sysdba} with a container name: moves the session there, or fails the login. */
    private void switchContainer(ConnectionUrl url, long deadline) throws SQLException {
        String container = url.container();
        if (container == null) {
            return;
        }
        channel.send(ContainerSwitch.command(container));
        channel.send("prompt " + SqlplusCommand.END_MARKER);
        List<String> out = channel.readUntil(SqlplusCommand.END_MARKER, remaining(deadline));
        if (!out.contains(SqlplusCommand.END_MARKER)) {
            throw failedStart(url, out);
        }
        SQLException failure = ContainerSwitch.failureOf(container, out);
        if (failure != null) {
            throw failure;
        }
    }

    private List<String> readUntilTerminal(ConnectionUrl url, long deadline) throws SQLException {
        if (url.sudo() == null) {
            return channel.readUntil(SqlplusCommand.TTY_MARKER, remaining(deadline));
        }
        return new SudoHandshake(channel, url).readUntilTerminal(deadline);
    }

    /** What the host printed before sqlplus started, for example from oraenv: the first clue when login fails. */
    private void logOutputBeforeTty(List<String> before) {
        List<String> output = new java.util.ArrayList<>(before);
        output.remove(SqlplusCommand.TTY_MARKER);
        if (!output.isEmpty()) {
            log.debug(() -> "Output before " + SqlplusCommand.TTY_MARKER + ": " + String.join("\n", output));
        }
    }

    private long remaining(long deadline) {
        return deadline - nanoClock.getAsLong();
    }

    private SQLException failedStart(ConnectionUrl url, List<String> out) {
        if (out.contains(OraenvScript.NO_ORAENV_MARKER)) {
            return new SQLException("oraenv was not found on " + url.host() + " (looked in PATH and /usr/local/bin) "
                    + "for SID " + url.sid() + "; set env.ORACLE_HOME or sqlplus.path", SqlStates.UNREACHABLE);
        }
        if (out.contains(OraenvScript.NO_ORACLE_HOME_MARKER)) {
            return new SQLException("oraenv on " + url.host() + " gave no ORACLE_HOME with bin/sqlplus for SID "
                    + url.sid() + " (is it in /etc/oratab?); set env.ORACLE_HOME or sqlplus.path",
                    SqlStates.UNREACHABLE);
        }
        String text = String.join(" ", out).trim();
        String detail = text.isEmpty() ? "" : ": " + text;
        int exit = channel.exitStatus();
        if (exit == 127 || exit == 126 || text.contains("not found") || text.contains("No such file")
                || text.contains("command not found")) {
            return new SQLException("sqlplus was not found on " + url.host() + " (looked for "
                    + url.sqlplusPath() + "); set env.ORACLE_HOME or sqlplus.path" + detail,
                    SqlStates.UNREACHABLE);
        }
        if (!channel.timedOut()) {
            return new SQLException("The connection to " + url.host() + " was lost while logging in" + detail,
                    SqlStates.LOST);
        }
        return new SQLException("Timed out waiting for sqlplus on " + url.host() + detail, SqlStates.UNREACHABLE);
    }
}
