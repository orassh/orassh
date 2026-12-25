package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Logging in with the keys of an ssh-agent. The driver reads SSH_AUTH_SOCK from the environment of the
 * JVM, so every login runs in a child JVM (same class path) with its own agent socket and an empty
 * home directory: no key files can be found, only the agent can log in.
 */
class AgentLoginE2E {

    private static final String DB_USER = "ORASSH_AGENT_E2E";
    private static final String DB_PASSWORD = "Pw-agent-e2e-1";
    private static final String SERVICE = "FREEPDB1";

    private static TestEnvironment env;
    private static Path dir;
    private static Path emptyHome;
    private static Path keyFile;
    private static Process agentWithKey;
    private static Process agentWithoutKey;
    private static String socketWithKey;
    private static String socketWithoutKey;

    @BeforeAll
    static void start() throws Exception {
        env = TestEnvironment.get();
        dir = Files.createTempDirectory("orassh-agent-e2e");
        emptyHome = Files.createDirectory(dir.resolve("home"));
        keyFile = dir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        keyFile.toFile().setWritable(false, false);
        keyFile.toFile().setWritable(true, true);

        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\";\n"
                + "grant create session to " + DB_USER + ";\n");
        assertTrue(!out.contains("ORA-"), "could not create the test user: " + out);

        socketWithKey = dir.resolve("with-key.sock").toString();
        agentWithKey = startAgent(socketWithKey);
        // SSH_AUTH_SOCK must be set for ssh-add itself.
        ProcessBuilder pb = new ProcessBuilder("ssh-add", keyFile.toString()).redirectErrorStream(true);
        pb.environment().put("SSH_AUTH_SOCK", socketWithKey);
        Process p = pb.start();
        String added = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0, "ssh-add failed: " + added);

        socketWithoutKey = dir.resolve("no-key.sock").toString();
        agentWithoutKey = startAgent(socketWithoutKey);
    }

    @AfterAll
    static void stop() throws IOException {
        if (agentWithKey != null) {
            agentWithKey.destroyForcibly();
        }
        if (agentWithoutKey != null) {
            agentWithoutKey.destroyForcibly();
        }
        if (dir != null) {
            try (var files = Files.walk(dir)) {
                for (Path f : (Iterable<Path>) files.sorted((a, b) -> b.compareTo(a))::iterator) {
                    Files.deleteIfExists(f);
                }
            }
        }
    }

    private static Process startAgent(String socket) throws Exception {
        Process p = new ProcessBuilder("ssh-agent", "-D", "-a", socket)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!new File(socket).exists() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(new File(socket).exists(), "ssh-agent did not create " + socket);
        return p;
    }

    /** The result of one login attempt in a child JVM. */
    private static final class Result {
        private final boolean ok;
        private final String text;

        Result(boolean ok, String text) {
            this.ok = ok;
            this.text = text;
        }

        boolean ok() { return ok; }

        String text() { return text; }
    }

    private static Result login(String socket, String keyFileProperty, String agentProperty) throws Exception {
        String url = "jdbc:orassh://" + env.user + "@" + env.sshHost + ":" + env.sshPort + "|" + env.sid + "/" + SERVICE;
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder pb = new ProcessBuilder(java, "-Duser.home=" + emptyHome,
                "-cp", System.getProperty("java.class.path"), Client.class.getName(),
                url, keyFileProperty == null ? "-" : keyFileProperty, agentProperty == null ? "-" : agentProperty)
                .redirectErrorStream(true);
        pb.environment().remove("SSH_AUTH_SOCK");
        if (socket != null) {
            pb.environment().put("SSH_AUTH_SOCK", socket);
        }
        Process p = pb.start();
        p.getOutputStream().close();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(2, TimeUnit.MINUTES), "the login did not finish");
        String last = out.lines().filter(l -> l.startsWith("OK ") || l.startsWith("FAIL ")).reduce((a, b) -> b).orElse(out);
        return new Result(last.startsWith("OK "), last);
    }

    /** Runs in the child JVM: connects and prints one line, OK or FAIL with the SQLState. */
    public static final class Client {
        public static void main(String[] a) {
            Properties p = new Properties();
            p.setProperty("user", DB_USER);
            p.setProperty("password", DB_PASSWORD);
            p.setProperty("ssh.strictHostKey", "no");
            if (!a[1].equals("-")) {
                p.setProperty("ssh.keyFile", a[1]);
            }
            if (!a[2].equals("-")) {
                p.setProperty("ssh.agent", a[2]);
            }
            try (Connection c = DriverManager.getConnection(a[0], p);
                 ResultSet r = c.createStatement().executeQuery("select user from dual")) {
                r.next();
                System.out.println("OK " + r.getString(1));
            } catch (SQLException e) {
                System.out.println("FAIL " + e.getSQLState() + " " + e.getMessage());
            }
            System.exit(0);
        }
    }

    @Test
    void agentKeyAloneLogsInWhenThereAreNoKeyFiles() throws Exception {
        Result r = login(socketWithKey, null, null);
        assertTrue(r.ok(), r.text());
        assertEquals("OK " + DB_USER, r.text());
    }

    @Test
    void agentKeyLogsInWhenSshAgentIsExplicitlyYes() throws Exception {
        Result r = login(socketWithKey, null, "yes");
        assertTrue(r.ok(), r.text());
    }

    @Test
    void agentKeyIsNotUsedWhenSshAgentIsNo() throws Exception {
        Result r = login(socketWithKey, null, "no");
        assertTrue(r.text().startsWith("FAIL 28000"), r.text());
    }

    @Test
    void agentWithoutKeysGivesSqlState28000() throws Exception {
        Result r = login(socketWithoutKey, null, null);
        assertTrue(r.text().startsWith("FAIL 28000"), r.text());
    }

    @Test
    void noAgentAtAllGivesSqlState28000() throws Exception {
        Result r = login(null, null, null);
        assertTrue(r.text().startsWith("FAIL 28000"), r.text());
    }

    @Test
    void keyFileLogsInEvenWhenTheAgentHasNoKeys() throws Exception {
        Result r = login(socketWithoutKey, keyFile.toString(), null);
        assertTrue(r.ok(), r.text());
    }

    @Test
    void unreachableAgentSocketIsIgnoredWhenAKeyFileIsGiven() throws Exception {
        Result r = login(dir.resolve("no-such.sock").toString(), keyFile.toString(), null);
        assertTrue(r.ok(), r.text());
    }

    @Test
    void invalidSshAgentValueIsRefused() throws Exception {
        Result r = login(socketWithKey, null, "maybe");
        assertTrue(r.text().startsWith("FAIL "), r.text());
        assertTrue(r.text().contains("ssh.agent"), r.text());
    }
}
