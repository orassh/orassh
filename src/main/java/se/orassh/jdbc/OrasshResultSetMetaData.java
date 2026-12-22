package se.orassh.jdbc;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;

/** Column names and the simple types the driver tells apart: text, number and timestamp. */
final class OrasshResultSetMetaData implements ResultSetMetaData {

    private final String[] names;
    private final int[] types;

    OrasshResultSetMetaData(String[] names, int[] types) {
        this.names = names.clone();
        this.types = types.clone();
    }

    private int at(int column) throws SQLException {
        if (column < 1 || column > names.length) {
            throw new SQLException("Column index out of range: " + column, "S1002");
        }
        return column - 1;
    }

    @Override public int getColumnCount() { return names.length; }
    @Override public String getColumnName(int c) throws SQLException { return names[at(c)]; }
    @Override public String getColumnLabel(int c) throws SQLException { return names[at(c)]; }
    @Override public int getColumnType(int c) throws SQLException { return types[at(c)]; }

    @Override
    public String getColumnTypeName(int c) throws SQLException {
        switch (types[at(c)]) {
            case Types.NUMERIC: return "NUMBER";
            case Types.TIMESTAMP: return "TIMESTAMP";
            default: return "VARCHAR2";
        }
    }

    @Override
    public String getColumnClassName(int c) throws SQLException {
        switch (types[at(c)]) {
            case Types.NUMERIC: return "java.math.BigDecimal";
            case Types.TIMESTAMP: return "java.sql.Timestamp";
            default: return "java.lang.String";
        }
    }

    @Override public boolean isAutoIncrement(int c) { return false; }
    @Override public boolean isCaseSensitive(int c) { return true; }
    @Override public boolean isSearchable(int c) { return true; }
    @Override public boolean isCurrency(int c) { return false; }
    @Override public int isNullable(int c) { return columnNullableUnknown; }
    @Override public boolean isSigned(int c) throws SQLException { return types[at(c)] == Types.NUMERIC; }
    @Override public int getColumnDisplaySize(int c) { return 0; }
    @Override public String getSchemaName(int c) { return ""; }
    @Override public int getPrecision(int c) { return 0; }
    @Override public int getScale(int c) { return 0; }
    @Override public String getTableName(int c) { return ""; }
    @Override public String getCatalogName(int c) { return ""; }
    @Override public boolean isReadOnly(int c) { return true; }
    @Override public boolean isWritable(int c) { return false; }
    @Override public boolean isDefinitelyWritable(int c) { return false; }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("Not a wrapper for " + iface.getName(), "HY000");
    }

    @Override public boolean isWrapperFor(Class<?> iface) { return iface.isInstance(this); }
}
