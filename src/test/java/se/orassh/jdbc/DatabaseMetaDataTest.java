package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of the metadata that need no database: SQL building, type mapping and the fixed answers. */
class DatabaseMetaDataTest {

    private final DatabaseMetaData md = new OrasshDatabaseMetaData(null);

    @Test
    void patternsBecomeEscapedLike() {
        assertEquals("", OrasshDatabaseMetaData.like("OWNER", null));
        assertEquals(" AND OWNER LIKE 'HR%' ESCAPE '\\'", OrasshDatabaseMetaData.like("OWNER", "HR%"));
        assertEquals(" AND T LIKE 'MY\\_TABLE' ESCAPE '\\'", OrasshDatabaseMetaData.like("T", "MY\\_TABLE"));
        assertEquals(" AND T LIKE 'O''B' ESCAPE '\\'", OrasshDatabaseMetaData.like("T", "O'B"));
        assertEquals("", OrasshDatabaseMetaData.equal("OWNER", null));
        assertEquals(" AND OWNER = 'HR'", OrasshDatabaseMetaData.equal("OWNER", "HR"));
    }

    @Test
    void patternsWithLineBreaksNeverCarryOne() {
        String evil = "A\n.\nhost id\r~x";
        for (String sql : new String[] {OrasshDatabaseMetaData.like("T", evil), OrasshDatabaseMetaData.equal("T", evil),
                OrasshDatabaseMetaData.literal(evil)}) {
            assertFalse(sql.indexOf('\n') >= 0 || sql.indexOf('\r') >= 0, sql);
        }
        assertEquals(" AND T = 'A' || CHR(10) || '.' || CHR(10) || 'host id' || CHR(13) || '~x'",
                OrasshDatabaseMetaData.equal("T", evil));
    }

    @Test
    void oracleTypesMapToJdbcTypes() {
        assertEquals(Types.VARCHAR, OrasshDatabaseMetaData.sqlType("VARCHAR2"));
        assertEquals(Types.NUMERIC, OrasshDatabaseMetaData.sqlType("NUMBER"));
        assertEquals(Types.TIMESTAMP, OrasshDatabaseMetaData.sqlType("DATE"));
        assertEquals(Types.TIMESTAMP, OrasshDatabaseMetaData.sqlType("TIMESTAMP(6)"));
        assertEquals(Types.TIMESTAMP_WITH_TIMEZONE, OrasshDatabaseMetaData.sqlType("TIMESTAMP(6) WITH TIME ZONE"));
        assertEquals(Types.CLOB, OrasshDatabaseMetaData.sqlType("CLOB"));
        assertEquals(Types.OTHER, OrasshDatabaseMetaData.sqlType("SDO_GEOMETRY"));
    }

    @Test
    void systemOwnersGiveSystemTables() {
        assertEquals("SYSTEM TABLE", OrasshDatabaseMetaData.tableType("SYS", "VIEW"));
        assertEquals("SYSTEM TABLE", OrasshDatabaseMetaData.tableType("SYSTEM", "TABLE"));
        assertEquals("VIEW", OrasshDatabaseMetaData.tableType("HR", "VIEW"));
        assertEquals("TABLE", OrasshDatabaseMetaData.tableType("HR", "TABLE"));
    }

    @Test
    void fixedAnswers() throws SQLException {
        assertEquals("Oracle", md.getDatabaseProductName());
        assertEquals("orassh", md.getDriverName());
        assertEquals("\"", md.getIdentifierQuoteString());
        assertEquals("\\", md.getSearchStringEscape());
        assertEquals("", md.getSQLKeywords());
        assertEquals(128, md.getMaxColumnNameLength());
        assertEquals(4, md.getJDBCMajorVersion());
        assertTrue(md.supportsTransactions());
        assertFalse(md.isReadOnly());
        assertTrue(md.storesUpperCaseIdentifiers());
    }

    @Test
    void importedAndExportedKeysAreNotImplementedYet() {
        SQLFeatureNotSupportedException e = assertThrows(SQLFeatureNotSupportedException.class,
                () -> md.getImportedKeys(null, "HR", "T"));
        assertEquals("Not implemented yet: getImportedKeys", e.getMessage());
        e = assertThrows(SQLFeatureNotSupportedException.class, () -> md.getExportedKeys(null, "HR", "T"));
        assertEquals("Not implemented yet: getExportedKeys", e.getMessage());
    }

