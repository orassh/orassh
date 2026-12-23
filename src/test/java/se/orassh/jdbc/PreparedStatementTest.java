package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.sql.ParameterMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The parts of a prepared statement that need no session. */
class PreparedStatementTest {

    private static OrasshPreparedStatement prepare(String sql) throws SQLException {
        return new OrasshPreparedStatement(null, null, sql);
    }

    @Test
    void countsParametersAndDescribesThemAsText() throws Exception {
        OrasshPreparedStatement ps = prepare("select '?' from dual where a = ? and b = ?");
        ParameterMetaData md = ps.getParameterMetaData();
        assertEquals(2, md.getParameterCount());
        assertEquals(Types.VARCHAR, md.getParameterType(1));
        assertEquals(ParameterMetaData.parameterModeIn, md.getParameterMode(2));
        assertThrows(SQLException.class, () -> md.getParameterType(3));
        assertNull(ps.getMetaData());
    }

    @Test
    void anIndexOutsideTheParametersIsAnError() throws Exception {
        OrasshPreparedStatement ps = prepare("select ? from dual");
        assertThrows(SQLException.class, () -> ps.setString(0, "x"));
        assertThrows(SQLException.class, () -> ps.setInt(2, 1));
        ps.setString(1, "x");
    }

    @Test
    void anUnsetParameterIsAnErrorWithSqlState07001() throws Exception {
        OrasshPreparedStatement ps = prepare("select ? from dual");
        assertEquals("07001", assertThrows(SQLException.class, ps::addBatch).getSQLState());
        ps.setNull(1, Types.VARCHAR);
        ps.addBatch();
        ps.clearParameters();
        assertEquals("07001", assertThrows(SQLException.class, ps::addBatch).getSQLState());
    }

    @Test
    void streamsAndLobsAreNotSupported() throws Exception {
        OrasshPreparedStatement ps = prepare("select ? from dual");
        assertThrows(SQLFeatureNotSupportedException.class, () -> ps.setBinaryStream(1, new ByteArrayInputStream(new byte[0])));
        assertThrows(SQLFeatureNotSupportedException.class, () -> ps.setBlob(1, (java.sql.Blob) null));
        assertThrows(SQLFeatureNotSupportedException.class, () -> ps.setArray(1, null));
        assertThrows(SQLFeatureNotSupportedException.class, () -> ps.setObject(1, new byte[1]));
    }

    @Test
    void aPreparedStatementDoesNotTakeSqlText() throws Exception {
        OrasshPreparedStatement ps = prepare("select 1 from dual");
        assertThrows(SQLException.class, () -> ps.executeQuery("select 2 from dual"));
        assertThrows(SQLException.class, () -> ps.executeUpdate("delete from t"));
    }

    @Test
    void emptySqlIsRefused() {
        assertThrows(SQLException.class, () -> prepare("  "));
    }
}
