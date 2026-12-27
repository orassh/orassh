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

    private static ConnectionUrl osLoginUrl(String address) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "/ as sysdba");
        return ConnectionUrl.parse("jdbc:orassh://oracle@dbhost" + address, p);
    }

    @Test
    void osLoginWithContainerSwitchesAfterConnect() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END")
                .reply("ORASSH_END");

        new SqlplusLogin(channel, () -> 0L).run(osLoginUrl("|free/db1"), "/ as sysdba", 1000);

        assertEquals("connect / as sysdba", channel.sent.get(1));
        assertEquals("alter session set container=db1;", channel.sent.get(4));
        assertEquals("prompt ORASSH_END", channel.sent.get(5));
    }

    @Test
    void osLoginWithoutContainerSendsNoSwitch() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        new SqlplusLogin(channel, () -> 0L).run(osLoginUrl("|free"), "/ as sysdba", 1000);

        assertEquals(4, channel.sent.size());
    }

    @Test
    void ordinaryUserGetsNoSwitchAndTheSameConnect() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        new SqlplusLogin(channel, () -> 0L).run(sidUrl(), CONNECT, 1000);

        assertEquals(4, channel.sent.size());
        assertEquals("connect " + CONNECT, channel.sent.get(1));
    }

    @Test
    void missingContainerFailsTheLoginWithCodeAndName() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END")
                .reply("ERROR at line 1:", "ORA-65011: Pluggable database NOPE does not exist.", "ORASSH_END");

        SQLException e = assertThrows(SQLException.class,
                () -> new SqlplusLogin(channel, () -> 0L).run(osLoginUrl("|free/nope"), "/ as sysdba", 1000));

        assertEquals(65011, e.getErrorCode());
        assertEquals("08004", e.getSQLState());
        assertTrue(e.getMessage().contains("nope") && e.getMessage().contains("ORA-65011"), e.getMessage());
    }

    @Test
    void connectionLostDuringTheSwitchIsALostConnection() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .reply("ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END")
                .reply();

        SQLException e = assertThrows(SQLException.class,
                () -> new SqlplusLogin(channel, () -> 0L).run(osLoginUrl("|free/db1"), "/ as sysdba", 1000));

        assertEquals("08006", e.getSQLState());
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
        assertDoesNotThrow(() -> SqlplusLogin.requireSupported(sudoUrl("sudopw|tiger")));
    }

    // ---- sudo ----------------------------------------------------------------------------------

    private static ConnectionUrl sudoUrl(String password) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", password);
        p.setProperty("sudo", "oracle");
        return ConnectionUrl.parse("jdbc:orassh://me@dbhost/PDB1", p);
    }

    private static SQLException sudoLoginFails(String password, FakeLineChannel channel) {
        return assertThrows(SQLException.class, () -> new SqlplusLogin(channel, () -> 0L)
                .run(sudoUrl(password), CONNECT, 1000));
    }

    @Test
    void sudoPasswordIsSentOnlyWhenSudoAsks() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .incoming("Last login: yesterday", "ORASSH_SUDO_PASSWORD", "", "ORASSH_SUDO_STARTED", "ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        new SqlplusLogin(channel, () -> 0L).run(sudoUrl("sudopw|tiger"), CONNECT, 1000);

        assertEquals(java.util.List.of("sudopw\n"), channel.sentRaw);
        assertTrue(channel.sent.stream().noneMatch(l -> l.contains("sudopw")), "never as a line to sqlplus");
    }

    @Test
    void sudoWithoutAQuestionSendsNoPassword() throws Exception {
        FakeLineChannel channel = new FakeLineChannel()
                .incoming("ORASSH_SUDO_STARTED", "ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        new SqlplusLogin(channel, () -> 0L).run(sudoUrl("|tiger"), CONNECT, 1000);

        assertTrue(channel.sentRaw.isEmpty());
    }

    @Test
    void whatTheProfilePrintsIsKeptOutOfTheLoginAndLoggedAtDebug() throws Exception {
        LogTestSupport.ListSink sink = new LogTestSupport.ListSink();
        FakeLineChannel channel = new FakeLineChannel()
                .incoming("Welcome to oracle", "ORASSH_SUDO_STARTED", "ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");

        ConnectionUrl url = sudoUrl("|tiger");
        new SqlplusLogin(channel, () -> 0L, LogTestSupport.log(LogLevel.DEBUG, sink, url))
                .run(url, CONNECT, 1000);

        assertEquals(java.util.List.of("DEBUG [c3f9] Output before ORASSH_TTY: Welcome to oracle"), sink.lines);
    }

    @Test
    void wrongSudoPasswordStopsAtTheSecondQuestionWithoutSendingItAgain() {
        FakeLineChannel channel = new FakeLineChannel()
                .incoming("ORASSH_SUDO_PASSWORD", "Sorry, try again.", "ORASSH_SUDO_PASSWORD");

        SQLException e = sudoLoginFails("wrong|tiger", channel);

        assertEquals("28000", e.getSQLState());
        assertEquals("The sudo password for oracle on dbhost was not accepted", e.getMessage());
        assertEquals(java.util.List.of("wrong\n"), channel.sentRaw);
    }

    @Test
    void missingSudoPasswordIsReportedWhenSudoAsks() {
        FakeLineChannel channel = new FakeLineChannel().incoming("ORASSH_SUDO_PASSWORD");

        SQLException e = sudoLoginFails("|tiger", channel);

        assertEquals("28000", e.getSQLState());
        assertTrue(e.getMessage().startsWith("sudo on dbhost asks for a password for oracle, but none was given"),
                e.getMessage());
        assertTrue(channel.sentRaw.isEmpty());
    }

    @Test
    void refusedSudoNamesTheUserAndShowsWhatSudoSaid() {
        FakeLineChannel channel = new FakeLineChannel()
                .incoming("ORASSH_SUDO_PASSWORD", "Sorry, user me is not allowed to execute as oracle").thenEof();

        SQLException e = sudoLoginFails("pw|tiger", channel);

        assertEquals("28000", e.getSQLState());
        assertTrue(e.getMessage().startsWith("sudo to oracle on dbhost was refused"), e.getMessage());
        assertTrue(e.getMessage().contains("Sorry, user me is not allowed"), e.getMessage());
    }

    @Test
    void sudoMissingOnTheServerIsReported() {
        SQLException e = sudoLoginFails("|tiger", new FakeLineChannel().incoming("ORASSH_NO_SUDO").thenEof());
        assertEquals("08001", e.getSQLState());
        assertEquals("sudo was not found on dbhost", e.getMessage());
    }

    @Test
    void sqlplusMissingAfterSudoIsStillReportedAsSuch() {
        FakeLineChannel channel = new FakeLineChannel()
                .incoming("ORASSH_SUDO_STARTED", "sh: sqlplus: not found").thenEof().exitsWith(127);

        SQLException e = sudoLoginFails("|tiger", channel);

        assertTrue(e.getMessage().startsWith("sqlplus was not found on dbhost"), e.getMessage());
    }

    @Test
    void silenceAtTheSudoQuestionIsATimeout() {
        SQLException e = sudoLoginFails("|tiger", new FakeLineChannel());
        assertEquals("08001", e.getSQLState());
        assertTrue(e.getMessage().startsWith("Timed out waiting for sudo"), e.getMessage());
    }

    @Test
    void sudoPasswordIsMaskedInTheTraceLog() throws Exception {
        LogTestSupport.ListSink sink = new LogTestSupport.ListSink();
        ConnectionUrl url = sudoUrl("sudopw|tiger");
        FakeLineChannel inner = new FakeLineChannel().incoming("ORASSH_SUDO_PASSWORD", "ORASSH_SUDO_STARTED", "ORASSH_TTY")
                .reply("ORASSH_READY", "ORASSH_END");
        LineChannel channel = new LoggingLineChannel(inner, LogTestSupport.log(LogLevel.TRACE, sink, url));

        new SqlplusLogin(channel, () -> 0L).run(url, CONNECT, 1000);

        assertTrue(sink.lines.contains("TRACE [c3f9] > ***"), sink.lines.toString());
        assertTrue(sink.lines.stream().noneMatch(l -> l.contains("sudopw")), sink.lines.toString());
    }
}
