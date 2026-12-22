package se.orassh.jdbc;

import org.junit.jupiter.api.Test;

import java.sql.ResultSetMetaData;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ColumnLookupTest {

    @Test
    void simpleQueriesNameTheirTable() {
        assertArrayEquals(new String[] {null, "EMPLOYEES"}, ColumnLookup.tableOf("select * from employees"));
        assertArrayEquals(new String[] {"HR", "EMPLOYEES"}, ColumnLookup.tableOf("SELECT first_name, last_name FROM hr.employees WHERE id = 1"));
        assertArrayEquals(new String[] {"hr", "My Table"}, ColumnLookup.tableOf("select * from \"hr\".\"My Table\" order by 1"));
        assertArrayEquals(new String[] {null, "T"}, ColumnLookup.tableOf("select a from t fetch first 3 rows only"));
    }

    @Test
    void otherQueriesAreLeftAlone() {
        assertNull(ColumnLookup.tableOf("select 1 from dual"
                .replace("dual", "(select 1 from dual)")));
        assertNull(ColumnLookup.tableOf("select a as b from t"));
        assertNull(ColumnLookup.tableOf("select * from t a"));
        assertNull(ColumnLookup.tableOf("select * from t, u"));
        assertNull(ColumnLookup.tableOf("select * from t join u on t.a = u.a"));
        assertNull(ColumnLookup.tableOf("select count(*) from t"));
        assertNull(ColumnLookup.tableOf("select * from t group by a"));
        assertNull(ColumnLookup.tableOf("with x as (select 1 from dual) select * from x"));
    }

    @Test
    void literalDoublesQuotes() {
        assertEquals("'O''Brien'", ColumnLookup.literal("O'Brien"));
    }

    @Test
    void catalogColumnsGiveSizes() {
        ColumnInfo text = ColumnInfo.fromCatalog("VARCHAR2", 80, 20, null, null, true, "T", "HR");
        assertEquals(20, text.precision);
        assertEquals(20, text.displaySize);
        assertEquals(ResultSetMetaData.columnNullable, text.nullable);
        assertEquals("T", text.table);
        assertEquals("HR", text.schema);

        ColumnInfo money = ColumnInfo.fromCatalog("NUMBER", 22, null, 10, 2, false, "T", "HR");
        assertEquals(10, money.precision);
        assertEquals(2, money.scale);
        assertEquals(ResultSetMetaData.columnNoNulls, money.nullable);

        ColumnInfo any = ColumnInfo.fromCatalog("NUMBER", 22, null, null, null, true, "T", "HR");
        assertEquals(0, any.precision);
        assertEquals(-127, any.scale);

        ColumnInfo whole = ColumnInfo.fromCatalog("NUMBER", 22, null, 6, 0, true, "T", "HR");
        assertEquals(6, whole.precision);
        assertEquals(0, whole.scale);
    }
}
