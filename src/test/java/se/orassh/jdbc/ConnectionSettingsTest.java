package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConnectionSettingsTest {

    @Test
    void readsQueryAndInfoWithInfoWinning() throws Exception {
        Properties info = new Properties();
        info.setProperty("user", "fromInfo");
        ConnectionSettings s = ConnectionSettings.of("user=fromQuery&sudo=oracle", info);
        assertEquals("fromInfo", s.get("user"));
        assertEquals("oracle", s.get("sudo"));
    }

    @Test
    void handlesNullQueryNullInfoAndEmptyPairs() throws Exception {
        assertNull(ConnectionSettings.of(null, null).get("user"));
        assertEquals("x", ConnectionSettings.of("&&user=x&", null).get("user"));
        assertEquals("", ConnectionSettings.of("sudo", null).get("sudo"));
    }

    @Test
    void decodesQueryNamesAndValues() throws Exception {
        assertEquals("a b", ConnectionSettings.of("user=a%20b", null).get("user"));
    }

    @Test
    void splitsEnvVariables() throws Exception {
        ConnectionSettings s = ConnectionSettings.of("env.TNS_ADMIN=/t&user=u", null);
        assertEquals("/t", s.env.get("TNS_ADMIN"));
        assertNull(s.get("env.TNS_ADMIN"));
    }

    @Test
    void rejectsUnknownAndBareEnvNames() {
        for (String name : new String[] {"bogus", "env."}) {
            SQLException e = assertThrows(SQLException.class, () -> ConnectionSettings.of(name + "=1", null));
            assertEquals("Unknown property: " + name, e.getMessage());
            assertEquals("08001", e.getSQLState());
        }
    }

    @Test
    void hidesSecretsInEncodingErrorsButNotOtherValues() {
        SQLException secret = assertThrows(SQLException.class, () -> ConnectionSettings.of("ssh.Password=%zz", null));
        assertEquals("Invalid orassh URL: bad percent-encoding in \"ssh.Password=...\"", secret.getMessage());
        SQLException plain = assertThrows(SQLException.class, () -> ConnectionSettings.of("user=%zz", null));
        assertEquals("Invalid orassh URL: bad percent-encoding in \"%zz\"", plain.getMessage());
    }

    @Test
    void dbTypeDefaultsToServiceAndAcceptsTns() throws Exception {
        assertEquals(ConnectionUrl.DbType.SERVICE, ConnectionSettings.of(null, null).dbType());
        assertEquals(ConnectionUrl.DbType.TNS, ConnectionSettings.of("dbType=tns", null).dbType());
    }

    @Test
    void rejectsSidAndUnknownDbType() {
        assertEquals("Invalid orassh URL: dbType=sid is no longer supported, use host|SID/servicename",
                assertThrows(SQLException.class, () -> ConnectionSettings.of("dbType=sid", null).dbType()).getMessage());
        assertEquals("Invalid orassh URL: dbType must be service or tns, was \"x\"",
                assertThrows(SQLException.class, () -> ConnectionSettings.of("dbType=x", null).dbType()).getMessage());
    }

    @Test
    void sshUserComesFromUrlFirstThenProperty() throws Exception {
        ConnectionSettings s = ConnectionSettings.of("ssh.user=prop", null);
        assertEquals("url", s.sshUser("url"));
        assertEquals("prop", s.sshUser(null));
        assertThrows(SQLException.class, () -> ConnectionSettings.of(null, null).sshUser(null));
    }
}
