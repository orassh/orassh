package se.orassh.jdbc;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

/**
 * The shared test environment: Oracle Free with sshd in one container, started and stopped with
 * {@code testenv/testenv.sh}, the same script CI uses. Started on first use, stopped when the test
 * run is over (also when a test fails) and, as a last resort, by a JVM shutdown hook.
 */
final class TestEnvironment {

    private static TestEnvironment instance;

    final String sshHost;
    final int sshPort;
    final String user = "oracle";
    /** The SID in /etc/oratab of the container. */
    final String sid = "FREE";
    /** Where oraenv finds sqlplus; the ssh sessions have neither ORACLE_HOME nor sqlplus in PATH. */
    final String oracleHome = "/opt/oracle/product/26ai/dbhomeFree";
    final byte[] privateKey;
    private final byte[] publicKey;

    private TestEnvironment(String sshHost, int sshPort, byte[] privateKey, byte[] publicKey) {
        this.publicKey = publicKey;
        this.sshHost = sshHost;
        this.sshPort = sshPort;
        this.privateKey = privateKey;
    }

    static synchronized TestEnvironment get() throws Exception {
        if (instance == null) {
            Runtime.getRuntime().addShutdownHook(new Thread(TestEnvironment::stop));
            try {
                instance = start();
            } catch (Exception | Error e) {
                stop();
                throw e;
            }
        }
        return instance;
    }

    private static TestEnvironment start() throws Exception {
        run(null, "start");
        String host = run(null, "host").trim();
        int port = Integer.parseInt(run(null, "port").trim());

        // A new key pair per run: nothing is checked in and no secret is needed.
        KeyPair pair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 3072);
        ByteArrayOutputStream priv = new ByteArrayOutputStream();
        pair.writePrivateKey(priv);
        ByteArrayOutputStream pub = new ByteArrayOutputStream();
        pair.writePublicKey(pub, "orassh-test");
        run(pub.toString("UTF-8"), "authorize");
        return new TestEnvironment(host, port, priv.toByteArray(), pub.toByteArray());
    }

    /** Removes the container. Safe to call when nothing is running. */
    static void stop() {
        try {
            run(null, "stop");
        } catch (Exception e) {
            System.err.println("could not stop the test environment: " + e);
        }
    }

    /** Name of the container, as testenv.sh uses it. */
    private static String containerName() {
        String name = System.getenv("ORASSH_TESTENV_NAME");
        return name == null || name.isEmpty() ? "orassh-testenv" : name;
    }

    /**
     * Makes {@code account} (created in the image) a login for the tests: sets its password, which also
     * unlocks it for sshd, and authorizes the test key for it.
     */
    void openAccount(String account, String password) throws Exception {
        docker(account + ":" + password + "\n", "exec", "-i", "-u", "root", containerName(), "chpasswd");
        run(new String(publicKey, StandardCharsets.UTF_8), "authorize", account);
    }

    private static String[] concat(String first, String[] rest) {
        String[] all = new String[rest.length + 1];
        all[0] = first;
        System.arraycopy(rest, 0, all, 1, rest.length);
        return all;
    }

    /** Runs a bash script inside the container as another account (no login shell). */
    String execAs(String account, String script) throws IOException, InterruptedException {
        return docker(null, "exec", "-i", "-u", account, containerName(), "bash", "-c", script);
    }

    /** Runs a bash script inside the container as the oracle user (login shell; the container environment has ORACLE_HOME and PATH, unlike the ssh sessions). */
    String shell(String script) throws IOException, InterruptedException {
        return docker(null, "exec", "-i", "-u", "oracle", containerName(), "bash", "-lc", script);
    }

    /** Runs SQL as sysdba inside the container, in the root container unless the SQL switches. */
    String sysdba(String sql) throws IOException, InterruptedException {
        return docker(sql + "\nexit\n", "exec", "-i", "-u", "oracle", containerName(),
                "bash", "-lc", "sqlplus -s -L / as sysdba");
    }

    private static String docker(String stdin, String... args) throws IOException, InterruptedException {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "docker";
        System.arraycopy(args, 0, cmd, 1, args.length);
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        if (stdin != null) {
            p.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
        }
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        if (!p.waitFor(5, TimeUnit.MINUTES)) {
            p.destroyForcibly();
            throw new IOException("docker " + args[0] + " timed out");
        }
        return new String(out, StandardCharsets.UTF_8);
    }

    private static String run(String stdin, String... command) throws IOException, InterruptedException {
        Path script = Paths.get("testenv", "testenv.sh").toAbsolutePath();
        Process p = new ProcessBuilder(concat(script.toString(), command))
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        if (stdin != null) {
            p.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
        }
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        if (!p.waitFor(20, TimeUnit.MINUTES)) {
            p.destroyForcibly();
            throw new IOException("testenv.sh " + command[0] + " timed out");
        }
        if (p.exitValue() != 0) {
            throw new IOException("testenv.sh " + command[0] + " failed with exit " + p.exitValue());
        }
        return new String(out, StandardCharsets.UTF_8);
    }
}
