package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The move into a container (PDB) after a {@code / as sysdba} login, which always starts in the root.
 * The name goes into SQL, so it is checked first.
 */
final class ContainerSwitch {

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_$#]{0,127}");
    private static final Pattern ERROR = Pattern.compile("\\b(ORA|SP2)-(\\d{4,5}):.*");

    private ContainerSwitch() {
    }

    /** True if the name can only be a container name: it is safe to put in SQL. */
    static boolean isValidName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    static String command(String container) {
        if (!isValidName(container)) {
            throw new IllegalArgumentException("Not a container name: " + container);
        }
        return "alter session set container=" + container + ";";
    }

    /** The exception for the first {@code ORA-} or {@code SP2-} line of the output, or null if the switch worked. */
    static SQLException failureOf(String container, List<String> out) {
        for (String line : out) {
            Matcher m = ERROR.matcher(line);
            if (m.find()) {
                String error = line.trim();
                return new SQLException("Could not switch to container " + container + ": " + error,
                        SqlStates.REJECTED, Integer.parseInt(m.group(2)));
            }
        }
        return null;
    }
}
