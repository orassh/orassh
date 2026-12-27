package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.Collections;
import java.util.Map;
import java.util.Properties;

/**
 * A parsed {@code jdbc:orassh://[sshUser@]host[:port][|SID][/servicename][?name=value&...]} URL.
 * Properties in the query and in {@link Properties} are equivalent; on a clash
 * {@link Properties} wins. Nothing is connected here.
 *
 * <p>The listener is always reached as {@code localhost:1521} from the SSH host. The allowed
 * forms are {@code host/service}, {@code host|SID/service} and (only for the user
 * {@code / as sysdba}) {@code host|SID} and {@code host|SID/container}.
 */
public final class ConnectionUrl {

    public static final String PREFIX = "jdbc:orassh:";
    public static final int DEFAULT_PORT = UrlAddress.DEFAULT_PORT;
    public static final String SQLSTATE = "08001";

    static final String FORMAT = "expected jdbc:orassh://[user@]host[:port][|SID][/servicename]";

    /** How the name after the slash is interpreted by sqlplus. */
    public enum DbType { SERVICE, TNS }

    private final String host;
    private final int port;
    private final String sshUser;
    private final String sid;
    private final String service;
    private final DbType dbType;
    private final String dbUser;
    private final boolean sysdba;
    private final boolean osAuth;
    private final String dbPassword;
    private final String sudo;
    private final String sudoPassword;
    private final boolean sshAgent;
    private final String sshStrictHostKey;
    private final LogLevel logLevel;
    private final String logFile;
    private final Map<String, String> properties;
    private final Map<String, String> env;

    private ConnectionUrl(UrlAddress address, String sshUser, DbType dbType, DbLogin login,
                          ConnectionSettings settings) throws SQLException {
        this.host = address.host;
        this.port = address.port;
        this.sshUser = sshUser;
        this.sid = address.sid;
        this.service = address.service;
        this.dbType = dbType;
        this.dbUser = login.user;
        this.sysdba = login.sysdba;
        this.osAuth = login.osAuth;
        this.dbPassword = login.password;
        this.sudo = login.sudo;
        this.sudoPassword = login.sudoPassword;
        this.sshAgent = settings.sshAgent();
        this.sshStrictHostKey = settings.sshStrictHostKey();
        this.logLevel = settings.logLevel();
        this.logFile = settings.logFile();
        this.properties = Collections.unmodifiableMap(settings.properties);
        this.env = Collections.unmodifiableMap(settings.env);
    }

    public String host() { return host; }
    public int port() { return port; }
    public String sshUser() { return sshUser; }
    /** The SID after {@code |}: {@code oraenv} runs for it first. Null if absent. */
    public String sid() { return sid; }
    /** The name after the slash (service name, or TNS alias with {@code dbType=tns}). Null if absent. */
    public String service() { return service; }
    public DbType dbType() { return dbType; }
    /** For {@code / as sysdba}: the container to switch to after login (the name after the slash), or null. */
    public String container() { return osAuth ? service : null; }
    /** Database user without a trailing {@code as sysdba}; {@code /} for operating-system login. */
    public String user() { return dbUser; }
    /** True if the user ends in {@code as sysdba}. */
    public boolean sysdba() { return sysdba; }
    /** True for the user {@code / as sysdba}: local login without a listener. */
    public boolean osAuthentication() { return osAuth; }
    /** Database password; with {@code sudo} the part after the first {@code |}. Empty for {@code / as sysdba}. */
    public String password() { return dbPassword; }
    /** User that {@code oraenv} and {@code sqlplus} run as, or null. */
    public String sudo() { return sudo; }
    /** The sudo password (the part before the first {@code |} of the password), or null without sudo or when it needs none. */
    public String sudoPassword() { return sudoPassword; }
    public String sshPassword() { return properties.get("ssh.password"); }
    public String sshKeyFile() { return properties.get("ssh.keyFile"); }
    public String sshKeyPassphrase() { return properties.get("ssh.keyPassphrase"); }
    /** {@code ssh.agent}: true (default, {@code yes}) to also offer the keys in the ssh-agent at {@code SSH_AUTH_SOCK}. */
    public boolean sshAgent() { return sshAgent; }
    /** {@code ssh.strictHostKey}: {@code yes} (default) or {@code no}. */
    public String sshStrictHostKey() { return sshStrictHostKey; }
    /** {@code log.level}: {@code off} by default. */
    LogLevel logLevel() { return logLevel; }
    /** {@code log.file} as given (still with a leading {@code ~}), or null. */
    String logFile() { return logFile; }
    /** Path to sqlplus on the host; {@code sqlplus} (from PATH) by default. */
    public String sqlplusPath() { return properties.getOrDefault("sqlplus.path", "sqlplus"); }
    /** True if {@code sqlplus.path} is given, so that sqlplus need not come from {@code ORACLE_HOME}. */
    public boolean hasSqlplusPath() { return properties.containsKey("sqlplus.path"); }
    /** Environment variables from {@code env.<NAME>} properties. */
    public Map<String, String> env() { return env; }

    /** True for anything starting with {@code jdbc:orassh:} (case-sensitive). */
    public static boolean accepts(String url) {
        return url != null && url.startsWith(PREFIX);
    }

    public static ConnectionUrl parse(String url, Properties info) throws SQLException {
        if (!accepts(url)) {
            throw invalid("expected a URL starting with " + PREFIX);
        }
        UrlAddress address = UrlAddress.parse(url.substring(PREFIX.length()));
        ConnectionSettings settings = ConnectionSettings.of(address.query, info);
        DbType dbType = settings.dbType();
        String sshUser = settings.sshUser(address.urlUser);
        DbLogin login = DbLogin.of(settings, address.sid, address.service, dbType);
        return new ConnectionUrl(address, sshUser, dbType, login, settings);
    }

    static SQLException invalid(String message) {
        return new SQLException("Invalid orassh URL: " + message, SQLSTATE);
    }

    /**
     * True if the URL names the SSH user itself ({@code user@host}) or sets {@code ssh.user} in its
     * query. Lenient: it never throws, for {@link Driver#getPropertyInfo}.
     */
    static boolean urlHasSshUser(String url) {
        if (!accepts(url) || !url.startsWith("//", PREFIX.length())) {
            return false;
        }
        String rest = url.substring(PREFIX.length() + 2);
        int q = rest.indexOf('?');
        String query = q >= 0 ? rest.substring(q + 1) : "";
        String beforeQuery = q >= 0 ? rest.substring(0, q) : rest;
        int slash = beforeQuery.indexOf('/');
        String authority = slash >= 0 ? beforeQuery.substring(0, slash) : beforeQuery;
        if (authority.lastIndexOf('@') > 0) {
            return true;
        }
        for (String pair : query.split("&")) {
            if (pair.startsWith("ssh.user=") && pair.length() > "ssh.user=".length()) {
                return true;
            }
        }
        return false;
    }
}
