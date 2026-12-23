package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionTest {

    private final FakeLineChannel channel = new FakeLineChannel();
    private final List<Long> sleeps = new ArrayList<>();
    private int done;
    private int abandoned;
    private boolean sessionClosed;

    private final Execution.Host host = new Execution.Host() {
        @Override public void statementDone() { done++; }
        @Override public void abandonSession() { abandoned++; }
        @Override public boolean isSessionClosed() { return sessionClosed; }
    };

    private Execution execution() {
        return new Execution("7", channel, host, () -> 0L, sleeps::add);
    }

    private Execution started() throws SQLException {
        Execution e = execution();
        e.start(SqlText.parse("select 1 from dual"), 500);
        return e;
    }

    @Test
    void sendsTheStatementBetweenMarkers() throws Exception {
        started();
        String sent = channel.sentRaw.get(0);
        assertTrue(sent.startsWith("set arraysize 500\nprompt ORASSH_BEGIN_7\nselect 1 from dual"), sent);
        assertTrue(sent.endsWith("\n/\nprompt ORASSH_END_7\n"), sent);
    }

    @Test
    void readsLinesBetweenTheMarkersAndEndsAtTheEndMarker() throws Exception {
        channel.incoming("old", "ORASSH_BEGIN_7", "\"A\"", "\"1\"", "ORASSH_END_7");
        Execution e = started();
        assertEquals("\"A\"", e.awaitBegin());
        assertEquals("\"1\"", e.next());
        assertNull(e.next());
        assertTrue(e.isFinished());
        assertEquals(1, done);
    }

    @Test
    void skipsMarkersLeftFromEarlierStatements() throws Exception {
        channel.incoming("ORASSH_BEGIN_7", "ORASSH_CANCEL_3", "ORASSH_END_6", "x", "ORASSH_END_7");
        Execution e = started();
        assertEquals("x", e.awaitBegin());
        assertNull(e.next());
    }

    @Test
    void replayedLinesComeFirst() throws Exception {
        channel.incoming("ORASSH_END_7");
        Execution e = started();
        e.replay(List.of("a", "b"));
        assertEquals("a", e.next());
        assertEquals("b", e.next());
        assertNull(e.next());
    }

    @Test
    void endOfStreamIsALostConnection() throws Exception {
        channel.thenEof();
        SQLException e = assertThrows(SQLException.class, () -> started().next());
        assertEquals(SqlStates.LOST, e.getSQLState());
        assertEquals(1, done);
    }

    @Test
    void endOfStreamAfterCloseIsAClosedConnection() throws Exception {
        channel.thenEof();
        sessionClosed = true;
        SQLException e = assertThrows(SQLException.class, () -> started().next());
        assertEquals("08003", e.getSQLState());
    }

    @Test
    void cancelSendsCtrlCThenAnEmptyLineAndItsOwnMarker() throws Exception {
        Execution e = started();
        e.cancel();
        e.cancel(); // the second one does nothing
        assertEquals(List.of("set arraysize 500\nprompt ORASSH_BEGIN_7\nselect 1 from dual\n/\nprompt ORASSH_END_7\n",
                "\u0003", "\n", "prompt ORASSH_CANCEL_7\n"), channel.sentRaw);
        assertEquals(List.of(300L), sleeps);
    }

    @Test
    void cancelDoesNothingBeforeTheStatementIsSent() {
        execution().cancel();
        assertTrue(channel.sentRaw.isEmpty());
    }

    @Test
    void afterCancelTheEndMarkerIsNotTheEndButTheCancelMarkerIs() throws Exception {
        channel.incoming("ORASSH_BEGIN_7", "row", "ORASSH_END_7", "ORA-01013: user requested cancel", "ORASSH_CANCEL_7");
        Execution e = started();
        assertEquals("row", e.awaitBegin());
        e.cancel();
        assertEquals("ORA-01013: user requested cancel", e.next());
        assertNull(e.next());
        assertEquals(1, done);
    }

    @Test
    void closeWithTheEndMarkerWaitingSendsNoCtrlC() throws Exception {
        channel.incoming("row", "ORASSH_END_7");
        Execution e = started();
        e.close();
        assertEquals(1, channel.sentRaw.size());
        assertEquals(1, done);
    }

    @Test
    void closeOnAHalfReadStatementCancelsAndReadsToTheCancelMarker() throws Exception {
        Execution e = started();
        channel.incoming("row", "row").afterCtrlC("ORA-01013: user requested cancel", "ORASSH_CANCEL_7");
        e.close();
        assertTrue(channel.sentRaw.contains("\u0003"));
        assertTrue(e.isFinished());
        assertEquals(1, done);
        assertEquals(0, abandoned);
    }

    @Test
    void closeWhenSqlplusStaysSilentAbandonsTheSession() throws Exception {
        Execution e = started();
        e.close();
        assertEquals(1, abandoned);
        assertEquals(1, done);
        assertTrue(e.isFinished());
    }

    @Test
    void drainWhenTheConnectionEndsFinishesWithoutError() throws Exception {
        channel.thenEof();
        Execution e = started();
        e.drain();
        assertTrue(e.isFinished());
        assertEquals(0, abandoned);
    }

    @Test
    void releasesTheStatementOnlyOnce() throws Exception {
        channel.incoming("ORASSH_END_7");
        Execution e = started();
        assertNull(e.next());
        e.close();
        assertEquals(1, done);
    }

    @Test
    void runThrowsTheFirstError() {
        channel.incoming("ORASSH_BEGIN_7", "ORA-00942: table or view does not exist", "ORASSH_END_7");
        SQLException e = assertThrows(SQLException.class, () -> execution().run("commit"));
        assertEquals(942, e.getErrorCode());
    }

    @Test
    void timedOutTurnsCancelErrorIntoATimeout() throws Exception {
        Execution e = execution();
        e.setTimedOut();
        assertTrue(e.isTimedOut());
        assertThrows(java.sql.SQLTimeoutException.class,
                () -> e.throwError(List.of("ORA-01013: user requested cancel of current operation")));
    }

    @Test
    void nothingIsFinishedUntilTheEndComes() throws Exception {
        assertFalse(started().isFinished());
    }

    @Test
    void dataLinesThatLookLikeMarkersWithoutTheNonceComeBackUnchanged() throws Exception {
        Execution e = new Execution("abc123_7", channel, host, () -> 0L, sleeps::add);
        channel.incoming("ORASSH_BEGIN_abc123_7", "\"A\"", "ORASSH_END_7", "ORASSH_END_1", "ORASSH_CANCEL_abc123_6",
                "ORASSH_END_abc123_7");
        e.start(SqlText.parse("select 1 from dual"), 500);
        assertEquals("\"A\"", e.awaitBegin());
        assertEquals("ORASSH_END_7", e.next());
        assertEquals("ORASSH_END_1", e.next());
        assertNull(e.next()); // the stale marker of the same session is skipped, the real end ends it
        assertTrue(e.isFinished());
    }
}
