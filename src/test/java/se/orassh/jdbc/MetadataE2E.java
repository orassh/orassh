package se.orassh.jdbc;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DatabaseMetaData and ResultSetMetaData against the test environment, read through the ALL_* views. */
class MetadataE2E {

    private static final String DB_USER = "ORASSH_META";
    private static final String DB_PASSWORD = "Pw_meta_e2e1";
    private static final String OTHER_USER = "ORASSH_META2";
    private static final String OTHER_PASSWORD = "Pw_meta_e2e2";
    private static final String SERVICE = "FREEPDB1";

    private static TestEnvironment env;
    private static Path keyDir;
    private static Path keyFile;

    private Connection conn;
    private DatabaseMetaData md;

    @BeforeAll
    static void setUp() throws Exception {
        env = TestEnvironment.get();
        keyDir = Files.createTempDirectory("orassh-meta-key");
        keyFile = keyDir.resolve("id");
        Files.write(keyFile, env.privateKey);
        keyFile.toFile().setReadable(false, false);
        keyFile.toFile().setReadable(true, true);
        String out = env.sysdba("alter session set container=" + SERVICE + ";\n"
                + "create user " + DB_USER + " identified by \"" + DB_PASSWORD + "\" quota unlimited on users;\n"
                + "grant create session, create table, create view to " + DB_USER + ";\n"
                + "create user " + OTHER_USER + " identified by \"" + OTHER_PASSWORD + "\" quota unlimited on users;\n"
                + "grant create session, create table to " + OTHER_USER + ";\n"
                + "create table " + OTHER_USER + ".t_hidden (id number);\n");
        assertFalse(out.contains("ORA-"), "could not create the test users: " + out);

        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.executeUpdate("create table t_meta_a ("
                    + "id number(10) primary key, "
                    + "name varchar2(30) not null, "
                    + "price number(10,2), "
                    + "note varchar2(100), "
                    + "created date, "
                    + "ts timestamp, "
                    + "anyn number, "
                    + "status varchar2(5) default 'new')");
            s.executeUpdate("comment on table t_meta_a is 'The A table'");
            s.executeUpdate("comment on column t_meta_a.name is 'Name of A'");
            s.executeUpdate("create unique index ix_meta_a_name on t_meta_a (name)");
            s.executeUpdate("create index ix_meta_a_note on t_meta_a (note, created)");
            s.executeUpdate("insert into t_meta_a (id, name, price, note, created, ts, anyn)"
                    + " values (1, 'first', 12.5, 'n', to_date('2024-01-02','YYYY-MM-DD'), systimestamp, 7)");
            s.executeUpdate("create table t_meta_b (a number, b number, c varchar2(5), constraint pk_meta_b primary key (a, b))");
            s.executeUpdate("create view v_meta_a as select id, name from t_meta_a");
            s.executeUpdate("create table my_table (id number)");
            s.executeUpdate("create table myxtable (id number)");
        }
    }

    @AfterAll
    static void removeKey() throws Exception {
        if (keyDir != null) {
            Files.deleteIfExists(keyFile);
            Files.deleteIfExists(keyDir);
        }
    }

    private static String url() {
        return "jdbc:orassh://" + env.sshHost + ":" + env.sshPort + "|" + env.sid + "/" + SERVICE;
    }

    private static Properties props(String user, String password) {
        Properties p = new Properties();
        p.setProperty("user", user);
        p.setProperty("password", password);
        p.setProperty("ssh.user", env.user);
        p.setProperty("ssh.keyFile", keyFile.toString());
        p.setProperty("ssh.strictHostKey", "no");
        return p;
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), props(DB_USER, DB_PASSWORD));
    }

    @BeforeEach
    void open() throws Exception {
        conn = connect();
        md = conn.getMetaData();
    }

    @AfterEach
    void close() throws Exception {
        if (conn != null) {
            conn.close();
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    /** The rows of a result as strings, one per row, the named columns joined with '|' ("null" for null). */
    private static List<String> rows(ResultSet rs, String... columns) throws SQLException {
        List<String> out = new ArrayList<>();
        try (ResultSet r = rs) {
            while (r.next()) {
                StringBuilder b = new StringBuilder();
                for (String c : columns) {
                    if (b.length() > 0) {
                        b.append('|');
                    }
                    b.append(r.getString(c));
                }
                out.add(b.toString());
            }
        }
        return out;
    }

    private static List<String> columnNames(ResultSet rs) throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet r = rs) {
            ResultSetMetaData m = r.getMetaData();
            for (int i = 1; i <= m.getColumnCount(); i++) {
                names.add(m.getColumnName(i));
            }
        }
        return names;
    }

    private String one(String sql) throws SQLException {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    // ---- schemas, catalogs, table types --------------------------------------------------------

    @Test
    void getSchemasGivesTableSchemAndNullTableCatalogSortedByName() throws Exception {
        assertEquals(Arrays.asList("TABLE_SCHEM", "TABLE_CATALOG"), columnNames(md.getSchemas()));
        List<String> names = rows(md.getSchemas(), "TABLE_SCHEM");
        assertTrue(names.contains(DB_USER), names.toString());
        assertTrue(names.contains("SYS"), names.toString());
        List<String> sorted = new ArrayList<>(names);
        sorted.sort(null);
        assertEquals(sorted, names);
        try (ResultSet rs = md.getSchemas()) {
            assertTrue(rs.next());
            assertNull(rs.getString("TABLE_CATALOG"));
        }
    }

    @Test
    void getSchemasWithAPatternGivesOnlyTheMatches() throws Exception {
        assertEquals(Arrays.asList(DB_USER, OTHER_USER), rows(md.getSchemas(null, "ORASSH\\_META%"), "TABLE_SCHEM"));
        assertEquals(Arrays.asList(DB_USER), rows(md.getSchemas(null, "ORASSH\\_META"), "TABLE_SCHEM"));
    }

    @Test
    void getSchemasWithAPatternThatMatchesNothingIsEmpty() throws Exception {
        assertEquals(0, rows(md.getSchemas(null, "NO_SUCH_SCHEMA_%"), "TABLE_SCHEM").size());
    }

    @Test
    void getCatalogsIsEmpty() throws Exception {
        assertEquals(0, rows(md.getCatalogs(), "TABLE_CAT").size());
    }

    @Test
    void getTableTypesGivesSystemTableTableAndViewSorted() throws Exception {
        assertEquals(Arrays.asList("SYSTEM TABLE", "TABLE", "VIEW"), rows(md.getTableTypes(), "TABLE_TYPE"));
    }

    // ---- tables and views ----------------------------------------------------------------------

    @Test
    void getTablesGivesTheJdbcColumns() throws Exception {
        assertEquals(Arrays.asList("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS", "TYPE_CAT", "TYPE_SCHEM",
                "TYPE_NAME", "SELF_REFERENCING_COL_NAME", "REF_GENERATION"),
                columnNames(md.getTables(null, DB_USER, "T_META_A", null)));
    }

    @Test
    void getTablesGivesTablesAndViewsWithTheirTypeAndRemarks() throws Exception {
        List<String> rows = rows(md.getTables(null, DB_USER, "%_META_A", null), "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS", "TABLE_CAT");
        assertEquals(Arrays.asList(DB_USER + "|T_META_A|TABLE|The A table|null", DB_USER + "|V_META_A|VIEW|null|null"), rows);
    }

    @Test
    void getTablesWithTypeTableLeavesOutViews() throws Exception {
        List<String> names = rows(md.getTables(null, DB_USER, "%", new String[]{"TABLE"}), "TABLE_NAME", "TABLE_TYPE");
        assertTrue(names.contains("T_META_A|TABLE"), names.toString());
        assertTrue(names.contains("T_META_B|TABLE"), names.toString());
        assertFalse(names.contains("V_META_A|VIEW"), names.toString());
    }

    @Test
    void getTablesWithTypeViewLeavesOutTables() throws Exception {
        assertEquals(Arrays.asList("V_META_A"), rows(md.getTables(null, DB_USER, "%", new String[]{"VIEW"}), "TABLE_NAME"));
    }

    @Test
    void getTablesWithSeveralTypesGivesTablesBeforeViews() throws Exception {
        List<String> types = rows(md.getTables(null, DB_USER, "%", new String[]{"VIEW", "TABLE"}), "TABLE_TYPE");
        assertEquals("TABLE", types.get(0));
        assertEquals("VIEW", types.get(types.size() - 1));
    }

    @Test
    void getTablesWithNullTypesGivesAllTypes() throws Exception {
        List<String> names = rows(md.getTables(null, DB_USER, "%", null), "TABLE_NAME");
        assertTrue(names.containsAll(Arrays.asList("T_META_A", "T_META_B", "V_META_A", "MY_TABLE", "MYXTABLE")), names.toString());
    }

    @Test
    void getTablesWithNullSchemaSeesTheTablesOfTheLogin() throws Exception {
        assertTrue(rows(md.getTables(null, null, "T_META_B", null), "TABLE_SCHEM").contains(DB_USER));
    }

    @Test
    void tablesAndViewsOfSysAreSystemTables() throws Exception {
        assertEquals(Arrays.asList("SYS|DUAL|SYSTEM TABLE"),
                rows(md.getTables(null, "SYS", "DUAL", null), "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE"));
        assertEquals(Arrays.asList("SYS|ALL_OBJECTS|SYSTEM TABLE"),
                rows(md.getTables(null, "SYS", "ALL_OBJECTS", null), "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE"));
    }

    @Test
    void sysObjectsAreNotFoundWhenOnlyTableOrViewIsAsked() throws Exception {
        assertEquals(0, rows(md.getTables(null, "SYS", "DUAL", new String[]{"TABLE"}), "TABLE_NAME").size());
        assertEquals(0, rows(md.getTables(null, "SYS", "ALL_OBJECTS", new String[]{"VIEW"}), "TABLE_NAME").size());
        assertEquals(1, rows(md.getTables(null, "SYS", "ALL_OBJECTS", new String[]{"SYSTEM TABLE"}), "TABLE_NAME").size());
    }

    @Test
    void underscoreIsAWildcardUnlessEscaped() throws Exception {
        assertEquals(Arrays.asList("MYXTABLE", "MY_TABLE"), sortedNames(md.getTables(null, DB_USER, "MY_TABLE", null)));
        assertEquals(Arrays.asList("MY_TABLE"), rows(md.getTables(null, DB_USER, "MY\\_TABLE", null), "TABLE_NAME"));
    }

    private static List<String> sortedNames(ResultSet rs) throws SQLException {
        List<String> names = rows(rs, "TABLE_NAME");
        names.sort(null);
        return names;
    }

    @Test
    void percentMatchesAnyPartOfAName() throws Exception {
        assertEquals(Arrays.asList("T_META_A", "T_META_B"), rows(md.getTables(null, DB_USER, "T\\_META%", new String[]{"TABLE"}), "TABLE_NAME"));
    }

    @Test
    void unknownTableGivesAnEmptyResultAndNoError() throws Exception {
        assertEquals(0, rows(md.getTables(null, DB_USER, "NO_SUCH_TABLE", null), "TABLE_NAME").size());
    }

    @Test
    void aQuoteInAPatternIsTextAndNotSql() throws Exception {
        assertEquals(0, rows(md.getTables(null, DB_USER, "X' OR '1'='1", null), "TABLE_NAME").size());
        assertEquals(0, rows(md.getColumns(null, DB_USER, "T_META_A", "x' or 'a'='a"), "COLUMN_NAME").size());
        assertEquals(0, rows(md.getPrimaryKeys(null, DB_USER, "T' OR 'a'='a"), "COLUMN_NAME").size());
    }

    @Test
    void aTableTheLoginMayNotSeeIsNotInTheAnswers() throws Exception {
        assertEquals(0, rows(md.getTables(null, OTHER_USER, "T_HIDDEN", null), "TABLE_NAME").size());
        assertEquals(0, rows(md.getColumns(null, OTHER_USER, "T_HIDDEN", "%"), "COLUMN_NAME").size());
    }

    @Test
    void aTableTheOtherUserGrantsAppearsForTheLogin() throws Exception {
        try (Connection other = DriverManager.getConnection(url(), props(OTHER_USER, OTHER_PASSWORD));
             Statement s = other.createStatement()) {
            s.executeUpdate("grant select on t_hidden to " + DB_USER);
            try {
                assertEquals(Arrays.asList("T_HIDDEN"), rows(md.getTables(null, OTHER_USER, "T_HIDDEN", null), "TABLE_NAME"));
            } finally {
                s.executeUpdate("revoke select on t_hidden from " + DB_USER);
            }
        }
        assertEquals(0, rows(md.getTables(null, OTHER_USER, "T_HIDDEN", null), "TABLE_NAME").size());
    }

    // ---- columns -------------------------------------------------------------------------------

    @Test
    void getColumnsGivesTheJdbcColumns() throws Exception {
        List<String> names = columnNames(md.getColumns(null, DB_USER, "T_META_A", "%"));
        assertEquals(Arrays.asList("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME", "COLUMN_SIZE",
                "BUFFER_LENGTH", "DECIMAL_DIGITS", "NUM_PREC_RADIX", "NULLABLE", "REMARKS", "COLUMN_DEF"), names.subList(0, 13));
        assertTrue(names.containsAll(Arrays.asList("ORDINAL_POSITION", "IS_NULLABLE")), names.toString());
    }

    @Test
    void getColumnsGivesTheColumnsInTableOrder() throws Exception {
        assertEquals(Arrays.asList("ID", "NAME", "PRICE", "NOTE", "CREATED", "TS", "ANYN", "STATUS"),
                rows(md.getColumns(null, DB_USER, "T_META_A", "%"), "COLUMN_NAME"));
        assertEquals(Arrays.asList("1", "2", "3", "4", "5", "6", "7", "8"),
                rows(md.getColumns(null, DB_USER, "T_META_A", "%"), "ORDINAL_POSITION"));
    }

    @Test
    void getColumnsGivesOracleTypeNamesAndJavaSqlTypes() throws Exception {
        assertEquals(Arrays.asList(
                "ID|NUMBER|" + Types.NUMERIC,
                "NAME|VARCHAR2|" + Types.VARCHAR,
                "CREATED|DATE|" + Types.TIMESTAMP,
                "TS|TIMESTAMP(6)|" + Types.TIMESTAMP),
                filter(rows(md.getColumns(null, DB_USER, "T_META_A", "%"), "COLUMN_NAME", "TYPE_NAME", "DATA_TYPE"), "ID|", "NAME|", "CREATED|", "TS|"));
    }

    private static List<String> filter(List<String> rows, String... prefixes) {
        List<String> out = new ArrayList<>();
        for (String r : rows) {
            for (String p : prefixes) {
                if (r.startsWith(p)) {
                    out.add(r);
                }
            }
        }
        return out;
    }

    @Test
    void getColumnsGivesSizeAndDecimalDigits() throws Exception {
        List<String> rows = rows(md.getColumns(null, DB_USER, "T_META_A", "%"), "COLUMN_NAME", "COLUMN_SIZE", "DECIMAL_DIGITS");
        assertTrue(rows.contains("ID|10|0"), rows.toString());
        assertTrue(rows.contains("NAME|30|null"), rows.toString());
        assertTrue(rows.contains("PRICE|10|2"), rows.toString());
        assertTrue(rows.contains("NOTE|100|null"), rows.toString());
    }

    @Test
    void getColumnsGivesNullabilityAsNumberAndAsYesNo() throws Exception {
        List<String> rows = rows(md.getColumns(null, DB_USER, "T_META_A", "%"), "COLUMN_NAME", "NULLABLE", "IS_NULLABLE");
        assertTrue(rows.contains("ID|" + DatabaseMetaData.columnNoNulls + "|NO"), rows.toString());
        assertTrue(rows.contains("NAME|" + DatabaseMetaData.columnNoNulls + "|NO"), rows.toString());
        assertTrue(rows.contains("NOTE|" + DatabaseMetaData.columnNullable + "|YES"), rows.toString());
    }

    @Test
    void getColumnsGivesTheColumnCommentAndTheDefault() throws Exception {
        List<String> rows = rows(md.getColumns(null, DB_USER, "T_META_A", "%"), "COLUMN_NAME", "REMARKS", "COLUMN_DEF");
        assertTrue(rows.contains("NAME|Name of A|null"), rows.toString());
        assertTrue(rows.contains("STATUS|null|'new'"), rows.toString());
        assertTrue(rows.contains("NOTE|null|null"), rows.toString());
    }

    @Test
    void getColumnsWithAColumnPatternGivesOnlyTheMatches() throws Exception {
        assertEquals(Arrays.asList("NAME", "NOTE"), rows(md.getColumns(null, DB_USER, "T_META_A", "N%"), "COLUMN_NAME"));
        assertEquals(Arrays.asList("NAME"), rows(md.getColumns(null, DB_USER, "T_META_A", "NAME"), "COLUMN_NAME"));
    }

    @Test
    void getColumnsOfAViewGivesTheViewColumns() throws Exception {
        assertEquals(Arrays.asList("ID", "NAME"), rows(md.getColumns(null, DB_USER, "V_META_A", "%"), "COLUMN_NAME"));
    }

    @Test
    void getColumnsOfSeveralTablesIsSortedBySchemaTableAndPosition() throws Exception {
        List<String> rows = rows(md.getColumns(null, DB_USER, "T\\_META\\_%", "%"), "TABLE_NAME", "COLUMN_NAME");
        List<String> expected = new ArrayList<>();
        for (String c : new String[]{"ID", "NAME", "PRICE", "NOTE", "CREATED", "TS", "ANYN", "STATUS"}) {
            expected.add("T_META_A|" + c);
        }
        for (String c : new String[]{"A", "B", "C"}) {
            expected.add("T_META_B|" + c);
        }
        assertEquals(expected, rows);
    }

    @Test
    void getColumnsOfAnUnknownTableIsEmptyAndNoError() throws Exception {
        assertEquals(0, rows(md.getColumns(null, DB_USER, "NO_SUCH_TABLE", "%"), "COLUMN_NAME").size());
    }

    // ---- primary keys and indexes --------------------------------------------------------------

    @Test
    void getPrimaryKeysGivesTheColumnsInKeyOrderWithTheKeyName() throws Exception {
        assertEquals(Arrays.asList("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME"),
                columnNames(md.getPrimaryKeys(null, DB_USER, "T_META_B")));
        assertEquals(Arrays.asList(DB_USER + "|T_META_B|A|1|PK_META_B", DB_USER + "|T_META_B|B|2|PK_META_B"),
                rows(md.getPrimaryKeys(null, DB_USER, "T_META_B"), "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME"));
    }

    @Test
    void getPrimaryKeysOfASingleColumnKeyGivesOneRow() throws Exception {
        List<String> rows = rows(md.getPrimaryKeys(null, DB_USER, "T_META_A"), "COLUMN_NAME", "KEY_SEQ");
        assertEquals(Arrays.asList("ID|1"), rows);
    }

    @Test
    void getPrimaryKeysOfATableWithoutOneIsEmpty() throws Exception {
        assertEquals(0, rows(md.getPrimaryKeys(null, DB_USER, "MY_TABLE"), "COLUMN_NAME").size());
    }

    @Test
    void getPrimaryKeysOfAnUnknownTableIsEmptyAndNoError() throws Exception {
        assertEquals(0, rows(md.getPrimaryKeys(null, DB_USER, "NO_SUCH_TABLE"), "COLUMN_NAME").size());
    }

    @Test
    void getIndexInfoGivesTheIndexesAndTheirColumns() throws Exception {
        assertEquals(Arrays.asList("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "NON_UNIQUE", "INDEX_QUALIFIER", "INDEX_NAME", "TYPE",
                "ORDINAL_POSITION", "COLUMN_NAME", "ASC_OR_DESC"), columnNames(md.getIndexInfo(null, DB_USER, "T_META_A", false, false)).subList(0, 10));
        List<String> rows = rows(md.getIndexInfo(null, DB_USER, "T_META_A", false, false),
                "TABLE_SCHEM", "TABLE_NAME", "INDEX_NAME", "ORDINAL_POSITION", "COLUMN_NAME", "ASC_OR_DESC", "NON_UNIQUE");
        assertTrue(rows.contains(DB_USER + "|T_META_A|IX_META_A_NAME|1|NAME|A|false"), rows.toString());
        assertTrue(rows.contains(DB_USER + "|T_META_A|IX_META_A_NOTE|1|NOTE|A|true"), rows.toString());
        assertTrue(rows.contains(DB_USER + "|T_META_A|IX_META_A_NOTE|2|CREATED|A|true"), rows.toString());
    }

    @Test
    void getIndexInfoIncludesTheIndexBehindThePrimaryKey() throws Exception {
        List<String> rows = rows(md.getIndexInfo(null, DB_USER, "T_META_B", false, false), "COLUMN_NAME", "ORDINAL_POSITION", "NON_UNIQUE");
        assertEquals(Arrays.asList("A|1|false", "B|2|false"), rows);
    }

    @Test
    void getIndexInfoTypeIsAlwaysTableIndexOther() throws Exception {
        List<String> types = rows(md.getIndexInfo(null, DB_USER, "T_META_A", false, false), "TYPE");
        assertFalse(types.isEmpty());
        for (String t : types) {
            assertEquals(String.valueOf(DatabaseMetaData.tableIndexOther), t);
        }
    }

    @Test
    void getIndexInfoWithUniqueLeavesOutTheNonUniqueIndexes() throws Exception {
        List<String> names = rows(md.getIndexInfo(null, DB_USER, "T_META_A", true, false), "INDEX_NAME");
        assertTrue(names.contains("IX_META_A_NAME"), names.toString());
        assertFalse(names.contains("IX_META_A_NOTE"), names.toString());
        List<String> all = rows(md.getIndexInfo(null, DB_USER, "T_META_A", false, false), "INDEX_NAME");
        assertTrue(all.contains("IX_META_A_NOTE"), all.toString());
    }

    @Test
    void getIndexInfoOfATableWithoutIndexesOrUnknownIsEmpty() throws Exception {
        assertEquals(0, rows(md.getIndexInfo(null, DB_USER, "MY_TABLE", false, false), "INDEX_NAME").size());
        assertEquals(0, rows(md.getIndexInfo(null, DB_USER, "NO_SUCH_TABLE", false, false), "INDEX_NAME").size());
    }

    // ---- foreign keys, empty answers, types ----------------------------------------------------

    @Test
    void importedAndExportedKeysAreNotImplementedYet() {
        SQLFeatureNotSupportedException i = assertThrows(SQLFeatureNotSupportedException.class,
                () -> md.getImportedKeys(null, DB_USER, "T_META_A"));
        assertTrue(i.getMessage().contains("Not implemented yet: getImportedKeys"), i.getMessage());
        SQLFeatureNotSupportedException e = assertThrows(SQLFeatureNotSupportedException.class,
                () -> md.getExportedKeys(null, DB_USER, "T_META_A"));
        assertTrue(e.getMessage().contains("Not implemented yet: getExportedKeys"), e.getMessage());
    }

    @Test
    void proceduresFunctionsTypesAndPrivilegesAreEmptyAnswersAndNotErrors() throws Exception {
        assertEquals(0, rows(md.getProcedures(null, DB_USER, "%"), "PROCEDURE_NAME").size());
        assertEquals(0, rows(md.getProcedureColumns(null, DB_USER, "%", "%"), "COLUMN_NAME").size());
        assertEquals(0, rows(md.getFunctions(null, DB_USER, "%"), "FUNCTION_NAME").size());
        assertEquals(0, rows(md.getUDTs(null, DB_USER, "%", null), "TYPE_NAME").size());
        assertEquals(0, rows(md.getTablePrivileges(null, DB_USER, "%"), "TABLE_NAME").size());
        assertEquals(0, rows(md.getColumnPrivileges(null, DB_USER, "T_META_A", "%"), "COLUMN_NAME").size());
    }

    @Test
    void getTypeInfoGivesTheFourTypesWithTheJdbcColumns() throws Exception {
        assertEquals(Arrays.asList("TYPE_NAME", "DATA_TYPE", "PRECISION", "LITERAL_PREFIX", "LITERAL_SUFFIX", "CREATE_PARAMS", "NULLABLE",
                "CASE_SENSITIVE", "SEARCHABLE", "UNSIGNED_ATTRIBUTE", "FIXED_PREC_SCALE", "AUTO_INCREMENT", "LOCAL_TYPE_NAME",
                "MINIMUM_SCALE", "MAXIMUM_SCALE", "SQL_DATA_TYPE", "SQL_DATETIME_SUB", "NUM_PREC_RADIX"), columnNames(md.getTypeInfo()));
        assertEquals(Arrays.asList(
                "VARCHAR2|" + Types.VARCHAR + "|4000",
                "NUMBER|" + Types.NUMERIC + "|38",
                "DATE|" + Types.TIMESTAMP + "|19",
                "TIMESTAMP|" + Types.TIMESTAMP + "|29"),
                rows(md.getTypeInfo(), "TYPE_NAME", "DATA_TYPE", "PRECISION"));
        for (String r : rows(md.getTypeInfo(), "NULLABLE", "SEARCHABLE")) {
            assertEquals(DatabaseMetaData.typeNullable + "|" + DatabaseMetaData.typeSearchable, r);
        }
    }

    // ---- what a client reads when it connects --------------------------------------------------

    @Test
    void theAnswersAClientReadsOnConnectAreReasonable() throws Exception {
        assertEquals("Oracle", md.getDatabaseProductName());
        assertEquals("orassh", md.getDriverName());
        assertNotNull(md.getDriverVersion());
        assertEquals(url(), md.getURL());
        assertEquals(DB_USER, md.getUserName());
        assertEquals("\"", md.getIdentifierQuoteString());
        assertTrue(md.supportsTransactions());
        assertFalse(md.isReadOnly());
        assertEquals(128, md.getMaxColumnNameLength());
        assertEquals(4, md.getJDBCMajorVersion());
        assertEquals("\\", md.getSearchStringEscape());
        assertEquals("", md.getSQLKeywords());
        assertEquals("", md.getNumericFunctions());
        assertEquals("", md.getStringFunctions());
        assertEquals("", md.getSystemFunctions());
        assertEquals("", md.getTimeDateFunctions());
        assertSame(conn, md.getConnection());
    }

    private static void assertSame(Object expected, Object actual) {
        org.junit.jupiter.api.Assertions.assertSame(expected, actual);
    }

    @Test
    void productVersionIsReadFromTheDatabase() throws Exception {
        String v = md.getDatabaseProductVersion();
        assertTrue(v.matches("\\d+(\\.\\d+)+.*"), "not a version: " + v);
        assertTrue(md.getDatabaseMajorVersion() >= 19, v);
    }

    // ---- errors and sharing the session --------------------------------------------------------

    @Test
    void metadataOnAClosedConnectionGivesSqlState08003() throws Exception {
        conn.close();
        SQLException e = assertThrows(SQLException.class, () -> md.getTables(null, DB_USER, "%", null));
        assertEquals("08003", e.getSQLState());
        assertTrue(e.getMessage().contains("Connection is closed"), e.getMessage());
        assertEquals("08003", assertThrows(SQLException.class, () -> md.getColumns(null, DB_USER, "T_META_A", "%")).getSQLState());
        assertEquals("08003", assertThrows(SQLException.class, () -> md.getSchemas()).getSQLState());
    }

    @Test
    void aCatalogQueryWaitsForAnOpenResultSetAndRunsWhenItIsClosed() throws Exception {
        Statement s = conn.createStatement();
        ResultSet rs = s.executeQuery("select level n from dual connect by level <= 3000");
        assertTrue(rs.next());
        CompletableFuture<List<String>> catalog = CompletableFuture.supplyAsync(() -> {
            try {
                return rows(md.getTables(null, DB_USER, "T_META_A", null), "TABLE_NAME");
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        Thread.sleep(2000);
        assertFalse(catalog.isDone(), "the catalog query ran while a result was still open");
        rs.close();
        assertEquals(Arrays.asList("T_META_A"), catalog.get(30, TimeUnit.SECONDS));
        s.close();
    }

    @Test
    void theConnectionWorksAfterMetadataAndMetadataWorksAfterAnError() throws Exception {
        rows(md.getTables(null, DB_USER, "%", null), "TABLE_NAME");
        assertEquals("1", one("select 1 from dual"));
        assertThrows(SQLException.class, () -> one("select * from no_such_table"));
        assertEquals(Arrays.asList("T_META_A"), rows(md.getTables(null, DB_USER, "T_META_A", null), "TABLE_NAME"));
    }

    @Test
    void metadataWorksWithAutoCommitOffAndLeavesNothingToRollBack() throws Exception {
        conn.setAutoCommit(false);
        assertEquals(Arrays.asList("T_META_A"), rows(md.getTables(null, DB_USER, "T_META_A", null), "TABLE_NAME"));
        conn.rollback();
        assertEquals("1", one("select count(*) from t_meta_a"));
    }

    // ---- ResultSetMetaData ---------------------------------------------------------------------

    @Test
    void aliasGivesTheLabelAndTheNameAsWritten() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select 1 as \"n\" from dual")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(1, m.getColumnCount());
            assertEquals("n", m.getColumnLabel(1));
            assertEquals("n", m.getColumnName(1));
        }
    }

    @Test
    void unaliasedExpressionGivesTheExpressionAsTheName() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select 1 from dual")) {
            assertEquals("1", rs.getMetaData().getColumnName(1));
        }
    }

    @Test
    void tableColumnsGiveTypeNameSizeAndScaleFromTheCatalog() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select * from t_meta_a")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(8, m.getColumnCount());
            assertEquals("ID", m.getColumnName(1));
            assertEquals(Types.NUMERIC, m.getColumnType(1));
            assertEquals("NUMBER", m.getColumnTypeName(1));
            assertEquals(10, m.getPrecision(1));
            assertEquals(0, m.getScale(1));
            assertTrue(m.getColumnDisplaySize(1) > 0);
            assertEquals(Types.VARCHAR, m.getColumnType(2));
            assertEquals("VARCHAR2", m.getColumnTypeName(2));
            assertEquals(30, m.getPrecision(2));
            assertEquals(30, m.getColumnDisplaySize(2));
            assertEquals(10, m.getPrecision(3));
            assertEquals(2, m.getScale(3));
            assertEquals(100, m.getColumnDisplaySize(4));
            assertEquals("DATE", m.getColumnTypeName(5));
        }
    }

    @Test
    void numberWithoutPrecisionHasPrecision0AndScaleMinus127() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select anyn from t_meta_a")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(0, m.getPrecision(1));
            assertEquals(-127, m.getScale(1));
        }
    }

    @Test
    void tableColumnsGiveNullabilityTableAndSchema() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select id, name, note from t_meta_a where id = 1")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(ResultSetMetaData.columnNoNulls, m.isNullable(1));
            assertEquals(ResultSetMetaData.columnNoNulls, m.isNullable(2));
            assertEquals(ResultSetMetaData.columnNullable, m.isNullable(3));
            for (int i = 1; i <= 3; i++) {
                assertEquals("T_META_A", m.getTableName(i));
                assertEquals(DB_USER, m.getSchemaName(i));
            }
        }
    }

    @Test
    void aTableWrittenWithItsSchemaGivesTheSameInformation() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select name from " + DB_USER + ".t_meta_a")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(30, m.getPrecision(1));
            assertEquals("T_META_A", m.getTableName(1));
            assertEquals(DB_USER, m.getSchemaName(1));
        }
    }

    @Test
    void expressionsHaveUnknownNullabilityAndNoTable() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select 'hello' as x, 12345 as y from dual")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(ResultSetMetaData.columnNullableUnknown, m.isNullable(1));
            assertEquals("", m.getTableName(1));
            assertEquals("", m.getSchemaName(1));
        }
    }

    @Test
    void expressionsGetTheirSizeFromTheValuesRead() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select 'hello' as x, 12345 as y from dual")) {
            ResultSetMetaData m = rs.getMetaData();
            assertTrue(m.getColumnDisplaySize(1) >= 5, "text size " + m.getColumnDisplaySize(1));
            assertTrue(m.getPrecision(1) >= 5, "text precision " + m.getPrecision(1));
            assertTrue(m.getColumnDisplaySize(2) >= 5, "number size " + m.getColumnDisplaySize(2));
            assertTrue(m.getPrecision(2) >= 5, "number precision " + m.getPrecision(2));
            assertEquals(Types.VARCHAR, m.getColumnType(1));
            assertEquals(Types.NUMERIC, m.getColumnType(2));
        }
    }

    @Test
    void aQueryOnTheCatalogViewsGivesTheirTypes() throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("select table_name, column_id from all_tab_columns where owner = '" + DB_USER
                     + "' and table_name = 'T_META_A' and column_name = 'ID'")) {
            ResultSetMetaData m = rs.getMetaData();
            assertEquals(2, m.getColumnCount());
            assertEquals(Types.VARCHAR, m.getColumnType(1));
            assertEquals(Types.NUMERIC, m.getColumnType(2));
            assertTrue(rs.next());
            assertEquals("T_META_A", rs.getString(1));
        }
    }

    @Test
    void columnIndexOutOfRangeGivesS1002AndInvalidColumnIndex() throws Exception {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("select 1 as a, 2 as b from dual")) {
            ResultSetMetaData m = rs.getMetaData();
            for (int bad : new int[]{0, 3, 5, -1}) {
                SQLException e = assertThrows(SQLException.class, () -> m.getColumnName(bad));
                assertEquals("S1002", e.getSQLState());
                assertEquals("Invalid column index: " + bad, e.getMessage());
                assertEquals("S1002", assertThrows(SQLException.class, () -> m.getColumnType(bad)).getSQLState());
                assertEquals("S1002", assertThrows(SQLException.class, () -> m.getPrecision(bad)).getSQLState());
                assertEquals("S1002", assertThrows(SQLException.class, () -> m.isNullable(bad)).getSQLState());
            }
            assertTrue(rs.next());
            SQLException e = assertThrows(SQLException.class, () -> rs.getString(5));
            assertEquals("S1002", e.getSQLState());
            assertEquals("Invalid column index: 5", e.getMessage());
        }
    }

    // ---- logging in the way a client is set up -------------------------------------------------

    @Test
    void theUrlWithoutAUserPartAndWithSshUserAsAPropertyConnects() throws Exception {
        // This is how the README sets a client up: no user in the URL, ssh.user as a property.
        assertEquals("1", one("select 1 from dual"));
        assertFalse(url().contains("@"));
    }

    @Test
    void theUrlWithoutAnySshUserIsRejectedWith08001() {
        Properties p = props(DB_USER, DB_PASSWORD);
        p.remove("ssh.user");
        SQLException e = assertThrows(SQLException.class, () -> DriverManager.getConnection(url(), p));
        assertEquals("08001", e.getSQLState());
    }
}
