package se.orassh.jdbc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A half-read result that is read away to let the next statement run: what the reader sees afterwards. */
class ReadAheadTest {

    @TempDir
    Path dir;

    private final AtomicInteger released = new AtomicInteger();
    private final Execution.Host host = new Execution.Host() {
        @Override public void statementDone() { released.incrementAndGet(); }
        @Override public void abandonSession() { }
        @Override public boolean isSessionClosed() { return false; }
    };

    private OrasshResultSet open(LineChannel channel, long memoryLimit, int maxRows) throws SQLException {
        Execution exec = new Execution("7", channel, host, System::nanoTime, millis -> { });
        exec.start(SqlText.parse("select a from t"), 500);
        String header = exec.awaitBegin();
        return new OrasshResultSet(exec, null, header, 0, maxRows, () -> { }, null, new RowSpools(memoryLimit, dir));
    }

    private static String[] rows(int from, int to) {
        List<String> lines = new ArrayList<>();
        lines.add("ORASSH_BEGIN_7");
        lines.add("\"A\"");
        for (int i = from; i <= to; i++) {
            lines.add("\"row " + i + "\"");
        }
        lines.add("ORASSH_END_7");
        return lines.toArray(new String[0]);
    }

    private static void awaitReleased(AtomicInteger released) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (released.get() == 0) {
            if (System.nanoTime() > end) {
                throw new AssertionError("the session was never released");
            }
            Thread.sleep(5);
        }
    }

    private static long filesIn(Path dir) throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return files.count();
        }
    }

    @Test
    void theRestIsReadAwayInMemoryAndTheSessionIsReleased() throws Exception {
        OrasshResultSet rs = open(new FakeLineChannel().incoming(rows(1, 5)), 1_000_000, 0);
        assertTrue(rs.next());
        assertEquals("row 1", rs.getString(1));
        rs.requestSpill();
        awaitReleased(released);
        for (int i = 2; i <= 5; i++) {
            assertTrue(rs.next());
            assertEquals("row " + i, rs.getString(1));
        }
        assertFalse(rs.next());
        assertEquals(1, released.get());
        assertEquals(0, filesIn(dir));
    }

    @Test
    void theRestGoesToAFileAboveTheMemoryLimitAndTheFileIsRemovedWhenRead() throws Exception {
        OrasshResultSet rs = open(new FakeLineChannel().incoming(rows(1, 200)), 50, 0);
        assertTrue(rs.next());
        rs.requestSpill();
        awaitReleased(released);
        assertEquals(1, filesIn(dir));
        for (int i = 2; i <= 200; i++) {
            assertTrue(rs.next());
            assertEquals("row " + i, rs.getString(1));
        }
        assertEquals(0, filesIn(dir), "gone when the last row is handed out");
        assertFalse(rs.next());
    }

    @Test
    void closingAHalfReadSpooledResultRemovesTheFile() throws Exception {
        OrasshResultSet rs = open(new FakeLineChannel().incoming(rows(1, 200)), 50, 0);
        rs.next();
        rs.requestSpill();
        awaitReleased(released);
        assertEquals(1, filesIn(dir));
        rs.close();
        assertEquals(0, filesIn(dir));
        assertTrue(rs.isClosed());
    }

    @Test
    void anErrorAfterSomeRowsIsThrownWhenTheReaderGetsThere() throws Exception {
        OrasshResultSet rs = open(new FakeLineChannel().incoming(
                "ORASSH_BEGIN_7", "\"A\"", "\"row 1\"", "\"row 2\"", "ORA-01476: divisor is equal to zero", "ORASSH_END_7"),
                1000, 0);
        assertTrue(rs.next());
        rs.requestSpill();
        awaitReleased(released);
        assertTrue(rs.next());
        assertEquals("row 2", rs.getString(1));
        SQLException e = assertThrows(SQLException.class, rs::next);
        assertEquals(1476, e.getErrorCode());
        assertFalse(rs.next());
    }

    @Test
    void maxRowsStillCutsTheResultAfterTheRestWasReadAway() throws Exception {
        OrasshResultSet rs = open(new FakeLineChannel().incoming(rows(1, 10)).afterCtrlC("ORASSH_CANCEL_7"), 1000, 4);
        assertTrue(rs.next());
        rs.requestSpill();
        awaitReleased(released);
        int count = 1;
        while (rs.next()) {
            count++;
            assertEquals("row " + count, rs.getString(1));
        }
        assertEquals(4, count);
    }

    @Test
    void aResultThatAlreadyEndedIsNotReadAwayAgain() throws Exception {
        OrasshResultSet rs = open(new FakeLineChannel().incoming(rows(1, 1)), 1000, 0);
        assertTrue(rs.next());
        assertFalse(rs.next());
        assertTrue(rs.isOver());
        rs.requestSpill();
        Thread.sleep(50);
        assertEquals(1, released.get());
    }

    @Test
    void closingWhileTheRestIsBeingReadAwayCancelsAndReleases() throws Exception {
        BlockingLineChannel channel = new BlockingLineChannel("ORASSH_CANCEL_7");
        channel.feed("ORASSH_BEGIN_7", "\"A\"", "\"row 1\"", "\"row 2\"");
        OrasshResultSet rs = open(channel, 1000, 0);
        assertTrue(rs.next());
        rs.requestSpill(); // blocks on the line that never comes
        Thread.sleep(100);
        CompletableFuture<Void> closing = CompletableFuture.runAsync(rs::close);
        closing.get(10, TimeUnit.SECONDS);
        assertEquals(1, channel.ctrlC);
        assertTrue(rs.isClosed());
        assertEquals(1, released.get());
        assertEquals(0, filesIn(dir));
    }

    @Test
    void cancelDuringTheReadAheadEndsTheResultWithTheCancelError() throws Exception {
        BlockingLineChannel channel = new BlockingLineChannel(
                "ORA-01013: user requested cancel of current operation", "ORASSH_END_7", "ORASSH_CANCEL_7");
        channel.feed("ORASSH_BEGIN_7", "\"A\"", "\"row 1\"", "\"row 2\"");
        OrasshResultSet rs = open(channel, 1000, 0);
        assertTrue(rs.next());
        rs.requestSpill();
        Thread.sleep(100);
        rs.exec().cancel(); // what Statement.cancel() and the timeout do
        awaitReleased(released);
        assertTrue(rs.next());
        assertEquals("row 2", rs.getString(1));
        assertEquals(1013, assertThrows(SQLException.class, rs::next).getErrorCode());
    }

    @Test
    void aReaderAndTheReadAheadTakeTurnsAndNoRowIsLostOrRepeated() throws Exception {
        int total = 3000;
        for (int round = 0; round < 5; round++) {
            released.set(0);
            OrasshResultSet rs = open(new FakeLineChannel().incoming(rows(1, total)), 2000, 0);
            List<String> seen = new ArrayList<>();
            CompletableFuture<Void> reader = CompletableFuture.runAsync(() -> {
                try {
                    while (rs.next()) {
                        seen.add(rs.getString(1));
                    }
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(round);
            rs.requestSpill();
            reader.get(30, TimeUnit.SECONDS);
            assertEquals(total, seen.size());
            for (int i = 0; i < total; i++) {
                assertEquals("row " + (i + 1), seen.get(i));
            }
            rs.close();
        }
        assertEquals(0, filesIn(dir));
    }
}
