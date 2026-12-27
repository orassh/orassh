package se.orassh.jdbc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The one list of connection properties the driver accepts besides {@code user} and
 * {@code password}. {@link ConnectionUrl} rejects every name that is not here (or an
 * {@code env.<NAME>}), {@link Driver#getPropertyInfo} describes them, and the IntelliJ plugin's
 * driver definition has a test that it lists the same names.
 */
public final class DriverProperties {

    /** One property: its name, what it does, the default and the allowed values (null if free text). */
    public static final class Property {
        private final String name;
        private final String description;
        private final String defaultValue;
        private final List<String> choices;
        private final boolean secret;

        Property(String name, String description, String defaultValue, String... choices) {
            this(name, description, defaultValue, false, choices);
        }

        private Property(String name, String description, String defaultValue, boolean secret,
                String... choices) {
            this.secret = secret;
            this.name = name;
            this.description = description;
            this.defaultValue = defaultValue;
            this.choices = choices.length == 0
                    ? null : Collections.unmodifiableList(new ArrayList<>(Arrays.asList(choices)));
        }

        public String name() { return name; }
        public String description() { return description; }
        /** The value used when the property is not set, or null if there is none. */
        public String defaultValue() { return defaultValue; }
        /** The allowed values, or null if any text is allowed. */
        public List<String> choices() { return choices; }
        /** True if the value is a secret that must never be handed back to a client. */
        public boolean secret() { return secret; }
    }

    private static Property secret(String name, String description) {
        return new Property(name, description, null, true);
    }

    /** Prefix of the properties that set environment variables on the host: {@code env.ORACLE_HOME}. */
    public static final String ENV_PREFIX = "env.";

    private static final List<Property> ALL = Collections.unmodifiableList(Arrays.asList(
            new Property("ssh.user",
                    "SSH user. Not needed when the URL has user@.", null),
            secret("ssh.password", "SSH password."),
            new Property("ssh.keyFile",
                    "Path to the private key file. Default: ~/.ssh/id_ed25519, then ~/.ssh/id_rsa.", null),
            secret("ssh.keyPassphrase", "Passphrase for the private key."),
            new Property("ssh.agent",
                    "Offer the keys in ssh-agent first.", "yes", "yes", "no"),
            new Property("ssh.strictHostKey",
                    "Refuse hosts not in known_hosts.", "yes", "yes", "no"),
            new Property("dbType",
                    "Whether the database name is a service name or a TNS alias.", "service",
                    "service", "tns"),
            new Property("sudo",
                    "User that oraenv and sqlplus run as, with sudo -iu. The password is then \"sudopassword|databasepassword\".", null),
            new Property("internal_logon",
                    "Role for the login: sysdba. Same as \"as sysdba\" at the end of the user name; "
                            + "the user \"/\" with this role is \"/ as sysdba\".", null, "sysdba"),
            new Property("sqlplus.path",
                    "Path to sqlplus on the host.", "sqlplus"),
            new Property("log.level",
                    "Log level: off, error, info, debug or trace", "off",
                    "off", "error", "info", "debug", "trace"),
            new Property("log.file",
                    "Log file on this computer, for example ~/orassh.log. Appended to. "
                            + "Without it, only java.util.logging is used", null)));

    private static final Set<String> NAMES;

    static {
        Set<String> names = new LinkedHashSet<>();
        for (Property p : ALL) {
            names.add(p.name());
        }
        NAMES = Collections.unmodifiableSet(names);
    }

    private DriverProperties() {
    }

    /** The properties in display order, without {@code user}, {@code password} and {@code env.*}. */
    public static List<Property> all() {
        return ALL;
    }

    /** The names of {@link #all()}. */
    public static Set<String> names() {
        return NAMES;
    }
}
