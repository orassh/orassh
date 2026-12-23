package se.orassh.jdbc;

import com.jcraft.jsch.Identity;
import com.jcraft.jsch.IdentityRepository;

import java.util.Vector;

/**
 * Keys from two repositories, one after the other, as OpenSSH offers them. Keys are only ever
 * added to the key files, never to the agent.
 */
final class CombinedIdentities implements IdentityRepository {

    private final IdentityRepository first;
    private final IdentityRepository second;
    private final IdentityRepository files;

    private CombinedIdentities(IdentityRepository first, IdentityRepository second, IdentityRepository files) {
        this.first = first;
        this.second = second;
        this.files = files;
    }

    /**
     * The repository to offer to the server. Without an agent it is just the key files. A key file
     * named in {@code ssh.keyFile} goes first, so many agent keys cannot use up the server's MaxAuthTries.
     */
    static IdentityRepository choose(IdentityRepository agent, IdentityRepository files, boolean keyFileGiven) {
        if (agent == null) {
            return files;
        }
        return keyFileGiven
                ? new CombinedIdentities(files, agent, files)
                : new CombinedIdentities(agent, files, files);
    }

    @Override public String getName() { return "ssh-agent and key files"; }
    @Override public int getStatus() { return RUNNING; }

    @Override
    public Vector<Identity> getIdentities() {
        Vector<Identity> all = new Vector<>();
        addAll(all, first);
        addAll(all, second);
        return all;
    }

    private static void addAll(Vector<Identity> all, IdentityRepository repository) {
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
