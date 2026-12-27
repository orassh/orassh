package se.orassh.jdbc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RowSpoolTest {

    @TempDir
    Path dir;

    private static long count(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.count();
        }
    }

    @Test
    void rowsComeBackInTheOrderTheyWereAdded() throws Exception {
        RowSpool spool = new RowSpool(1000, dir, () -> { });
        spool.add("a");
        spool.add("b");
        assertEquals("a", spool.poll());
        assertEquals("b", spool.poll());
        assertNull(spool.poll());
    }

    @Test
    void smallResultsStayInMemory() throws Exception {
        RowSpool spool = new RowSpool(1000, dir, () -> { });
        for (int i = 0; i < 100; i++) {
            spool.add("row " + i);
        }
        assertFalse(spool.usesFile());
        assertEquals(0, count(dir));
    }

    @Test
    void whatDoesNotFitInMemoryGoesToAFileAndStaysInOrder() throws Exception {
        RowSpool spool = new RowSpool(30, dir, () -> { });
        for (int i = 0; i < 20; i++) {
            spool.add("row number " + i);
        }
        assertTrue(spool.usesFile());
        assertEquals(1, count(dir));
        for (int i = 0; i < 20; i++) {
            assertEquals("row number " + i, spool.poll());
        }
        assertNull(spool.poll());
    }

    @Test
    void rowsWithLineBreaksQuotesAndNonAsciiSurviveTheFile() throws Exception {
        RowSpool spool = new RowSpool(0, dir, () -> { });
        String odd = "\"a\nb\",\"åäö €\"\r\n\"\"";
        spool.add(odd);
        spool.add("");
        assertEquals(odd, spool.poll());
        assertEquals("", spool.poll());
    }

    @Test
    void theFileCanBeReadByTheUserOnly() throws Exception {
        RowSpool spool = new RowSpool(0, dir, () -> { });
        spool.add("x");
        if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
            assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    Files.getPosixFilePermissions(spool.file()));
        }
        spool.close();
    }

    @Test
    void theFileIsDeletedWhenTheLastRowIsRead() throws Exception {
        RowSpool spool = new RowSpool(0, dir, () -> { });
        spool.add("x");
        spool.add("y");
        assertEquals("x", spool.poll());
        assertEquals(1, count(dir));
        assertEquals("y", spool.poll());
        assertEquals(0, count(dir));
        assertNull(spool.poll());
    }

    @Test
    void theFileIsDeletedWhenTheSpoolIsClosedHalfRead() throws Exception {
        int[] closed = {0};
        RowSpool spool = new RowSpool(0, dir, () -> closed[0]++);
        spool.add("x");
        spool.add("y");
        spool.poll();
        spool.close();
        spool.close();
        assertEquals(0, count(dir));
        assertEquals(1, closed[0], "reported once");
        assertNull(spool.poll());
    }

    @Test
    void closingTheRegistryClosesEverySpoolThatIsStillOpen() throws Exception {
        RowSpools spools = new RowSpools(0, dir);
        RowSpool a = spools.create();
        RowSpool b = spools.create();
        a.add("1");
        b.add("2");
        b.close();
        assertEquals(1, count(dir));
        spools.closeAll();
        assertEquals(0, count(dir));
        assertNull(a.poll());
    }
}
