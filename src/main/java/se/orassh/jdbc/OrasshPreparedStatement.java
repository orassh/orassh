package se.orassh.jdbc;

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.net.URL;
import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.NClob;
import java.sql.ParameterMetaData;
import java.sql.PreparedStatement;
import java.sql.Ref;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.RowId;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLType;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * A prepared statement. {@code sqlplus} has no bind variables, so each {@code ?} is replaced by a SQL
 * literal when the statement runs, and the result goes through the same path as a plain statement.
 */
final class OrasshPreparedStatement extends OrasshStatement implements PreparedStatement {

    private final String sql;
    private final List<Integer> markers;
    private final String[] literals;
    private final List<String> batch = new ArrayList<>();

    OrasshPreparedStatement(OrasshConnection connection, SqlplusSession session, String sql) throws SQLException {
        super(connection, session);
        if (sql == null || sql.trim().isEmpty()) {
            throw new SQLException("The SQL statement is empty", "42000");
        }
        this.sql = sql;
        this.markers = SqlParameters.find(sql);
        this.literals = new String[markers.size()];
    }

    private void set(int index, String literal) throws SQLException {
        if (isClosed()) {
            throw new SQLException("The statement is closed", "HY010");
        }
        if (index < 1 || index > literals.length) {
            throw new SQLException("Parameter index " + index + " is out of range (the statement has "
                    + literals.length + " parameters)", "07009");
        }
        literals[index - 1] = literal;
    }

    private String ready() throws SQLException {
        return SqlParameters.insert(sql, markers, literals);
    }

    // ---- running -----------------------------------------------------------------------------

