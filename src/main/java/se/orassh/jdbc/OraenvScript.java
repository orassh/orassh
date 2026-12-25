package se.orassh.jdbc;

/**
 * The shell fragment that sets up the Oracle environment for a SID: finds and sources
 * {@code oraenv}, and stops with a marker line, before the terminal marker, when that cannot work.
 */
final class OraenvScript {

    static final String NO_ORAENV_MARKER = "ORASSH_NO_ORAENV";
    static final String NO_ORACLE_HOME_MARKER = "ORASSH_NO_ORACLE_HOME";

    private OraenvScript() {
    }

    /**
     * Runs {@code oraenv} for the SID. {@code /usr/local/bin} is on the {@code PATH} while it runs, because
     * {@code oraenv} calls {@code dbhome} there and {@code sudo -i} resets the {@code PATH} without it.
     * The {@code PATH} is not restored afterwards, because {@code oraenv} adds {@code $ORACLE_HOME/bin} to it
     * and {@code sqlplus} is found there.
     * Its output is discarded so that it cannot reach the login or a result.
     */
    static String source(String sid) {
        return "export ORACLE_SID=" + SqlplusCommand.quote(sid) + " ORAENV_ASK=NO; "
                + "PATH=\"$PATH:/usr/local/bin\"; "
                + "ORASSH_ORAENV=$(command -v oraenv 2>/dev/null) "
                + "|| { echo " + NO_ORAENV_MARKER + "; exit 1; }; "
                + ". \"$ORASSH_ORAENV\" </dev/null >/dev/null 2>&1; ";
    }

    /** Stops when neither {@code oraenv} nor {@code env.ORACLE_HOME} gave a home with a {@code sqlplus}. */
    static String requireSqlplusInHome() {
        return "[ -x \"$ORACLE_HOME/bin/sqlplus\" ] || { echo " + NO_ORACLE_HOME_MARKER + "; exit 1; }; ";
    }
}
