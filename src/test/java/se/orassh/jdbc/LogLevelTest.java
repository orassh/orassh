package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogLevelTest {

    @Test
    void notSetMeansOff() throws SQLException {
        assertEquals(LogLevel.OFF, LogLevel.parse(null));
        assertEquals(LogLevel.OFF, LogLevel.parse(""));
    }

    @Test
    void capitalsDoNotMatter() throws SQLException {
        assertEquals(LogLevel.DEBUG, LogLevel.parse("Debug"));
        assertEquals(LogLevel.TRACE, LogLevel.parse("TRACE"));
        assertEquals(LogLevel.ERROR, LogLevel.parse("error"));
    }

    @Test
    void unknownValueSaysWhatIsAllowed() {
        SQLException e = assertThrows(SQLException.class, () -> LogLevel.parse("verbose"));
        assertEquals("Invalid value for log.level: \"verbose\". Use off, error, info, debug or trace",
                e.getMessage());
        assertEquals("08001", e.getSQLState());
    }

    @Test
    void levelsAreCumulative() {
        assertTrue(LogLevel.DEBUG.writes(LogLevel.ERROR));
        assertTrue(LogLevel.DEBUG.writes(LogLevel.INFO));
        assertTrue(LogLevel.DEBUG.writes(LogLevel.DEBUG));
        assertFalse(LogLevel.DEBUG.writes(LogLevel.TRACE));
        assertFalse(LogLevel.OFF.writes(LogLevel.ERROR));
    }
}
