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
    final byte[] privateKey;

    private TestEnvironment(String sshHost, int sshPort, byte[] privateKey) {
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
        return new TestEnvironment(host, port, priv.toByteArray());
    }

    /** Removes the container. Safe to call when nothing is running. */
    static void stop() {
        try {
            run(null, "stop");
        } catch (Exception e) {
            System.err.println("could not stop the test environment: " + e);
        }
    }

    private static String run(String stdin, String command) throws IOException, InterruptedException {
        Path script = Paths.get("testenv", "testenv.sh").toAbsolutePath();
        Process p = new ProcessBuilder(script.toString(), command)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        if (stdin != null) {
            p.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
        }
        p.getOutputStream().close();
        byte[] out = p.getInputStream().readAllBytes();
        if (!p.waitFor(20, TimeUnit.MINUTES)) {
            p.destroyForcibly();
            throw new IOException("testenv.sh " + command + " timed out");
        }
        if (p.exitValue() != 0) {
            throw new IOException("testenv.sh " + command + " failed with exit " + p.exitValue());
        }
        return new String(out, StandardCharsets.UTF_8);
    }
}
