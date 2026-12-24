package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the driver does with recorded sqlplus output during login, without any network. */
class SqlplusLoginTest {

    private static final String CONNECT = "scott/\"tiger\"@//localhost/PDB1";

    private static ConnectionUrl url(String user, String password) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", user);
        p.setProperty("password", password);
        return ConnectionUrl.parse("jdbc:orassh://oracle@dbhost/PDB1", p);
    }

    private static SQLException loginFails(FakeLineChannel channel) throws SQLException {
        return assertThrows(SQLException.class,
                () -> new SqlplusLogin(channel, () -> 0L).run(url("scott", "tiger"), CONNECT, 1000));
    }

    @Test
    void successfulLoginSendsSettingsConnectAndProbe() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        new SqlplusLogin(channel, () -> 0L).run(url("scott", "tiger"), CONNECT, 1000);

        assertEquals(4, channel.sent.size());
        assertTrue(channel.sent.get(0).startsWith("set linesize 32767 "));
        assertEquals("connect " + CONNECT, channel.sent.get(1));
        assertEquals("select 'ORASSH' || '_READY' from dual;", channel.sent.get(2),
                "the marker is split so that the echo of the command cannot match it");
        assertEquals("prompt ORASSH_END", channel.sent.get(3));
    }

    @Test
    void outputBeforeTheTerminalMarkerIsLoggedAtDebug() throws Exception {
        LogTestSupport.ListSink sink = new LogTestSupport.ListSink();
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORACLE_SID = [ORCL] ?", "ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        new SqlplusLogin(channel, () -> 0L, LogTestSupport.log(LogLevel.DEBUG, sink, url("scott", "tiger")))
                .run(url("scott", "tiger"), CONNECT, 1000);

        assertEquals(java.util.List.of("DEBUG [c3f9] Output before ORASSH_TTY: ORACLE_SID = [ORCL] ?"), sink.lines);
    }

    @Test
    void wrongPasswordIsAuthenticationFailure() throws Exception {
        SQLException e = loginFails(new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ERROR:", "ORA-01017: invalid username/password; logon denied", "ORASSH_END"));
        assertEquals("28000", e.getSQLState());
        assertEquals(1017, e.getErrorCode());
    }

    @Test
    void unknownServiceIsUnreachable() throws Exception {
        SQLException e = loginFails(new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ERROR:", "ORA-12514: TNS:listener does not currently know of service", "ORASSH_END"));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("Database is not available"));
    }

    @Test
    void missingSqlplusIsReportedWithExitStatus() throws Exception {
        SQLException e = loginFails(new FakeLineChannel().reply("sh: sqlplus: not found").exitsWith(127));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("sqlplus was not found on dbhost"), e.getMessage());
        assertTrue(e.getMessage().contains("env.ORACLE_HOME or sqlplus.path"), e.getMessage());
    }

    @Test
    void missingOraenvNamesTheServerAndSidAndSuggestsAWayOut() throws Exception {
        SQLException e = assertThrows(SQLException.class, () -> new SqlplusLogin(
                new FakeLineChannel().reply("ORASSH_NO_ORAENV").exitsWith(1), () -> 0L)
                .run(sidUrl(), CONNECT, 1000));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("oraenv was not found on dbhost"), e.getMessage());
        assertTrue(e.getMessage().contains("ORCL") && e.getMessage().contains("env.ORACLE_HOME"), e.getMessage());
    }

    @Test
    void sidWithoutSqlplusInTheHomeNamesTheServerAndSid() throws Exception {
        SQLException e = assertThrows(SQLException.class, () -> new SqlplusLogin(
                new FakeLineChannel().reply("ORASSH_NO_ORACLE_HOME").exitsWith(1), () -> 0L)
                .run(sidUrl(), CONNECT, 1000));
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().contains("dbhost") && e.getMessage().contains("ORCL")
                && e.getMessage().contains("/etc/oratab"), e.getMessage());
    }

    private static ConnectionUrl sidUrl() throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        return ConnectionUrl.parse("jdbc:orassh://oracle@dbhost|ORCL/PDB1", p);
    }

    @Test
    void streamEndingBeforeTheTerminalIsReadyIsALostConnection() throws Exception {
        SQLException e = loginFails(new FakeLineChannel().reply());
        assertEquals("08006", e.getSQLState());
    }

    @Test
    void silenceIsATimeout() throws Exception {
        SQLException e = loginFails(new FakeLineChannel().reply().endsWithTimeout());
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("Timed out waiting for sqlplus"));
    }

    @Test
    void streamEndingAfterConnectIsALostConnection() throws Exception {
        SQLException e = loginFails(new FakeLineChannel().reply("ORASSH_TTY").reply("ERROR:"));
        assertEquals("08006", e.getSQLState());
    }

    @Test
    void preconditionsAreCheckedBeforeAnythingIsOpened() throws Exception {
        assertDoesNotThrow(() -> SqlplusLogin.requireSupported(url("scott", "tiger")));
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        p.setProperty("sudo", "oracle");
        SQLException sudo = assertThrows(SQLException.class, () -> SqlplusLogin.requireSupported(
                ConnectionUrl.parse("jdbc:orassh://oracle@dbhost/PDB1", p)));
        assertEquals("08001", sudo.getSQLState());
    }
}
