package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class LogSecretsTest {

    @Test
    void connectLineLosesItsPasswordWhateverItIs() throws Exception {
        LogSecrets secrets = LogSecrets.of(LogTestSupport.url());
        assertEquals("connect scott/\"***\"@//localhost/PDB1",
                secrets.mask("connect scott/\"other\"@//localhost/PDB1"));
    }

    @Test
    void everySecretValueIsReplaced() throws Exception {
        LogSecrets secrets = LogSecrets.of(LogTestSupport.url(
                "ssh.password", "sshpw", "ssh.keyPassphrase", "phrase"));
        String masked = secrets.mask("tiger sshpw phrase tiger");
        assertEquals("*** *** *** ***", masked);
    }

    @Test
    void sudoPasswordIsReplaced() throws Exception {
        LogSecrets secrets = LogSecrets.of(LogTestSupport.url(
                "sudo", "oracle", "password", "sudopw|dbpw"));
        assertFalse(secrets.mask("dbpw and sudopw").contains("pw"));
    }

    @Test
    void textWithoutSecretsIsUntouched() throws Exception {
        assertEquals("select * from emp", LogSecrets.of(LogTestSupport.url()).mask("select * from emp"));
    }
}