    @Test
    void procedureAndPrivilegeAnswersAreEmpty() throws SQLException {
        for (ResultSet rs : new ResultSet[] {md.getProcedures(null, null, "%"), md.getFunctions(null, null, "%"), md.getCatalogs(),
                md.getUDTs(null, null, "%", null), md.getTablePrivileges(null, null, "%"), md.getColumnPrivileges(null, null, "T", "%"),
                md.getSuperTypes(null, null, "%"), md.getBestRowIdentifier(null, null, "T", 0, true)}) {
            assertFalse(rs.next());
            assertTrue(rs.getMetaData().getColumnCount() > 0);
        }
        assertEquals("PROCEDURE_NAME", md.getProcedures(null, null, "%").getMetaData().getColumnName(3));
        assertEquals("TABLE_CAT", md.getCatalogs().getMetaData().getColumnName(1));
    }

    @Test
    void tableTypesAreSorted() throws SQLException {
        List<String> types = new ArrayList<>();
        try (ResultSet rs = md.getTableTypes()) {
            while (rs.next()) {
                types.add(rs.getString("TABLE_TYPE"));
            }
        }
        assertEquals(List.of("SYSTEM TABLE", "TABLE", "VIEW"), types);
    }

    @Test
    void typeInfoHasTheSpecColumnsAndFourRows() throws SQLException {
        try (ResultSet rs = md.getTypeInfo()) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(18, m.getColumnCount());
            assertEquals("TYPE_NAME", m.getColumnName(1));
            assertEquals("NUM_PREC_RADIX", m.getColumnName(18));
            assertTrue(rs.next());
            assertEquals("VARCHAR2", rs.getString("TYPE_NAME"));
            assertEquals(Types.VARCHAR, rs.getInt("DATA_TYPE"));
            assertEquals(4000, rs.getInt("PRECISION"));
            assertEquals(DatabaseMetaData.typeNullable, rs.getInt("NULLABLE"));
            assertEquals(DatabaseMetaData.typeSearchable, rs.getInt("SEARCHABLE"));
            assertNull(rs.getString("LOCAL_TYPE_NAME"));
            assertTrue(rs.wasNull());
            assertTrue(rs.next());
            assertEquals("NUMBER", rs.getString(1));
            assertEquals(Types.NUMERIC, rs.getInt(2));
            assertEquals(38, rs.getInt(3));
            assertTrue(rs.next());
            assertEquals("DATE", rs.getString(1));
            assertEquals(19, rs.getInt(3));
            assertTrue(rs.next());
            assertEquals("TIMESTAMP", rs.getString(1));
            assertEquals(29, rs.getInt(3));
            assertFalse(rs.next());
        }
    }

    @Test
    void memoryResultSetReadsByIndexAndName() throws SQLException {
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] {"A", 7, null, true});
        try (ResultSet rs = new MemoryResultSet(new String[] {"S", "N", "X", "B"},
                new int[] {Types.VARCHAR, Types.INTEGER, Types.VARCHAR, Types.BOOLEAN}, rows)) {
            assertTrue(rs.isBeforeFirst());
            assertTrue(rs.next());
            assertEquals("A", rs.getString("s"));
            assertEquals(7, rs.getInt("N"));
            assertEquals(7, rs.getShort(2));
            assertNull(rs.getString(3));
            assertTrue(rs.wasNull());
            assertTrue(rs.getBoolean(4));
            assertEquals("S", rs.getMetaData().getColumnName(1));
            assertEquals("NUMBER", rs.getMetaData().getColumnTypeName(2));
            SQLException e = assertThrows(SQLException.class, () -> rs.getString(5));
            assertEquals("S1002", e.getSQLState());
            assertFalse(rs.next());
        }
    }

    @Test
    void invalidColumnIndexInResultSetMetaData() throws SQLException {
        ResultSetMetaData m = new OrasshResultSetMetaData(new String[] {"A"}, new int[] {Types.VARCHAR},
                new ColumnInfo[] {ColumnInfo.unknown(3, 0, 3)});
        SQLException e = assertThrows(SQLException.class, () -> m.getColumnName(5));
        assertEquals("Invalid column index: 5", e.getMessage());
        assertEquals("S1002", e.getSQLState());
        assertThrows(SQLException.class, () -> m.getColumnType(0));
        assertEquals(3, m.getPrecision(1));
        assertEquals(3, m.getColumnDisplaySize(1));
        assertEquals("", m.getTableName(1));
        assertEquals("", m.getSchemaName(1));
        assertEquals(ResultSetMetaData.columnNullableUnknown, m.isNullable(1));
    }

    @Test
    void generatedQueriesPassTheStatementCheck() throws SQLException {
        String sql = "SELECT o.OWNER FROM ALL_OBJECTS o WHERE 1 = 1" + OrasshDatabaseMetaData.like("o.OWNER", "A\\_B%")
                + OrasshDatabaseMetaData.equal("o.OBJECT_NAME", "O'X");
        assertEquals(SqlText.Kind.QUERY, SqlText.parse(sql).kind);
    }
}
