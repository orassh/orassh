package se.orassh.jdbc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** Replaces every secret of a connection with {@code ***} before a line is logged. */
final class LogSecrets {

    static final String MASK = "***";
    static final LogSecrets NONE = new LogSecrets(new ArrayList<>());

    /** The password of a {@code connect user/"password"@...} line, whatever the value is. */
    private static final Pattern CONNECT_PASSWORD = Pattern.compile("(?i)(\\bconnect\\s+[^\\s/\"]*/)\"[^\"]*\"");

    private final List<String> secrets;

    private LogSecrets(List<String> secrets) {
        this.secrets = secrets;
    }

    static LogSecrets of(ConnectionUrl url) {
        List<String> values = new ArrayList<>();
        for (String value : new String[] {url.password(), url.sshPassword(), url.sshKeyPassphrase(),
                url.sudoPassword()}) {
            if (value != null && !value.isEmpty()) {
                values.add(value);
            }
        }
        // longest first, so that a secret inside another one cannot leave a piece of it behind
        values.sort(Comparator.comparingInt(String::length).reversed());
        return new LogSecrets(values);
    }

    String mask(String text) {
        String result = CONNECT_PASSWORD.matcher(text).replaceAll("$1\"" + MASK + "\"");
        for (String secret : secrets) {
            result = result.replace(secret, MASK);
        }
        return result;
    }
}
