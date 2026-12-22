package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConnectionUrlTest {

    private static ConnectionUrl parse(String url) throws SQLException {
        return ConnectionUrl.parse(url, new Properties());
    }

    private static void assertInvalid(String url, String message) {
        SQLException e = assertThrows(SQLException.class, () -> parse(url), url);
        assertEquals(message, e.getMessage());
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void parsesServiceUrl() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@db1.example.com/ORCLPDB1");
        assertEquals("db1.example.com", u.host());
        assertEquals(22, u.port());
        assertEquals("oracle", u.sshUser());
        assertEquals("ORCLPDB1", u.database());
        assertEquals(ConnectionUrl.DbType.SERVICE, u.dbType());
        assertEquals("sqlplus", u.sqlplusPath());
        assertNull(u.sshKeyFile());
    }

    @Test
    void parsesPortAndSid() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@db1.example.com:2222/ORCL?dbType=sid");
        assertEquals(2222, u.port());
        assertEquals(ConnectionUrl.DbType.SID, u.dbType());
        assertEquals("ORCL", u.database());
    }

    @Test
    void parsesTnsAndKeyFile() throws Exception {
        ConnectionUrl u = parse(
                "jdbc:orassh://oracle@db1.example.com/PROD?dbType=tns&ssh.keyFile=/home/me/.ssh/id_ed25519");
        assertEquals(ConnectionUrl.DbType.TNS, u.dbType());
        assertEquals("/home/me/.ssh/id_ed25519", u.sshKeyFile());
    }

    @Test
    void parsesIpv6() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://me@[::1]:2200/X");
        assertEquals("::1", u.host());
        assertEquals(2200, u.port());
        assertEquals(22, parse("jdbc:orassh://me@[::1]/X").port());
    }

    @Test
    void decodesPercentEncodedValues() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://h/X?ssh.user=a%40b&env.TNS_ADMIN=%2Fopt%2Ftns&sqlplus.path=%C3%A5");
        assertEquals("a@b", u.sshUser());
        assertEquals("/opt/tns", u.env().get("TNS_ADMIN"));
        assertEquals("\u00e5", u.sqlplusPath());
    }

    @Test
    void propertiesWinOverQueryAndSupplyTheRest() throws Exception {
        Properties p = new Properties();
        p.setProperty("ssh.user", "fromprops");
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        p.setProperty("ssh.password", "sshpw");
        p.setProperty("ssh.keyPassphrase", "phrase");
        p.setProperty("env.ORACLE_HOME", "/u01/app");
        p.setProperty("sqlplus.path", "/u01/app/bin/sqlplus");
        p.setProperty("dbType", "sid");
        ConnectionUrl u = ConnectionUrl.parse("jdbc:orassh://h/X?dbType=tns&ssh.user=fromquery", p);
        assertEquals("fromprops", u.sshUser());
        assertEquals(ConnectionUrl.DbType.SID, u.dbType());
        assertEquals("scott", u.user());
        assertEquals("tiger", u.password());
        assertEquals("sshpw", u.sshPassword());
        assertEquals("phrase", u.sshKeyPassphrase());
        assertEquals("/u01/app", u.env().get("ORACLE_HOME"));
        assertEquals("/u01/app/bin/sqlplus", u.sqlplusPath());
    }

    @Test
    void urlUserWinsOverSshUserProperty() throws Exception {
        Properties p = new Properties();
        p.setProperty("ssh.user", "other");
        assertEquals("me", ConnectionUrl.parse("jdbc:orassh://me@h/X", p).sshUser());
    }

    @Test
    void rejectsMissingSlashes() {
        String m = "Invalid orassh URL: expected jdbc:orassh://[user@]host[:port]/database";
        assertInvalid("jdbc:orassh:", m);
        assertInvalid("jdbc:orassh:me@h/X", m);
    }

    @Test
    void rejectsMissingHost() {
        assertInvalid("jdbc:orassh:///X", "Invalid orassh URL: host is missing");
        assertInvalid("jdbc:orassh://me@/X", "Invalid orassh URL: host is missing");
    }

    @Test
    void rejectsBadPort() {
        assertInvalid("jdbc:orassh://me@h:0/X", "Invalid orassh URL: port must be 1-65535, was \"0\"");
        assertInvalid("jdbc:orassh://me@h:65536/X", "Invalid orassh URL: port must be 1-65535, was \"65536\"");
        assertInvalid("jdbc:orassh://me@h:abc/X", "Invalid orassh URL: port must be 1-65535, was \"abc\"");
        assertInvalid("jdbc:orassh://me@h:/X", "Invalid orassh URL: port must be 1-65535, was \"\"");
    }

    @Test
    void rejectsMissingDatabase() {
        assertInvalid("jdbc:orassh://me@h", "Invalid orassh URL: database is missing");
        assertInvalid("jdbc:orassh://me@h/", "Invalid orassh URL: database is missing");
        assertInvalid("jdbc:orassh://me@h?dbType=sid", "Invalid orassh URL: database is missing");
    }

    @Test
    void rejectsPasswordInUrlWithoutEchoingIt() {
        String m = "Invalid orassh URL: do not put a password in the URL, use the ssh.password property";
        assertInvalid("jdbc:orassh://me:secret@h/X", m);
        assertInvalid("jdbc:orassh://me:@h/X", m);
    }

    @Test
    void rejectsBadDbType() {
        assertInvalid("jdbc:orassh://me@h/X?dbType=foo",
                "Invalid orassh URL: dbType must be service, sid or tns, was \"foo\"");
    }

    @Test
    void rejectsUnknownProperty() {
        SQLException e = assertThrows(SQLException.class, () -> parse("jdbc:orassh://me@h/X?ssh.kyefile=x"));
        assertEquals("Unknown property: ssh.kyefile", e.getMessage());
        assertEquals("08001", e.getSQLState());
        assertThrows(SQLException.class, () -> parse("jdbc:orassh://me@h/X?env.=x"));
    }

    @Test
    void rejectsBadPercentEncoding() {
        assertInvalid("jdbc:orassh://me@h/X?sqlplus.path=%zz",
                "Invalid orassh URL: bad percent-encoding in \"%zz\"");
        assertInvalid("jdbc:orassh://me@h/X%2", "Invalid orassh URL: bad percent-encoding in \"X%2\"");
        assertInvalid("jdbc:orassh://me@h/X?ssh.password=%zz",
                "Invalid orassh URL: bad percent-encoding in \"ssh.password=...\"");
    }

    @Test
    void rejectsMissingSshUser() {
        String m = "Invalid orassh URL: SSH user is missing (use user@host or the ssh.user property)";
        assertInvalid("jdbc:orassh://h/X", m);
        assertInvalid("jdbc:orassh://@h/X", m);
    }

    @Test
    void rejectsEmptyAndNull() {
        assertInvalid("", "Invalid orassh URL: expected a URL starting with jdbc:orassh:");
        assertThrows(SQLException.class, () -> parse(null));
        assertThrows(SQLException.class, () -> parse("jdbc:oracle:thin:@h:1521/X"));
    }

    @Test
    void acceptsIsPrefixOnlyAndCaseSensitive() {
        assertEquals(false, ConnectionUrl.accepts(null));
        assertEquals(false, ConnectionUrl.accepts(""));
        assertEquals(false, ConnectionUrl.accepts("jdbc:oracle:thin:@h:1521/X"));
        assertEquals(false, ConnectionUrl.accepts("jdbc:ORASSH://h/X"));
        assertEquals(true, ConnectionUrl.accepts("jdbc:orassh:"));
    }
}
