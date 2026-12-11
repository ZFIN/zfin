package org.zfin.db.snapshot;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class CsvTest {

    @Test
    public void plainFieldsAreNotQuoted() {
        assertEquals("public,marker,12,abc,id;created,def", Csv.join("public", "marker", 12, "abc", "id;created", "def"));
    }

    @Test
    public void nullsAndEmptyAreBlank() {
        assertEquals("a,,,b", Csv.join("a", null, "", "b"));
    }

    @Test
    public void commasQuotesAndLineBreaksAreQuoted() {
        assertEquals("\"a,b\"", Csv.field("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", Csv.field("say \"hi\""));
        assertEquals("\"l1\nl2\"", Csv.field("l1\nl2"));
    }

    @Test
    public void parseIsTheInverseOfJoin() {
        List<String> fields = List.of("public", "we,ird \"name\"", "", "x;y");
        assertEquals(fields, Csv.parseLine(Csv.join(fields.toArray())));
        assertEquals(List.of("a", "", "c", ""), Csv.parseLine("a,,c,"));
    }
}
