package se.orassh.jdbc;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;

/** Column names, types and sizes of a result. */
final class OrasshResultSetMetaData implements ResultSetMetaData {

    private final String[] names;
    private final int[] types;
    private final ColumnInfo[] info;

    OrasshResultSetMetaData(String[] names, int[] types, ColumnInfo[] info) {
        this.names = names.clone();
        this.types = types.clone();
        this.info = info.clone();
    }

    private int at(int column) throws SQLException {
        if (column < 1 || column > names.length) {
            throw new SQLException("Invalid column index: " + column, "S1002");
        }
        return column - 1;
    }

    @Override public int getColumnCount() { return names.length; }
    @Override public String getColumnName(int c) throws SQLException { return names[at(c)]; }
    @Override public String getColumnLabel(int c) throws SQLException { return names[at(c)]; }
    @Override public int getColumnType(int c) throws SQLException { return types[at(c)]; }

    @Override
    public String getColumnTypeName(int c) throws SQLException {
        int i = at(c);
        if (info[i].typeName != null) {
            return info[i].typeName;
        }
        switch (types[i]) {
            case Types.NUMERIC:
            case Types.INTEGER:
            case Types.SMALLINT: return "NUMBER";
            case Types.TIMESTAMP: return "TIMESTAMP";
            default: return "VARCHAR2";
        }
    }

    @Override
    public String getColumnClassName(int c) throws SQLException {
        switch (types[at(c)]) {
            case Types.NUMERIC: return "java.math.BigDecimal";
            case Types.INTEGER:
            case Types.SMALLINT: return "java.lang.Integer";
            case Types.TIMESTAMP: return "java.sql.Timestamp";
            default: return "java.lang.String";
        }
    }

    @Override public boolean isAutoIncrement(int c) { return false; }
    @Override public boolean isCaseSensitive(int c) { return true; }
    @Override public boolean isSearchable(int c) { return true; }
    @Override public boolean isCurrency(int c) { return false; }
    @Override public int isNullable(int c) throws SQLException { return info[at(c)].nullable; }
    @Override public boolean isSigned(int c) throws SQLException {
        int t = types[at(c)];
        return t == Types.NUMERIC || t == Types.INTEGER || t == Types.SMALLINT;
    }
    @Override public int getColumnDisplaySize(int c) throws SQLException { return info[at(c)].displaySize; }
    @Override public String getSchemaName(int c) throws SQLException { return info[at(c)].schema; }
    @Override public int getPrecision(int c) throws SQLException { return info[at(c)].precision; }
    @Override public int getScale(int c) throws SQLException { return info[at(c)].scale; }
    @Override public String getTableName(int c) throws SQLException { return info[at(c)].table; }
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
