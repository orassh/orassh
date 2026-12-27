package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DbLoginTest {

    private static final ConnectionUrl.DbType SERVICE = ConnectionUrl.DbType.SERVICE;

    private static ConnectionSettings settings(String user, String password, String sudo) throws SQLException {
        Properties p = new Properties();
        if (user != null) p.setProperty("user", user);
        if (password != null) p.setProperty("password", password);
        if (sudo != null) p.setProperty("sudo", sudo);
        return ConnectionSettings.of(null, p);
    }

    private static void assertFails(String message, ConnectionSettings s, String sid, String service,
                                    ConnectionUrl.DbType type) {
        SQLException e = assertThrows(SQLException.class, () -> DbLogin.of(s, sid, service, type));
        assertEquals(message, e.getMessage());
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void ordinaryUser() throws Exception {
        DbLogin l = DbLogin.of(settings(" scott ", "tiger", null), null, "S", SERVICE);
        assertEquals("scott", l.user);
        assertFalse(l.sysdba);
        assertFalse(l.osAuth);
        assertEquals("tiger", l.password);
        assertNull(l.sudo);
        assertNull(l.sudoPassword);
    }

    @Test
    void sysdbaUserIsRecognisedAtTheEnd() throws Exception {
        DbLogin l = DbLogin.of(settings("sys AS SYSDBA", "tiger", null), null, "S", SERVICE);
        assertEquals("sys", l.user);
        assertTrue(l.sysdba);
        assertFalse(l.osAuth);
    }

    @Test
    void asSysdbaInTheMiddleOfANameIsNotSysdba() throws Exception {
        DbLogin l = DbLogin.of(settings("x as sysdba y", "t", null), null, "S", SERVICE);
        assertFalse(l.sysdba);
        assertEquals("x as sysdba y", l.user);
    }

    @Test
    void osLoginHasEmptyPasswordAndNeedsNoPasswordProperty() throws Exception {
        DbLogin l = DbLogin.of(settings("/ as sysdba", null, null), "ORCL", null, SERVICE);
        assertTrue(l.osAuth);
        assertEquals("/", l.user);
        assertEquals("", l.password);
    }

    @Test
    void sudoSplitsAtTheFirstBar() throws Exception {
        DbLogin l = DbLogin.of(settings("scott", "ssh|a|b", "oracle"), null, "S", SERVICE);
        assertEquals("a|b", l.password);
        assertEquals("ssh", l.sudoPassword);
        assertEquals("oracle", l.sudo);
    }

    @Test
    void sudoPasswordFieldForEachCaseOfTheReadme() throws Exception {
        DbLogin withSudo = DbLogin.of(settings("scott", "sudopw|dbpw", "oracle"), null, "S", SERVICE);
        assertEquals("sudopw", withSudo.sudoPassword);
        assertEquals("dbpw", withSudo.password);

        DbLogin noPassword = DbLogin.of(settings("scott", "|dbpw", "oracle"), null, "S", SERVICE);
        assertNull(noPassword.sudoPassword);
        assertEquals("dbpw", noPassword.password);

        DbLogin os = DbLogin.of(settings("/ as sysdba", "sudopw|", "oracle"), "ORCL", null, SERVICE);
        assertEquals("sudopw", os.sudoPassword);
        assertEquals("", os.password);

        for (String field : new String[] {"|", "", null}) {
            DbLogin osNoPassword = DbLogin.of(settings("/ as sysdba", field, "oracle"), "ORCL", null, SERVICE);
            assertNull(osNoPassword.sudoPassword, "field: " + field);
            assertEquals("", osNoPassword.password);
        }
    }

    @Test
    void sudoPasswordWithALineBreakIsRefused() throws Exception {
        assertFails("The sudo password must not contain line breaks", settings("scott", "a\nb|c", "oracle"),
                null, "S", SERVICE);
    }

    @Test
    void emptySudoMeansNoSudo() throws Exception {
        DbLogin l = DbLogin.of(settings("scott", "a|b", ""), null, "S", SERVICE);
        assertNull(l.sudo);
        assertEquals("a|b", l.password);
    }

    @Test
    void checksTheShapeOfTheUrl() throws Exception {
        ConnectionSettings os = settings("/ as sysdba", null, null);
        assertFails("Invalid orassh URL: \"/ as sysdba\" requires host|SID", os, null, null, SERVICE);
        assertFails("Invalid orassh URL: container name for \"/ as sysdba\" has characters that are not allowed: a b",
                os, "O", "a b", SERVICE);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> DbLogin.of(os, "O", "S", SERVICE));
        assertFails("Invalid orassh URL: dbType=tns cannot be combined with \"/ as sysdba\"", os, "O", null,
                ConnectionUrl.DbType.TNS);
        ConnectionSettings scott = settings("scott", "tiger", null);
        assertFails("Invalid orassh URL: database is missing (use host/servicename or host|SID/servicename)",
                scott, null, null, SERVICE);
        assertFails("Invalid orassh URL: service name is required with a SID unless the user is \"/ as sysdba\""
                + " (use host|SID/servicename)", scott, "O", null, SERVICE);
    }

    @Test
    void checksUserAndPasswords() throws Exception {
        assertFails("Missing property: user", settings(null, "t", null), null, "S", SERVICE);
        assertFails("Missing property: user", settings("  ", "t", null), null, "S", SERVICE);
        assertFails("Missing property: password", settings("scott", null, null), null, "S", SERVICE);
        assertFails("Password must not contain a double quote", settings("scott", "a\"b", null), null, "S", SERVICE);
        assertFails("With sudo the password must be \"sudopassword|databasepassword\"",
                settings("scott", "tiger", "oracle"), null, "S", SERVICE);
    }
}
