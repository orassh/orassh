package se.orassh.jdbc;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/**
 * A parsed {@code jdbc:orassh://[sshUser@]host[:port][|SID][/servicename][?name=value&...]} URL.
 * Properties in the query and in {@link Properties} are equivalent; on a clash
 * {@link Properties} wins. Nothing is connected here.
 *
 * <p>The listener is always reached as {@code localhost:1521} from the SSH host. The allowed
 * forms are {@code host/service}, {@code host|SID/service} and (only for the user
 * {@code / as sysdba}) {@code host|SID}.
 */
public final class ConnectionUrl {

    public static final String PREFIX = "jdbc:orassh:";
    public static final int DEFAULT_PORT = 22;
    public static final String SQLSTATE = "08001";

    private static final String FORMAT = "expected jdbc:orassh://[user@]host[:port][|SID][/servicename]";

    private static final java.util.regex.Pattern AS_SYSDBA = java.util.regex.Pattern.compile(
            "^\\s*(.*?)\\s+as\\s+sysdba\\s*$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);

    /** How the name after the slash is interpreted by sqlplus. */
    public enum DbType { SERVICE, TNS }

    private static final Set<String> KNOWN = knownNames();

    private static Set<String> knownNames() {
        Set<String> names = new java.util.HashSet<>(DriverProperties.names());
        names.add("user");
        names.add("password");
        return Collections.unmodifiableSet(names);
    }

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
    private final Map<String, String> properties;
    private final Map<String, String> env;

    private ConnectionUrl(String host, int port, String sshUser, String sid, String service, DbType dbType,
                          String dbUser, boolean sysdba, boolean osAuth, String dbPassword,
                          String sudo, String sudoPassword,
                          Map<String, String> properties, Map<String, String> env) {
        this.host = host;
        this.port = port;
        this.sshUser = sshUser;
        this.sid = sid;
        this.service = service;
        this.dbType = dbType;
        this.dbUser = dbUser;
        this.sysdba = sysdba;
        this.osAuth = osAuth;
        this.dbPassword = dbPassword;
        this.sudo = sudo;
        this.sudoPassword = sudoPassword;
        this.properties = Collections.unmodifiableMap(properties);
        this.env = Collections.unmodifiableMap(env);
    }

    public String host() { return host; }
    public int port() { return port; }
    public String sshUser() { return sshUser; }
    /** The SID after {@code |}: {@code oraenv} runs for it first. Null if absent. */
    public String sid() { return sid; }
    /** The name after the slash (service name, or TNS alias with {@code dbType=tns}). Null if absent. */
    public String service() { return service; }
    public DbType dbType() { return dbType; }
    /** Database user without a trailing {@code as sysdba}; {@code /} for operating-system login. */
    public String user() { return dbUser; }
    /** True if the user ends in {@code as sysdba}. */
    public boolean sysdba() { return sysdba; }
    /** True for the user {@code / as sysdba}: local login without a listener. */
    public boolean osAuthentication() { return osAuth; }
    /** Database password; with {@code sudo} the part before the last {@code |}. Empty for {@code / as sysdba}. */
    public String password() { return dbPassword; }
    /** User that {@code oraenv} and {@code sqlplus} run as, or null. */
    public String sudo() { return sudo; }
    /** The sudo password (the part after the last {@code |} of the password), or null without sudo. */
    public String sudoPassword() { return sudoPassword; }
    public String sshPassword() { return properties.get("ssh.password"); }
    public String sshKeyFile() { return properties.get("ssh.keyFile"); }
    public String sshKeyPassphrase() { return properties.get("ssh.keyPassphrase"); }
    /** {@code ssh.agent}: true (default, {@code yes}) to also offer the keys in the ssh-agent at {@code SSH_AUTH_SOCK}. */
    public boolean sshAgent() { return !"no".equals(properties.get("ssh.agent")); }
    /** {@code ssh.strictHostKey}: {@code yes} (default) or {@code no}. */
    public String sshStrictHostKey() { return properties.getOrDefault("ssh.strictHostKey", "yes"); }
    /** Path to sqlplus on the host; {@code sqlplus} (from PATH) by default. */
    public String sqlplusPath() { return properties.getOrDefault("sqlplus.path", "sqlplus"); }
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
        String rest = url.substring(PREFIX.length());
        if (!rest.startsWith("//")) {
            throw invalid(FORMAT);
        }
        rest = rest.substring(2);

        String query = null;
        int q = rest.indexOf('?');
        if (q >= 0) {
            query = rest.substring(q + 1);
            rest = rest.substring(0, q);
        }
        String authority = rest;
        String path = "";
        int slash = rest.indexOf('/');
        if (slash >= 0) {
            authority = rest.substring(0, slash);
            path = rest.substring(slash + 1);
        }

        String userInfo = null;
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            userInfo = authority.substring(0, at);
            authority = authority.substring(at + 1);
        }

