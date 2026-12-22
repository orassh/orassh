package se.orassh.jdbc;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.RowIdLifetime;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a database client needs to show the database: schemas, tables, views, columns, primary keys and
 * indexes. Everything is read from the {@code ALL_*} views, so a user sees what the login may see and
 * nothing needs DBA rights. Oracle has no catalogs in the JDBC sense: the catalog is ignored and
 * {@code null} in every answer. Every answer is read in full before it is returned, so no result is left
 * open on the connection.
 */
final class OrasshDatabaseMetaData implements DatabaseMetaData {

    private static final int INT = Types.INTEGER;
    private static final int STR = Types.VARCHAR;

    private final OrasshConnection connection;
    private String version;

    OrasshDatabaseMetaData(OrasshConnection connection) {
        this.connection = connection;
    }

    // ---- helpers -----------------------------------------------------------------------------

    /** A string as an SQL literal. */
    static String literal(String s) {
        return ColumnLookup.literal(s);
    }

    /** {@code column LIKE 'pattern' ESCAPE '\'}, or an empty string when the pattern is null (all). */
    static String like(String column, String pattern) {
        return pattern == null ? "" : " AND " + column + " LIKE " + literal(pattern) + " ESCAPE '\\'";
    }

    /** {@code column = 'value'}, or an empty string when the value is null (all). */
    static String equal(String column, String value) {
        return value == null ? "" : " AND " + column + " = " + literal(value);
    }

    /** The java.sql.Types value of an Oracle type name. */
    static int sqlType(String oracleType) {
        String t = oracleType == null ? "" : oracleType;
        if (t.startsWith("TIMESTAMP")) {
            return t.contains("TIME ZONE") ? Types.TIMESTAMP_WITH_TIMEZONE : Types.TIMESTAMP;
        }
        if (t.startsWith("INTERVAL")) {
            return Types.OTHER;
        }
        switch (t) {
            case "VARCHAR2": return Types.VARCHAR;
            case "NVARCHAR2": return Types.NVARCHAR;
            case "CHAR": return Types.CHAR;
            case "NCHAR": return Types.NCHAR;
            case "NUMBER": return Types.NUMERIC;
            case "FLOAT": return Types.FLOAT;
            case "BINARY_FLOAT": return Types.REAL;
            case "BINARY_DOUBLE": return Types.DOUBLE;
            case "DATE": return Types.TIMESTAMP;
            case "LONG": return Types.LONGVARCHAR;
            case "CLOB": return Types.CLOB;
            case "NCLOB": return Types.NCLOB;
            case "BLOB": return Types.BLOB;
            case "RAW": return Types.VARBINARY;
            case "LONG RAW": return Types.LONGVARBINARY;
            case "ROWID":
            case "UROWID": return Types.ROWID;
            case "XMLTYPE": return Types.SQLXML;
            default: return Types.OTHER;
        }
    }

    /** SYSTEM TABLE for objects owned by SYS and SYSTEM, otherwise TABLE or VIEW. */
    static String tableType(String owner, String objectType) {
        if ("SYS".equals(owner) || "SYSTEM".equals(owner)) {
            return "SYSTEM TABLE";
        }
        return objectType;
    }

    private static MemoryResultSet result(String[] names, int[] types, List<Object[]> rows) {
        return new MemoryResultSet(names, types, rows);
    }

