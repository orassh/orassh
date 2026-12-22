package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DriverTest {

    @Test
    void isRegisteredAsServiceProvider() {
        boolean found = false;
        for (java.sql.Driver d : ServiceLoader.load(java.sql.Driver.class)) {
            found |= d instanceof Driver;
        }
        assertTrue(found);
    }

    @Test
    void isKnownToDriverManager() throws Exception {
        boolean found = false;
        for (java.util.Enumeration<java.sql.Driver> e = DriverManager.getDrivers(); e.hasMoreElements(); ) {
            found |= e.nextElement() instanceof Driver;
        }
        assertTrue(found);
    }

    @Test
    void acceptsNoUrlYet() throws Exception {
        assertFalse(new Driver().acceptsURL("jdbc:orassh://user@host/SERVICE"));
    }
}
