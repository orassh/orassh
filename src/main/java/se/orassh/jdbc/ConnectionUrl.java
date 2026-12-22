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
 * A parsed {@code jdbc:orassh://[sshUser@]host[:port]/database[?name=value&...]} URL.
 * Properties in the query and in {@link Properties} are equivalent; on a clash
 * {@link Properties} wins. Nothing is connected here.
 */
public final class ConnectionUrl {

    public static final String PREFIX = "jdbc:orassh:";
    public static final int DEFAULT_PORT = 22;
    public static final String SQLSTATE = "08001";

    /** How the database part is interpreted by sqlplus. */
    public enum DbType { SERVICE, SID, TNS }

    private static final Set<String> KNOWN = Set.of(
            "user", "password", "ssh.user", "ssh.password", "ssh.keyFile",
            "ssh.keyPassphrase", "ssh.strictHostKey", "dbType", "sqlplus.path");

    private final String host;
    private final int port;
    private final String sshUser;
    private final String database;
    private final DbType dbType;
    private final Map<String, String> properties;
    private final Map<String, String> env;

    private ConnectionUrl(String host, int port, String sshUser, String database, DbType dbType,
                          Map<String, String> properties, Map<String, String> env) {
        this.host = host;
        this.port = port;
        this.sshUser = sshUser;
        this.database = database;
        this.dbType = dbType;
        this.properties = Collections.unmodifiableMap(properties);
        this.env = Collections.unmodifiableMap(env);
    }

    public String host() { return host; }
    public int port() { return port; }
    public String sshUser() { return sshUser; }
    public String database() { return database; }
    public DbType dbType() { return dbType; }
    /** Database user ({@code user}), or null. */
    public String user() { return properties.get("user"); }
    /** Database password ({@code password}), or null. */
    public String password() { return properties.get("password"); }
    public String sshPassword() { return properties.get("ssh.password"); }
    public String sshKeyFile() { return properties.get("ssh.keyFile"); }
    public String sshKeyPassphrase() { return properties.get("ssh.keyPassphrase"); }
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
            throw invalid("expected jdbc:orassh://[user@]host[:port]/database");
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
                throw invalid("expected jdbc:orassh://[user@]host[:port]/database");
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

        if (path.isEmpty()) {
            throw invalid("database is missing");
        }
        String database = decode(path);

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
            } else if (name.startsWith("env.") && name.length() > 4) {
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
                case "sid": dbType = DbType.SID; break;
                case "tns": dbType = DbType.TNS; break;
                default:
                    throw invalid("dbType must be service, sid or tns, was \"" + dbTypeText + "\"");
            }
        }

        String strict = properties.get("ssh.strictHostKey");
        if (strict != null && !strict.equals("yes") && !strict.equals("no")) {
            throw invalid("ssh.strictHostKey must be yes or no, was \"" + strict + "\"");
        }

        String sshUser = urlUser != null ? urlUser : properties.get("ssh.user");
        if (sshUser == null || sshUser.isEmpty()) {
            throw invalid("SSH user is missing (use user@host or the ssh.user property)");
        }

        return new ConnectionUrl(host, port, sshUser, database, dbType, properties, env);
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
