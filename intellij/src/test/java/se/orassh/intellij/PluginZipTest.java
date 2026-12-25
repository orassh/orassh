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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    void artifactVersionsAreNumericAndEqualThePluginVersion() throws IOException {
        String artifacts = definition("config/extra-artifacts.xml");
        Matcher versions = Pattern.compile("<version\\s+version=\"([^\"]*)\"").matcher(artifacts);
        int count = 0;
        while (versions.find()) {
            count++;
            assertTrue(versions.group(1).matches("\\d+(\\.\\d+)*"), "not numeric: " + versions.group(1));
            assertEquals(pluginVersion(), versions.group(1));
        }
        assertTrue(count > 0, artifacts);
    }

    @Test
    void artifactPathPointsAtAFileInTheZip() throws IOException {
        String artifacts = definition("config/extra-artifacts.xml");
        Matcher item = Pattern.compile("\\$APPLICATION_PLUGINS_DIR\\$/([^\"]+)\"").matcher(artifacts);
        assertTrue(item.find(), artifacts);
        // The zip holds the plugin under one top directory, which is what the plugins directory gets.
        assertNotNull(zip.getEntry(item.group(1)), "not in the zip: " + item.group(1));
    }

    private static String pluginVersion() {
        String version = System.getProperty("orassh.pluginVersion");
        assertNotNull(version, "orassh.pluginVersion is not set");
        return version;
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
