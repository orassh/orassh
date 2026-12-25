package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

import static se.orassh.jdbc.ConnectionUrl.SQLSTATE;
import static se.orassh.jdbc.ConnectionUrl.invalid;

/**
 * The named settings of a connection: the URL query merged with {@link Properties} (which win),
 * split into known properties and {@code env.<NAME>} variables. Unknown names are rejected.
 */
final class ConnectionSettings {

    private static final Set<String> KNOWN = knownNames();

    private static Set<String> knownNames() {
        Set<String> names = new HashSet<>(DriverProperties.names());
        names.add("user");
        names.add("password");
        return Collections.unmodifiableSet(names);
    }

    final Map<String, String> properties;
    final Map<String, String> env;

    private ConnectionSettings(Map<String, String> properties, Map<String, String> env) {
        this.properties = properties;
        this.env = env;
    }

    static ConnectionSettings of(String query, Properties info) throws SQLException {
        Map<String, String> merged = parseQuery(query);
        overrideWith(merged, info);
        return classify(merged);
    }

    private static Map<String, String> parseQuery(String query) throws SQLException {
        Map<String, String> result = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return result;
        }
        for (String pair : query.split("&")) {
            if (!pair.isEmpty()) {
                addPair(result, pair);
            }
        }
        return result;
    }

    private static void addPair(Map<String, String> result, String pair) throws SQLException {
        int eq = pair.indexOf('=');
        String name = PercentDecoding.decode(eq >= 0 ? pair.substring(0, eq) : pair);
        String value = eq >= 0 ? decodeValue(name, pair.substring(eq + 1)) : "";
        result.put(name, value);
    }

    private static String decodeValue(String name, String encoded) throws SQLException {
        try {
            return PercentDecoding.decode(encoded);
        } catch (SQLException bad) {
            if (isSecret(name)) {
                // never echo a secret
                throw PercentDecoding.badEncoding(name + "=...");
            }
            throw bad;
        }
    }

    private static boolean isSecret(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("password") || lower.contains("passphrase");
    }

    private static void overrideWith(Map<String, String> merged, Properties info) {
        if (info == null) {
            return;
        }
        Map<String, String> sorted = new TreeMap<>();
        for (String name : info.stringPropertyNames()) {
            sorted.put(name, info.getProperty(name));
        }
        merged.putAll(sorted);
    }

    private static ConnectionSettings classify(Map<String, String> merged) throws SQLException {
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
        return new ConnectionSettings(properties, env);
    }

    String get(String name) {
        return properties.get(name);
    }

    /** The {@code dbType} property: {@code service} by default. */
    ConnectionUrl.DbType dbType() throws SQLException {
        String text = get("dbType");
        if (text == null) {
            return ConnectionUrl.DbType.SERVICE;
        }
        switch (text) {
            case "service": return ConnectionUrl.DbType.SERVICE;
            case "tns": return ConnectionUrl.DbType.TNS;
            case "sid":
                throw invalid("dbType=sid is no longer supported, use host|SID/servicename");
            default:
                throw invalid("dbType must be service or tns, was \"" + text + "\"");
        }
    }

    /** The {@code ssh.strictHostKey} property: {@code yes} (default) or {@code no}. */
    String sshStrictHostKey() throws SQLException {
        String strict = get("ssh.strictHostKey");
        if (strict == null) {
            return "yes";
        }
        if (!strict.equals("yes") && !strict.equals("no")) {
            throw invalid("ssh.strictHostKey must be yes or no, was \"" + strict + "\"");
        }
        return strict;
    }

    /** The {@code ssh.agent} property: {@code yes} (default) or {@code no}, as a flag. */
    boolean sshAgent() throws SQLException {
        String agent = get("ssh.agent");
        if (agent != null && !agent.equals("yes") && !agent.equals("no")) {
            throw invalid("ssh.agent must be yes or no, was \"" + agent + "\"");
        }
        return !"no".equals(agent);
    }

    /** The {@code log.level} property: {@code off} by default. */
    LogLevel logLevel() throws SQLException {
        return LogLevel.parse(get("log.level"));
    }

    /** The {@code log.file} property, or null when it is not set. */
    String logFile() {
        String file = get("log.file");
        return file == null || file.trim().isEmpty() ? null : file.trim();
    }

    /** The SSH user: from the URL if present, else the {@code ssh.user} property. */
    String sshUser(String urlUser) throws SQLException {
        String sshUser = urlUser != null ? urlUser : get("ssh.user");
        if (sshUser == null || sshUser.isEmpty()) {
            throw invalid("SSH user is missing (use user@host or the ssh.user property)");
        }
        return sshUser;
    }
}
