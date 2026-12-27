package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContainerSwitchTest {

    @Test
    void commandSetsTheContainer() {
        assertEquals("alter session set container=db1;", ContainerSwitch.command("db1"));
        assertEquals("alter session set container=FREEPDB1;", ContainerSwitch.command("FREEPDB1"));
        assertEquals("alter session set container=CDB$ROOT;", ContainerSwitch.command("CDB$ROOT"));
    }

    @Test
    void namesThatAreNotContainerNamesAreRejected() {
        for (String bad : new String[] {"", "1db", "a b", "a;drop", "a-b", "a\"b", "a'b", "a\nb", "a/b", "a.b"}) {
            assertFalse(ContainerSwitch.isValidName(bad), bad);
        }
        assertFalse(ContainerSwitch.isValidName(null));
        assertTrue(ContainerSwitch.isValidName("PDB_1"));
        assertThrows(IllegalArgumentException.class, () -> ContainerSwitch.command("a;drop"));
    }

    @Test
    void noErrorLineMeansItWorked() {
        assertNull(ContainerSwitch.failureOf("db1", List.of("ORASSH_END")));
    }

    @Test
    void errorLineBecomesAnExceptionWithCodeAndName() {
        SQLException e = ContainerSwitch.failureOf("nope",
                List.of("ERROR at line 1:", "ORA-65011: Pluggable database NOPE does not exist.", "ORASSH_END"));
        assertEquals(65011, e.getErrorCode());
        assertEquals("08004", e.getSQLState());
        assertEquals("Could not switch to container nope: ORA-65011: Pluggable database NOPE does not exist.",
                e.getMessage());
    }
}
