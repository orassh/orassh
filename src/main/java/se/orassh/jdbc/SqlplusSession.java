package se.orassh.jdbc;

import com.jcraft.jsch.AgentIdentityRepository;
import com.jcraft.jsch.AgentProxyException;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.Identity;
import com.jcraft.jsch.IdentityRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.SSHAgentConnector;
import com.jcraft.jsch.Session;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Vector;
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

    static final String SQLSTATE_UNREACHABLE = "08001";
    static final String SQLSTATE_LOST = "08006";
    static final String SQLSTATE_REJECTED = "08004";
    static final String SQLSTATE_AUTH = "28000";

    private static final String TTY_MARKER = "ORASSH_TTY";
    private static final String READY_MARKER = "ORASSH_READY";
    private static final String END_MARKER = "ORASSH_END";
    /** Lines per page: sqlplus repeats the header after this many rows. */
    static final int PAGE_SIZE = 50000;
    /** The most rows fetched at a time, whatever the fetch size says. */
    static final int MAX_FETCH = 500;
    private static final long CANCEL_PAUSE_MILLIS = 300;
    private static final Pattern STALE_MARKER = Pattern.compile("ORASSH_(BEGIN|END|CANCEL)_\\d+");
    private static final String EOF = new String("\u0000eof");
    private static final Pattern ORA = Pattern.compile("\\b(ORA|SP2|TNS)-(\\d{4,5}):.*");
    private static final Pattern ERROR_LINE = Pattern.compile("(ORA|SP2)-(\\d{4,5}): ?(.*)");
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern DATABASE = Pattern.compile("[A-Za-z0-9_.$#-]+");

    private final Session ssh;
    private final ChannelExec channel;
    private final OutputStream toSqlplus;
    private final Object pipe = new Object();
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private int window = 64;
    private final Semaphore gate = new Semaphore(1, true);
    private final AtomicLong ids = new AtomicLong();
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
            if (url.sshAgent()) {
                IdentityRepository agent = agent();
                if (agent != null) {
                    IdentityRepository files = jsch.getIdentityRepository();
                    // A key file named in ssh.keyFile goes first, so many agent keys cannot use up the server's MaxAuthTries.
                    jsch.setIdentityRepository(keyFile != null
                            ? new BothIdentities(files, agent, files)
                            : new BothIdentities(agent, files, files));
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

    /**
     * The ssh-agent at {@code SSH_AUTH_SOCK}, or null if there is none or it cannot be reached
     * (no variable, no socket, or Java older than 16, which lacks Unix domain sockets).
     */
    private static IdentityRepository agent() {
        if (System.getenv("SSH_AUTH_SOCK") == null) {
            return null;
        }
        try {
            SSHAgentConnector connector = new SSHAgentConnector();
            return connector.isAvailable() ? new AgentIdentityRepository(connector) : null;
        } catch (AgentProxyException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * Keys from two repositories, by default the agent's first and then the key files, as OpenSSH
     * offers them. Keys are only ever added to the key files, never to the agent.
     */
    private static final class BothIdentities implements IdentityRepository {
        private final IdentityRepository first;
        private final IdentityRepository second;
        private final IdentityRepository files;

        BothIdentities(IdentityRepository first, IdentityRepository second, IdentityRepository files) {
            this.first = first;
            this.second = second;
            this.files = files;
        }

        @Override public String getName() { return "ssh-agent and key files"; }
        @Override public int getStatus() { return RUNNING; }

        @Override
        public Vector<Identity> getIdentities() {
            Vector<Identity> all = new Vector<>();
            add(all, first);
            add(all, second);
            return all;
        }

        private static void add(Vector<Identity> all, IdentityRepository repository) {
            try {
                all.addAll(repository.getIdentities());
            } catch (RuntimeException e) {
                // The agent went away: the other keys still count.
            }
        }

        @Override public boolean add(byte[] identity) { return files.add(identity); }
        @Override public boolean remove(byte[] blob) { return files.remove(blob); }
        @Override public void removeAll() { files.removeAll(); }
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
            configureOutput(deadline);
            return;
        }
        if (!out.contains(END_MARKER)) {
            throw failedStart(url, out);
        }
        throw loginFailure(url, out);
    }

    /** Output the driver can read: CSV with quoted text, fixed date formats, no page breaks but a header. */
    private void configureOutput(long deadline) throws SQLException {
        send("set markup csv on delimiter , quote on");
        send("set heading on feedback off pagesize " + PAGE_SIZE + " newpage none numwidth 40 long 1000000 "
                + "sqlblanklines on echo off verify off autocommit on");
        send("alter session set nls_date_format='YYYY-MM-DD HH24:MI:SS' nls_timestamp_format='YYYY-MM-DD HH24:MI:SS.FF9'"
                + " nls_timestamp_tz_format='YYYY-MM-DD HH24:MI:SS.FF9 TZH:TZM' nls_numeric_characters='.,';");
        send("prompt " + END_MARKER);
        List<String> out = readUntil(END_MARKER, deadline);
        if (!out.contains(END_MARKER)) {
            throw new SQLException("The connection was lost while setting up sqlplus", SQLSTATE_LOST);
        }
        for (String l : out) {
            if (ORA.matcher(l).find()) {
                throw new SQLException("Could not set up the session: " + l, SQLSTATE_REJECTED);
            }
        }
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

    private void send(String line) throws SQLException {
        sendRaw(line + "\n");
    }

    private void sendRaw(String text) throws SQLException {
        try {
            synchronized (toSqlplus) {
                toSqlplus.write(text.getBytes(StandardCharsets.UTF_8));
                toSqlplus.flush();
            }
        } catch (IOException e) {
            throw new SQLException("The connection to sqlplus was lost: " + e.getMessage(), SQLSTATE_LOST, e);
        }
    }

    /** Called by the reader thread: waits while a whole window of lines is waiting to be read. */
    private void put(String line) throws InterruptedException {
        synchronized (pipe) {
            while (queue.size() >= window && !closed) {
                pipe.wait();
            }
            queue.add(line);
            pipe.notifyAll();
        }
    }

    /**
     * The next line from sqlplus; {@code null} when the deadline passes (a negative deadline waits
     * for ever) and {@link #EOF} when the connection has ended and everything has been read.
     */
    private String poll(long deadlineNanos) throws SQLException {
        synchronized (pipe) {
            while (queue.isEmpty()) {
                if (eof || closed) {
                    return EOF;
                }
                try {
                    if (deadlineNanos < 0) {
                        pipe.wait();
                    } else {
                        long left = deadlineNanos - System.nanoTime();
                        if (left <= 0) {
                            return null;
                        }
                        TimeUnit.NANOSECONDS.timedWait(pipe, left);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while waiting for sqlplus", SQLSTATE_LOST, e);
                }
            }
            String line = queue.poll();
            pipe.notifyAll();
            return line;
        }
    }

    /** How many lines the driver lets sqlplus get ahead of the reader. */
    private void setWindow(int lines) {
        synchronized (pipe) {
            window = Math.max(1, lines);
            pipe.notifyAll();
        }
    }

    private void dropPending() {
        synchronized (pipe) {
            queue.clear();
            pipe.notifyAll();
        }
    }

    /** Reads lines up to and including {@code marker}, or until the stream ends or the deadline passes. */
    private List<String> readUntil(String marker, long deadlineNanos) throws SQLException {
        List<String> out = new ArrayList<>();
        while (true) {
            String line = poll(deadlineNanos);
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

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
            throw new SQLException("Interrupted while waiting for the connection", SQLSTATE_LOST, e);
        }
        try {
            if (!isAlive()) {
                throw new SQLException("The connection to sqlplus is closed or lost", closed ? "08003" : SQLSTATE_LOST);
            }
            dropPending();
            setWindow(rowsPerFetch(fetchRows) + 2);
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
                sendRaw(b.toString());
                started = true;
            }
        }

        /** Sends one sqlplus command and reads its output to the end, throwing the first error. */
        private void run(String command) throws SQLException {
            sendRaw("prompt " + begin + "\n" + command + "\nprompt " + end + "\n");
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
            String line = poll(-1);
            if (line == EOF) {
                synchronized (this) {
                    finished = true;
                }
                release();
                throw new SQLException(closed ? "The connection is closed" : "The connection to sqlplus was lost",
                        closed ? "08003" : SQLSTATE_LOST);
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
                sendRaw("\u0003");
                // The terminal drops what arrives in the same breath as Ctrl-C, and sqlplus then
                // throws away the first line it reads: wait a moment, send an empty line to lose, then the marker.
                sleep(CANCEL_PAUSE_MILLIS);
                sendRaw("\n");
                sendRaw("prompt " + cancelMarker + "\n");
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
            while (!isFinished() && (waiting = poll(System.nanoTime())) != null && waiting != EOF) {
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
                String line = poll(deadline);
                if (line == null) {
                    // sqlplus does not answer: the session cannot be trusted any more
                    SqlplusSession.this.close();
                    synchronized (this) {
                        finished = true;
                    }
                    release();
                    throw new SQLException("sqlplus did not stop the statement; the connection was closed", SQLSTATE_LOST);
                }
                if (line == EOF) {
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

    // ---- state -------------------------------------------------------------------------------

    /** True while the SSH session and the sqlplus channel are up. */
    boolean isAlive() {
        return !closed && !eof && ssh.isConnected() && channel.isConnected() && !channel.isClosed();
    }

    /**
     * Runs a trivial query; false when sqlplus does not answer in time. While another statement
     * holds the session the session is judged by its connection alone.
     */
    boolean ping(int timeoutMillis) {
        if (!isAlive()) {
            return false;
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        try {
            if (!gate.tryAcquire(timeoutMillis, TimeUnit.MILLISECONDS)) {
                return isAlive();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        try {
            dropPending();
            send("select 'ORASSH_' || 'PING' from dual;");
            send("prompt " + END_MARKER);
            List<String> out = readUntil(END_MARKER, deadline);
            return out.contains("\"ORASSH_PING\"") && out.contains(END_MARKER);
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
        synchronized (pipe) {
            pipe.notifyAll();
        }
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
