package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    void acceptsOrasshUrls() throws Exception {
        assertTrue(new Driver().acceptsURL("jdbc:orassh://user@host/SERVICE"));
        assertTrue(new Driver().acceptsURL("jdbc:orassh:garbage"));
        assertFalse(new Driver().acceptsURL("jdbc:oracle:thin:@host:1521/X"));
        assertFalse(new Driver().acceptsURL("JDBC:ORASSH://h/X"));
        assertFalse(new Driver().acceptsURL(null));
    }

    @Test
    void connectReturnsNullForOtherUrls() throws Exception {
        assertNull(new Driver().connect("jdbc:oracle:thin:@host:1521/X", new java.util.Properties()));
        assertNull(new Driver().connect(null, new java.util.Properties()));
    }

    @Test
    void connectFailsOnBadUrlWithSqlState() {
        java.sql.SQLException e = assertThrows(java.sql.SQLException.class,
                () -> new Driver().connect("jdbc:orassh:///X", new java.util.Properties()));
        assertEquals("08001", e.getSQLState());
        assertEquals("Invalid orassh URL: host is missing", e.getMessage());
    }
}
