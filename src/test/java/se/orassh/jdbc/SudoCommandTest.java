package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Base64;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The remote command under sudo, without any server. */
class SudoCommandTest {

    private static final Pattern ENCODED = Pattern.compile("echo ([A-Za-z0-9+/=]+) \\| base64 -d");

    private static String decodedScript(String command) {
        Matcher m = ENCODED.matcher(command);
        assertTrue(m.find(), command);
        return new String(Base64.getDecoder().decode(m.group(1)), StandardCharsets.UTF_8);
    }

    private static ConnectionUrl url(String sudo, String... more) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "|tiger");
        p.setProperty("sudo", sudo);
        for (int i = 0; i < more.length; i += 2) {
            p.setProperty(more[i], more[i + 1]);
        }
        return ConnectionUrl.parse("jdbc:orassh://me@dbhost|ORCL/PDB1", p);
    }

    @Test
    void runsAsTheUserWithALoginShellAndOurOwnPrompt() throws Exception {
        String command = SqlplusCommand.remoteCommand(url("oracle"));

        assertTrue(command.startsWith("stty -echo; command -v sudo >/dev/null 2>&1 || "), command);
        assertTrue(command.contains("sudo -p 'ORASSH_SUDO_PASSWORD\n' -iu 'oracle' sh -c "), command);
    }

    @Test
    void theInnerScriptIsTheOneWithoutSudoAfterTheStartedMarker() throws Exception {
        String inner = decodedScript(SqlplusCommand.remoteCommand(url("oracle", "env.TNS_ADMIN", "/x y")));
        String plain = SqlplusCommand.remoteCommand(urlWithoutSudo("env.TNS_ADMIN", "/x y")).substring("stty -echo; ".length());

        assertEquals("echo ORASSH_SUDO_STARTED; " + plain, inner);
        assertTrue(inner.indexOf("ORAENV_ASK") < inner.indexOf("TNS_ADMIN"), "oraenv before env.*");
        assertTrue(inner.indexOf("TNS_ADMIN") < inner.indexOf("exec "), "env.* before sqlplus");
    }

    private static ConnectionUrl urlWithoutSudo(String... more) throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", "tiger");
        for (int i = 0; i < more.length; i += 2) {
            p.setProperty(more[i], more[i + 1]);
        }
        return ConnectionUrl.parse("jdbc:orassh://me@dbhost|ORCL/PDB1", p);
    }

    @Test
    void theUserNameIsQuotedForTheShell() throws Exception {
        String command = SqlplusCommand.remoteCommand(url("o'racle; reboot"));
        assertTrue(command.contains(" -iu 'o'\\''racle; reboot' sh -c "), command);
    }

    @Test
    void nothingBeyondTheScriptIsLeftForTheShellToReadTwice() throws Exception {
        String command = SqlplusCommand.remoteCommand(url("oracle", "env.A", "$(touch /tmp/x)`id`\"'"));
        String afterSh = command.substring(command.indexOf(" sh -c ") + " sh -c ".length());

        assertEquals("'eval \"`echo " + ENCODED_OF(command) + " | base64 -d`\"'", afterSh);
        assertFalse(afterSh.contains("touch"), "the values travel encoded");
    }

    private static String ENCODED_OF(String command) {
        Matcher m = ENCODED.matcher(command);
        assertTrue(m.find());
        return m.group(1);
    }

    @Test
    void thePasswordIsNotOnTheCommandLine() throws Exception {
        ConnectionUrl withPassword = ConnectionUrl.parse("jdbc:orassh://me@dbhost|ORCL/PDB1", props("topsecret|dbsecret"));
        String secretCommand = SqlplusCommand.remoteCommand(withPassword);

        assertFalse(secretCommand.contains("topsecret") || secretCommand.contains("dbsecret"), secretCommand);
        assertFalse(decodedScript(secretCommand).contains("topsecret"));
    }

    private static Properties props(String password) {
        Properties p = new Properties();
        p.setProperty("user", "scott");
        p.setProperty("password", password);
        p.setProperty("sudo", "oracle");
        return p;
    }

    @Test
    void withoutSudoTheCommandIsAsBefore() throws Exception {
        String command = SqlplusCommand.remoteCommand(urlWithoutSudo());
        assertTrue(command.startsWith("stty -echo; export ORACLE_SID='ORCL'"), command);
        assertFalse(command.contains("sudo"), command);
    }
}
