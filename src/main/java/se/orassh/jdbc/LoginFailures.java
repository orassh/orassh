package se.orassh.jdbc;

import java.sql.SQLException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns what sqlplus printed during a failed login into an exception. */
final class LoginFailures {

    private static final Pattern ORA = Pattern.compile("\\b(ORA|SP2|TNS)-(\\d{4,5}):.*");

    private LoginFailures() {
    }

    /** Maps the first ORA-/SP2-/TNS- line of a failed login to an exception. */
    static SQLException of(ConnectionUrl url, List<String> out) {
        String first = firstOracleError(out);
        if (first == null) {
            return new SQLException("Database login failed: " + String.join(" ", out).trim(), SqlStates.REJECTED);
        }
        String code = first.substring(0, first.indexOf(':'));
        int number = Integer.parseInt(code.substring(4));
        if (isAuthentication(code)) {
            return new SQLException("Database login as " + url.user() + " failed: " + first, SqlStates.AUTH, number);
        }
        if (isUnavailable(code)) {
            return new SQLException("Database is not available: " + first, SqlStates.UNREACHABLE, number);
        }
        return new SQLException("Database login as " + url.user() + " failed: " + first, SqlStates.REJECTED, number);
    }

    private static String firstOracleError(List<String> out) {
        for (String l : out) {
            Matcher m = ORA.matcher(l);
            if (m.find()) {
                return l.trim();
            }
        }
        return null;
    }

    private static boolean isAuthentication(String code) {
        switch (code) {
            case "ORA-01017": // invalid username/password
            case "ORA-01005": // null password
            case "ORA-28000": // account locked
            case "ORA-28001": // password expired
            case "ORA-28002":
            case "ORA-28009":
            case "ORA-01045": // lacks CREATE SESSION
                return true;
            default:
                return false;
        }
    }

    private static boolean isUnavailable(String code) {
        switch (code) {
            case "ORA-01033": // initialization or shutdown in progress
            case "ORA-01034": // not available
            case "ORA-01089":
            case "ORA-01109": // database not open
            case "ORA-27101": // shared memory realm does not exist
            case "ORA-12154": // cannot resolve identifier
            case "ORA-12514": // listener does not know the service
            case "ORA-12505":
            case "ORA-12528":
            case "ORA-12541": // no listener
            case "ORA-12543":
            case "ORA-12545":
                return true;
            default:
                return false;
        }
    }
}
