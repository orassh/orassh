package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.Map;
import java.util.regex.Pattern;

/** Builds the remote shell command that starts sqlplus and the {@code connect} string. */
final class SqlplusCommand {

    static final String TTY_MARKER = "ORASSH_TTY";
    static final String READY_MARKER = "ORASSH_READY";
    static final String END_MARKER = "ORASSH_END";

    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern DATABASE = Pattern.compile("[A-Za-z0-9_.$#-]+");

    private SqlplusCommand() {
    }

    static String connectString(ConnectionUrl url, String user, String password) throws SQLException {
        if (url.osAuthentication()) {
            return "/ as sysdba";
        }
        if (!user.matches("[^\\s\"/@]+")) {
            throw new SQLException("Database user must not contain spaces, quotes, / or @", SqlStates.AUTH);
        }
        if (password.matches(".*[\"\\r\\n\\u0000].*")) {
            throw new SQLException("Database password must not contain double quotes or line breaks", SqlStates.AUTH);
        }
        String db = url.service();
        if (!DATABASE.matcher(db).matches()) {
            throw new SQLException("Database name has characters that sqlplus cannot take: " + db,
                    SqlStates.UNREACHABLE);
        }
        String target = url.dbType() == ConnectionUrl.DbType.TNS ? db : "//localhost/" + db;
        return user + "/\"" + password + "\"@" + target + (url.sysdba() ? " as sysdba" : "");
    }

    static String remoteCommand(ConnectionUrl url) throws SQLException {
        String start = startSqlplus(url);
        return "stty -echo; " + (url.sudo() == null ? start : SudoCommand.wrap(url.sudo(), start));
    }

    private static String startSqlplus(ConnectionUrl url) throws SQLException {
        StringBuilder c = new StringBuilder();
        String sid = oracleSid(url);
        if (sid != null) {
            c.append(OraenvScript.source(sid));
        }
        // After oraenv, so that env.* wins over it.
        for (Map.Entry<String, String> e : url.env().entrySet()) {
            if (!ENV_NAME.matcher(e.getKey()).matches()) {
                throw new SQLException("Bad environment variable name: env." + e.getKey(), SqlStates.UNREACHABLE);
            }
            c.append("export ").append(e.getKey()).append('=').append(quote(e.getValue())).append("; ");
        }
        if (!url.hasSqlplusPath() && url.env().containsKey("ORACLE_HOME")) {
            c.append("export PATH=\"$ORACLE_HOME/bin:$PATH\"; ");
        }
        if (sid != null && !url.hasSqlplusPath()) {
            c.append(OraenvScript.requireSqlplusInHome());
        }
        c.append("echo ").append(TTY_MARKER).append("; exec ").append(quote(url.sqlplusPath()))
                .append(" -L -S /nolog");
        return c.toString();
    }

    private static String oracleSid(ConnectionUrl url) {
        if (url.sid() == null) {
            return null;
        }
        return url.env().getOrDefault("ORACLE_SID", url.sid());
    }

    static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
