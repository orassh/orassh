package se.orassh.jdbc;

import com.jcraft.jsch.AgentIdentityRepository;
import com.jcraft.jsch.AgentProxyException;
import com.jcraft.jsch.IdentityRepository;
import com.jcraft.jsch.SSHAgentConnector;

/** Reaches the ssh-agent that {@code SSH_AUTH_SOCK} points at. */
final class SshAgent {

    private SshAgent() {
    }

    /**
     * The agent's keys, or null if there is none or it cannot be reached (no socket, or Java
     * older than 16, which lacks Unix domain sockets).
     *
     * @param authSock the value of {@code SSH_AUTH_SOCK}, or null; a parameter so tests need not touch the environment
     */
    static IdentityRepository connect(String authSock) {
        if (authSock == null) {
            return null;
        }
        try {
            SSHAgentConnector connector = new SSHAgentConnector();
            return connector.isAvailable() ? new AgentIdentityRepository(connector) : null;
        } catch (AgentProxyException | RuntimeException | LinkageError e) {
            return null;
        }
    }
}