    @Override public ResultSet executeQuery() throws SQLException { return super.executeQuery(ready()); }
    @Override public int executeUpdate() throws SQLException {
        long n = executeLargeUpdate();
        return n > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) n;
    }
    @Override public long executeLargeUpdate() throws SQLException { return super.executeLargeUpdate(ready()); }
    @Override public boolean execute() throws SQLException { return super.execute(ready()); }

    @Override public ResultSet executeQuery(String s) throws SQLException { throw noSql(); }
    @Override public int executeUpdate(String s) throws SQLException { throw noSql(); }
    @Override public long executeLargeUpdate(String s) throws SQLException { throw noSql(); }
    @Override public boolean execute(String s) throws SQLException { throw noSql(); }

    private static SQLException noSql() {
        return new SQLException("A prepared statement cannot run another SQL text", "07009");
    }

    @Override
    public void addBatch() throws SQLException {
        batch.add(ready());
    }

    @Override public void clearBatch() throws SQLException { batch.clear(); }

    @Override
    public int[] executeBatch() throws SQLException {
        return toInts(executeLargeBatch());
    }

    @Override
    public long[] executeLargeBatch() throws SQLException {
        List<String> work = new ArrayList<>(batch);
        batch.clear();
        long[] counts = new long[work.size()];
        for (int i = 0; i < counts.length; i++) {
            try {
                counts[i] = super.executeLargeUpdate(work.get(i));
            } catch (SQLException e) {
                long[] done = java.util.Arrays.copyOf(counts, i);
                throw new java.sql.BatchUpdateException(e.getMessage(), e.getSQLState(), e.getErrorCode(),
                        toInts(done), e);
            }
        }
        return counts;
    }

    private static int[] toInts(long[] a) {
        int[] r = new int[a.length];
        for (int i = 0; i < a.length; i++) {
            r[i] = (int) Math.min(a[i], Integer.MAX_VALUE);
        }
        return r;
    }

    // ---- parameters --------------------------------------------------------------------------

    @Override
    public void clearParameters() throws SQLException {
        java.util.Arrays.fill(literals, null);
    }

    @Override public void setNull(int i, int sqlType) throws SQLException { set(i, SqlParameters.nullLiteral()); }
    @Override public void setNull(int i, int sqlType, String typeName) throws SQLException { set(i, SqlParameters.nullLiteral()); }
    @Override public void setBoolean(int i, boolean x) throws SQLException { set(i, x ? "1" : "0"); }
    @Override public void setByte(int i, byte x) throws SQLException { set(i, Byte.toString(x)); }
    @Override public void setShort(int i, short x) throws SQLException { set(i, Short.toString(x)); }
    @Override public void setInt(int i, int x) throws SQLException { set(i, Integer.toString(x)); }
    @Override public void setLong(int i, long x) throws SQLException { set(i, Long.toString(x)); }
    @Override public void setFloat(int i, float x) throws SQLException { set(i, SqlParameters.number(x)); }
    @Override public void setDouble(int i, double x) throws SQLException { set(i, SqlParameters.number(x)); }
    @Override public void setBigDecimal(int i, BigDecimal x) throws SQLException { set(i, x == null ? "NULL" : SqlParameters.number(x)); }
    @Override public void setString(int i, String x) throws SQLException { set(i, x == null ? "NULL" : SqlParameters.text(x)); }
    @Override public void setNString(int i, String x) throws SQLException { setString(i, x); }
    @Override public void setDate(int i, Date x) throws SQLException { set(i, x == null ? "NULL" : SqlParameters.date(x)); }
    @Override public void setDate(int i, Date x, Calendar cal) throws SQLException { setDate(i, x); }
    @Override public void setTime(int i, Time x) throws SQLException { set(i, x == null ? "NULL" : SqlParameters.time(x)); }
    @Override public void setTime(int i, Time x, Calendar cal) throws SQLException { setTime(i, x); }
    @Override public void setTimestamp(int i, Timestamp x) throws SQLException { set(i, x == null ? "NULL" : SqlParameters.timestamp(x)); }
    @Override public void setTimestamp(int i, Timestamp x, Calendar cal) throws SQLException { setTimestamp(i, x); }
    @Override public void setObject(int i, Object x) throws SQLException { set(i, SqlParameters.literal(x)); }
    @Override public void setObject(int i, Object x, int targetSqlType) throws SQLException { set(i, SqlParameters.literal(x, targetSqlType)); }
    @Override public void setObject(int i, Object x, int targetSqlType, int scale) throws SQLException {
        if (x instanceof BigDecimal && scale >= 0) {
            x = ((BigDecimal) x).setScale(scale, java.math.RoundingMode.HALF_UP);
        }
        setObject(i, x, targetSqlType);
    }
    @Override public void setObject(int i, Object x, SQLType targetSqlType) throws SQLException {
        Integer type = targetSqlType.getVendorTypeNumber();
        if (type == null) {
            throw unsupported("parameter type " + targetSqlType.getName());
        }
        setObject(i, x, type);
    }
    @Override public void setObject(int i, Object x, SQLType targetSqlType, int scale) throws SQLException {
        Integer type = targetSqlType.getVendorTypeNumber();
        if (type == null) {
            throw unsupported("parameter type " + targetSqlType.getName());
        }
        setObject(i, x, type, scale);
    }

    // not supported: bytes, streams, LOBs and the other object types
    @Override public void setBytes(int i, byte[] x) throws SQLException { throw unsupported("setBytes"); }
    @Override public void setAsciiStream(int i, InputStream x, int length) throws SQLException { throw unsupported("setAsciiStream"); }
    @Override public void setAsciiStream(int i, InputStream x, long length) throws SQLException { throw unsupported("setAsciiStream"); }
    @Override public void setAsciiStream(int i, InputStream x) throws SQLException { throw unsupported("setAsciiStream"); }
    @Override public void setUnicodeStream(int i, InputStream x, int length) throws SQLException { throw unsupported("setUnicodeStream"); }
    @Override public void setBinaryStream(int i, InputStream x, int length) throws SQLException { throw unsupported("setBinaryStream"); }
    @Override public void setBinaryStream(int i, InputStream x, long length) throws SQLException { throw unsupported("setBinaryStream"); }
    @Override public void setBinaryStream(int i, InputStream x) throws SQLException { throw unsupported("setBinaryStream"); }
    @Override public void setCharacterStream(int i, Reader r, int length) throws SQLException { throw unsupported("setCharacterStream"); }
    @Override public void setCharacterStream(int i, Reader r, long length) throws SQLException { throw unsupported("setCharacterStream"); }
    @Override public void setCharacterStream(int i, Reader r) throws SQLException { throw unsupported("setCharacterStream"); }
    @Override public void setNCharacterStream(int i, Reader r, long length) throws SQLException { throw unsupported("setNCharacterStream"); }
    @Override public void setNCharacterStream(int i, Reader r) throws SQLException { throw unsupported("setNCharacterStream"); }
    @Override public void setRef(int i, Ref x) throws SQLException { throw unsupported("setRef"); }
    @Override public void setBlob(int i, Blob x) throws SQLException { throw unsupported("setBlob"); }
    @Override public void setBlob(int i, InputStream s, long length) throws SQLException { throw unsupported("setBlob"); }
    @Override public void setBlob(int i, InputStream s) throws SQLException { throw unsupported("setBlob"); }
    @Override public void setClob(int i, Clob x) throws SQLException { throw unsupported("setClob"); }
    @Override public void setClob(int i, Reader r, long length) throws SQLException { throw unsupported("setClob"); }
    @Override public void setClob(int i, Reader r) throws SQLException { throw unsupported("setClob"); }
    @Override public void setNClob(int i, NClob x) throws SQLException { throw unsupported("setNClob"); }
    @Override public void setNClob(int i, Reader r, long length) throws SQLException { throw unsupported("setNClob"); }
    @Override public void setNClob(int i, Reader r) throws SQLException { throw unsupported("setNClob"); }
    @Override public void setArray(int i, Array x) throws SQLException { throw unsupported("setArray"); }
    @Override public void setURL(int i, URL x) throws SQLException { throw unsupported("setURL"); }
    @Override public void setRowId(int i, RowId x) throws SQLException { throw unsupported("setRowId"); }
    @Override public void setSQLXML(int i, SQLXML x) throws SQLException { throw unsupported("setSQLXML"); }

    // ---- metadata ----------------------------------------------------------------------------

    @Override
    public ParameterMetaData getParameterMetaData() throws SQLException {
        if (isClosed()) {
            throw new SQLException("The statement is closed", "HY010");
        }
        return new Parameters(literals.length);
    }

    /** Not known before the statement runs: {@code null} is allowed by JDBC. */
    @Override public ResultSetMetaData getMetaData() throws SQLException { return null; }

    private static final class Parameters implements ParameterMetaData {
        private final int count;

        Parameters(int count) {
            this.count = count;
        }

        private void check(int p) throws SQLException {
            if (p < 1 || p > count) {
                throw new SQLException("Parameter index " + p + " is out of range", "07009");
            }
        }

        @Override public int getParameterCount() { return count; }
        @Override public int isNullable(int p) throws SQLException { check(p); return parameterNullableUnknown; }
        @Override public boolean isSigned(int p) throws SQLException { check(p); return false; }
        @Override public int getPrecision(int p) throws SQLException { check(p); return 0; }
        @Override public int getScale(int p) throws SQLException { check(p); return 0; }
        @Override public int getParameterType(int p) throws SQLException { check(p); return Types.VARCHAR; }
        @Override public String getParameterTypeName(int p) throws SQLException { check(p); return "VARCHAR2"; }
        @Override public String getParameterClassName(int p) throws SQLException { check(p); return String.class.getName(); }
        @Override public int getParameterMode(int p) throws SQLException { check(p); return parameterModeIn; }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            if (iface.isInstance(this)) {
                return iface.cast(this);
            }
            throw new SQLException("Not a wrapper for " + iface.getName(), "HY000");
        }

        @Override public boolean isWrapperFor(Class<?> iface) { return iface.isInstance(this); }
    }
}
