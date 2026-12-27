package se.orassh.jdbc;

import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.SQLClientInfoException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Struct;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executor;

/**
 * A JDBC connection backed by {@code sqlplus} in an SSH session. Plain and prepared statements work; callable
 * statements, savepoints and metadata come in later steps and throw
 * {@link SQLFeatureNotSupportedException}.
 */
final class OrasshConnection implements Connection {

    private final SqlplusSession session;
    private boolean autoCommit = true;
    private boolean readOnly;
    private String catalog;
    private int isolation = TRANSACTION_READ_COMMITTED;

    private final String url;
    private final String user;

    OrasshConnection(SqlplusSession session, String url, String user) {
        this.session = session;
        this.url = url;
        this.user = user;
    }

    private static SQLFeatureNotSupportedException todo(String what) {
        return new SQLFeatureNotSupportedException("orassh: " + what + " is not implemented yet");
    }

    private void open() throws SQLException {
        if (session.isClosed()) {
            throw new SQLException("Connection is closed", "08003");
        }
    }

    // ---- life cycle ------------------------------------------------------------------------

    @Override public void close() { session.close(); }

    @Override public boolean isClosed() { return session.isClosed(); }

    @Override
    public boolean isValid(int timeout) throws SQLException {
        if (timeout < 0) {
            throw new SQLException("timeout must not be negative", "HY000");
        }
        if (session.isClosed()) {
            return false;
        }
        return session.ping(timeout == 0 ? 30_000 : timeout * 1000);
    }

    @Override public void abort(Executor executor) { session.close(); }

    // ---- plain state -----------------------------------------------------------------------

    @Override
    public void setAutoCommit(boolean autoCommit) throws SQLException {
        open();
        if (autoCommit == this.autoCommit) {
            return;
        }
        if (autoCommit) {
            session.command("commit\n/"); // switching it on commits what is pending, as JDBC says
        }
        session.command("set autocommit " + (autoCommit ? "on" : "off"));
        this.autoCommit = autoCommit;
    }
    @Override public boolean getAutoCommit() throws SQLException { open(); return autoCommit; }
    @Override public void setReadOnly(boolean readOnly) throws SQLException { open(); this.readOnly = readOnly; }
    @Override public boolean isReadOnly() throws SQLException { open(); return readOnly; }
    @Override public void setCatalog(String catalog) throws SQLException { open(); this.catalog = catalog; }
    @Override public String getCatalog() throws SQLException { open(); return catalog; }
    @Override public void setTransactionIsolation(int level) throws SQLException { open(); this.isolation = level; }
    @Override public int getTransactionIsolation() throws SQLException { open(); return isolation; }
    @Override public SQLWarning getWarnings() throws SQLException { open(); return null; }
    @Override public void clearWarnings() throws SQLException { open(); }
    @Override public int getHoldability() throws SQLException { open(); return java.sql.ResultSet.HOLD_CURSORS_OVER_COMMIT; }
    @Override public void setHoldability(int holdability) throws SQLException { open(); }
    @Override public String getSchema() throws SQLException { open(); return null; }
    @Override public void setSchema(String schema) throws SQLException { open(); }
    @Override public void setNetworkTimeout(Executor executor, int milliseconds) throws SQLException { throw todo("setNetworkTimeout"); }
    @Override public int getNetworkTimeout() throws SQLException { open(); return 0; }
    @Override public String nativeSQL(String sql) throws SQLException { open(); return sql; }
    @Override public Map<String, Class<?>> getTypeMap() throws SQLException { open(); return new java.util.HashMap<>(); }
    @Override public void setTypeMap(Map<String, Class<?>> map) throws SQLException { throw todo("setTypeMap"); }
    @Override public void setClientInfo(String name, String value) throws SQLClientInfoException { }
    @Override public void setClientInfo(Properties properties) throws SQLClientInfoException { }
    @Override public String getClientInfo(String name) throws SQLException { open(); return null; }
    @Override public Properties getClientInfo() throws SQLException { open(); return new Properties(); }

    // ---- later steps -----------------------------------------------------------------------

    @Override
    public Statement createStatement() throws SQLException {
        open();
        return new OrasshStatement(this, session);
    }

    @Override
    public Statement createStatement(int type, int concurrency) throws SQLException {
        if (type != java.sql.ResultSet.TYPE_FORWARD_ONLY || concurrency != java.sql.ResultSet.CONCUR_READ_ONLY) {
            throw new SQLFeatureNotSupportedException("orassh: only forward-only, read-only result sets are supported");
        }
        return createStatement();
    }