    /** An empty answer with these columns; a name starting with {@code #} is a number column. */
    private static ResultSet empty(String columns) {
        String[] names = columns.split(" ");
        int[] types = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            if (names[i].startsWith("#")) {
                names[i] = names[i].substring(1);
                types[i] = INT;
            } else {
                types[i] = STR;
            }
        }
        return result(names, types, new ArrayList<>());
    }

    private List<String[]> query(String sql) throws SQLException {
        return connection.queryRows(sql);
    }

    private static Integer num(String s) {
        return ColumnLookup.intOf(s);
    }

    // ---- the product -------------------------------------------------------------------------

    @Override public Connection getConnection() { return connection; }
    @Override public String getURL() throws SQLException { return connection.url(); }
    @Override public String getUserName() throws SQLException { return connection.user(); }
    @Override public boolean isReadOnly() throws SQLException { return false; }
    @Override public String getDatabaseProductName() { return "Oracle"; }
    @Override public String getDriverName() { return "orassh"; }
    @Override public String getDriverVersion() { return getDriverMajorVersion() + "." + getDriverMinorVersion(); }
    @Override public int getDriverMajorVersion() { return 0; }
    @Override public int getDriverMinorVersion() { return 1; }

    @Override
    public synchronized String getDatabaseProductVersion() throws SQLException {
        if (version == null) {
            try {
                List<String[]> rows = query("SELECT VERSION FROM PRODUCT_COMPONENT_VERSION WHERE PRODUCT LIKE 'Oracle%'");
                version = rows.isEmpty() || rows.get(0)[0] == null || rows.get(0)[0].trim().isEmpty() ? "unknown" : rows.get(0)[0].trim();
            } catch (SQLException e) {
                if ("08003".equals(e.getSQLState())) {
                    throw e;
                }
                version = "unknown";
            }
        }
        return version;
    }

    @Override public int getDatabaseMajorVersion() throws SQLException { return versionPart(0); }
    @Override public int getDatabaseMinorVersion() throws SQLException { return versionPart(1); }

    private int versionPart(int index) throws SQLException {
        String[] parts = getDatabaseProductVersion().split("\\.");
        if (index >= parts.length) {
            return 0;
        }
        try {
            return Integer.parseInt(parts[index].trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @Override public boolean supportsConvert() { return false; }
    @Override public boolean supportsConvert(int from, int to) { return false; }
    @Override public boolean supportsTransactionIsolationLevel(int level) {
        return level == Connection.TRANSACTION_READ_COMMITTED || level == Connection.TRANSACTION_SERIALIZABLE;
    }
    @Override public boolean supportsResultSetType(int type) { return type == ResultSet.TYPE_FORWARD_ONLY; }
    @Override public boolean supportsResultSetConcurrency(int type, int concurrency) {
        return type == ResultSet.TYPE_FORWARD_ONLY && concurrency == ResultSet.CONCUR_READ_ONLY;
    }
    @Override public boolean supportsResultSetHoldability(int holdability) { return holdability == ResultSet.HOLD_CURSORS_OVER_COMMIT; }

    // ---- schemas and tables ------------------------------------------------------------------

    @Override public ResultSet getSchemas() throws SQLException { return getSchemas(null, null); }

    @Override
    public ResultSet getSchemas(String catalog, String schemaPattern) throws SQLException {
        List<String[]> found = query("SELECT USERNAME FROM ALL_USERS WHERE 1 = 1" + like("USERNAME", schemaPattern) + " ORDER BY USERNAME");
        List<Object[]> rows = new ArrayList<>();
        for (String[] r : found) {
            rows.add(new Object[] {r[0], null});
        }
        return result(new String[] {"TABLE_SCHEM", "TABLE_CATALOG"}, new int[] {STR, STR}, rows);
    }

    @Override
    public ResultSet getCatalogs() throws SQLException {
        return empty("TABLE_CAT");
    }

    @Override
    public ResultSet getTableTypes() throws SQLException {
        List<Object[]> rows = new ArrayList<>();
        for (String t : new String[] {"SYSTEM TABLE", "TABLE", "VIEW"}) {
            rows.add(new Object[] {t});
        }
        return result(new String[] {"TABLE_TYPE"}, new int[] {STR}, rows);
    }

    @Override
    public ResultSet getTables(String catalog, String schemaPattern, String tableNamePattern, String[] types) throws SQLException {
        String sql = "SELECT o.OWNER, o.OBJECT_NAME, o.OBJECT_TYPE, c.COMMENTS FROM ALL_OBJECTS o"
                + " LEFT JOIN ALL_TAB_COMMENTS c ON c.OWNER = o.OWNER AND c.TABLE_NAME = o.OBJECT_NAME AND c.TABLE_TYPE = o.OBJECT_TYPE"
                + " WHERE o.OBJECT_TYPE IN ('TABLE', 'VIEW')"
                + like("o.OWNER", schemaPattern) + like("o.OBJECT_NAME", tableNamePattern);
        Set<String> wanted = types == null ? null : new HashSet<>(Arrays.asList(types));
        List<Object[]> rows = new ArrayList<>();
        for (String[] r : query(sql)) {
            String type = tableType(r[0], r[2]);
            if (wanted == null || wanted.contains(type)) {
                rows.add(new Object[] {null, r[0], r[1], type, r[3], null, null, null, null, null});
            }
        }
        rows.sort(Comparator.<Object[], String>comparing(r -> (String) r[3])
                .thenComparing(r -> (String) r[1]).thenComparing(r -> (String) r[2]));
        return result(new String[] {"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS", "TYPE_CAT", "TYPE_SCHEM",
                "TYPE_NAME", "SELF_REFERENCING_COL_NAME", "REF_GENERATION"},
                new int[] {STR, STR, STR, STR, STR, STR, STR, STR, STR, STR}, rows);
    }

    @Override
    public ResultSet getColumns(String catalog, String schemaPattern, String tableNamePattern, String columnNamePattern) throws SQLException {
        String sql = "SELECT c.OWNER, c.TABLE_NAME, c.COLUMN_NAME, c.DATA_TYPE, c.DATA_LENGTH, c.CHAR_LENGTH, c.DATA_PRECISION,"
                + " c.DATA_SCALE, c.NULLABLE, c.COLUMN_ID, m.COMMENTS, c.DEFAULT_LENGTH FROM ALL_TAB_COLS c"
                + " LEFT JOIN ALL_COL_COMMENTS m ON m.OWNER = c.OWNER AND m.TABLE_NAME = c.TABLE_NAME AND m.COLUMN_NAME = c.COLUMN_NAME"
                + " WHERE c.HIDDEN_COLUMN = 'NO'"
                + like("c.OWNER", schemaPattern) + like("c.TABLE_NAME", tableNamePattern) + like("c.COLUMN_NAME", columnNamePattern)
                + " ORDER BY c.OWNER, c.TABLE_NAME, c.COLUMN_ID";
        List<Object[]> rows = new ArrayList<>();
        for (String[] r : query(sql)) {
            int type = sqlType(r[3]);
            ColumnInfo ci = ColumnInfo.fromCatalog(r[3], num(r[4]), num(r[5]), num(r[6]), num(r[7]), !"N".equals(r[8]), r[1], r[0]);
            boolean number = "NUMBER".equals(r[3]) || "FLOAT".equals(r[3]);
            Integer digits = number ? Integer.valueOf(ci.scale) : "DATE".equals(r[3]) ? Integer.valueOf(0) : null;
            String def = num(r[11]) == null || num(r[11]) == 0 ? null : defaultOf(r[0], r[1], r[2]);
            boolean nullable = !"N".equals(r[8]);
            rows.add(new Object[] {null, r[0], r[1], r[2], type, r[3], ci.precision, null, digits, 10,
                    nullable ? columnNullable() : columnNoNulls(), r[10], def, null, null, ci.precision, num(r[9]),
                    nullable ? "YES" : "NO", null, null, null, null, "NO", "NO"});
        }
        return result(new String[] {"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME", "COLUMN_SIZE",
                "BUFFER_LENGTH", "DECIMAL_DIGITS", "NUM_PREC_RADIX", "NULLABLE", "REMARKS", "COLUMN_DEF", "SQL_DATA_TYPE",
                "SQL_DATETIME_SUB", "CHAR_OCTET_LENGTH", "ORDINAL_POSITION", "IS_NULLABLE", "SCOPE_CATALOG", "SCOPE_SCHEMA",
                "SCOPE_TABLE", "SOURCE_DATA_TYPE", "IS_AUTOINCREMENT", "IS_GENERATEDCOLUMN"},
                new int[] {STR, STR, STR, STR, INT, STR, INT, INT, INT, INT, INT, STR, STR, INT, INT, INT, INT, STR, STR, STR, STR,
                        Types.SMALLINT, STR, STR}, rows);
    }

    /**
     * The default of one column. DATA_DEFAULT is a LONG, and sqlplus writes a LONG in CSV with an
     * opening quote but no closing one, which would swallow the rows after it; so it is read alone,
     * as the only row of its own query, where nothing follows it.
     */
    private String defaultOf(String owner, String table, String column) throws SQLException {
        List<String[]> found = query("SELECT DATA_DEFAULT FROM ALL_TAB_COLS WHERE OWNER = " + literal(owner)
                + " AND TABLE_NAME = " + literal(table) + " AND COLUMN_NAME = " + literal(column));
        String v = found.isEmpty() ? null : found.get(0)[0];
        return v == null || v.trim().isEmpty() ? null : v.trim();
    }

    private static int columnNullable() { return java.sql.ResultSetMetaData.columnNullable; }
    private static int columnNoNulls() { return java.sql.ResultSetMetaData.columnNoNulls; }

    // ---- keys and indexes --------------------------------------------------------------------

    @Override
    public ResultSet getPrimaryKeys(String catalog, String schema, String table) throws SQLException {
        String sql = "SELECT c.OWNER, c.TABLE_NAME, cc.COLUMN_NAME, cc.POSITION, c.CONSTRAINT_NAME FROM ALL_CONSTRAINTS c"
                + " JOIN ALL_CONS_COLUMNS cc ON cc.OWNER = c.OWNER AND cc.CONSTRAINT_NAME = c.CONSTRAINT_NAME"
                + " WHERE c.CONSTRAINT_TYPE = 'P'" + equal("c.OWNER", schema) + equal("c.TABLE_NAME", table)
                + " ORDER BY c.OWNER, c.TABLE_NAME, cc.COLUMN_NAME";
        List<Object[]> rows = new ArrayList<>();
        for (String[] r : query(sql)) {
            rows.add(new Object[] {null, r[0], r[1], r[2], num(r[3]), r[4]});
        }
        return result(new String[] {"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME"},
                new int[] {STR, STR, STR, STR, Types.SMALLINT, STR}, rows);
    }

    @Override
    public ResultSet getIndexInfo(String catalog, String schema, String table, boolean unique, boolean approximate) throws SQLException {
        String sql = "SELECT i.TABLE_OWNER, i.TABLE_NAME, i.UNIQUENESS, i.INDEX_NAME, ic.COLUMN_POSITION, ic.COLUMN_NAME, ic.DESCEND"
                + " FROM ALL_INDEXES i JOIN ALL_IND_COLUMNS ic ON ic.INDEX_OWNER = i.OWNER AND ic.INDEX_NAME = i.INDEX_NAME"
                + " WHERE 1 = 1" + equal("i.TABLE_OWNER", schema) + equal("i.TABLE_NAME", table)
                + (unique ? " AND i.UNIQUENESS = 'UNIQUE'" : "")
                + " ORDER BY i.UNIQUENESS DESC, i.INDEX_NAME, ic.COLUMN_POSITION";
        List<Object[]> rows = new ArrayList<>();
        for (String[] r : query(sql)) {
            rows.add(new Object[] {null, r[0], r[1], !"UNIQUE".equals(r[2]), null, r[3], (int) DatabaseMetaData.tableIndexOther,
                    num(r[4]), r[5], "DESC".equals(r[6]) ? "D" : "A", null, null, null});
        }
        return result(new String[] {"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "NON_UNIQUE", "INDEX_QUALIFIER", "INDEX_NAME", "TYPE",
                "ORDINAL_POSITION", "COLUMN_NAME", "ASC_OR_DESC", "CARDINALITY", "PAGES", "FILTER_CONDITION"},
                new int[] {STR, STR, STR, Types.BOOLEAN, STR, STR, Types.SMALLINT, Types.SMALLINT, STR, STR, Types.BIGINT, Types.BIGINT, STR}, rows);
    }

    @Override
    public ResultSet getImportedKeys(String catalog, String schema, String table) throws SQLException {
        throw new SQLFeatureNotSupportedException("Not implemented yet: getImportedKeys");
    }

    @Override
    public ResultSet getExportedKeys(String catalog, String schema, String table) throws SQLException {
        throw new SQLFeatureNotSupportedException("Not implemented yet: getExportedKeys");
    }

    @Override
    public ResultSet getCrossReference(String parentCatalog, String parentSchema, String parentTable,
                                       String foreignCatalog, String foreignSchema, String foreignTable) throws SQLException {
        throw new SQLFeatureNotSupportedException("Not implemented yet: getCrossReference");
    }

    // ---- types -------------------------------------------------------------------------------

    @Override
    public ResultSet getTypeInfo() throws SQLException {
        List<Object[]> rows = new ArrayList<>();
        rows.add(typeRow("VARCHAR2", Types.VARCHAR, 4000, "'", "'", "max length", true, null, null));
        rows.add(typeRow("NUMBER", Types.NUMERIC, 38, null, null, "precision,scale", false, -84, 38));
        rows.add(typeRow("DATE", Types.TIMESTAMP, 19, null, null, null, false, null, null));
        rows.add(typeRow("TIMESTAMP", Types.TIMESTAMP, 29, null, null, "precision", false, 0, 9));
        return result(new String[] {"TYPE_NAME", "DATA_TYPE", "PRECISION", "LITERAL_PREFIX", "LITERAL_SUFFIX", "CREATE_PARAMS", "NULLABLE",
                "CASE_SENSITIVE", "SEARCHABLE", "UNSIGNED_ATTRIBUTE", "FIXED_PREC_SCALE", "AUTO_INCREMENT", "LOCAL_TYPE_NAME",
                "MINIMUM_SCALE", "MAXIMUM_SCALE", "SQL_DATA_TYPE", "SQL_DATETIME_SUB", "NUM_PREC_RADIX"},
                new int[] {STR, INT, INT, STR, STR, STR, Types.SMALLINT, Types.BOOLEAN, Types.SMALLINT, Types.BOOLEAN, Types.BOOLEAN,
                        Types.BOOLEAN, STR, Types.SMALLINT, Types.SMALLINT, INT, INT, INT}, rows);
    }

    private static Object[] typeRow(String name, int type, int precision, String prefix, String suffix, String params,
                                    boolean caseSensitive, Integer minScale, Integer maxScale) {
        return new Object[] {name, type, precision, prefix, suffix, params, (int) DatabaseMetaData.typeNullable, caseSensitive,
                (int) DatabaseMetaData.typeSearchable, false, false, false, null, minScale, maxScale, null, null, 10};
    }

    // ---- wrapper -----------------------------------------------------------------------------

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("Not a wrapper for " + iface.getName(), "HY000");
    }

    @Override public boolean isWrapperFor(Class<?> iface) { return iface.isInstance(this); }

    // ---- fixed answers -----------------------------------------------------------------------

    @Override public boolean allProceduresAreCallable() throws SQLException { return false; }
    @Override public boolean allTablesAreSelectable() throws SQLException { return true; }
    @Override public boolean nullsAreSortedHigh() throws SQLException { return true; }
    @Override public boolean nullsAreSortedLow() throws SQLException { return false; }
    @Override public boolean nullsAreSortedAtStart() throws SQLException { return false; }
    @Override public boolean nullsAreSortedAtEnd() throws SQLException { return false; }
    @Override public boolean usesLocalFiles() throws SQLException { return false; }
    @Override public boolean usesLocalFilePerTable() throws SQLException { return false; }
    @Override public boolean supportsMixedCaseIdentifiers() throws SQLException { return false; }
    @Override public boolean storesUpperCaseIdentifiers() throws SQLException { return true; }
    @Override public boolean storesLowerCaseIdentifiers() throws SQLException { return false; }
    @Override public boolean storesMixedCaseIdentifiers() throws SQLException { return false; }
    @Override public boolean supportsMixedCaseQuotedIdentifiers() throws SQLException { return true; }
    @Override public boolean storesUpperCaseQuotedIdentifiers() throws SQLException { return false; }
    @Override public boolean storesLowerCaseQuotedIdentifiers() throws SQLException { return false; }
    @Override public boolean storesMixedCaseQuotedIdentifiers() throws SQLException { return true; }
    @Override public String getIdentifierQuoteString() throws SQLException { return "\""; }
    @Override public String getSQLKeywords() throws SQLException { return ""; }
    @Override public String getNumericFunctions() throws SQLException { return ""; }
    @Override public String getStringFunctions() throws SQLException { return ""; }
    @Override public String getSystemFunctions() throws SQLException { return ""; }
    @Override public String getTimeDateFunctions() throws SQLException { return ""; }
    @Override public String getSearchStringEscape() throws SQLException { return "\\"; }
    @Override public String getExtraNameCharacters() throws SQLException { return "$#"; }
    @Override public boolean supportsAlterTableWithAddColumn() throws SQLException { return true; }
    @Override public boolean supportsAlterTableWithDropColumn() throws SQLException { return true; }
    @Override public boolean supportsColumnAliasing() throws SQLException { return true; }
    @Override public boolean nullPlusNonNullIsNull() throws SQLException { return false; }
    @Override public boolean supportsTableCorrelationNames() throws SQLException { return true; }
    @Override public boolean supportsDifferentTableCorrelationNames() throws SQLException { return true; }
    @Override public boolean supportsExpressionsInOrderBy() throws SQLException { return true; }
    @Override public boolean supportsOrderByUnrelated() throws SQLException { return true; }
    @Override public boolean supportsGroupBy() throws SQLException { return true; }
    @Override public boolean supportsGroupByUnrelated() throws SQLException { return true; }
    @Override public boolean supportsGroupByBeyondSelect() throws SQLException { return true; }
    @Override public boolean supportsLikeEscapeClause() throws SQLException { return true; }
    @Override public boolean supportsMultipleResultSets() throws SQLException { return true; }
    @Override public boolean supportsMultipleTransactions() throws SQLException { return true; }
    @Override public boolean supportsNonNullableColumns() throws SQLException { return true; }
    @Override public boolean supportsMinimumSQLGrammar() throws SQLException { return true; }
    @Override public boolean supportsCoreSQLGrammar() throws SQLException { return true; }
    @Override public boolean supportsExtendedSQLGrammar() throws SQLException { return false; }
    @Override public boolean supportsANSI92EntryLevelSQL() throws SQLException { return true; }
    @Override public boolean supportsANSI92IntermediateSQL() throws SQLException { return false; }
    @Override public boolean supportsANSI92FullSQL() throws SQLException { return false; }
    @Override public boolean supportsIntegrityEnhancementFacility() throws SQLException { return true; }
    @Override public boolean supportsOuterJoins() throws SQLException { return true; }
    @Override public boolean supportsFullOuterJoins() throws SQLException { return true; }
    @Override public boolean supportsLimitedOuterJoins() throws SQLException { return true; }
    @Override public String getSchemaTerm() throws SQLException { return "schema"; }
    @Override public String getProcedureTerm() throws SQLException { return "procedure"; }
    @Override public String getCatalogTerm() throws SQLException { return ""; }
    @Override public boolean isCatalogAtStart() throws SQLException { return false; }
    @Override public String getCatalogSeparator() throws SQLException { return ""; }
    @Override public boolean supportsSchemasInDataManipulation() throws SQLException { return true; }
    @Override public boolean supportsSchemasInProcedureCalls() throws SQLException { return true; }
    @Override public boolean supportsSchemasInTableDefinitions() throws SQLException { return true; }
    @Override public boolean supportsSchemasInIndexDefinitions() throws SQLException { return true; }
    @Override public boolean supportsSchemasInPrivilegeDefinitions() throws SQLException { return true; }
    @Override public boolean supportsCatalogsInDataManipulation() throws SQLException { return false; }
    @Override public boolean supportsCatalogsInProcedureCalls() throws SQLException { return false; }
    @Override public boolean supportsCatalogsInTableDefinitions() throws SQLException { return false; }
    @Override public boolean supportsCatalogsInIndexDefinitions() throws SQLException { return false; }
    @Override public boolean supportsCatalogsInPrivilegeDefinitions() throws SQLException { return false; }
    @Override public boolean supportsPositionedDelete() throws SQLException { return false; }
    @Override public boolean supportsPositionedUpdate() throws SQLException { return false; }
    @Override public boolean supportsSelectForUpdate() throws SQLException { return true; }
    @Override public boolean supportsStoredProcedures() throws SQLException { return false; }
    @Override public boolean supportsSubqueriesInComparisons() throws SQLException { return true; }
    @Override public boolean supportsSubqueriesInExists() throws SQLException { return true; }
    @Override public boolean supportsSubqueriesInIns() throws SQLException { return true; }
    @Override public boolean supportsSubqueriesInQuantifieds() throws SQLException { return true; }
    @Override public boolean supportsCorrelatedSubqueries() throws SQLException { return true; }
    @Override public boolean supportsUnion() throws SQLException { return true; }
    @Override public boolean supportsUnionAll() throws SQLException { return true; }
    @Override public boolean supportsOpenCursorsAcrossCommit() throws SQLException { return true; }
    @Override public boolean supportsOpenCursorsAcrossRollback() throws SQLException { return false; }
    @Override public boolean supportsOpenStatementsAcrossCommit() throws SQLException { return true; }
    @Override public boolean supportsOpenStatementsAcrossRollback() throws SQLException { return true; }
    @Override public int getMaxBinaryLiteralLength() throws SQLException { return 0; }
    @Override public int getMaxCharLiteralLength() throws SQLException { return 4000; }
    @Override public int getMaxColumnNameLength() throws SQLException { return 128; }
    @Override public int getMaxColumnsInGroupBy() throws SQLException { return 0; }
    @Override public int getMaxColumnsInIndex() throws SQLException { return 32; }
    @Override public int getMaxColumnsInOrderBy() throws SQLException { return 0; }
    @Override public int getMaxColumnsInSelect() throws SQLException { return 1000; }
    @Override public int getMaxColumnsInTable() throws SQLException { return 1000; }
    @Override public int getMaxConnections() throws SQLException { return 0; }
    @Override public int getMaxCursorNameLength() throws SQLException { return 0; }
    @Override public int getMaxIndexLength() throws SQLException { return 0; }
    @Override public int getMaxSchemaNameLength() throws SQLException { return 128; }
    @Override public int getMaxProcedureNameLength() throws SQLException { return 128; }
    @Override public int getMaxCatalogNameLength() throws SQLException { return 0; }
    @Override public int getMaxRowSize() throws SQLException { return 0; }
    @Override public boolean doesMaxRowSizeIncludeBlobs() throws SQLException { return true; }
    @Override public int getMaxStatementLength() throws SQLException { return 0; }
    @Override public int getMaxStatements() throws SQLException { return 0; }
    @Override public int getMaxTableNameLength() throws SQLException { return 128; }
    @Override public int getMaxTablesInSelect() throws SQLException { return 0; }
    @Override public int getMaxUserNameLength() throws SQLException { return 128; }
    @Override public int getDefaultTransactionIsolation() throws SQLException { return Connection.TRANSACTION_READ_COMMITTED; }
    @Override public boolean supportsTransactions() throws SQLException { return true; }
    @Override public boolean supportsDataDefinitionAndDataManipulationTransactions() throws SQLException { return false; }
    @Override public boolean supportsDataManipulationTransactionsOnly() throws SQLException { return false; }
    @Override public boolean dataDefinitionCausesTransactionCommit() throws SQLException { return true; }
    @Override public boolean dataDefinitionIgnoredInTransactions() throws SQLException { return false; }
    @Override public ResultSet getProcedures(String a0, String a1, String a2) throws SQLException { return empty("PROCEDURE_CAT PROCEDURE_SCHEM PROCEDURE_NAME RESERVED1 RESERVED2 RESERVED3 REMARKS #PROCEDURE_TYPE SPECIFIC_NAME"); }
    @Override public ResultSet getProcedureColumns(String a0, String a1, String a2, String a3) throws SQLException { return empty("PROCEDURE_CAT PROCEDURE_SCHEM PROCEDURE_NAME COLUMN_NAME #COLUMN_TYPE #DATA_TYPE TYPE_NAME #PRECISION #LENGTH #SCALE #RADIX #NULLABLE REMARKS COLUMN_DEF #SQL_DATA_TYPE #SQL_DATETIME_SUB #CHAR_OCTET_LENGTH #ORDINAL_POSITION IS_NULLABLE SPECIFIC_NAME"); }
    @Override public ResultSet getColumnPrivileges(String a0, String a1, String a2, String a3) throws SQLException { return empty("TABLE_CAT TABLE_SCHEM TABLE_NAME COLUMN_NAME GRANTOR GRANTEE PRIVILEGE IS_GRANTABLE"); }
    @Override public ResultSet getTablePrivileges(String a0, String a1, String a2) throws SQLException { return empty("TABLE_CAT TABLE_SCHEM TABLE_NAME GRANTOR GRANTEE PRIVILEGE IS_GRANTABLE"); }
    @Override public ResultSet getBestRowIdentifier(String a0, String a1, String a2, int a3, boolean a4) throws SQLException { return empty("#SCOPE COLUMN_NAME #DATA_TYPE TYPE_NAME #COLUMN_SIZE #BUFFER_LENGTH #DECIMAL_DIGITS #PSEUDO_COLUMN"); }
    @Override public ResultSet getVersionColumns(String a0, String a1, String a2) throws SQLException { return empty("#SCOPE COLUMN_NAME #DATA_TYPE TYPE_NAME #COLUMN_SIZE #BUFFER_LENGTH #DECIMAL_DIGITS #PSEUDO_COLUMN"); }
    @Override public boolean ownUpdatesAreVisible(int a0) throws SQLException { return false; }
    @Override public boolean ownDeletesAreVisible(int a0) throws SQLException { return false; }
    @Override public boolean ownInsertsAreVisible(int a0) throws SQLException { return false; }
    @Override public boolean othersUpdatesAreVisible(int a0) throws SQLException { return false; }
    @Override public boolean othersDeletesAreVisible(int a0) throws SQLException { return false; }
    @Override public boolean othersInsertsAreVisible(int a0) throws SQLException { return false; }
    @Override public boolean updatesAreDetected(int a0) throws SQLException { return false; }
    @Override public boolean deletesAreDetected(int a0) throws SQLException { return false; }
    @Override public boolean insertsAreDetected(int a0) throws SQLException { return false; }
    @Override public boolean supportsBatchUpdates() throws SQLException { return false; }
    @Override public ResultSet getUDTs(String a0, String a1, String a2, int[] a3) throws SQLException { return empty("TYPE_CAT TYPE_SCHEM TYPE_NAME CLASS_NAME #DATA_TYPE REMARKS #BASE_TYPE"); }
    @Override public boolean supportsSavepoints() throws SQLException { return false; }
    @Override public boolean supportsNamedParameters() throws SQLException { return false; }
    @Override public boolean supportsMultipleOpenResults() throws SQLException { return false; }
    @Override public boolean supportsGetGeneratedKeys() throws SQLException { return false; }
    @Override public ResultSet getSuperTypes(String a0, String a1, String a2) throws SQLException { return empty("TYPE_CAT TYPE_SCHEM TYPE_NAME SUPERTYPE_CAT SUPERTYPE_SCHEM SUPERTYPE_NAME"); }
    @Override public ResultSet getSuperTables(String a0, String a1, String a2) throws SQLException { return empty("TABLE_CAT TABLE_SCHEM TABLE_NAME SUPERTABLE_NAME"); }
    @Override public ResultSet getAttributes(String a0, String a1, String a2, String a3) throws SQLException { return empty("TYPE_CAT TYPE_SCHEM TYPE_NAME ATTR_NAME #DATA_TYPE ATTR_TYPE_NAME #ATTR_SIZE #DECIMAL_DIGITS #NUM_PREC_RADIX #NULLABLE REMARKS ATTR_DEF #SQL_DATA_TYPE #SQL_DATETIME_SUB #CHAR_OCTET_LENGTH #ORDINAL_POSITION IS_NULLABLE SCOPE_CATALOG SCOPE_SCHEMA SCOPE_TABLE #SOURCE_DATA_TYPE"); }
    @Override public int getResultSetHoldability() throws SQLException { return java.sql.ResultSet.HOLD_CURSORS_OVER_COMMIT; }
    @Override public int getJDBCMajorVersion() throws SQLException { return 4; }
    @Override public int getJDBCMinorVersion() throws SQLException { return 2; }
    @Override public int getSQLStateType() throws SQLException { return sqlStateSQL; }
    @Override public boolean locatorsUpdateCopy() throws SQLException { return false; }
    @Override public boolean supportsStatementPooling() throws SQLException { return false; }
    @Override public RowIdLifetime getRowIdLifetime() throws SQLException { return RowIdLifetime.ROWID_UNSUPPORTED; }
    @Override public boolean supportsStoredFunctionsUsingCallSyntax() throws SQLException { return false; }
    @Override public boolean autoCommitFailureClosesAllResultSets() throws SQLException { return false; }
    @Override public ResultSet getClientInfoProperties() throws SQLException { return empty("NAME #MAX_LEN DEFAULT_VALUE DESCRIPTION"); }
    @Override public ResultSet getFunctions(String a0, String a1, String a2) throws SQLException { return empty("FUNCTION_CAT FUNCTION_SCHEM FUNCTION_NAME REMARKS #FUNCTION_TYPE SPECIFIC_NAME"); }
    @Override public ResultSet getFunctionColumns(String a0, String a1, String a2, String a3) throws SQLException { return empty("FUNCTION_CAT FUNCTION_SCHEM FUNCTION_NAME COLUMN_NAME #COLUMN_TYPE #DATA_TYPE TYPE_NAME #PRECISION #LENGTH #SCALE #RADIX #NULLABLE REMARKS #CHAR_OCTET_LENGTH #ORDINAL_POSITION IS_NULLABLE SPECIFIC_NAME"); }
    @Override public ResultSet getPseudoColumns(String a0, String a1, String a2, String a3) throws SQLException { return empty("TABLE_CAT TABLE_SCHEM TABLE_NAME COLUMN_NAME #DATA_TYPE #COLUMN_SIZE #DECIMAL_DIGITS #NUM_PREC_RADIX COLUMN_USAGE REMARKS #CHAR_OCTET_LENGTH IS_NULLABLE"); }
    @Override public boolean generatedKeyAlwaysReturned() throws SQLException { return false; }
}
