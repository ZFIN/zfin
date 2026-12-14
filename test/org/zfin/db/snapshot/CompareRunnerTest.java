package org.zfin.db.snapshot;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

/** Compares hand-made snapshot directories; no database needed. */
public class CompareRunnerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static void write(Path p, String s) throws IOException {
        Files.createDirectories(p.getParent());
        Files.write(p, s.getBytes(StandardCharsets.ISO_8859_1));
    }

    private Path snapshot(String name, String summaryRows, String... fileAndContent) throws IOException {
        Path d = tmp.getRoot().toPath().resolve(name);
        write(d.resolve("summary.csv"), SnapshotRunner.SUMMARY_HEADER + "\n" + summaryRows);
        Files.createDirectories(d.resolve("hashes"));
        for (int i = 0; i < fileAndContent.length; i += 2) {
            write(d.resolve(fileAndContent[i]), fileAndContent[i + 1]);
        }
        return d;
    }

    private List<String> compare(Path before, Path after, Path out, boolean rows) throws IOException {
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        new CompareRunner(before, after, out, rows, new PrintStream(console)).run();
        return Files.readAllLines(out.resolve("comparison.csv"));
    }

    @Test
    public void realChurnIgnoresRowsThatOnlyGotNewIds() throws IOException {
        // t: 3 rows each side. Raw hashes all differ (new ids), real hashes differ in one row.
        Path b = snapshot("b",
                "public,t,3,rawB,id,realB\npublic,same,2,h,,h\n",
                "hashes/public.t.md5", "r1\nr2\nr3\n",
                "hashes/public.t.real.md5", "k1\nk2\nk3\n",
                "rows/public.t.rows.tsv", "real_hash\tid\tname\nk1\t1\talpha\nk2\t2\tbeta\nk3\t3\tgamma\n",
                "hashes/public.same.md5", "h1\nh2\n");
        Path a = snapshot("a",
                "public,t,3,rawA,id,realA\npublic,same,2,h,,h\n",
                "hashes/public.t.md5", "s1\ns2\ns3\n",
                "hashes/public.t.real.md5", "k1\nk2\nk4\n",
                "rows/public.t.rows.tsv", "real_hash\tid\tname\nk1\t11\talpha\nk2\t12\tbeta\nk4\t14\tdelta\n",
                "hashes/public.same.md5", "h1\nh2\n");
        Path out = tmp.getRoot().toPath().resolve("out");
        List<String> csv = compare(b, a, out, true);

        assertEquals("schema_name,table_name,before_count,after_count,delta,rows_added,rows_removed,"
                + "real_rows_added,real_rows_removed,excluded_cols,status", csv.get(0));
        assertEquals("changed table sorts first", "public,t,3,3,0,3,3,1,1,id,changed", csv.get(1));
        assertEquals("public,same,2,2,0,0,0,0,0,,unchanged", csv.get(2));
        assertEquals("id\tname\n14\tdelta\n", read(out.resolve("rows/public.t.added.tsv")));
        assertEquals("id\tname\n3\tgamma\n", read(out.resolve("rows/public.t.removed.tsv")));
        assertFalse(Files.exists(out.resolve("rows/public.same.added.tsv")));
    }

    @Test
    public void losingOneOfTwoIdenticalRowsListsOneRow() throws IOException {
        Path b = snapshot("b", "public,d,2,x,,x\n",
                "hashes/public.d.md5", "aa\naa\n",
                "rows/public.d.rows.tsv", "real_hash\tv\naa\tsame\naa\tsame\n");
        Path a = snapshot("a", "public,d,1,y,,y\n",
                "hashes/public.d.md5", "aa\n",
                "rows/public.d.rows.tsv", "real_hash\tv\naa\tsame\n");
        Path out = tmp.getRoot().toPath().resolve("out");
        List<String> csv = compare(b, a, out, true);
        assertEquals("public,d,2,1,-1,0,1,0,1,,changed", csv.get(1));
        assertEquals("v\nsame\n", read(out.resolve("rows/public.d.removed.tsv")));
        assertFalse(Files.exists(out.resolve("rows/public.d.added.tsv")));
    }

    @Test
    public void aTableOnOneSideOnlyIsAddedOrRemoved() throws IOException {
        Path b = snapshot("b", "public,gone,2,g,,g\n",
                "hashes/public.gone.md5", "g1\ng2\n",
                "rows/public.gone.rows.tsv", "real_hash\tv\ng1\tone\ng2\ttwo\n");
        Path a = snapshot("a", "public,new,1,n,,n\n",
                "hashes/public.new.md5", "n1\n",
                "rows/public.new.rows.tsv", "real_hash\tv\nn1\tfresh\n");
        Path out = tmp.getRoot().toPath().resolve("out");
        List<String> csv = compare(b, a, out, true);
        assertEquals("public,gone,2,,-2,0,2,0,2,,removed", csv.get(1));
        assertEquals("public,new,,1,1,1,0,1,0,,added", csv.get(2));
        assertEquals("v\none\ntwo\n", read(out.resolve("rows/public.gone.removed.tsv")));
        assertEquals("v\nfresh\n", read(out.resolve("rows/public.new.added.tsv")));
    }

    @Test
    public void differentExcludedColumnsMakeRealChurnUnavailable() throws IOException {
        Path b = snapshot("b", "public,t,1,x,id,r1\n", "hashes/public.t.md5", "a\n", "hashes/public.t.real.md5", "k\n");
        Path a = snapshot("a", "public,t,1,y,id;ts,r2\n", "hashes/public.t.md5", "b\n", "hashes/public.t.real.md5", "k\n");
        List<String> csv = compare(b, a, tmp.getRoot().toPath().resolve("out"), true);
        assertEquals("public,t,1,1,0,1,1,,,id;ts,changed", csv.get(1));
    }

    @Test
    public void withoutHashDirsTheReportIsCountsOnly() throws IOException {
        Path b = tmp.getRoot().toPath().resolve("b");
        Path a = tmp.getRoot().toPath().resolve("a");
        write(b.resolve("summary.csv"), SnapshotRunner.SUMMARY_HEADER + "\npublic,t,5,x,,x\npublic,u,1,q,,q\n");
        write(a.resolve("summary.csv"), SnapshotRunner.SUMMARY_HEADER + "\npublic,t,9,y,,y\npublic,u,1,q,,q\n");
        List<String> csv = compare(b, a, tmp.getRoot().toPath().resolve("out"), true);
        assertEquals("schema_name,table_name,before_count,after_count,delta,real_status,excluded_cols,status", csv.get(0));
        assertEquals("public,t,5,9,4,changed,,changed", csv.get(1));
        assertEquals("public,u,1,1,0,unchanged,,unchanged", csv.get(2));
    }

    @Test
    public void csvIsWrittenWithNewlinesAndQuotesOnlyWhenNeeded() throws IOException {
        StringWriter sw = new StringWriter();
        try (CSVPrinter p = new CSVPrinter(sw, SnapshotRunner.CSV_FORMAT)) {
            p.printRecord("public", "marker", 12L, null, "", "id;created", "with,comma", "say \"hi\"", "l1\nl2");
        }
        assertEquals("public,marker,12,,,id;created,\"with,comma\",\"say \"\"hi\"\"\",\"l1\nl2\"\n", sw.toString());
    }

    @Test
    public void summaryFieldsWithCommaQuoteAndLineBreakSurviveTheRoundTrip() throws IOException {
        String awkward = "a,b \"q\"\nz";
        Path b = tmp.getRoot().toPath().resolve("b");
        Path a = tmp.getRoot().toPath().resolve("a");
        for (Path d : new Path[]{b, a}) {
            StringWriter sw = new StringWriter();
            try (CSVPrinter p = new CSVPrinter(sw, SnapshotRunner.CSV_FORMAT)) {
                p.printRecord((Object[]) SnapshotRunner.SUMMARY_HEADER.split(","));
                p.printRecord("public", "t", 5, "x", awkward, "x");
                p.printRecord("public", "u", 1, "q", "", "q");
            }
            write(d.resolve("summary.csv"), sw.toString());
        }
        Path out = tmp.getRoot().toPath().resolve("out");
        compare(b, a, out, false);
        String raw = read(out.resolve("comparison.csv"));
        assertFalse("no carriage returns", raw.contains("\r"));
        assertTrue(raw.contains("\"a,b \"\"q\"\"\nz\""));
        try (CSVParser p = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(new java.io.StringReader(raw))) {
            List<CSVRecord> recs = p.getRecords();
            assertEquals(2, recs.size());
            assertEquals(awkward, recs.get(0).get("excluded_cols"));
            assertEquals("", recs.get(1).get("excluded_cols"));
        }
    }

    @Test
    public void summaryColumnsAreReadByNameNotPosition() throws IOException {
        Path b = tmp.getRoot().toPath().resolve("b");
        Path a = tmp.getRoot().toPath().resolve("a");
        write(b.resolve("summary.csv"), "table_name,schema_name,content_hash,row_count\nt,public,x,5\n");
        write(a.resolve("summary.csv"), "table_name,schema_name,content_hash,row_count\nt,public,y,9\n");
        List<String> csv = compare(b, a, tmp.getRoot().toPath().resolve("out"), false);
        assertEquals("public,t,5,9,4,n/a,,changed", csv.get(1));
    }

    @Test
    public void aDirectoryWithoutASummaryIsRefused() throws IOException {
        Path empty = tmp.newFolder("empty").toPath();
        Path ok = snapshot("ok", "");
        try {
            compare(empty, ok, tmp.getRoot().toPath().resolve("out"), true);
            fail();
        } catch (UsageException e) {
            assertTrue(e.getMessage().contains("not a snapshot directory"));
        }
    }

    private static String read(Path p) throws IOException {
        return new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1);
    }
}
