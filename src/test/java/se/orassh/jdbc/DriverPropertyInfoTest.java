package se.orassh.jdbc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class DriverPropertyInfoTest {

    private static final String URL = "jdbc:orassh://oracle@dbhost/FREEPDB1";

    private static Map<String, DriverPropertyInfo> byName(DriverPropertyInfo[] infos) {
        Map<String, DriverPropertyInfo> m = new LinkedHashMap<>();
        for (DriverPropertyInfo i : infos) {
            m.put(i.name, i);
        }
        return m;
    }

    private static Properties login() {
        Properties p = new Properties();
        p.setProperty("user", "system");
        p.setProperty("password", "secret");
        return p;
    }

    @Test
    void neverReturnsTheValueOfSecretProperties() throws SQLException {
        Properties p = login();
        p.setProperty("ssh.password", "hunter2");
        p.setProperty("ssh.keyPassphrase", "correct horse");
        Map<String, DriverPropertyInfo> infos = byName(new Driver().getPropertyInfo(URL, p));
        assertNull(infos.get("ssh.password").value);
        assertNull(infos.get("ssh.keyPassphrase").value);
    }

    @Test
    void describesExactlyTheAcceptedPropertiesWithoutUserAndPassword() throws SQLException {
        DriverPropertyInfo[] infos = new Driver().getPropertyInfo(URL, new Properties());
        List<String> names = new ArrayList<>(byName(infos).keySet());
        assertEquals(infos.length, names.size(), "no name twice");
        assertFalse(names.contains("user"));
        assertFalse(names.contains("password"));
        // Every returned name is accepted by ConnectionUrl, and every name it accepts is returned.
        for (String name : names) {
            Properties p = login();
            p.setProperty("ssh.user", "oracle");
            p.setProperty(name, valueFor(byName(infos).get(name)));
            if (name.equals("sudo")) {
                p.setProperty("password", "secret|sudopw"); // with sudo the password has two parts
            }
            ConnectionUrl.parse("jdbc:orassh://dbhost/FREEPDB1", p);
        }
        Properties p = login();
        p.setProperty("ssh.user", "oracle");
        p.setProperty("ssh.kyefile", "x");
        SQLException e = assertThrows(SQLException.class, () -> ConnectionUrl.parse(URL, p));
        assertEquals("Unknown property: ssh.kyefile", e.getMessage());
        assertEquals(new TreeSet<>(DriverProperties.names()), new TreeSet<>(names));
    }

    private static String valueFor(DriverPropertyInfo i) {
        if (i.choices != null) {
            return i.choices[0];
        }
        return "value";
    }

    @Test
    void choicesAndDefaults() throws SQLException {
        Map<String, DriverPropertyInfo> m = byName(new Driver().getPropertyInfo(URL, null));
        assertArrayEquals(new String[] {"yes", "no"}, m.get("ssh.agent").choices);
        assertEquals("yes", m.get("ssh.agent").value);
        assertArrayEquals(new String[] {"yes", "no"}, m.get("ssh.strictHostKey").choices);
        assertEquals("yes", m.get("ssh.strictHostKey").value);
        assertArrayEquals(new String[] {"service", "tns"}, m.get("dbType").choices);
        assertEquals("service", m.get("dbType").value);
        assertEquals("sqlplus", m.get("sqlplus.path").value);
        assertNull(m.get("sqlplus.path").choices);
        assertNull(m.get("ssh.keyFile").value);
        assertArrayEquals(new String[] {"off", "error", "info", "debug", "trace"}, m.get("log.level").choices);
        assertEquals("off", m.get("log.level").value);
        assertNull(m.get("log.file").choices);
        assertNull(m.get("log.file").value);
        for (DriverPropertyInfo i : m.values()) {
            assertTrue(i.description != null && !i.description.isEmpty(), i.name + " has a description");
        }
    }

    @Test
    void sshUserIsRequiredOnlyWhenTheUrlHasNoUser() throws SQLException {
        Driver d = new Driver();
        assertFalse(byName(d.getPropertyInfo(URL, new Properties())).get("ssh.user").required);
        assertTrue(byName(d.getPropertyInfo("jdbc:orassh://dbhost/FREEPDB1", new Properties()))
                .get("ssh.user").required);
        Properties given = new Properties();
        given.setProperty("ssh.user", "oracle");
        assertFalse(byName(d.getPropertyInfo("jdbc:orassh://dbhost/FREEPDB1", given)).get("ssh.user").required);
        assertFalse(byName(d.getPropertyInfo("jdbc:orassh://dbhost/FREEPDB1?ssh.user=oracle", null))
                .get("ssh.user").required);
        assertTrue(byName(d.getPropertyInfo(null, null)).get("ssh.user").required);
        assertTrue(byName(d.getPropertyInfo("jdbc:orassh:garbage", null)).get("ssh.user").required);
        // an @ in the path or the query is not an SSH user
        assertTrue(byName(d.getPropertyInfo("jdbc:orassh://dbhost/a@b", null)).get("ssh.user").required);
    }

    @Test
    void currentValueWinsOverTheDefault() throws SQLException {
        Properties given = new Properties();
        given.setProperty("ssh.agent", "no");
        assertEquals("no", byName(new Driver().getPropertyInfo(URL, given)).get("ssh.agent").value);
    }

    /** The IntelliJ plugin's driver definition lists the same properties, with the same defaults. */
    @Test
    void pluginDriverDefinitionListsTheSameProperties() throws Exception {
        File xml = new File("intellij/src/main/resources/config/extra-drivers.xml");
        String text = new String(Files.readAllBytes(xml.toPath()), StandardCharsets.UTF_8);
        Matcher block = Pattern.compile("<jdbc-additional-properties>(.*?)</jdbc-additional-properties>",
                Pattern.DOTALL).matcher(text);
        assertTrue(block.find(), "jdbc-additional-properties in " + xml);
        Map<String, String> listed = new LinkedHashMap<>();
        Matcher prop = Pattern.compile("<property name=\"([^\"]+)\" value=\"([^\"]*)\"/>").matcher(block.group(1));
        while (prop.find()) {
            listed.put(prop.group(1), prop.group(2));
        }
        Map<String, String> expected = new LinkedHashMap<>();
        for (DriverProperties.Property p : DriverProperties.all()) {
            expected.put(p.name(), p.defaultValue() == null ? "" : p.defaultValue());
        }
        assertEquals(expected, listed);
        assertTrue(text.contains("driver-class=\"se.orassh.jdbc.Driver\""));
        assertTrue(text.contains("dialect=\"Oracle\""));
    }
}
