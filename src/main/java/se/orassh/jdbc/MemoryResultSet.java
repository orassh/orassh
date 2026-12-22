package se.orassh.jdbc;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;

/**
 * A forward-only result set over rows that are already in memory. The metadata calls build their
 * answers as these, so a client can read them while the connection runs its next statement.
 * Values are {@code String}, {@code Integer} (also used for short and boolean columns) or {@code null}.
 */
final class MemoryResultSet extends UnsupportedResultSet {

    private final String[] names;
    private final int[] types;
    private final List<Object[]> rows;
    private int index = -1;
    private boolean closed;
    private boolean wasNull;

    MemoryResultSet(String[] names, int[] types, List<Object[]> rows) {
        this.names = names.clone();
        this.types = types.clone();
        this.rows = rows;
    }

    private void checkOpen() throws SQLException {
        if (closed) {
            throw new SQLException("The result set is closed", "HY010");
        }
    }

    private Object value(int column) throws SQLException {
        checkOpen();
        if (index < 0 || index >= rows.size()) {
            throw new SQLException("The result set is not on a row", "24000");
        }
        if (column < 1 || column > names.length) {
            throw new SQLException("Invalid column index: " + column, "S1002");
        }
        Object v = rows.get(index)[column - 1];
        wasNull = v == null;
        return v;
    }

    @Override
    public boolean next() throws SQLException {
        checkOpen();
        if (index < rows.size()) {
            index++;
        }
        return index < rows.size();
    }

    @Override public void close() { closed = true; }
    @Override public boolean isClosed() { return closed; }
    @Override public boolean wasNull() throws SQLException { checkOpen(); return wasNull; }

    @Override public String getString(int c) throws SQLException { Object v = value(c); return v == null ? null : v.toString(); }
    @Override public Object getObject(int c) throws SQLException { return value(c); }

    private BigDecimal number(int c) throws SQLException {
        String v = getString(c);
        if (v == null) {
            return null;
        }
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException e) {
            throw new SQLException("Not a number in column " + c + ": " + v, "22018", e);
        }
    }

    @Override public BigDecimal getBigDecimal(int c) throws SQLException { return number(c); }
    @Override public byte getByte(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.byteValueExact(); }
    @Override public short getShort(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.shortValueExact(); }
    @Override public int getInt(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.intValueExact(); }
    @Override public long getLong(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.longValueExact(); }
    @Override public float getFloat(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.floatValue(); }
    @Override public double getDouble(int c) throws SQLException { BigDecimal n = number(c); return n == null ? 0 : n.doubleValue(); }

    @Override
    public boolean getBoolean(int c) throws SQLException {
        String v = getString(c);
        if (v == null) {
            return false;
        }
        String t = v.trim();
        if (t.equalsIgnoreCase("true") || t.equalsIgnoreCase("yes")) {
            return true;
        }
        if (t.equalsIgnoreCase("false") || t.equalsIgnoreCase("no")) {
            return false;
        }
        return number(c).signum() != 0;
    }

    @Override public Timestamp getTimestamp(int c) throws SQLException { throw unsupported("getTimestamp on metadata"); }
    @Override public Date getDate(int c) throws SQLException { throw unsupported("getDate on metadata"); }
    @Override public Time getTime(int c) throws SQLException { throw unsupported("getTime on metadata"); }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getObject(int c, Class<T> type) throws SQLException {
        if (type == String.class) { return (T) getString(c); }
        if (type == BigDecimal.class) { return (T) getBigDecimal(c); }
        if (type == Integer.class) { int v = getInt(c); return wasNull ? null : (T) Integer.valueOf(v); }
        if (type == Short.class) { short v = getShort(c); return wasNull ? null : (T) Short.valueOf(v); }
        if (type == Long.class) { long v = getLong(c); return wasNull ? null : (T) Long.valueOf(v); }
        if (type == Boolean.class) { boolean v = getBoolean(c); return wasNull ? null : (T) Boolean.valueOf(v); }
        if (type == Object.class) { return (T) getObject(c); }
        throw unsupported("getObject as " + type.getName());
    }

    // ---- by name -----------------------------------------------------------------------------

    @Override
    public int findColumn(String label) throws SQLException {
        checkOpen();
        for (int i = 0; i < names.length; i++) {
            if (names[i].equalsIgnoreCase(label)) {
                return i + 1;
            }
        }
        throw new SQLException("No column named " + label, "S0022");
    }

    @Override public String getString(String l) throws SQLException { return getString(findColumn(l)); }
    @Override public boolean getBoolean(String l) throws SQLException { return getBoolean(findColumn(l)); }
    @Override public byte getByte(String l) throws SQLException { return getByte(findColumn(l)); }
    @Override public short getShort(String l) throws SQLException { return getShort(findColumn(l)); }
    @Override public int getInt(String l) throws SQLException { return getInt(findColumn(l)); }
    @Override public long getLong(String l) throws SQLException { return getLong(findColumn(l)); }
    @Override public float getFloat(String l) throws SQLException { return getFloat(findColumn(l)); }
    @Override public double getDouble(String l) throws SQLException { return getDouble(findColumn(l)); }
    @Override public BigDecimal getBigDecimal(String l) throws SQLException { return getBigDecimal(findColumn(l)); }
    @Override public Object getObject(String l) throws SQLException { return getObject(findColumn(l)); }
    @Override public <T> T getObject(String l, Class<T> type) throws SQLException { return getObject(findColumn(l), type); }

    // ---- state -------------------------------------------------------------------------------

    @Override public int getRow() throws SQLException { checkOpen(); return index >= 0 && index < rows.size() ? index + 1 : 0; }
    @Override public boolean isBeforeFirst() throws SQLException { checkOpen(); return index < 0 && !rows.isEmpty(); }
    @Override public boolean isAfterLast() throws SQLException { checkOpen(); return index >= rows.size() && !rows.isEmpty(); }
    @Override public boolean isFirst() throws SQLException { checkOpen(); return index == 0 && !rows.isEmpty(); }
    @Override public int getFetchDirection() { return FETCH_FORWARD; }
    @Override public void setFetchDirection(int direction) throws SQLException {
        if (direction != FETCH_FORWARD) { throw unsupported("fetch direction"); }
    }
    @Override public int getFetchSize() { return 0; }
    @Override public void setFetchSize(int rows) throws SQLException {
        if (rows < 0) { throw new SQLException("Fetch size must not be negative", "HY024"); }
    }
    @Override public int getType() { return TYPE_FORWARD_ONLY; }
    @Override public int getConcurrency() { return CONCUR_READ_ONLY; }
    @Override public int getHoldability() { return HOLD_CURSORS_OVER_COMMIT; }
    @Override public Statement getStatement() { return null; }
    @Override public SQLWarning getWarnings() { return null; }
    @Override public void clearWarnings() { }
    @Override public String getCursorName() throws SQLException { throw unsupported("cursor names"); }

    @Override
    public ResultSetMetaData getMetaData() throws SQLException {
        checkOpen();
        ColumnInfo[] info = new ColumnInfo[names.length];
        for (int i = 0; i < info.length; i++) {
            info[i] = ColumnInfo.of(types[i] == Types.INTEGER || types[i] == Types.SMALLINT ? "NUMBER" : "VARCHAR2", 0, 0, 0, ResultSetMetaData.columnNullableUnknown, "", "");
        }
        return new OrasshResultSetMetaData(names, types, info);
    }
}
