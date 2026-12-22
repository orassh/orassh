package se.orassh.jdbc;

import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;

/** A {@link java.sql.ResultSet} where nothing works yet. Methods the driver does not support yet throw {@link SQLFeatureNotSupportedException}. */
abstract class UnsupportedResultSet implements java.sql.ResultSet {

    static SQLFeatureNotSupportedException unsupported(String what) {
        return new SQLFeatureNotSupportedException("orassh: " + what + " is not supported");
    }

    @Override public boolean next() throws SQLException { throw unsupported("next"); }
    @Override public void close() throws SQLException { throw unsupported("close"); }
    @Override public boolean wasNull() throws SQLException { throw unsupported("wasNull"); }
    @Override public String getString(int a0) throws SQLException { throw unsupported("getString"); }
    @Override public boolean getBoolean(int a0) throws SQLException { throw unsupported("getBoolean"); }
    @Override public byte getByte(int a0) throws SQLException { throw unsupported("getByte"); }
    @Override public short getShort(int a0) throws SQLException { throw unsupported("getShort"); }
    @Override public int getInt(int a0) throws SQLException { throw unsupported("getInt"); }
    @Override public long getLong(int a0) throws SQLException { throw unsupported("getLong"); }
    @Override public float getFloat(int a0) throws SQLException { throw unsupported("getFloat"); }
    @Override public double getDouble(int a0) throws SQLException { throw unsupported("getDouble"); }
    @Override public java.math.BigDecimal getBigDecimal(int a0, int a1) throws SQLException { throw unsupported("getBigDecimal"); }
    @Override public byte[] getBytes(int a0) throws SQLException { throw unsupported("getBytes"); }
    @Override public java.sql.Date getDate(int a0) throws SQLException { throw unsupported("getDate"); }
    @Override public java.sql.Time getTime(int a0) throws SQLException { throw unsupported("getTime"); }
    @Override public java.sql.Timestamp getTimestamp(int a0) throws SQLException { throw unsupported("getTimestamp"); }
    @Override public java.io.InputStream getAsciiStream(int a0) throws SQLException { throw unsupported("getAsciiStream"); }
    @Override public java.io.InputStream getUnicodeStream(int a0) throws SQLException { throw unsupported("getUnicodeStream"); }
    @Override public java.io.InputStream getBinaryStream(int a0) throws SQLException { throw unsupported("getBinaryStream"); }
    @Override public String getString(String a0) throws SQLException { throw unsupported("getString"); }
    @Override public boolean getBoolean(String a0) throws SQLException { throw unsupported("getBoolean"); }
    @Override public byte getByte(String a0) throws SQLException { throw unsupported("getByte"); }
    @Override public short getShort(String a0) throws SQLException { throw unsupported("getShort"); }
    @Override public int getInt(String a0) throws SQLException { throw unsupported("getInt"); }
    @Override public long getLong(String a0) throws SQLException { throw unsupported("getLong"); }
    @Override public float getFloat(String a0) throws SQLException { throw unsupported("getFloat"); }
    @Override public double getDouble(String a0) throws SQLException { throw unsupported("getDouble"); }
    @Override public java.math.BigDecimal getBigDecimal(String a0, int a1) throws SQLException { throw unsupported("getBigDecimal"); }
    @Override public byte[] getBytes(String a0) throws SQLException { throw unsupported("getBytes"); }
    @Override public java.sql.Date getDate(String a0) throws SQLException { throw unsupported("getDate"); }
    @Override public java.sql.Time getTime(String a0) throws SQLException { throw unsupported("getTime"); }
    @Override public java.sql.Timestamp getTimestamp(String a0) throws SQLException { throw unsupported("getTimestamp"); }
    @Override public java.io.InputStream getAsciiStream(String a0) throws SQLException { throw unsupported("getAsciiStream"); }
    @Override public java.io.InputStream getUnicodeStream(String a0) throws SQLException { throw unsupported("getUnicodeStream"); }
    @Override public java.io.InputStream getBinaryStream(String a0) throws SQLException { throw unsupported("getBinaryStream"); }
    @Override public java.sql.SQLWarning getWarnings() throws SQLException { throw unsupported("getWarnings"); }
    @Override public void clearWarnings() throws SQLException { throw unsupported("clearWarnings"); }
    @Override public String getCursorName() throws SQLException { throw unsupported("getCursorName"); }
    @Override public java.sql.ResultSetMetaData getMetaData() throws SQLException { throw unsupported("getMetaData"); }
    @Override public Object getObject(int a0) throws SQLException { throw unsupported("getObject"); }
    @Override public Object getObject(String a0) throws SQLException { throw unsupported("getObject"); }
    @Override public int findColumn(String a0) throws SQLException { throw unsupported("findColumn"); }
    @Override public java.io.Reader getCharacterStream(int a0) throws SQLException { throw unsupported("getCharacterStream"); }
    @Override public java.io.Reader getCharacterStream(String a0) throws SQLException { throw unsupported("getCharacterStream"); }
    @Override public java.math.BigDecimal getBigDecimal(int a0) throws SQLException { throw unsupported("getBigDecimal"); }
    @Override public java.math.BigDecimal getBigDecimal(String a0) throws SQLException { throw unsupported("getBigDecimal"); }
    @Override public boolean isBeforeFirst() throws SQLException { throw unsupported("isBeforeFirst"); }
    @Override public boolean isAfterLast() throws SQLException { throw unsupported("isAfterLast"); }
    @Override public boolean isFirst() throws SQLException { throw unsupported("isFirst"); }
    @Override public boolean isLast() throws SQLException { throw unsupported("isLast"); }
    @Override public void beforeFirst() throws SQLException { throw unsupported("beforeFirst"); }
    @Override public void afterLast() throws SQLException { throw unsupported("afterLast"); }
    @Override public boolean first() throws SQLException { throw unsupported("first"); }
    @Override public boolean last() throws SQLException { throw unsupported("last"); }
    @Override public int getRow() throws SQLException { throw unsupported("getRow"); }
    @Override public boolean absolute(int a0) throws SQLException { throw unsupported("absolute"); }
    @Override public boolean relative(int a0) throws SQLException { throw unsupported("relative"); }
    @Override public boolean previous() throws SQLException { throw unsupported("previous"); }
    @Override public void setFetchDirection(int a0) throws SQLException { throw unsupported("setFetchDirection"); }
    @Override public int getFetchDirection() throws SQLException { throw unsupported("getFetchDirection"); }
    @Override public void setFetchSize(int a0) throws SQLException { throw unsupported("setFetchSize"); }
    @Override public int getFetchSize() throws SQLException { throw unsupported("getFetchSize"); }
    @Override public int getType() throws SQLException { throw unsupported("getType"); }
    @Override public int getConcurrency() throws SQLException { throw unsupported("getConcurrency"); }
    @Override public boolean rowUpdated() throws SQLException { throw unsupported("rowUpdated"); }
    @Override public boolean rowInserted() throws SQLException { throw unsupported("rowInserted"); }
    @Override public boolean rowDeleted() throws SQLException { throw unsupported("rowDeleted"); }
    @Override public void updateNull(int a0) throws SQLException { throw unsupported("updateNull"); }
    @Override public void updateBoolean(int a0, boolean a1) throws SQLException { throw unsupported("updateBoolean"); }
    @Override public void updateByte(int a0, byte a1) throws SQLException { throw unsupported("updateByte"); }
    @Override public void updateShort(int a0, short a1) throws SQLException { throw unsupported("updateShort"); }
    @Override public void updateInt(int a0, int a1) throws SQLException { throw unsupported("updateInt"); }
    @Override public void updateLong(int a0, long a1) throws SQLException { throw unsupported("updateLong"); }
    @Override public void updateFloat(int a0, float a1) throws SQLException { throw unsupported("updateFloat"); }
    @Override public void updateDouble(int a0, double a1) throws SQLException { throw unsupported("updateDouble"); }
    @Override public void updateBigDecimal(int a0, java.math.BigDecimal a1) throws SQLException { throw unsupported("updateBigDecimal"); }
    @Override public void updateString(int a0, String a1) throws SQLException { throw unsupported("updateString"); }
    @Override public void updateBytes(int a0, byte[] a1) throws SQLException { throw unsupported("updateBytes"); }
    @Override public void updateDate(int a0, java.sql.Date a1) throws SQLException { throw unsupported("updateDate"); }
    @Override public void updateTime(int a0, java.sql.Time a1) throws SQLException { throw unsupported("updateTime"); }
    @Override public void updateTimestamp(int a0, java.sql.Timestamp a1) throws SQLException { throw unsupported("updateTimestamp"); }
    @Override public void updateAsciiStream(int a0, java.io.InputStream a1, int a2) throws SQLException { throw unsupported("updateAsciiStream"); }
    @Override public void updateBinaryStream(int a0, java.io.InputStream a1, int a2) throws SQLException { throw unsupported("updateBinaryStream"); }
    @Override public void updateCharacterStream(int a0, java.io.Reader a1, int a2) throws SQLException { throw unsupported("updateCharacterStream"); }
    @Override public void updateObject(int a0, Object a1, int a2) throws SQLException { throw unsupported("updateObject"); }
    @Override public void updateObject(int a0, Object a1) throws SQLException { throw unsupported("updateObject"); }
    @Override public void updateNull(String a0) throws SQLException { throw unsupported("updateNull"); }
    @Override public void updateBoolean(String a0, boolean a1) throws SQLException { throw unsupported("updateBoolean"); }
    @Override public void updateByte(String a0, byte a1) throws SQLException { throw unsupported("updateByte"); }
    @Override public void updateShort(String a0, short a1) throws SQLException { throw unsupported("updateShort"); }
    @Override public void updateInt(String a0, int a1) throws SQLException { throw unsupported("updateInt"); }
    @Override public void updateLong(String a0, long a1) throws SQLException { throw unsupported("updateLong"); }
    @Override public void updateFloat(String a0, float a1) throws SQLException { throw unsupported("updateFloat"); }
    @Override public void updateDouble(String a0, double a1) throws SQLException { throw unsupported("updateDouble"); }
    @Override public void updateBigDecimal(String a0, java.math.BigDecimal a1) throws SQLException { throw unsupported("updateBigDecimal"); }
    @Override public void updateString(String a0, String a1) throws SQLException { throw unsupported("updateString"); }
    @Override public void updateBytes(String a0, byte[] a1) throws SQLException { throw unsupported("updateBytes"); }
    @Override public void updateDate(String a0, java.sql.Date a1) throws SQLException { throw unsupported("updateDate"); }
    @Override public void updateTime(String a0, java.sql.Time a1) throws SQLException { throw unsupported("updateTime"); }
    @Override public void updateTimestamp(String a0, java.sql.Timestamp a1) throws SQLException { throw unsupported("updateTimestamp"); }
    @Override public void updateAsciiStream(String a0, java.io.InputStream a1, int a2) throws SQLException { throw unsupported("updateAsciiStream"); }
    @Override public void updateBinaryStream(String a0, java.io.InputStream a1, int a2) throws SQLException { throw unsupported("updateBinaryStream"); }
    @Override public void updateCharacterStream(String a0, java.io.Reader a1, int a2) throws SQLException { throw unsupported("updateCharacterStream"); }
    @Override public void updateObject(String a0, Object a1, int a2) throws SQLException { throw unsupported("updateObject"); }
    @Override public void updateObject(String a0, Object a1) throws SQLException { throw unsupported("updateObject"); }
    @Override public void insertRow() throws SQLException { throw unsupported("insertRow"); }
    @Override public void updateRow() throws SQLException { throw unsupported("updateRow"); }
    @Override public void deleteRow() throws SQLException { throw unsupported("deleteRow"); }
    @Override public void refreshRow() throws SQLException { throw unsupported("refreshRow"); }
    @Override public void cancelRowUpdates() throws SQLException { throw unsupported("cancelRowUpdates"); }
    @Override public void moveToInsertRow() throws SQLException { throw unsupported("moveToInsertRow"); }
    @Override public void moveToCurrentRow() throws SQLException { throw unsupported("moveToCurrentRow"); }
    @Override public java.sql.Statement getStatement() throws SQLException { throw unsupported("getStatement"); }
    @Override public Object getObject(int a0, java.util.Map<String, Class<?>> a1) throws SQLException { throw unsupported("getObject"); }
    @Override public java.sql.Ref getRef(int a0) throws SQLException { throw unsupported("getRef"); }
    @Override public java.sql.Blob getBlob(int a0) throws SQLException { throw unsupported("getBlob"); }
    @Override public java.sql.Clob getClob(int a0) throws SQLException { throw unsupported("getClob"); }
    @Override public java.sql.Array getArray(int a0) throws SQLException { throw unsupported("getArray"); }
    @Override public Object getObject(String a0, java.util.Map<String, Class<?>> a1) throws SQLException { throw unsupported("getObject"); }
    @Override public java.sql.Ref getRef(String a0) throws SQLException { throw unsupported("getRef"); }
    @Override public java.sql.Blob getBlob(String a0) throws SQLException { throw unsupported("getBlob"); }
    @Override public java.sql.Clob getClob(String a0) throws SQLException { throw unsupported("getClob"); }
    @Override public java.sql.Array getArray(String a0) throws SQLException { throw unsupported("getArray"); }
    @Override public java.sql.Date getDate(int a0, java.util.Calendar a1) throws SQLException { throw unsupported("getDate"); }
    @Override public java.sql.Date getDate(String a0, java.util.Calendar a1) throws SQLException { throw unsupported("getDate"); }
    @Override public java.sql.Time getTime(int a0, java.util.Calendar a1) throws SQLException { throw unsupported("getTime"); }
    @Override public java.sql.Time getTime(String a0, java.util.Calendar a1) throws SQLException { throw unsupported("getTime"); }
    @Override public java.sql.Timestamp getTimestamp(int a0, java.util.Calendar a1) throws SQLException { throw unsupported("getTimestamp"); }
    @Override public java.sql.Timestamp getTimestamp(String a0, java.util.Calendar a1) throws SQLException { throw unsupported("getTimestamp"); }
    @Override public java.net.URL getURL(int a0) throws SQLException { throw unsupported("getURL"); }
    @Override public java.net.URL getURL(String a0) throws SQLException { throw unsupported("getURL"); }
    @Override public void updateRef(int a0, java.sql.Ref a1) throws SQLException { throw unsupported("updateRef"); }
    @Override public void updateRef(String a0, java.sql.Ref a1) throws SQLException { throw unsupported("updateRef"); }
    @Override public void updateBlob(int a0, java.sql.Blob a1) throws SQLException { throw unsupported("updateBlob"); }
    @Override public void updateBlob(String a0, java.sql.Blob a1) throws SQLException { throw unsupported("updateBlob"); }
    @Override public void updateClob(int a0, java.sql.Clob a1) throws SQLException { throw unsupported("updateClob"); }
    @Override public void updateClob(String a0, java.sql.Clob a1) throws SQLException { throw unsupported("updateClob"); }
    @Override public void updateArray(int a0, java.sql.Array a1) throws SQLException { throw unsupported("updateArray"); }
    @Override public void updateArray(String a0, java.sql.Array a1) throws SQLException { throw unsupported("updateArray"); }
    @Override public java.sql.RowId getRowId(int a0) throws SQLException { throw unsupported("getRowId"); }
    @Override public java.sql.RowId getRowId(String a0) throws SQLException { throw unsupported("getRowId"); }
    @Override public void updateRowId(int a0, java.sql.RowId a1) throws SQLException { throw unsupported("updateRowId"); }
    @Override public void updateRowId(String a0, java.sql.RowId a1) throws SQLException { throw unsupported("updateRowId"); }
    @Override public int getHoldability() throws SQLException { throw unsupported("getHoldability"); }
    @Override public boolean isClosed() throws SQLException { throw unsupported("isClosed"); }
    @Override public void updateNString(int a0, String a1) throws SQLException { throw unsupported("updateNString"); }
    @Override public void updateNString(String a0, String a1) throws SQLException { throw unsupported("updateNString"); }
    @Override public void updateNClob(int a0, java.sql.NClob a1) throws SQLException { throw unsupported("updateNClob"); }
    @Override public void updateNClob(String a0, java.sql.NClob a1) throws SQLException { throw unsupported("updateNClob"); }
    @Override public java.sql.NClob getNClob(int a0) throws SQLException { throw unsupported("getNClob"); }
    @Override public java.sql.NClob getNClob(String a0) throws SQLException { throw unsupported("getNClob"); }
    @Override public java.sql.SQLXML getSQLXML(int a0) throws SQLException { throw unsupported("getSQLXML"); }
    @Override public java.sql.SQLXML getSQLXML(String a0) throws SQLException { throw unsupported("getSQLXML"); }
    @Override public void updateSQLXML(int a0, java.sql.SQLXML a1) throws SQLException { throw unsupported("updateSQLXML"); }
    @Override public void updateSQLXML(String a0, java.sql.SQLXML a1) throws SQLException { throw unsupported("updateSQLXML"); }
    @Override public String getNString(int a0) throws SQLException { throw unsupported("getNString"); }
    @Override public String getNString(String a0) throws SQLException { throw unsupported("getNString"); }
    @Override public java.io.Reader getNCharacterStream(int a0) throws SQLException { throw unsupported("getNCharacterStream"); }
    @Override public java.io.Reader getNCharacterStream(String a0) throws SQLException { throw unsupported("getNCharacterStream"); }
    @Override public void updateNCharacterStream(int a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateNCharacterStream"); }
    @Override public void updateNCharacterStream(String a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateNCharacterStream"); }
    @Override public void updateAsciiStream(int a0, java.io.InputStream a1, long a2) throws SQLException { throw unsupported("updateAsciiStream"); }
    @Override public void updateBinaryStream(int a0, java.io.InputStream a1, long a2) throws SQLException { throw unsupported("updateBinaryStream"); }
    @Override public void updateCharacterStream(int a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateCharacterStream"); }
    @Override public void updateAsciiStream(String a0, java.io.InputStream a1, long a2) throws SQLException { throw unsupported("updateAsciiStream"); }
    @Override public void updateBinaryStream(String a0, java.io.InputStream a1, long a2) throws SQLException { throw unsupported("updateBinaryStream"); }
    @Override public void updateCharacterStream(String a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateCharacterStream"); }
    @Override public void updateBlob(int a0, java.io.InputStream a1, long a2) throws SQLException { throw unsupported("updateBlob"); }
    @Override public void updateBlob(String a0, java.io.InputStream a1, long a2) throws SQLException { throw unsupported("updateBlob"); }
    @Override public void updateClob(int a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateClob"); }
    @Override public void updateClob(String a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateClob"); }
    @Override public void updateNClob(int a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateNClob"); }
    @Override public void updateNClob(String a0, java.io.Reader a1, long a2) throws SQLException { throw unsupported("updateNClob"); }
    @Override public void updateNCharacterStream(int a0, java.io.Reader a1) throws SQLException { throw unsupported("updateNCharacterStream"); }
    @Override public void updateNCharacterStream(String a0, java.io.Reader a1) throws SQLException { throw unsupported("updateNCharacterStream"); }
    @Override public void updateAsciiStream(int a0, java.io.InputStream a1) throws SQLException { throw unsupported("updateAsciiStream"); }
    @Override public void updateBinaryStream(int a0, java.io.InputStream a1) throws SQLException { throw unsupported("updateBinaryStream"); }
    @Override public void updateCharacterStream(int a0, java.io.Reader a1) throws SQLException { throw unsupported("updateCharacterStream"); }
    @Override public void updateAsciiStream(String a0, java.io.InputStream a1) throws SQLException { throw unsupported("updateAsciiStream"); }
    @Override public void updateBinaryStream(String a0, java.io.InputStream a1) throws SQLException { throw unsupported("updateBinaryStream"); }
    @Override public void updateCharacterStream(String a0, java.io.Reader a1) throws SQLException { throw unsupported("updateCharacterStream"); }
    @Override public void updateBlob(int a0, java.io.InputStream a1) throws SQLException { throw unsupported("updateBlob"); }
    @Override public void updateBlob(String a0, java.io.InputStream a1) throws SQLException { throw unsupported("updateBlob"); }
    @Override public void updateClob(int a0, java.io.Reader a1) throws SQLException { throw unsupported("updateClob"); }
    @Override public void updateClob(String a0, java.io.Reader a1) throws SQLException { throw unsupported("updateClob"); }
    @Override public void updateNClob(int a0, java.io.Reader a1) throws SQLException { throw unsupported("updateNClob"); }
    @Override public void updateNClob(String a0, java.io.Reader a1) throws SQLException { throw unsupported("updateNClob"); }
    @Override public <T> T getObject(int a0, Class<T> a1) throws SQLException { throw unsupported("getObject"); }
    @Override public <T> T getObject(String a0, Class<T> a1) throws SQLException { throw unsupported("getObject"); }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("Not a wrapper for " + iface.getName(), "HY000");
    }

    @Override public boolean isWrapperFor(Class<?> iface) { return iface.isInstance(this); }
}
