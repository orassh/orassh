package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

class FetchAndErrorTest {

    @Test
    void rowsPerFetchIsTheFetchSizeButAtMost500() {
        assertEquals(500, SqlplusSession.rowsPerFetch(0));
        assertEquals(500, SqlplusSession.rowsPerFetch(-1));
        assertEquals(500, SqlplusSession.rowsPerFetch(1000));
        assertEquals(500, SqlplusSession.rowsPerFetch(500));
        assertEquals(499, SqlplusSession.rowsPerFetch(499));
        assertEquals(100, SqlplusSession.rowsPerFetch(100));
        assertEquals(1, SqlplusSession.rowsPerFetch(1));
    }

    @Test
    void anOraLineBecomesAnException() {
        SQLException e = SqlplusSession.errorOf("ORA-00942: table or view does not exist", false);
        assertEquals(942, e.getErrorCode());
        assertEquals("42000", e.getSQLState());
        assertEquals("ORA-00942: table or view does not exist", e.getMessage());
    }

    @Test
    void anSp2LineBecomesAnException() {
        SQLException e = SqlplusSession.errorOf("SP2-0734: unknown command beginning \"foo\"", false);
        assertEquals(734, e.getErrorCode());
    }

    @Test
    void cancelIsATimeoutOnlyWhenTheTimerFired() {
        assertInstanceOf(SQLTimeoutException.class,
                SqlplusSession.errorOf("ORA-01013: user requested cancel of current operation", true));
        SQLException e = SqlplusSession.errorOf("ORA-01013: user requested cancel of current operation", false);
        assertEquals(1013, e.getErrorCode());
        assertEquals("72000", e.getSQLState());
    }

    @Test
    void otherLinesAreNotErrors() {
        assertNull(SqlplusSession.errorOf("\"ORA-00001: text in a row\"", false));
        assertNull(SqlplusSession.errorOf("12", false));
        assertNull(SqlplusSession.errorOf("1 row deleted.", false));
    }
}
