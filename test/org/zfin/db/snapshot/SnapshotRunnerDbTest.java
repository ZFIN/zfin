package org.zfin.db.snapshot;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.zfin.TestConfiguration;
import org.zfin.properties.ZfinPropertiesEnum;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Snapshots and compares tables in a scratch schema of the test database (created and
 * dropped here; nothing else is touched). Registered in DbUnitTests.
 */
public class SnapshotRunnerDbTest {
    private static final String SCHEMA = "snapshot_tool_test";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Connection conn;

    @Before
    public void setUp() throws Exception {
        TestConfiguration.configure();
        conn = DriverManager.getConnection(ZfinPropertiesEnum.JDBC_URL.value());
        exec("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE", "CREATE SCHEMA " + SCHEMA);
    }

    @After
    public void tearDown() throws Exception {
        if (conn != null) {
            exec("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            conn.close();
        }
    }

    private void exec(String... sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            for (String s : sql) {
                st.execute(s);
            }
        }
    }

    private Path snapshot(String name, boolean rows) throws Exception {
        Path dir = tmp.getRoot().toPath().resolve(name);
        SnapshotRunner.Options o = new SnapshotRunner.Options();
        o.outdir = dir;
        o.schemas = List.of(SCHEMA);
        o.hashes = true;
        o.rows = rows;
        new SnapshotRunner(conn, o, new PrintStream(new ByteArrayOutputStream())).run();
        return dir;
    }

    private static List<String> sortedBody(Path p) throws Exception {
        List<String> lines = Files.readAllLines(p);
        return lines.subList(1, lines.size()).stream().sorted().collect(java.util.stream.Collectors.toList());
    }

    private static String read(Path p) throws Exception {
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    @Test
    public void snapshotThenCompareFindsTheRealChanges() throws Exception {
        // t has a column named x, which a row alias called x would shadow
        exec("CREATE TABLE " + SCHEMA + ".t (id serial PRIMARY KEY, created_at timestamp DEFAULT now(), name text, x text)",
                "INSERT INTO " + SCHEMA + ".t (name, x) VALUES ('a','1'),('a','1'),('b', E'tab\\there\\nnl\\\\bs'),('c','3')",
                "CREATE TABLE " + SCHEMA + ".gone (v text)", "INSERT INTO " + SCHEMA + ".gone VALUES ('g')",
                "CREATE TABLE " + SCHEMA + ".empty_t (v text)");
        Path before = snapshot("before", true);
        Path again = snapshot("again", true);

        List<String> summary = Files.readAllLines(before.resolve("summary.csv"));
        assertEquals(SnapshotRunner.SUMMARY_HEADER, summary.get(0));
        assertEquals(4, summary.size());
        assertTrue(summary.get(1).startsWith(SCHEMA + ",empty_t,0,,,"));
        assertTrue(summary.get(2).startsWith(SCHEMA + ",gone,1,"));
        assertTrue(summary.get(3).startsWith(SCHEMA + ",t,4,"));
        assertTrue("id and created_at are churn", summary.get(3).contains(",id;created_at,"));
        assertEquals("a snapshot of unchanged data is repeatable", summary, Files.readAllLines(again.resolve("summary.csv")));
        assertEquals(4, Files.readAllLines(before.resolve("hashes/" + SCHEMA + ".t.md5")).size());
        assertEquals("real_hash\tid\tcreated_at\tname\tx", Files.readAllLines(before.resolve("rows/" + SCHEMA + ".t.rows.tsv")).get(0));
        assertTrue("tab, newline and backslash are escaped in the row file",
                read(before.resolve("rows/" + SCHEMA + ".t.rows.tsv")).contains("tab\\there\\nnl\\\\bs"));

        // rebuild t with new ids and timestamps, edit one row, drop a duplicate, add a table
        exec("UPDATE " + SCHEMA + ".t SET id = id + 1000, created_at = now() + interval '1 day'",
                "UPDATE " + SCHEMA + ".t SET x = '33' WHERE name = 'c'",
                "DELETE FROM " + SCHEMA + ".t WHERE ctid = (SELECT ctid FROM " + SCHEMA + ".t WHERE name = 'a' LIMIT 1)",
                "DROP TABLE " + SCHEMA + ".gone",
                "CREATE TABLE " + SCHEMA + ".fresh (v text)", "INSERT INTO " + SCHEMA + ".fresh VALUES ('f1'),('f2')");
        Path after = snapshot("after", true);
        Path out = tmp.getRoot().toPath().resolve("out");
        new CompareRunner(before, after, out, true, new PrintStream(new ByteArrayOutputStream())).run();

        List<String> csv = Files.readAllLines(out.resolve("comparison.csv"));
        String t = csv.stream().filter(l -> l.startsWith(SCHEMA + ",t,")).findFirst().get();
        // 4 rows -> 3; every raw hash changed (new ids), but only 2 real changes: the edit (1 added, 1 removed)
        // and the lost duplicate (1 removed)
        assertEquals(SCHEMA + ",t,4,3,-1,3,4,1,2,id;created_at,changed", t);
        assertTrue(csv.contains(SCHEMA + ",gone,1,,-1,0,1,0,1,,removed"));
        assertTrue(csv.contains(SCHEMA + ",fresh,,2,2,2,0,2,0,,added"));
        assertTrue(csv.contains(SCHEMA + ",empty_t,0,0,0,0,0,0,0,,unchanged"));

        List<String> added = Files.readAllLines(out.resolve("rows/" + SCHEMA + ".t.added.tsv"));
        assertEquals(2, added.size());   // header + the edited row
        assertTrue(added.get(1).endsWith("\tc\t33"));
        List<String> removed = Files.readAllLines(out.resolve("rows/" + SCHEMA + ".t.removed.tsv"));
        assertEquals(3, removed.size()); // header + the old 'c' row + one of the two 'a' rows
        assertEquals("one of two identical rows is gone", 1, removed.stream().filter(l -> l.contains("\ta\t1")).count());
        assertEquals("the row with a tab and a newline did not change", 0, removed.stream().filter(l -> l.contains("tab\\there")).count());
        // rows are in hash order, not insertion order
        assertEquals(List.of("f1", "f2"), sortedBody(out.resolve("rows/" + SCHEMA + ".fresh.added.tsv")));
        assertEquals("v", Files.readAllLines(out.resolve("rows/" + SCHEMA + ".fresh.added.tsv")).get(0));
        assertEquals("v\ng\n", read(out.resolve("rows/" + SCHEMA + ".gone.removed.tsv")));
        assertFalse(Files.exists(out.resolve("rows/" + SCHEMA + ".empty_t.added.tsv")));
    }

    @Test
    public void unknownTableAndExistingSnapshotAreRefused() throws Exception {
        exec("CREATE TABLE " + SCHEMA + ".t (v text)");
        SnapshotRunner.Options o = new SnapshotRunner.Options();
        o.outdir = tmp.getRoot().toPath().resolve("s");
        o.tables = List.of(SCHEMA + ".nope");
        try {
            new SnapshotRunner(conn, o, new PrintStream(new ByteArrayOutputStream())).run();
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("no such table"));
        }
        o.tables = List.of(SCHEMA + ".t");
        new SnapshotRunner(conn, o, new PrintStream(new ByteArrayOutputStream())).run();
        try {
            new SnapshotRunner(conn, o, new PrintStream(new ByteArrayOutputStream())).run();
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("--force"));
        }
        o.force = true;
        new SnapshotRunner(conn, o, new PrintStream(new ByteArrayOutputStream())).run();
    }
}