    @Override
    public Statement createStatement(int type, int concurrency, int holdability) throws SQLException {
        return createStatement(type, concurrency);
    }

    @Override
    public PreparedStatement prepareStatement(String sql) throws SQLException {
        open();
        return new OrasshPreparedStatement(this, session, sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int type, int concurrency) throws SQLException {
        if (type != java.sql.ResultSet.TYPE_FORWARD_ONLY || concurrency != java.sql.ResultSet.CONCUR_READ_ONLY) {
            throw new SQLFeatureNotSupportedException("orassh: only forward-only, read-only result sets are supported");
        }
        return prepareStatement(sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int type, int concurrency, int holdability) throws SQLException {
        return prepareStatement(sql, type, concurrency);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int autoGeneratedKeys) throws SQLException {
        if (autoGeneratedKeys != java.sql.Statement.NO_GENERATED_KEYS) {
            throw new SQLFeatureNotSupportedException("orassh: generated keys are not supported");
        }
        return prepareStatement(sql);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int[] columnIndexes) throws SQLException {
        throw new SQLFeatureNotSupportedException("orassh: generated keys are not supported");
    }

    @Override
    public PreparedStatement prepareStatement(String sql, String[] columnNames) throws SQLException {
        throw new SQLFeatureNotSupportedException("orassh: generated keys are not supported");
    }
    @Override public CallableStatement prepareCall(String sql) throws SQLException { throw todo("callable statements"); }
    @Override public CallableStatement prepareCall(String sql, int type, int concurrency) throws SQLException { throw todo("callable statements"); }
    @Override public CallableStatement prepareCall(String sql, int type, int concurrency, int holdability) throws SQLException { throw todo("callable statements"); }
    @Override
    public void commit() throws SQLException {
        open();
        if (autoCommit) {
            throw new SQLException("commit cannot be called while auto-commit is on", "25000");
        }
        session.command("commit\n/");
    }

    @Override
    public void rollback() throws SQLException {
        open();
        if (autoCommit) {
            throw new SQLException("rollback cannot be called while auto-commit is on", "25000");
        }
        session.command("rollback\n/");
    }

    @Override public void rollback(Savepoint savepoint) throws SQLException { throw todo("savepoints"); }
    @Override public Savepoint setSavepoint() throws SQLException { throw todo("savepoints"); }
    @Override public Savepoint setSavepoint(String name) throws SQLException { throw todo("savepoints"); }
    @Override public void releaseSavepoint(Savepoint savepoint) throws SQLException { throw todo("savepoints"); }
    @Override
    public DatabaseMetaData getMetaData() throws SQLException {
        open();
        return new OrasshDatabaseMetaData(this);
    }

    /** Runs a query of the driver's own and reads every row as text, so nothing is left open. */
    java.util.List<String[]> queryRows(String sql) throws SQLException {
        return queryRows(sql, null);
    }

    /** Like {@link #queryRows(String)}, waiting for its turn in the place {@code wait} gives (null: a new place). */
    java.util.List<String[]> queryRows(String sql, StatementQueue.Wait wait) throws SQLException {
        open();
        OrasshStatement st = new OrasshStatement(this, session);
        st.lookupColumns = false;
        st.presetWait = wait;
        try (java.sql.ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            java.util.List<String[]> rows = new java.util.ArrayList<>();
            while (rs.next()) {
                String[] r = new String[n];
                for (int i = 0; i < n; i++) {
                    r[i] = rs.getString(i + 1);
                }
                rows.add(r);
            }
            return rows;
        } finally {
            st.close();
        }
    }

    String url() { return url; }
    String user() { return user; }
    @Override public Clob createClob() throws SQLException { throw todo("LOBs"); }
    @Override public Blob createBlob() throws SQLException { throw todo("LOBs"); }
    @Override public NClob createNClob() throws SQLException { throw todo("LOBs"); }
    @Override public SQLXML createSQLXML() throws SQLException { throw todo("SQLXML"); }
    @Override public Array createArrayOf(String typeName, Object[] elements) throws SQLException { throw todo("arrays"); }
    @Override public Struct createStruct(String typeName, Object[] attributes) throws SQLException { throw todo("structs"); }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("Not a wrapper for " + iface.getName(), "HY000");
    }

    @Override public boolean isWrapperFor(Class<?> iface) { return iface.isInstance(this); }
}
