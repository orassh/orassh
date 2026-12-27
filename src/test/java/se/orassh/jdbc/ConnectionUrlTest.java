package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.Properties;

import org.junit.jupiter.api.function.Executable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionUrlTest {

    private static Properties creds() {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        return p;
    }

    private static ConnectionUrl parse(String url) throws SQLException {
        return ConnectionUrl.parse(url, creds());
    }

    private static ConnectionUrl parse(String url, String user, String password) throws SQLException {
        Properties p = new Properties();
        if (user != null) {
            p.setProperty("user", user);
        }
        if (password != null) {
            p.setProperty("password", password);
        }
        return ConnectionUrl.parse(url, p);
    }

    private static void assertFails(String message, Executable call) {
        SQLException e = assertThrows(SQLException.class, call);
        assertEquals(message, e.getMessage());
        assertEquals("08001", e.getSQLState());
    }

    private static void assertInvalid(String url, String message) {
        assertFails(message, () -> parse(url));
    }

    @Test
    void parsesServiceUrl() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@db1.example.com/ORCLPDB1");
        assertEquals("db1.example.com", u.host());
        assertEquals(22, u.port());
        assertEquals("oracle", u.sshUser());
        assertNull(u.sid());
        assertEquals("ORCLPDB1", u.service());
        assertEquals(ConnectionUrl.DbType.SERVICE, u.dbType());
        assertEquals("sqlplus", u.sqlplusPath());
        assertEquals("scott", u.user());
        assertEquals("tiger", u.password());
        assertFalse(u.sysdba());
        assertNull(u.sudo());
        assertNull(u.sshKeyFile());
    }

    @Test
    void parsesPortSidAndEnv() throws Exception {
        ConnectionUrl u = parse(
                "jdbc:orassh://oracle@db1.example.com:2222|ORCL/ORCLPDB1?env.NLS_LANG=AMERICAN_AMERICA.AL32UTF8");
        assertEquals(2222, u.port());
        assertEquals("ORCL", u.sid());
        assertEquals("ORCLPDB1", u.service());
        assertEquals("AMERICAN_AMERICA.AL32UTF8", u.env().get("NLS_LANG"));
    }

    @Test
    void parsesSidOnlyForOsLogin() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@db1.example.com|ORCL", "/ as sysdba", null);
        assertEquals("ORCL", u.sid());
        assertNull(u.service());
        assertTrue(u.osAuthentication());
        assertTrue(u.sysdba());
        assertEquals("/", u.user());
        assertEquals("", u.password());
    }

    @Test
    void osLoginWithContainerKeepsTheNameAsContainer() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@db1.example.com|freedb1/db1", "/ as sysdba", null);
        assertEquals("freedb1", u.sid());
        assertEquals("db1", u.container());
        assertTrue(u.osAuthentication());
    }

    @Test
    void osLoginWithoutContainerHasNone() throws Exception {
        assertNull(parse("jdbc:orassh://oracle@h|ORCL", "/ as sysdba", null).container());
    }

    @Test
    void ordinaryUserHasNoContainerOnlyAService() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@h|ORCL/PDB1", "scott", "tiger");
        assertNull(u.container());
        assertEquals("PDB1", u.service());
    }

    @Test
    void parsesTnsAndKeyFile() throws Exception {
        ConnectionUrl u = parse(
                "jdbc:orassh://oracle@db1.example.com/PROD?dbType=tns&ssh.keyFile=/home/me/.ssh/id_ed25519");
        assertEquals(ConnectionUrl.DbType.TNS, u.dbType());
        assertEquals("PROD", u.service());
        assertEquals("/home/me/.ssh/id_ed25519", u.sshKeyFile());
    }

    @Test
    void parsesTnsWithSid() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://oracle@h|ORCL/PROD?dbType=tns");
        assertEquals(ConnectionUrl.DbType.TNS, u.dbType());
        assertEquals("ORCL", u.sid());
        assertEquals("PROD", u.service());
    }

    @Test
    void parsesIpv6() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://me@[::1]:2200/X");
        assertEquals("::1", u.host());
        assertEquals(2200, u.port());
        assertEquals(22, parse("jdbc:orassh://me@[::1]/X").port());
        ConnectionUrl v = parse("jdbc:orassh://me@[::1]:2200|ORCL/X");
        assertEquals("::1", v.host());
        assertEquals(2200, v.port());
        assertEquals("ORCL", v.sid());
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
        Properties p = creds();
        p.setProperty("ssh.user", "fromprops");
        p.setProperty("ssh.password", "sshpw");
        p.setProperty("ssh.keyPassphrase", "phrase");
        p.setProperty("env.ORACLE_HOME", "/u01/app");
        p.setProperty("sqlplus.path", "/u01/app/bin/sqlplus");
        p.setProperty("dbType", "tns");
        ConnectionUrl u = ConnectionUrl.parse("jdbc:orassh://h/X?dbType=service&ssh.user=fromquery", p);
        assertEquals("fromprops", u.sshUser());
        assertEquals(ConnectionUrl.DbType.TNS, u.dbType());
        assertEquals("scott", u.user());
        assertEquals("tiger", u.password());
        assertEquals("sshpw", u.sshPassword());
        assertEquals("phrase", u.sshKeyPassphrase());
        assertEquals("/u01/app", u.env().get("ORACLE_HOME"));
        assertEquals("/u01/app/bin/sqlplus", u.sqlplusPath());
    }

    @Test
    void urlUserWinsOverSshUserProperty() throws Exception {
        Properties p = creds();
        p.setProperty("ssh.user", "other");
        assertEquals("me", ConnectionUrl.parse("jdbc:orassh://me@h/X", p).sshUser());
    }

    @Test
    void recognisesAsSysdbaCaseInsensitively() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://me@h/X", "sys as sysdba", "tiger");
        assertEquals("sys", u.user());
        assertTrue(u.sysdba());
        assertFalse(u.osAuthentication());
        assertEquals("tiger", u.password());
        ConnectionUrl v = parse("jdbc:orassh://me@h/X", " SYS  AS  SYSDBA ", "tiger");
        assertEquals("SYS", v.user());
        assertTrue(v.sysdba());
        assertTrue(parse("jdbc:orassh://me@h|ORCL", "/ AS SYSDBA", null).osAuthentication());
    }

    @Test
    void splitsSudoPasswordAtTheFirstBar() throws Exception {
        Properties p = creds();
        p.setProperty("sudo", "oracle");
        p.setProperty("password", "sshpw|ti|ger");
        ConnectionUrl u = ConnectionUrl.parse("jdbc:orassh://me@h/X", p);
        assertEquals("oracle", u.sudo());
        assertEquals("ti|ger", u.password());
        assertEquals("sshpw", u.sudoPassword());
    }

    @Test
    void osLoginWithSudoTakesOnlyTheSudoPassword() throws Exception {
        Properties p = new Properties();
        p.setProperty("user", "/ as sysdba");
        p.setProperty("sudo", "oracle");
        p.setProperty("password", "sshpw|");
        ConnectionUrl u = ConnectionUrl.parse("jdbc:orassh://me@h|ORCL", p);
        assertEquals("", u.password());
        assertEquals("sshpw", u.sudoPassword());
    }

    @Test
    void barIsAnOrdinaryPasswordCharacterWithoutSudo() throws Exception {
        ConnectionUrl u = parse("jdbc:orassh://me@h/X", "scott", "a|b");
        assertEquals("a|b", u.password());
        assertNull(u.sudoPassword());
    }

    @Test
    void rejectsMissingSlashes() {
        String m = "Invalid orassh URL: expected jdbc:orassh://[user@]host[:port][|SID][/servicename]";
        assertInvalid("jdbc:orassh:", m);
        assertInvalid("jdbc:orassh:me@h/X", m);
        assertInvalid("jdbc:orassh://me@[::1]x/X", m);
    }

    @Test
    void rejectsMissingHost() {
        assertInvalid("jdbc:orassh:///X", "Invalid orassh URL: host is missing");
        assertInvalid("jdbc:orassh://me@/X", "Invalid orassh URL: host is missing");
        assertInvalid("jdbc:orassh://me@|ORCL/X", "Invalid orassh URL: host is missing");
    }

    @Test
    void rejectsBadPort() {
        assertInvalid("jdbc:orassh://me@h:0/X", "Invalid orassh URL: port must be 1-65535, was \"0\"");
        assertInvalid("jdbc:orassh://me@h:65536/X", "Invalid orassh URL: port must be 1-65535, was \"65536\"");
        assertInvalid("jdbc:orassh://me@h:abc/X", "Invalid orassh URL: port must be 1-65535, was \"abc\"");
        assertInvalid("jdbc:orassh://me@h:/X", "Invalid orassh URL: port must be 1-65535, was \"\"");
    }

    @Test
    void rejectsEmptySid() {
        assertInvalid("jdbc:orassh://me@h|/X", "Invalid orassh URL: SID is empty");
        assertInvalid("jdbc:orassh://me@h|", "Invalid orassh URL: SID is empty");
    }

    @Test
    void rejectsMissingDatabase() {
        String m = "Invalid orassh URL: database is missing (use host/servicename or host|SID/servicename)";
        assertInvalid("jdbc:orassh://me@h", m);
        assertInvalid("jdbc:orassh://me@h/", m);
        assertInvalid("jdbc:orassh://me@h?dbType=tns", m);
    }

    @Test
    void rejectsSidWithoutServiceForOrdinaryUser() {
        assertInvalid("jdbc:orassh://me@h|ORCL",
                "Invalid orassh URL: service name is required with a SID unless the user is \"/ as sysdba\""
                        + " (use host|SID/servicename)");
    }

    @Test
    void rejectsOsLoginWithoutSidOrWithService() {
        assertFails("Invalid orassh URL: \"/ as sysdba\" requires host|SID",
                () -> parse("jdbc:orassh://me@h/X", "/ as sysdba", null));
        assertFails("Invalid orassh URL: \"/ as sysdba\" requires host|SID",
                () -> parse("jdbc:orassh://me@h", "/ as sysdba", null));
        assertFails("Invalid orassh URL: container name for \"/ as sysdba\" has characters that are not allowed: a b",
                () -> parse("jdbc:orassh://me@h|ORCL/a%20b", "/ as sysdba", null));
        assertFails("Invalid orassh URL: container name for \"/ as sysdba\" has characters that are not allowed: x;drop",
                () -> parse("jdbc:orassh://me@h|ORCL/x;drop", "/ as sysdba", null));
        assertFails("Invalid orassh URL: dbType=tns cannot be combined with \"/ as sysdba\"",
                () -> parse("jdbc:orassh://me@h|ORCL?dbType=tns", "/ as sysdba", null));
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
                "Invalid orassh URL: dbType must be service or tns, was \"foo\"");
        assertInvalid("jdbc:orassh://me@h|ORCL/X?dbType=sid",
                "Invalid orassh URL: dbType=sid is no longer supported, use host|SID/servicename");
    }

    @Test
    void rejectsUnknownProperty() {
        SQLException e = assertThrows(SQLException.class, () -> parse("jdbc:orassh://me@h/X?ssh.kyefile=x"));
        assertEquals("Unknown property: ssh.kyefile", e.getMessage());
        assertEquals("08001", e.getSQLState());
        assertThrows(SQLException.class, () -> parse("jdbc:orassh://me@h/X?env.=x"));
    }

    @Test
    void sshAgentIsOnUnlessTurnedOff() throws SQLException {
        assertTrue(parse("jdbc:orassh://me@h/X").sshAgent());
        assertTrue(parse("jdbc:orassh://me@h/X?ssh.agent=yes").sshAgent());
        assertFalse(parse("jdbc:orassh://me@h/X?ssh.agent=no").sshAgent());
        assertInvalid("jdbc:orassh://me@h/X?ssh.agent=true",
                "Invalid orassh URL: ssh.agent must be yes or no, was \"true\"");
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
    void rejectsMissingUserAndPassword() {
        assertFails("Missing property: user", () -> parse("jdbc:orassh://me@h/X", null, "tiger"));
        assertFails("Missing property: user", () -> ConnectionUrl.parse("jdbc:orassh://me@h/X", null));
        assertFails("Missing property: password", () -> parse("jdbc:orassh://me@h/X", "scott", null));
        assertFails("Missing property: password", () -> parse("jdbc:orassh://me@h/X", "sys as sysdba", null));
    }

    @Test
    void rejectsPasswordWithDoubleQuoteWithoutEchoingIt() {
        assertFails("Password must not contain a double quote",
                () -> parse("jdbc:orassh://me@h/X", "scott", "ti\"ger"));
    }

    @Test
    void rejectsSudoWithoutStackedPassword() {
        String m = "With sudo the password must be \"sudopassword|databasepassword\"";
        Properties p = creds();
        p.setProperty("sudo", "oracle");
        assertFails(m, () -> ConnectionUrl.parse("jdbc:orassh://me@h/X", p));
        p.remove("password");
        assertFails(m, () -> ConnectionUrl.parse("jdbc:orassh://me@h/X", p));
    }

    @Test
    void rejectsEmptyAndNull() {
        assertInvalid("", "Invalid orassh URL: expected a URL starting with jdbc:orassh:");
        assertThrows(SQLException.class, () -> parse(null));
        assertThrows(SQLException.class, () -> parse("jdbc:oracle:thin:@h:1521/X"));
    }

    @Test
    void acceptsIsPrefixOnlyAndCaseSensitive() {
        assertFalse(ConnectionUrl.accepts(null));
        assertFalse(ConnectionUrl.accepts(""));
        assertFalse(ConnectionUrl.accepts("jdbc:oracle:thin:@h:1521/X"));
        assertFalse(ConnectionUrl.accepts("jdbc:ORASSH://h/X"));
        assertTrue(ConnectionUrl.accepts("jdbc:orassh:"));
    }

    @Test
    void logPropertiesComeFromTheUrlOrProperties() throws SQLException {
        ConnectionUrl url = ConnectionUrl.parse(
                "jdbc:orassh://oracle@dbhost/PDB1?log.level=Debug&log.file=%7E/orassh.log", login());
        assertEquals(LogLevel.DEBUG, url.logLevel());
        assertEquals("~/orassh.log", url.logFile());
        Properties p = login();
        p.setProperty("log.level", "trace");
        assertEquals(LogLevel.TRACE, ConnectionUrl.parse("jdbc:orassh://oracle@dbhost/PDB1?log.level=info", p).logLevel());
    }

    @Test
    void logIsOffAndHasNoFileByDefault() throws SQLException {
        ConnectionUrl url = ConnectionUrl.parse("jdbc:orassh://oracle@dbhost/PDB1", login());
        assertEquals(LogLevel.OFF, url.logLevel());
        assertNull(url.logFile());
    }

    @Test
    void unknownLogLevelIsRejected() {
        SQLException e = assertThrows(SQLException.class,
                () -> ConnectionUrl.parse("jdbc:orassh://oracle@dbhost/PDB1?log.level=verbose", login()));
        assertEquals("Invalid value for log.level: \"verbose\". Use off, error, info, debug or trace", e.getMessage());
        assertEquals("08001", e.getSQLState());
    }

    private static Properties login() {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        return p;
    }
}
