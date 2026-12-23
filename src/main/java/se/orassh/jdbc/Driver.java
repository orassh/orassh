package se.orassh.jdbc;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;

/** The orassh JDBC driver. It logs in over SSH and sqlplus. */
public class Driver implements java.sql.Driver {

    static {
        try {
            DriverManager.registerDriver(new Driver());
        } catch (SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) {
            return null; // JDBC: null means "this URL is not for this driver"
        }
        ConnectionUrl parsed = ConnectionUrl.parse(url, info);
        int seconds = DriverManager.getLoginTimeout();
        int timeoutMillis = seconds > 0 ? seconds * 1000 : 30_000;
        return new OrasshConnection(SqlplusSession.open(parsed, timeoutMillis), url, parsed.user());
    }

    @Override
    public boolean acceptsURL(String url) {
        return ConnectionUrl.accepts(url);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
        Properties given = info == null ? new Properties() : info;
        boolean sshUserKnown = ConnectionUrl.urlHasSshUser(url)
                || !isEmpty(given.getProperty("ssh.user"));
        java.util.List<DriverPropertyInfo> result = new java.util.ArrayList<>();
        for (DriverProperties.Property p : DriverProperties.all()) {
            // A secret is never echoed back: a client may show or log the value.
            String value = p.secret() ? null : given.getProperty(p.name());
            DriverPropertyInfo i = new DriverPropertyInfo(p.name(), value != null ? value : p.defaultValue());
            i.description = p.description();
            i.required = p.name().equals("ssh.user") && !sshUserKnown;
            if (p.choices() != null) {
                i.choices = p.choices().toArray(new String[0]);
            }
            result.add(i);
        }
        return result.toArray(new DriverPropertyInfo[0]);
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    @Override
    public int getMajorVersion() {
        return 0;
    }

    @Override
    public int getMinorVersion() {
        return 1;
    }

    @Override
    public boolean jdbcCompliant() {
        return false;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        throw new SQLFeatureNotSupportedException();
    }
}
