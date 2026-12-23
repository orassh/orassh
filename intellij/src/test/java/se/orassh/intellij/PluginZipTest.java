package se.orassh.intellij;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Opens the built plugin zip: it must hold the standalone jar and the driver definition. */
class PluginZipTest {

    private static ZipFile zip;

    @BeforeAll
    static void open() throws IOException {
        String path = System.getProperty("orassh.pluginZip");
        assertNotNull(path, "orassh.pluginZip is not set");
        zip = new ZipFile(new File(path));
    }

    private static String entry(String suffix) throws IOException {
        List<String> found = new ArrayList<>();
        for (ZipEntry e : java.util.Collections.list(zip.entries())) {
            if (e.getName().endsWith(suffix)) {
                found.add(e.getName());
            }
        }
        assertEquals(1, found.size(), "entries ending in " + suffix + ": " + found);
        return found.get(0);
    }

    private static String text(String name) throws IOException {
        try (InputStream in = zip.getInputStream(zip.getEntry(name))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    @Test
    void zipHoldsTheStandaloneJarWithTheDriver() throws IOException {
        String jar = entry("/lib/orassh-driver.jar");
        File copy = File.createTempFile("orassh-driver", ".jar");
        try {
            try (InputStream in = zip.getInputStream(zip.getEntry(jar))) {
                java.nio.file.Files.copy(in, copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try (ZipFile inner = new ZipFile(copy)) {
                assertNotNull(inner.getEntry("se/orassh/jdbc/Driver.class"), "the driver class");
                assertNotNull(inner.getEntry("com/jcraft/jsch/JSch.class"), "JSch inside, so the jar is standalone");
                assertNotNull(inner.getEntry("META-INF/services/java.sql.Driver"));
            }
        } finally {
            copy.delete();
        }
    }

    /** The plugin jar is a zip inside the zip: read the driver definition out of it. */
    @Test
    void driverDefinitionHasTheClassAndTheUrlTemplate() throws IOException {
        String config = definition("config/extra-drivers.xml");
        assertTrue(config.contains("driver-class=\"se.orassh.jdbc.Driver\""), config);
        assertTrue(config.contains("dialect=\"Oracle\""), config);
        assertTrue(config.contains("name=\"orassh\""), config);
        assertTrue(config.contains(
                "jdbc:orassh://{host::localhost}[:{port::22}]/{database}[?&lt;&amp;,{:identifier}={:param}&gt;]"),
                config);
        assertTrue(config.contains("jdbc:orassh://{host::localhost}[:{port::22}]|{database}"), config);
    }

    @Test
    void artifactPointsAtTheBundledJar() throws IOException {
        String artifacts = definition("config/extra-artifacts.xml");
        assertTrue(artifacts.contains("/orassh/lib/orassh-driver.jar"), artifacts);
    }

    private static String definition(String name) throws IOException {
        for (ZipEntry e : java.util.Collections.list(zip.entries())) {
            if (e.getName().endsWith(".jar") && e.getName().contains("/lib/") && !e.getName().endsWith("orassh-driver.jar")) {
                File copy = File.createTempFile("orassh-plugin", ".jar");
                try {
                    try (InputStream in = zip.getInputStream(e)) {
                        java.nio.file.Files.copy(in, copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                    try (ZipFile inner = new ZipFile(copy)) {
                        ZipEntry hit = inner.getEntry(name);
                        if (hit != null) {
                            try (InputStream in = inner.getInputStream(hit)) {
                                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            }
                        }
                    }
                } finally {
                    copy.delete();
                }
            }
        }
        throw new AssertionError(name + " is not in any jar of the plugin zip");
    }
}
