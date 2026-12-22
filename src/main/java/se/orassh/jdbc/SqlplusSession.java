package se.orassh.jdbc;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An SSH session with {@code sqlplus} running in a pseudo-terminal, logged in to the database.
 * The terminal (not a plain exec channel) lets a later step interrupt a running query with Ctrl-C.
 */
final class SqlplusSession implements AutoCloseable {

    static final String SQLSTATE_UNREACHABLE = "08001";
    static final String SQLSTATE_LOST = "08006";
    static final String SQLSTATE_REJECTED = "08004";
    static final String SQLSTATE_AUTH = "28000";

    private static final String TTY_MARKER = "ORASSH_TTY";
    private static final String READY_MARKER = "ORASSH_READY";
    private static final String END_MARKER = "ORASSH_END";
    private static final String EOF = new String("\u0000eof");
    private static final Pattern ORA = Pattern.compile("\\b(ORA|SP2|TNS)-(\\d{4,5}):.*");
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern DATABASE = Pattern.compile("[A-Za-z0-9_.$#-]+");

    private final Session ssh;
    private final ChannelExec channel;
    private final OutputStream toSqlplus;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private volatile boolean closed;
    private volatile boolean eof;

    private SqlplusSession(Session ssh, ChannelExec channel) throws IOException {
        this.ssh = ssh;
        this.channel = channel;
        this.toSqlplus = channel.getOutputStream();
    }

