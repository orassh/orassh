package se.orassh.jdbc;

import com.jcraft.jsch.IdentityRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;

import java.io.File;
import java.sql.SQLException;
import java.util.function.Supplier;

/** Opens the SSH session: keys, known hosts, host key policy and authentication. */
final class SshConnector {

    private final String userHome;
    private final Supplier<IdentityRepository> agent;

    /** @param userHome where {@code .ssh} is looked for; a parameter so tests need not touch the real one */
    SshConnector(String userHome) {
        this(userHome, () -> SshAgent.connect(System.getenv("SSH_AUTH_SOCK")));
    }

    /** @param agent the ssh-agent's keys, or null from the supplier if there is no reachable agent */
    SshConnector(String userHome, Supplier<IdentityRepository> agent) {
        this.userHome = userHome;
        this.agent = agent;
    }

    Session open(ConnectionUrl url, int timeoutMillis) throws SQLException {
        return open(url, timeoutMillis, ConnectionLog.OFF);
    }

    Session open(ConnectionUrl url, int timeoutMillis, ConnectionLog log) throws SQLException {
        try {
            JSch jsch = prepare(url);
            jsch.setInstanceLogger(new JschLogBridge(log, method -> log.info(() -> "SSH login with " + method)));
            Session session = jsch.getSession(url.sshUser(), url.host(), url.port());
            configure(session, url);
            connect(session, url, timeoutMillis);
            return session;
        } catch (JSchException e) {
            throw new SQLException("Could not set up SSH to " + url.host() + ": " + e.getMessage(),
                    SqlStates.UNREACHABLE, e);
        }
    }

    /** A JSch with the keys to offer, in order, and the known hosts. */
    JSch prepare(ConnectionUrl url) throws SQLException, JSchException {
        JSch jsch = new JSch();
        addKeys(jsch, url);
        addAgent(jsch, url);
        addKnownHosts(jsch);
        return jsch;
    }

    private void addAgent(JSch jsch, ConnectionUrl url) {
        if (url.sshAgent()) {
            jsch.setIdentityRepository(CombinedIdentities.choose(
                    agent.get(), jsch.getIdentityRepository(), url.sshKeyFile() != null));
        }
    }

    private void addKeys(JSch jsch, ConnectionUrl url) throws SQLException {
        String keyFile = url.sshKeyFile();
        if (keyFile != null) {
            if (!new File(keyFile).isFile()) {
                throw new SQLException("SSH key file not found: " + keyFile, SqlStates.AUTH);
            }
            addKey(jsch, keyFile, url.sshKeyPassphrase());
            return;
        }
        for (String name : new String[] {"id_ed25519", "id_rsa"}) {
            File f = new File(userHome, ".ssh/" + name);
            if (f.isFile()) {
                addKey(jsch, f.getPath(), url.sshKeyPassphrase());
            }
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
            throw new SQLException("Cannot use SSH key " + file + ": " + e.getMessage(), SqlStates.AUTH, e);
        }
    }

    private void addKnownHosts(JSch jsch) throws JSchException {
        File knownHosts = new File(userHome, ".ssh/known_hosts");
        if (knownHosts.isFile()) {
            jsch.setKnownHosts(knownHosts.getPath());
        }
    }

    private static void configure(Session session, ConnectionUrl url) throws JSchException {
        session.setConfig("StrictHostKeyChecking", url.sshStrictHostKey());
        session.setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password");
        if (url.sshPassword() != null) {
            session.setPassword(url.sshPassword());
        }
        session.setServerAliveInterval(30_000);
    }

    private static void connect(Session session, ConnectionUrl url, int timeoutMillis) throws SQLException {
        try {
            session.connect(timeoutMillis);
        } catch (JSchException e) {
            session.disconnect();
            throw failure(url, e);
        }
    }

    /** Turns a failed SSH connect into an exception that says whether it is the host or the login. */
    static SQLException failure(ConnectionUrl url, JSchException e) {
        String m = String.valueOf(e.getMessage());
        String where = url.host() + ":" + url.port();
        if (m.startsWith("Auth fail") || m.startsWith("Auth cancel") || m.contains("USERAUTH fail")) {
            return new SQLException("SSH login to " + where + " as " + url.sshUser()
                    + " was rejected (wrong key or password): " + m, SqlStates.AUTH, e);
        }
        if (m.contains("HostKey")) {
            return new SQLException("SSH host key for " + where + " is not trusted: " + m
                    + ". Add the host to ~/.ssh/known_hosts or set ssh.strictHostKey=no", SqlStates.UNREACHABLE, e);
        }
        return new SQLException("Cannot reach " + where + " over SSH: " + m, SqlStates.UNREACHABLE, e);
    }
}