        String sid = null;
        int bar = authority.indexOf('|');
        if (bar >= 0) {
            String sidText = authority.substring(bar + 1);
            authority = authority.substring(0, bar);
            if (sidText.isEmpty()) {
                throw invalid("SID is empty");
            }
            sid = decode(sidText);
        }

        String host;
        String portText = null;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                throw invalid("host is missing");
            }
            host = authority.substring(1, close);
            String after = authority.substring(close + 1);
            if (after.startsWith(":")) {
                portText = after.substring(1);
            } else if (!after.isEmpty()) {
                throw invalid(FORMAT);
            }
        } else {
            int colon = authority.indexOf(':');
            host = colon >= 0 ? authority.substring(0, colon) : authority;
            if (colon >= 0) {
                portText = authority.substring(colon + 1);
            }
        }
        if (host.isEmpty()) {
            throw invalid("host is missing");
        }
        host = decode(host);

        int port = DEFAULT_PORT;
        if (portText != null) {
            port = parsePort(portText);
        }

        if (userInfo != null && userInfo.indexOf(':') >= 0) {
            throw invalid("do not put a password in the URL, use the ssh.password property");
        }
        String urlUser = userInfo == null || userInfo.isEmpty() ? null : decode(userInfo);

        String service = path.isEmpty() ? null : decode(path);

        Map<String, String> merged = new LinkedHashMap<>();
        if (query != null && !query.isEmpty()) {
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) {
                    continue;
                }
                int eq = pair.indexOf('=');
                String name = decode(eq >= 0 ? pair.substring(0, eq) : pair);
                String value = "";
                if (eq >= 0) {
                    try {
                        value = decode(pair.substring(eq + 1));
                    } catch (SQLException bad) {
                        // never echo a secret
                        String lower = name.toLowerCase(java.util.Locale.ROOT);
                        if (lower.contains("password") || lower.contains("passphrase")) {
                            throw badEncoding(name + "=...");
                        }
                        throw bad;
                    }
                }
                merged.put(name, value);
            }
        }
        if (info != null) {
            for (String name : new TreeMap<>(asMap(info)).keySet()) {
                merged.put(name, info.getProperty(name));
            }
        }

        Map<String, String> properties = new LinkedHashMap<>();
        Map<String, String> env = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : merged.entrySet()) {
            String name = e.getKey();
            if (KNOWN.contains(name)) {
                properties.put(name, e.getValue());
            } else if (name.startsWith(DriverProperties.ENV_PREFIX) && name.length() > 4) {
                env.put(name.substring(4), e.getValue());
            } else {
                throw new SQLException("Unknown property: " + name, SQLSTATE);
            }
        }

        DbType dbType = DbType.SERVICE;
        String dbTypeText = properties.get("dbType");
        if (dbTypeText != null) {
            switch (dbTypeText) {
                case "service": dbType = DbType.SERVICE; break;
                case "tns": dbType = DbType.TNS; break;
                case "sid":
                    throw invalid("dbType=sid is no longer supported, use host|SID/servicename");
                default:
                    throw invalid("dbType must be service or tns, was \"" + dbTypeText + "\"");
            }
        }

        String agent = properties.get("ssh.agent");
        if (agent != null && !agent.equals("yes") && !agent.equals("no")) {
            throw invalid("ssh.agent must be yes or no, was \"" + agent + "\"");
        }
        String strict = properties.get("ssh.strictHostKey");
        if (strict != null && !strict.equals("yes") && !strict.equals("no")) {
            throw invalid("ssh.strictHostKey must be yes or no, was \"" + strict + "\"");
        }

        String sshUser = urlUser != null ? urlUser : properties.get("ssh.user");
        if (sshUser == null || sshUser.isEmpty()) {
            throw invalid("SSH user is missing (use user@host or the ssh.user property)");
        }

        String rawUser = properties.get("user");
        if (rawUser == null || rawUser.trim().isEmpty()) {
            throw new SQLException("Missing property: user", SQLSTATE);
        }
        String dbUser = rawUser.trim();
        boolean sysdba = false;
        java.util.regex.Matcher m = AS_SYSDBA.matcher(rawUser);
        if (m.matches() && !m.group(1).trim().isEmpty()) {
            dbUser = m.group(1).trim();
            sysdba = true;
        }
        boolean osAuth = sysdba && dbUser.equals("/");

        if (osAuth) {
            if (sid == null) {
                throw invalid("\"/ as sysdba\" requires host|SID");
            }
            if (service != null) {
                throw invalid("\"/ as sysdba\" uses host|SID without a service name");
            }
            if (dbType == DbType.TNS) {
                throw invalid("dbType=tns cannot be combined with \"/ as sysdba\"");
            }
        } else if (service == null) {
            if (sid == null) {
                throw invalid("database is missing (use host/servicename or host|SID/servicename)");
            }
            throw invalid("service name is required with a SID unless the user is \"/ as sysdba\""
                    + " (use host|SID/servicename)");
        }

        String sudo = properties.get("sudo");
        if (sudo != null && sudo.isEmpty()) {
            sudo = null;
        }
        String password = properties.get("password");
        String dbPassword = password;
        String sudoPassword = null;
        if (sudo != null) {
            int last = password == null ? -1 : password.lastIndexOf('|');
            if (last < 0) {
                throw new SQLException(
                        "With sudo the password must be \"databasepassword|sudopassword\"", SQLSTATE);
            }
            dbPassword = password.substring(0, last);
            sudoPassword = password.substring(last + 1);
        }
        if (osAuth) {
            dbPassword = "";
        } else {
            if (dbPassword == null) {
                throw new SQLException("Missing property: password", SQLSTATE);
            }
            if (dbPassword.indexOf('"') >= 0) {
                throw new SQLException("Password must not contain a double quote", SQLSTATE);
            }
        }

        return new ConnectionUrl(host, port, sshUser, sid, service, dbType, dbUser, sysdba, osAuth,
                dbPassword, sudo, sudoPassword, properties, env);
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

    private static Map<String, String> asMap(Properties info) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String name : info.stringPropertyNames()) {
            m.put(name, info.getProperty(name));
        }
        return m;
    }

    private static int parsePort(String text) throws SQLException {
        int port = -1;
        if (!text.isEmpty() && text.length() <= 5 && text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            port = Integer.parseInt(text);
        }
        if (port < 1 || port > 65535) {
            throw invalid("port must be 1-65535, was \"" + text + "\"");
        }
        return port;
    }

    private static SQLException invalid(String message) {
        return new SQLException("Invalid orassh URL: " + message, SQLSTATE);
    }

    /** Percent-decodes UTF-8; '+' is kept as is. */
    private static String decode(String s) throws SQLException {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%') {
                if (i + 2 >= s.length()) {
                    throw badEncoding(s);
                }
                int h = Character.digit(s.charAt(i + 1), 16);
                int l = Character.digit(s.charAt(i + 2), 16);
                if (h < 0 || l < 0) {
                    throw badEncoding(s);
                }
                out.write(h * 16 + l);
                i += 2;
            } else {
                byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                if (Character.isHighSurrogate(c) && i + 1 < s.length()) {
                    b = s.substring(i, i + 2).getBytes(StandardCharsets.UTF_8);
                    i++;
                }
                out.write(b, 0, b.length);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static SQLException badEncoding(String part) {
        return invalid("bad percent-encoding in \"" + part + "\"");
    }
}
