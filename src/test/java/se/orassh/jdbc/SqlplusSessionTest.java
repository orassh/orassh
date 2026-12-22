package se.orassh.jdbc;

import com.jcraft.jsch.JSchException;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlplusSessionTest {

    private static ConnectionUrl url(String url, String... props) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        for (int i = 0; i < props.length; i += 2) {
            p.setProperty(props[i], props[i + 1]);
        }
        return ConnectionUrl.parse(url, p);
    }

    @Test
    void connectStringForEachDbType() throws Exception {
        assertEquals("scott/\"tiger\"@//localhost/PDB1",
                SqlplusSession.connectString(url("jdbc:orassh://o@h/PDB1"), "scott", "tiger"));
        assertEquals("scott/\"tiger\"@alias",
                SqlplusSession.connectString(url("jdbc:orassh://o@h/alias?dbType=tns"), "scott", "tiger"));
        assertEquals("sys/\"tiger\"@//localhost/PDB1 as sysdba",
                SqlplusSession.connectString(url("jdbc:orassh://o@h|ORCL/PDB1", "user", "sys as sysdba"), "sys", "tiger"));
        assertEquals("/ as sysdba",
                SqlplusSession.connectString(url("jdbc:orassh://o@h|ORCL", "user", "/ as sysdba"), "/", ""));
    }

    @Test
    void sidIsExportedAsOracleSid() throws Exception {
        assertEquals("stty -echo; export ORACLE_SID='ORCL'; echo ORASSH_TTY; exec 'sqlplus' -L -S /nolog",
                SqlplusSession.remoteCommand(url("jdbc:orassh://o@h|ORCL/PDB1")));
    }

    @Test
    void connectStringRejectsInjection() throws Exception {
        ConnectionUrl u = url("jdbc:orassh://o@h/PDB1");
        assertThrows(SQLException.class, () -> SqlplusSession.connectString(u, "scott", "a\"b"));
        assertThrows(SQLException.class, () -> SqlplusSession.connectString(u, "scott", "a\nhost rm"));
        assertThrows(SQLException.class, () -> SqlplusSession.connectString(u, "sc ott", "x"));
        assertThrows(SQLException.class,
                () -> SqlplusSession.connectString(url("jdbc:orassh://o@h/X%0Ahost"), "scott", "x"));
    }

    @Test
    void remoteCommandQuotesEnvironmentAndPath() throws Exception {
        String c = SqlplusSession.remoteCommand(url("jdbc:orassh://o@h/X",
                "env.ORACLE_HOME", "/opt/o'x", "sqlplus.path", "/opt/o x/bin/sqlplus"));
        assertEquals("stty -echo; export ORACLE_HOME='/opt/o'\\''x'; echo ORASSH_TTY; "
                + "exec '/opt/o x/bin/sqlplus' -L -S /nolog", c);
        assertThrows(SQLException.class, () -> SqlplusSession.remoteCommand(url("jdbc:orassh://o@h/X", "env.A B", "1")));
    }

    @Test
    void loginFailuresGetSqlStateAndOracleCode() throws Exception {
        ConnectionUrl u = url("jdbc:orassh://o@h/X", "user", "scott");
        SQLException bad = SqlplusSession.loginFailure(u, List.of("ERROR:", "ORA-01017: invalid username/password; logon denied"));
        assertEquals("28000", bad.getSQLState());
        assertEquals(1017, bad.getErrorCode());
        assertTrue(bad.getMessage().contains("scott"));

        SQLException down = SqlplusSession.loginFailure(u, List.of("ERROR:", "ORA-12541: TNS:no listener"));
        assertEquals("08001", down.getSQLState());
        assertEquals("08001", SqlplusSession.loginFailure(u, List.of("ORA-01034: ORACLE not available")).getSQLState());
        assertEquals("08004", SqlplusSession.loginFailure(u, List.of("ORA-99999: other")).getSQLState());
        assertEquals("08004", SqlplusSession.loginFailure(u, List.of("something odd")).getSQLState());
    }

    @Test
    void sshFailuresSayWhetherHostOrLoginIsWrong() throws Exception {
        ConnectionUrl u = url("jdbc:orassh://o@h:2222/X");
        SQLException auth = SqlplusSession.ssh(u, new JSchException("Auth fail for methods 'publickey'"));
        assertEquals("28000", auth.getSQLState());
        assertTrue(auth.getMessage().contains("h:2222"));
        SQLException unreachable = SqlplusSession.ssh(u, new JSchException("java.net.UnknownHostException: h"));
        assertEquals("08001", unreachable.getSQLState());
        assertTrue(unreachable.getMessage().contains("Cannot reach h:2222"));
        assertTrue(SqlplusSession.ssh(u, new JSchException("HostKey has been changed")).getMessage()
                .contains("ssh.strictHostKey"));
    }

    @Test
    void missingDatabaseCredentialsFailBeforeAnyNetworkUse() throws Exception {
        SQLException e = assertThrows(SQLException.class, () ->
                new Driver().connect("jdbc:orassh://o@127.0.0.1/X", new Properties()));
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void closedPortIsReportedAsUnreachable() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        p.setProperty("ssh.password", "x");
        SQLException e = assertThrows(SQLException.class, () ->
                new Driver().connect("jdbc:orassh://o@127.0.0.1:" + port + "/X", p));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("Cannot reach 127.0.0.1:" + port), e.getMessage());
    }
}
