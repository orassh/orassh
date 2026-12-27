package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static se.orassh.jdbc.ConnectionUrl.SQLSTATE;
import static se.orassh.jdbc.ConnectionUrl.invalid;

/**
 * The database login: user (with a trailing {@code as sysdba} or the {@code internal_logon=sysdba} property recognised) and password
 * (with {@code sudo}, stacked as {@code sudopassword|databasepassword}, split at the first bar).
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
        boolean roleSysdba = internalLogonIsSysdba(settings.get("internal_logon"));
        boolean suffixSysdba = endsWithAsSysdba(rawUser);
        boolean sysdba = suffixSysdba || roleSysdba;
        String user = suffixSysdba ? stripAsSysdba(rawUser) : rawUser.trim();
        checkSlashHasRole(user, sysdba);
        boolean osAuth = sysdba && user.equals("/");

        checkForm(osAuth, sid, service, dbType);

        String sudo = emptyToNull(settings.get("sudo"));
        String[] passwords = splitPasswords(settings.get("password"), sudo, osAuth);
        String dbPassword = osAuth ? "" : checkedDbPassword(passwords[1]);
        return new DbLogin(user, sysdba, osAuth, dbPassword, sudo, checkedSudoPassword(passwords[0]));
    }

    private static String requireUser(ConnectionSettings settings) throws SQLException {
        String rawUser = settings.get("user");
        if (rawUser == null || rawUser.trim().isEmpty()) {
            throw new SQLException("Missing property: user", SQLSTATE);
        }
        return rawUser;
    }

    /** The {@code internal_logon} property: empty or missing is no role, {@code sysdba} (any case) is the only role. */
    private static boolean internalLogonIsSysdba(String role) throws SQLException {
        if (role == null || role.trim().isEmpty()) {
            return false;
        }
        if (!role.trim().equalsIgnoreCase("sysdba")) {
            throw new SQLException("internal_logon must be sysdba, was \"" + role.trim() + "\"", SQLSTATE);
        }
        return true;
    }

    private static void checkSlashHasRole(String user, boolean sysdba) throws SQLException {
        if (user.equals("/") && !sysdba) {
            throw new SQLException("The user \"/\" must be \"/ as sysdba\" or have internal_logon=sysdba", SQLSTATE);
        }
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

    /** Checks that SID and service name fit the user: {@code / as sysdba} takes a SID and, optionally, a container name. */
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
        if (service != null && !ContainerSwitch.isValidName(service)) {
            throw invalid("container name for \"/ as sysdba\" has characters that are not allowed: " + service);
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

    /**
     * Returns {sudoPassword, databasePassword}; without sudo the password is not split. With sudo
     * the field is split at the first bar, so only the database password may contain one.
     */
    private static String[] splitPasswords(String password, String sudo, boolean osAuth) throws SQLException {
        if (sudo == null) {
            return new String[] {null, password};
        }
        if (osAuth && (password == null || password.isEmpty())) {
            return new String[] {null, ""};
        }
        int first = password == null ? -1 : password.indexOf('|');
        if (first < 0) {
            throw new SQLException("With sudo the password must be \"sudopassword|databasepassword\"", SQLSTATE);
        }
        return new String[] {emptyToNull(password.substring(0, first)), password.substring(first + 1)};
    }

    private static String checkedSudoPassword(String sudoPassword) throws SQLException {
        if (sudoPassword != null && sudoPassword.matches("(?s).*[\\r\\n\\u0000].*")) {
            throw new SQLException("The sudo password must not contain line breaks", SQLSTATE);
        }
        return sudoPassword;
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
