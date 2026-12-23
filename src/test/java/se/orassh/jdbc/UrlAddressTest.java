package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UrlAddressTest {

    private static void assertInvalid(String afterPrefix, String message) {
        SQLException e = assertThrows(SQLException.class, () -> UrlAddress.parse(afterPrefix));
        assertEquals("Invalid orassh URL: " + message, e.getMessage());
    }

    @Test
    void splitsAllParts() throws Exception {
        UrlAddress a = UrlAddress.parse("//oracle@db1:2222|ORCL/PDB1?a=b&c=d");
        assertEquals("oracle", a.urlUser);
        assertEquals("db1", a.host);
        assertEquals(2222, a.port);
        assertEquals("ORCL", a.sid);
        assertEquals("PDB1", a.service);
        assertEquals("a=b&c=d", a.query);
    }

    @Test
    void usesDefaultsForMissingParts() throws Exception {
        UrlAddress a = UrlAddress.parse("//db1");
        assertNull(a.urlUser);
        assertEquals(22, a.port);
        assertNull(a.sid);
        assertNull(a.service);
        assertNull(a.query);
    }

    @Test
    void readsBracketedIpv6WithAndWithoutPort() throws Exception {
        assertEquals("::1", UrlAddress.parse("//[::1]/S").host);
        assertEquals(2200, UrlAddress.parse("//[::1]:2200/S").port);
    }

    @Test
    void takesTheLastAtSignAsUserSeparator() throws Exception {
        UrlAddress a = UrlAddress.parse("//a@b@host/S");
        assertEquals("a@b", a.urlUser);
        assertEquals("host", a.host);
    }

    @Test
    void decodesHostUserSidAndService() throws Exception {
        UrlAddress a = UrlAddress.parse("//us%40er@h%2Dost|S%49D/se%72v");
        assertEquals("us@er", a.urlUser);
        assertEquals("h-ost", a.host);
        assertEquals("SID", a.sid);
        assertEquals("serv", a.service);
    }

    @Test
    void emptyPathMeansNoService() throws Exception {
        assertNull(UrlAddress.parse("//db1/").service);
        assertNull(UrlAddress.parse("//db1|S/").service);
    }

    @Test
    void rejectsBadShapes() {
        assertInvalid("db1/S", ConnectionUrl.FORMAT);
        assertInvalid("///S", "host is missing");
        assertInvalid("//[::1/S", "host is missing");
        assertInvalid("//[::1]x/S", ConnectionUrl.FORMAT);
        assertInvalid("//h|/S", "SID is empty");
        assertInvalid("//u:p@h/S", "do not put a password in the URL, use the ssh.password property");
    }

    @Test
    void rejectsBadPorts() {
        for (String port : new String[] {"", "0", "65536", "abc", "123456", "-1"}) {
            assertInvalid("//h:" + port + "/S", "port must be 1-65535, was \"" + port + "\"");
        }
    }
}