    static SqlplusSession open(ConnectionUrl url, int timeoutMillis) throws SQLException {
        String user = url.user();
        String password = url.password();
        if (user == null || user.isEmpty()) {
            throw new SQLException("Database user is missing (use the user property)", SQLSTATE_AUTH);
        }
        if (url.sudo() != null) {
            throw new SQLException("The sudo property is not supported for login yet", SQLSTATE_UNREACHABLE);
        }
        if (!url.osAuthentication() && (password == null || password.isEmpty())) {
            throw new SQLException("Database password is missing (use the password property)", SQLSTATE_AUTH);
        }
        String connectString = connectString(url, user, password);
        String command = remoteCommand(url);

        Session ssh = openSsh(url, timeoutMillis);
        SqlplusSession s = null;
        try {
            ChannelExec channel = (ChannelExec) ssh.openChannel("exec");
            channel.setPty(true);
            channel.setPtyType("vt100", 32767, 24, 0, 0);
            channel.setCommand(command);
            s = new SqlplusSession(ssh, channel);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(channel.getInputStream(), StandardCharsets.UTF_8));
            channel.connect(timeoutMillis);
            s.startReader(reader);
            s.login(url, connectString, timeoutMillis);
            return s;
        } catch (JSchException | IOException e) {
            if (s != null) {
                s.close();
            } else {
                ssh.disconnect();
            }
            throw new SQLException("Could not start sqlplus on " + url.host() + ": " + e.getMessage(),
                    SQLSTATE_UNREACHABLE, e);
        } catch (SQLException | RuntimeException e) {
            if (s != null) {
                s.close();
            } else {
                ssh.disconnect();
            }
            throw e;
        }
    }

    // ---- SSH -------------------------------------------------------------------------------

    private static Session openSsh(ConnectionUrl url, int timeoutMillis) throws SQLException {
        JSch jsch = new JSch();
        try {
            String keyFile = url.sshKeyFile();
            if (keyFile != null) {
                if (!new File(keyFile).isFile()) {
                    throw new SQLException("SSH key file not found: " + keyFile, SQLSTATE_AUTH);
                }
                addKey(jsch, keyFile, url.sshKeyPassphrase());
            } else {
                String home = System.getProperty("user.home");
                for (String name : new String[] {"id_ed25519", "id_rsa"}) {
                    File f = new File(home, ".ssh/" + name);
                    if (f.isFile()) {
                        addKey(jsch, f.getPath(), url.sshKeyPassphrase());
                    }
                }
            }
            File knownHosts = new File(System.getProperty("user.home"), ".ssh/known_hosts");
            if (knownHosts.isFile()) {
                jsch.setKnownHosts(knownHosts.getPath());
            }
            Session session = jsch.getSession(url.sshUser(), url.host(), url.port());
            session.setConfig("StrictHostKeyChecking", url.sshStrictHostKey());
            session.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password");
            if (url.sshPassword() != null) {
                session.setPassword(url.sshPassword());
            }
            session.setServerAliveInterval(30_000);
            try {
                session.connect(timeoutMillis);
            } catch (JSchException e) {
                session.disconnect();
                throw ssh(url, e);
            }
            return session;
        } catch (JSchException e) {
            throw new SQLException("Could not set up SSH to " + url.host() + ": " + e.getMessage(),
                    SQLSTATE_UNREACHABLE, e);
        }
    }

    private static void addKey(JSch jsch, String file, String passphrase) throws SQLException {
        try {
            if (passphrase == null) {
                jsch.addIdentity(file);
            } else {
                jsch.addIdentity(file, passphrase);
            }
        } catch (JSchException e) {
            throw new SQLException("Cannot use SSH key " + file + ": " + e.getMessage(), SQLSTATE_AUTH, e);
        }
    }

    /** Turns a failed SSH connect into an exception that says whether it is the host or the login. */
    static SQLException ssh(ConnectionUrl url, JSchException e) {
        String m = String.valueOf(e.getMessage());
        String where = url.host() + ":" + url.port();
        if (m.startsWith("Auth fail") || m.startsWith("Auth cancel") || m.contains("USERAUTH fail")) {
            return new SQLException("SSH login to " + where + " as " + url.sshUser()
                    + " was rejected (wrong key or password): " + m, SQLSTATE_AUTH, e);
        }
        if (m.contains("HostKey")) {
            return new SQLException("SSH host key for " + where + " is not trusted: " + m
                    + ". Add the host to ~/.ssh/known_hosts or set ssh.strictHostKey=no", SQLSTATE_UNREACHABLE, e);
        }
        return new SQLException("Cannot reach " + where + " over SSH: " + m, SQLSTATE_UNREACHABLE, e);
    }

    // ---- command and login -------------------------------------------------------------------

    static String connectString(ConnectionUrl url, String user, String password) throws SQLException {
        if (url.osAuthentication()) {
            return "/ as sysdba";
        }
        if (!user.matches("[^\\s\"/@]+")) {
            throw new SQLException("Database user must not contain spaces, quotes, / or @", SQLSTATE_AUTH);
        }
        if (password.matches(".*[\"\\r\\n\\u0000].*")) {
            throw new SQLException("Database password must not contain double quotes or line breaks", SQLSTATE_AUTH);
        }
        String db = url.service();
        if (!DATABASE.matcher(db).matches()) {
            throw new SQLException("Database name has characters that sqlplus cannot take: " + db,
                    SQLSTATE_UNREACHABLE);
        }
        String target = url.dbType() == ConnectionUrl.DbType.TNS ? db : "//localhost/" + db;
        return user + "/\"" + password + "\"@" + target + (url.sysdba() ? " as sysdba" : "");
    }

    static String remoteCommand(ConnectionUrl url) throws SQLException {
        StringBuilder c = new StringBuilder("stty -echo; ");
        for (Map.Entry<String, String> e : url.env().entrySet()) {
            if (!ENV_NAME.matcher(e.getKey()).matches()) {
                throw new SQLException("Bad environment variable name: env." + e.getKey(), SQLSTATE_UNREACHABLE);
            }
            c.append("export ").append(e.getKey()).append('=').append(quote(e.getValue())).append("; ");
        }
        if (url.sid() != null) {
            if (!url.env().containsKey("ORACLE_SID")) {
                c.append("export ORACLE_SID=").append(quote(url.sid())).append("; ");
            }
        }
        c.append("echo ").append(TTY_MARKER).append("; exec ").append(quote(url.sqlplusPath()))
                .append(" -L -S /nolog");
        return c.toString();
    }

    static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private void login(ConnectionUrl url, String connectString, int timeoutMillis) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        List<String> before = readUntil(TTY_MARKER, deadline);
        if (!before.contains(TTY_MARKER)) {
            throw failedStart(url, before);
        }
        // stty is done: the terminal does not echo, so the password is never written back.
        send("set linesize 32767 pagesize 0 feedback off heading off trimspool on tab off define off sqlprompt \"\"");
        send("connect " + connectString);
        send("select '" + READY_MARKER.substring(0, 6) + "' || '" + READY_MARKER.substring(6) + "' from dual;");
        send("prompt " + END_MARKER);
        List<String> out = readUntil(END_MARKER, deadline);
        if (out.contains(READY_MARKER) && out.contains(END_MARKER)) {
            return;
        }
        if (!out.contains(END_MARKER)) {
            throw failedStart(url, out);
        }
        throw loginFailure(url, out);
    }

    private SQLException failedStart(ConnectionUrl url, List<String> out) {
        String text = String.join(" ", out).trim();
        int exit = exitStatus();
        if (exit == 127 || exit == 126 || text.contains("not found") || text.contains("No such file")
                || text.contains("command not found")) {
            return new SQLException("sqlplus was not found on " + url.host() + " (looked for "
                    + url.sqlplusPath() + "); set sqlplus.path or env.ORACLE_HOME / PATH on the host"
                    + (text.isEmpty() ? "" : ": " + text), SQLSTATE_UNREACHABLE);
        }
        if (!timedOut) {
            return new SQLException("The connection to " + url.host() + " was lost while logging in"
                    + (text.isEmpty() ? "" : ": " + text), SQLSTATE_LOST);
        }
        return new SQLException("Timed out waiting for sqlplus on " + url.host()
                + (text.isEmpty() ? "" : ": " + text), SQLSTATE_UNREACHABLE);
    }

    private int exitStatus() {
        for (int i = 0; i < 20 && !channel.isClosed(); i++) {
            sleep(50);
        }
        return channel.getExitStatus();
    }

    /** Maps the first ORA-/SP2-/TNS- line of a failed login to an exception. */
    static SQLException loginFailure(ConnectionUrl url, List<String> out) {
        String first = null;
        for (String l : out) {
            Matcher m = ORA.matcher(l);
            if (m.find()) {
                first = l.trim();
                break;
            }
        }
        if (first == null) {
            return new SQLException("Database login failed: " + String.join(" ", out).trim(), SQLSTATE_REJECTED);
        }
        String code = first.substring(0, first.indexOf(':'));
        String message = "Database login as " + url.user() + " failed: " + first;
        switch (code) {
            case "ORA-01017": // invalid username/password
            case "ORA-01005": // null password
            case "ORA-28000": // account locked
            case "ORA-28001": // password expired
            case "ORA-28002":
            case "ORA-28009":
            case "ORA-01045": // lacks CREATE SESSION
                return new SQLException(message, SQLSTATE_AUTH, Integer.parseInt(code.substring(4)));
            case "ORA-01033": // initialization or shutdown in progress
            case "ORA-01034": // not available
            case "ORA-01089":
            case "ORA-01109": // database not open
            case "ORA-27101": // shared memory realm does not exist
            case "ORA-12154": // cannot resolve identifier
            case "ORA-12514": // listener does not know the service
            case "ORA-12505":
            case "ORA-12528":
            case "ORA-12541": // no listener
            case "ORA-12543":
            case "ORA-12545":
                return new SQLException("Database is not available: " + first, SQLSTATE_UNREACHABLE,
                        Integer.parseInt(code.substring(4)));
            default:
                return new SQLException(message, SQLSTATE_REJECTED, Integer.parseInt(code.substring(4)));
        }
    }

    // ---- terminal I/O ------------------------------------------------------------------------

    private volatile boolean timedOut;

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

    private void send(String line) throws SQLException {
        try {
            toSqlplus.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            toSqlplus.flush();
        } catch (IOException e) {
            throw new SQLException("The connection to sqlplus was lost: " + e.getMessage(), SQLSTATE_LOST, e);
        }
    }

    /** Reads lines up to and including {@code marker}, or until the stream ends or the deadline passes. */
    private List<String> readUntil(String marker, long deadlineNanos) throws SQLException {
        List<String> out = new ArrayList<>();
        while (true) {
            long left = deadlineNanos - System.nanoTime();
            String line;
            try {
                line = left <= 0 ? null : lines.poll(left, TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted while waiting for sqlplus", SQLSTATE_LOST, e);
            }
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

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- state -------------------------------------------------------------------------------

    /** True while the SSH session and the sqlplus channel are up. */
    boolean isAlive() {
        return !closed && !eof && ssh.isConnected() && channel.isConnected() && !channel.isClosed();
    }

    /** Runs a trivial query; false when sqlplus does not answer in time. */
    boolean ping(int timeoutMillis) {
        if (!isAlive()) {
            return false;
        }
        try {
            lines.clear();
            send("select 'ORASSH_' || 'PING' from dual;");
            send("prompt " + END_MARKER);
            List<String> out = readUntil(END_MARKER, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
            return out.contains("ORASSH_PING") && out.contains(END_MARKER);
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
            if (channel.isConnected() && !eof) {
                send("exit");
                for (int i = 0; i < 20 && !channel.isClosed(); i++) {
                    sleep(50);
                }
            }
        } catch (SQLException ignored) {
            // already gone
        }
        channel.disconnect();
        ssh.disconnect();
    }
}
