package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The README tells how to add the driver to a database client. */
class ReadmeClientTest {

    private static String readme() throws Exception {
        return new String(Files.readAllBytes(Paths.get("README.md")), StandardCharsets.UTF_8);
    }

    private static String clientSection() throws Exception {
        String r = readme();
        int start = r.indexOf("## Using orassh in a database client");
        assertTrue(start >= 0, "README has no section 'Using orassh in a database client'");
        int end = r.indexOf("\n## ", start + 5);
        return end < 0 ? r.substring(start) : r.substring(start, end);
    }

    @Test
    void sectionNamesTheClassTheUrlTemplateAndTheJar() throws Exception {
        String s = clientSection();
        assertTrue(s.contains("se.orassh.jdbc.Driver"), "driver class missing");
        assertTrue(s.contains("jdbc:orassh://{host::localhost}[:{port::22}]/{database}[?<&,{:identifier}={:param}>]"), "URL template missing");
        assertTrue(s.contains("orassh-<version>.jar"), "jar missing");
    }

    @Test
    void sectionGivesTheNumberedStepsForIntelliJAndDataGrip() throws Exception {
        String s = clientSection();
        assertTrue(s.contains("IntelliJ IDEA / DataGrip"), "client name missing");
        for (int i = 1; i <= 6; i++) {
            assertTrue(s.contains("\n" + i + ". "), "step " + i + " missing");
        }
        assertTrue(s.contains("Test Connection"), "Test Connection missing");
    }

    @Test
    void sectionExplainsTheUserFieldsAndSshUser() throws Exception {
        String s = clientSection();
        assertTrue(s.contains("ssh.user"), "ssh.user missing");
        assertTrue(s.contains("dbType"), "dbType missing");
        assertTrue(s.contains("**database** user"), "User/Password must be said to be the database user");
        assertTrue(s.contains("08001"), "rejected URL (08001) missing");
    }

    @Test
    void sectionExplainsSudoPasswordTnsAliasAndSidViaFullUrl() throws Exception {
        String s = clientSection();
        assertTrue(s.contains("`tnsnames.ora` alias when `dbType=tns`"), "tns alias missing");
        assertTrue(s.contains("sudopassword|databasepassword"), "sudo password form missing");
        assertTrue(s.contains("(#sudo)"), "link to sudo missing");
        assertTrue(s.contains("full\nURL") || s.contains("full URL"), "full URL for SID missing");
        assertTrue(s.contains("(#connection-url)"), "link to connection-url missing");
        String r = readme();
        for (String h : new String[] {"## Connection URL", "## Properties", "sudo"}) {
            assertTrue(r.toLowerCase().contains(h.toLowerCase()), h + " target missing");
        }
    }

    @Test
    void sectionMentionsOtherClients() throws Exception {
        String s = clientSection();
        assertTrue(s.contains("DBeaver") && s.contains("SQuirreL"), "other clients missing");
    }

    @Test
    void readmeDocumentsTheMetadataMethodsAndTheColumnIndexError() throws Exception {
        String r = readme();
        for (String m : new String[]{"getSchemas", "getTables", "getColumns", "getPrimaryKeys", "getIndexInfo", "getTypeInfo",
                "getImportedKeys"}) {
            assertTrue(r.contains(m), m + " missing in README");
        }
        assertTrue(r.contains("Invalid column index: 5"), "column index error missing");
    }
}
