package se.orassh.jdbc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Wraps the remote command so that it runs as another user, with {@code sudo -iu}. */
final class SudoCommand {

    /** What {@code sudo} asks with; our own text, so that the question is recognised in any language. */
    static final String PROMPT = "ORASSH_SUDO_PASSWORD";
    /** The first thing the inner command prints, after the login profile: sudo let us in. */
    static final String STARTED_MARKER = "ORASSH_SUDO_STARTED";
    static final String NO_SUDO_MARKER = "ORASSH_NO_SUDO";
    static final String NO_BASE64_MARKER = "ORASSH_NO_BASE64";

    private SudoCommand() {
    }

    /**
     * Runs {@code inner} as {@code user}. With {@code -i} sudo escapes the command and the login
     * shell parses it again, but leaves {@code $} alone, so the script travels as base64 and
     * reaches {@code sh} exactly as written.
     */
    static String wrap(String user, String inner) {
        String encoded = Base64.getEncoder().encodeToString(
                ("echo " + STARTED_MARKER + "; " + inner).getBytes(StandardCharsets.UTF_8));
        String script = "eval \"`echo " + encoded + " | base64 -d`\"";
        return requireCommand("sudo", NO_SUDO_MARKER) + requireCommand("base64", NO_BASE64_MARKER)
                + "sudo -p " + SqlplusCommand.quote(PROMPT + "\n") + " -iu " + SqlplusCommand.quote(user)
                + " sh -c " + SqlplusCommand.quote(script);
    }

    private static String requireCommand(String command, String marker) {
        return "command -v " + command + " >/dev/null 2>&1 || { echo " + marker + "; exit 1; }; ";
    }
}
