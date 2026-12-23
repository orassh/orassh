package se.orassh.jdbc;

import com.jcraft.jsch.Identity;
import com.jcraft.jsch.IdentityRepository;
import com.jcraft.jsch.JSch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Vector;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Which keys are offered, and in which order, without a network or an agent process. */
class SshConnectorTest {

    @TempDir
    Path home;

    @Test
    void agentKeysAreOffered() throws Exception {
        assertEquals(List.of("agent-key"), offered("jdbc:orassh://me@h/X", repository("agent-key")));
    }

    @Test
    void sshAgentNoIgnoresTheAgent() throws Exception {
        List<String> names = offered("jdbc:orassh://me@h/X?ssh.agent=no", repository("agent-key"));

        assertEquals(List.of(), names);
    }

    @Test
    void anAgentThatIsNotThereIsIgnored() throws Exception {
        List<String> names = offered("jdbc:orassh://me@h/X", null);

        assertEquals(List.of(), names);
    }

    @Test
    void choosePutsNamedKeyFileBeforeAgent() {
        IdentityRepository agent = repository("agent-key");
        IdentityRepository files = repository("file-key");

        assertEquals(List.of("file-key", "agent-key"), names(CombinedIdentities.choose(agent, files, true)));
        assertEquals(List.of("agent-key", "file-key"), names(CombinedIdentities.choose(agent, files, false)));
    }

    @Test
    void chooseWithoutAgentIsTheKeyFiles() {
        IdentityRepository files = repository("file-key");

        assertSame(files, CombinedIdentities.choose(null, files, false));
    }

    @Test
    void anAgentThatFailsLeavesTheKeyFiles() {
        IdentityRepository broken = new FakeRepository(null) {
            @Override public Vector<Identity> getIdentities() { throw new IllegalStateException("gone"); }
        };

        assertEquals(List.of("file-key"), names(CombinedIdentities.choose(broken, repository("file-key"), false)));
    }

    @Test
    void invalidSshAgentValueIsRejected() {
        assertThrows(java.sql.SQLException.class,
                () -> ConnectionUrl.parse("jdbc:orassh://me@h/X?ssh.agent=true", withDbUser()));
    }

    private List<String> offered(String url, IdentityRepository agent) throws Exception {
        ConnectionUrl parsed = ConnectionUrl.parse(url, withDbUser());
        JSch jsch = new SshConnector(home.toString(), () -> agent).prepare(parsed);
        return names(jsch.getIdentityRepository());
    }

    private static Properties withDbUser() {
        Properties info = new Properties();
        info.setProperty("user", "system");
        info.setProperty("password", "x");
        return info;
    }

    private static List<String> names(IdentityRepository repository) {
        return repository.getIdentities().stream().map(Identity::getName).collect(Collectors.toList());
    }

    private static IdentityRepository repository(String keyName) {
        return new FakeRepository(keyName);
    }

    private static class FakeRepository implements IdentityRepository {
        private final String keyName;

        FakeRepository(String keyName) {
            this.keyName = keyName;
        }

        @Override public String getName() { return "fake"; }
        @Override public int getStatus() { return RUNNING; }

        @Override
        public Vector<Identity> getIdentities() {
            Vector<Identity> all = new Vector<>();
            if (keyName != null) {
                all.add((Identity) Proxy.newProxyInstance(Identity.class.getClassLoader(),
                        new Class<?>[] {Identity.class}, (proxy, method, args) ->
                                method.getName().equals("getName") ? keyName : null));
            }
            return all;
        }

        @Override public boolean add(byte[] identity) { return false; }
        @Override public boolean remove(byte[] blob) { return false; }
        @Override public void removeAll() { }
    }
}
