package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.Driver;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The jar built by {@code package} works alone: the driver is found and
 * loaded with nothing else on the class path but that jar.
 */
class StandaloneJarIT {

    private static URLClassLoader aloneOnTheClassPath() throws Exception {
        String path = System.getProperty("orassh.jar");
        assertNotNull(path, "system property orassh.jar is not set");
        File jar = new File(path);
        assertTrue(jar.isFile(), "the jar has not been built: " + jar);
        // The platform class loader as parent: no test or Maven jars are visible.
        return new URLClassLoader(new URL[]{jar.toURI().toURL()}, ClassLoader.getPlatformClassLoader());
    }

    @Test
    void driverIsFoundByServiceLoaderFromTheJarAlone() throws Exception {
        try (URLClassLoader loader = aloneOnTheClassPath()) {
            Driver found = null;
            for (Driver d : ServiceLoader.load(Driver.class, loader)) {
                found = d;
            }
            assertNotNull(found, "no java.sql.Driver in the jar");
            assertEquals("se.orassh.jdbc.Driver", found.getClass().getName());
            assertEquals(loader, found.getClass().getClassLoader());
            assertTrue(found.acceptsURL("jdbc:orassh://oracle@host/SERVICE"));
        }
    }

    @Test
    void sshLibraryIsInsideTheJar() throws Exception {
        try (URLClassLoader loader = aloneOnTheClassPath()) {
            Class<?> jsch = Class.forName("com.jcraft.jsch.JSch", true, loader);
            assertEquals(loader, jsch.getClassLoader());
        }
    }
}
