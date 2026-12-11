package org.zfin.db.snapshot;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class CliArgsTest {

    private static CliArgs parse(Map<String, String> env, String... argv) {
        return CliArgs.parse(SnapshotTableSummaryCli.spec(), argv, env);
    }

    @Test
    public void flagsAreParsedInBothForms() {
        CliArgs a = parse(Map.of(), "--outdir", "x", "--tables=public.a,public.b", "--with-rows");
        assertEquals("x", a.get("outdir"));
        assertEquals("public.a,public.b", a.get("tables"));
        assertTrue(a.has("with-rows"));
        assertFalse(a.has("force"));
    }

    @Test
    public void environmentIsTheFallback() {
        CliArgs a = parse(Map.of("OUTDIR", "fromenv", "TABLES", "public.a", "ROWS", "1", "DBNAME", "zfindb"));
        assertEquals("fromenv", a.get("outdir"));
        assertEquals("public.a", a.get("tables"));
        assertTrue(a.has("with-rows"));
        assertEquals("zfindb", a.get("db"));
    }

    @Test
    public void flagsWinOverEnvironment() {
        CliArgs a = parse(Map.of("OUTDIR", "fromenv", "TABLES", "public.env", "DBNAME", "envdb"),
                "--outdir", "fromflag", "--tables", "public.flag", "--db", "flagdb");
        assertEquals("fromflag", a.get("outdir"));
        assertEquals("public.flag", a.get("tables"));
        assertEquals("flagdb", a.get("db"));
    }

    @Test
    public void emptyEnvironmentValueCountsAsUnset() {
        assertNull(parse(Map.of("OUTDIR", "")).get("outdir"));
        assertFalse(parse(Map.of("ROWS", "0")).has("with-rows"));
    }

    @Test
    public void withRowsImpliesHashes() {
        SnapshotRunner.Options o = SnapshotRunner.Options.from(parse(Map.of(), "--outdir", "x", "--with-rows"));
        assertTrue(o.hashes);
        assertTrue(o.rows);
        o = SnapshotRunner.Options.from(parse(Map.of(), "--outdir", "x"));
        assertFalse(o.hashes);
    }

    @Test
    public void missingOutdirIsAnError() {
        try {
            SnapshotRunner.Options.from(parse(Map.of()));
            fail("expected UsageException");
        } catch (UsageException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("--outdir is required"));
        }
    }

    @Test
    public void missingOutdirExitsWithUsageCodeAndTouchesNothing() {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int rc = SnapshotTableSummaryCli.run(new String[]{"--tables", "public.a"}, Map.of(),
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertEquals(2, rc);
        assertTrue(err.toString().contains("--outdir is required"));
    }

    @Test
    public void unknownFlagsAndMissingValuesAreErrors() {
        try {
            parse(Map.of(), "--bogus");
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("--bogus"));
        }
        try {
            parse(Map.of(), "--outdir");
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("needs a value"));
        }
        try {
            parse(Map.of(), "stray");
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("stray"));
        }
    }

    @Test
    public void badTableNamesAreRefused() {
        try {
            SnapshotRunner.Options.from(parse(Map.of(), "--outdir", "x", "--tables", "marker"));
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("not a schema.table name"));
        }
    }

    @Test
    public void listsAreSplitAndTrimmed() {
        assertEquals(List.of("public.a", "public.b"), CliArgs.splitList("public.a, public.b,"));
        assertEquals(List.of(), CliArgs.splitList(null));
    }

    @Test
    public void jdbcUrlGetsHostAndDatabaseReplaced() {
        String base = "jdbc:postgresql://db:5432/zfindb";
        assertEquals(base, SnapshotDb.buildUrl(base, null, null));
        assertEquals("jdbc:postgresql://other:5432/zfindb", SnapshotDb.buildUrl(base, "other", null));
        assertEquals("jdbc:postgresql://db:5432/scratch", SnapshotDb.buildUrl(base, null, "scratch"));
        assertEquals("jdbc:postgresql://db/x?ssl=true", SnapshotDb.buildUrl("jdbc:postgresql://db/zfindb?ssl=true", null, "x"));
    }

    @Test
    public void compareRequiresAllThreeDirectories() {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int rc = CompareTableSummariesCli.run(new String[]{"--before", "a", "--after", "b"}, Map.of(),
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertEquals(2, rc);
        assertTrue(err.toString().contains("--out is required"));
    }
}
