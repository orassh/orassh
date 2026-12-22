package se.orassh.jdbc;

import java.sql.ResultSetMetaData;

/** What the driver knows about one result column beyond its name: size, nullability and where it comes from. */
final class ColumnInfo {

    /** Oracle's name of the type, or null when it is taken from the kind of value. */
    final String typeName;
    final int precision;
    final int scale;
    final int displaySize;
    final int nullable;
    final String table;
    final String schema;

    private ColumnInfo(String typeName, int precision, int scale, int displaySize, int nullable, String table, String schema) {
        this.typeName = typeName;
        this.precision = precision;
        this.scale = scale;
        this.displaySize = displaySize;
        this.nullable = nullable;
        this.table = table == null ? "" : table;
        this.schema = schema == null ? "" : schema;
    }

    static ColumnInfo of(String typeName, int precision, int scale, int displaySize, int nullable, String table, String schema) {
        return new ColumnInfo(typeName, precision, scale, displaySize, nullable, table, schema);
    }

    /** A column that is not known to come straight from a table. */
    static ColumnInfo unknown(int precision, int scale, int displaySize) {
        return new ColumnInfo(null, precision, scale, displaySize, ResultSetMetaData.columnNullableUnknown, "", "");
    }

    /**
     * A column from {@code ALL_TAB_COLUMNS}. Text takes its length, numbers their precision and scale
     * ({@code NUMBER} without either is precision 0 and scale -127, as in Oracle's own driver).
     */
    static ColumnInfo fromCatalog(String type, Integer dataLength, Integer charLength, Integer precision, Integer scale,
                                  boolean nullable, String table, String schema) {
        String t = type == null ? "VARCHAR2" : type;
        int p;
        int s = 0;
        int d;
        if (t.equals("NUMBER") || t.equals("FLOAT")) {
            p = precision == null ? 0 : precision;
            s = scale == null ? (precision == null ? -127 : 0) : scale;
            d = p == 0 ? 40 : p + (s > 0 ? 2 : 1);
        } else if (t.equals("DATE")) {
            p = 19;
            d = 19;
        } else if (t.startsWith("TIMESTAMP")) {
            p = 29;
            d = 29;
        } else {
            int len = charLength != null && charLength > 0 ? charLength : (dataLength == null ? 0 : dataLength);
            p = len;
            d = len;
        }
        return new ColumnInfo(t, p, s, d, nullable ? ResultSetMetaData.columnNullable : ResultSetMetaData.columnNoNulls, table, schema);
    }
}
