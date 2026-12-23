package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static se.orassh.jdbc.ConnectionUrl.SQLSTATE;
import static se.orassh.jdbc.ConnectionUrl.invalid;

/**
 * The database login: user (with a trailing {@code as sysdba} recognised) and password
 * (with {@code sudo}, stacked as {@code databasepassword|sudopassword}).
 */
final class DbLogin {

    private static final Pattern AS_SYSDBA = Pattern.compile(
            "^\\s*(.*?)\\s+as\\s+sysdba\\s*$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    final String user;
    final boolean sysdba;
    final boolean osAuth;
    final String password;
    final String sudo;
    final String sudoPassword;

    private DbLogin(String user, boolean sysdba, boolean osAuth, String password,
                    String sudo, String sudoPassword) {
        this.user = user;
        this.sysdba = sysdba;
        this.osAuth = osAuth;
        this.password = password;
        this.sudo = sudo;
        this.sudoPassword = sudoPassword;
    }

    /**
     * Reads user, password and sudo from the settings and checks them against the URL's form
     * (SID and service name).
     */
    static DbLogin of(ConnectionSettings settings, String sid, String service,
                      ConnectionUrl.DbType dbType) throws SQLException {
        String rawUser = requireUser(settings);
        boolean sysdba = endsWithAsSysdba(rawUser);
        String user = sysdba ? stripAsSysdba(rawUser) : rawUser.trim();
        boolean osAuth = sysdba && user.equals("/");

        checkForm(osAuth, sid, service, dbType);

        String sudo = emptyToNull(settings.get("sudo"));
        String[] passwords = splitPasswords(settings.get("password"), sudo);
        String dbPassword = osAuth ? "" : checkedDbPassword(passwords[0]);
        return new DbLogin(user, sysdba, osAuth, dbPassword, sudo, passwords[1]);
    }

    private static String requireUser(ConnectionSettings settings) throws SQLException {
        String rawUser = settings.get("user");
        if (rawUser == null || rawUser.trim().isEmpty()) {
            throw new SQLException("Missing property: user", SQLSTATE);
        }
        return rawUser;
    }

    private static boolean endsWithAsSysdba(String rawUser) {
        Matcher m = AS_SYSDBA.matcher(rawUser);
        return m.matches() && !m.group(1).trim().isEmpty();
    }

    private static String stripAsSysdba(String rawUser) {
        Matcher m = AS_SYSDBA.matcher(rawUser);
        m.matches();
        return m.group(1).trim();
    }

    /** Checks that SID and service name fit the user: {@code / as sysdba} takes only a SID. */
    private static void checkForm(boolean osAuth, String sid, String service,
                                  ConnectionUrl.DbType dbType) throws SQLException {
        if (osAuth) {
            checkOsLoginForm(sid, service, dbType);
        } else if (service == null) {
            throw missingService(sid);
        }
    }

    private static void checkOsLoginForm(String sid, String service,
                                         ConnectionUrl.DbType dbType) throws SQLException {
        if (sid == null) {
            throw invalid("\"/ as sysdba\" requires host|SID");
        }
        if (service != null) {
            throw invalid("\"/ as sysdba\" uses host|SID without a service name");
        }
        if (dbType == ConnectionUrl.DbType.TNS) {
            throw invalid("dbType=tns cannot be combined with \"/ as sysdba\"");
        }
    }

    private static SQLException missingService(String sid) {
        if (sid == null) {
            return invalid("database is missing (use host/servicename or host|SID/servicename)");
        }
        return invalid("service name is required with a SID unless the user is \"/ as sysdba\""
                + " (use host|SID/servicename)");
    }

    private static String emptyToNull(String text) {
        return text == null || text.isEmpty() ? null : text;
    }

    /** Returns {databasePassword, sudoPassword}; without sudo the password is not split. */
    private static String[] splitPasswords(String password, String sudo) throws SQLException {
        if (sudo == null) {
            return new String[] {password, null};
        }
        int last = password == null ? -1 : password.lastIndexOf('|');
        if (last < 0) {
            throw new SQLException("With sudo the password must be \"databasepassword|sudopassword\"", SQLSTATE);
        }
        return new String[] {password.substring(0, last), password.substring(last + 1)};
    }

    private static String checkedDbPassword(String dbPassword) throws SQLException {
        if (dbPassword == null) {
            throw new SQLException("Missing property: password", SQLSTATE);
        }
        if (dbPassword.indexOf('"') >= 0) {
            throw new SQLException("Password must not contain a double quote", SQLSTATE);
        }
        return dbPassword;
    }
}
