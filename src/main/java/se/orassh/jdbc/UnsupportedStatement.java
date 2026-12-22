package se.orassh.jdbc;

import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;

/** A {@link java.sql.Statement} where nothing works yet. Methods the driver does not support yet throw {@link SQLFeatureNotSupportedException}. */
abstract class UnsupportedStatement implements java.sql.Statement {

    static SQLFeatureNotSupportedException unsupported(String what) {
        return new SQLFeatureNotSupportedException("orassh: " + what + " is not supported");
    }

    @Override public java.sql.ResultSet executeQuery(String a0) throws SQLException { throw unsupported("executeQuery"); }
    @Override public int executeUpdate(String a0) throws SQLException { throw unsupported("executeUpdate"); }
    @Override public void close() throws SQLException { throw unsupported("close"); }
    @Override public int getMaxFieldSize() throws SQLException { throw unsupported("getMaxFieldSize"); }
    @Override public void setMaxFieldSize(int a0) throws SQLException { throw unsupported("setMaxFieldSize"); }
    @Override public int getMaxRows() throws SQLException { throw unsupported("getMaxRows"); }
    @Override public void setMaxRows(int a0) throws SQLException { throw unsupported("setMaxRows"); }
    @Override public void setEscapeProcessing(boolean a0) throws SQLException { throw unsupported("setEscapeProcessing"); }
    @Override public int getQueryTimeout() throws SQLException { throw unsupported("getQueryTimeout"); }
    @Override public void setQueryTimeout(int a0) throws SQLException { throw unsupported("setQueryTimeout"); }
    @Override public void cancel() throws SQLException { throw unsupported("cancel"); }
    @Override public java.sql.SQLWarning getWarnings() throws SQLException { throw unsupported("getWarnings"); }
    @Override public void clearWarnings() throws SQLException { throw unsupported("clearWarnings"); }
    @Override public void setCursorName(String a0) throws SQLException { throw unsupported("setCursorName"); }
    @Override public boolean execute(String a0) throws SQLException { throw unsupported("execute"); }
    @Override public java.sql.ResultSet getResultSet() throws SQLException { throw unsupported("getResultSet"); }
    @Override public int getUpdateCount() throws SQLException { throw unsupported("getUpdateCount"); }
    @Override public boolean getMoreResults() throws SQLException { throw unsupported("getMoreResults"); }
    @Override public void setFetchDirection(int a0) throws SQLException { throw unsupported("setFetchDirection"); }
    @Override public int getFetchDirection() throws SQLException { throw unsupported("getFetchDirection"); }
    @Override public void setFetchSize(int a0) throws SQLException { throw unsupported("setFetchSize"); }
    @Override public int getFetchSize() throws SQLException { throw unsupported("getFetchSize"); }
    @Override public int getResultSetConcurrency() throws SQLException { throw unsupported("getResultSetConcurrency"); }
    @Override public int getResultSetType() throws SQLException { throw unsupported("getResultSetType"); }
    @Override public void addBatch(String a0) throws SQLException { throw unsupported("addBatch"); }
    @Override public void clearBatch() throws SQLException { throw unsupported("clearBatch"); }
    @Override public int[] executeBatch() throws SQLException { throw unsupported("executeBatch"); }
    @Override public java.sql.Connection getConnection() throws SQLException { throw unsupported("getConnection"); }
    @Override public boolean getMoreResults(int a0) throws SQLException { throw unsupported("getMoreResults"); }
    @Override public java.sql.ResultSet getGeneratedKeys() throws SQLException { throw unsupported("getGeneratedKeys"); }
    @Override public int executeUpdate(String a0, int a1) throws SQLException { throw unsupported("executeUpdate"); }
    @Override public int executeUpdate(String a0, int[] a1) throws SQLException { throw unsupported("executeUpdate"); }
    @Override public int executeUpdate(String a0, String[] a1) throws SQLException { throw unsupported("executeUpdate"); }
    @Override public boolean execute(String a0, int a1) throws SQLException { throw unsupported("execute"); }
    @Override public boolean execute(String a0, int[] a1) throws SQLException { throw unsupported("execute"); }
    @Override public boolean execute(String a0, String[] a1) throws SQLException { throw unsupported("execute"); }
    @Override public int getResultSetHoldability() throws SQLException { throw unsupported("getResultSetHoldability"); }
    @Override public boolean isClosed() throws SQLException { throw unsupported("isClosed"); }
    @Override public void setPoolable(boolean a0) throws SQLException { throw unsupported("setPoolable"); }
    @Override public boolean isPoolable() throws SQLException { throw unsupported("isPoolable"); }
    @Override public void closeOnCompletion() throws SQLException { throw unsupported("closeOnCompletion"); }
    @Override public boolean isCloseOnCompletion() throws SQLException { throw unsupported("isCloseOnCompletion"); }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("Not a wrapper for " + iface.getName(), "HY000");
    }

    @Override public boolean isWrapperFor(Class<?> iface) { return iface.isInstance(this); }
}
