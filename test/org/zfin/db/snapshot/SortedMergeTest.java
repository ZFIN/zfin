package org.zfin.db.snapshot;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class SortedMergeTest {

    private static List<String> surplus(String a, String b) throws IOException {
        List<String> out = new ArrayList<>();
        try (SortedMerge.Surplus s = new SortedMerge.Surplus(new StringReader(a), new StringReader(b))) {
            while (s.hasNext()) {
                out.add(s.next());
            }
        }
        return out;
    }

    private static long[] counts(String before, String after) throws IOException {
        return SortedMerge.countDifferences(new StringReader(before), new StringReader(after));
    }

    @Test
    public void identicalInputsHaveNoDifferences() throws IOException {
        assertArrayEquals(new long[]{0, 0}, counts("a\nb\nc\n", "a\nb\nc\n"));
        assertArrayEquals(new long[]{0, 0}, counts("", ""));
    }

    @Test
    public void countsAddedAndRemoved() throws IOException {
        // after has d,e that before lacks; before has b that after lacks
        assertArrayEquals(new long[]{2, 1}, counts("a\nb\nc\n", "a\nc\nd\ne\n"));
    }

    @Test
    public void duplicatesAreAMultiset() throws IOException {
        // x x x before, x after: 2 removed, like comm
        assertArrayEquals(new long[]{0, 2}, counts("x\nx\nx\n", "x\n"));
        assertArrayEquals(new long[]{2, 0}, counts("x\n", "x\nx\nx\n"));
        assertArrayEquals(new long[]{1, 1}, counts("a\nx\nx\n", "x\nx\nz\n"));
    }

    @Test
    public void oneSideMayBeEmpty() throws IOException {
        assertArrayEquals(new long[]{3, 0}, counts("", "a\nb\nc\n"));
        assertArrayEquals(new long[]{0, 3}, counts("a\nb\nc\n", ""));
    }

    @Test
    public void orderIsByteOrderNotLocaleOrder() throws IOException {
        // C order puts uppercase and digits before lowercase; the merge must agree with the sort
        assertArrayEquals(new long[]{0, 0}, counts("0f\n9a\nAB\nab\n", "0f\n9a\nAB\nab\n"));
        assertEquals(List.of("ab"), surplus("0f\nAB\nab\n", "0f\nAB\n"));
    }

    @Test
    public void surplusKeepsDuplicateCopies() throws IOException {
        assertEquals(List.of("x", "x"), surplus("x\nx\nx\n", "x\n"));
        assertEquals(List.of("a", "z"), surplus("a\nx\nz\n", "x\n"));
        assertEquals(List.of(), surplus("x\n", "x\nx\n"));
    }

    private static String select(String wanted, String rows) throws IOException {
        StringWriter w = new StringWriter();
        try (SortedMerge.Surplus s = new SortedMerge.Surplus(new StringReader(wanted), new StringReader(""))) {
            SortedMerge.selectRows(s, new StringReader(rows), w);
        }
        return w.toString();
    }

    @Test
    public void rowSelectionDropsKeyAndKeepsHeader() throws IOException {
        String rows = "real_hash\ta\tb\n"
                + "01\tone\t1\n"
                + "02\ttwo\t2\n"
                + "03\tthree\t3\n";
        assertEquals("a\tb\ntwo\t2\n", select("02\n", rows));
        assertEquals("a\tb\none\t1\nthree\t3\n", select("01\n03\n", rows));
    }

    @Test
    public void kCopiesOfAKeyYieldKRows() throws IOException {
        // three rows share a key (a duplicate on the meaningful columns); two are wanted
        String rows = "real_hash\ta\n"
                + "aa\tfirst\n"
                + "bb\tdup\n"
                + "bb\tdup2\n"
                + "bb\tdup3\n"
                + "cc\tlast\n";
        assertEquals("a\ndup\ndup2\n", select("bb\nbb\n", rows));
        assertEquals("a\ndup\n", select("bb\n", rows));
        assertEquals("a\nfirst\ndup\nlast\n", select("aa\nbb\ncc\n", rows));
    }

    @Test
    public void nothingWantedWritesOnlyTheHeader() throws IOException {
        assertEquals("a\n", select("", "real_hash\ta\n01\tx\n"));
    }

    @Test
    public void escapingIsPreservedByteForByte() throws IOException {
        // COPY text format: a tab inside a value is \t, a newline \n, a backslash \\ -- none of
        // those may be altered, and the first real tab separates the key.
        String rows = "real_hash\tcol\n"
                + "k1\ta\\tb\\nc\\\\d\tsecond\n"
                + "k2\tplain\n";
        assertEquals("col\na\\tb\\nc\\\\d\tsecond\n", select("k1\n", rows));
        // non-ASCII bytes pass through when read as ISO-8859-1
        String latin = "real_hash\tc\nk\téÿ\n";
        assertEquals("c\néÿ\n", select("k\n", latin));
    }

    @Test
    public void digestStreamMatchesMd5OfTheLinesWithoutNewlines() throws Exception {
        byte[] data = "aaa\nbbb\nccc\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        java.io.ByteArrayOutputStream sink = new java.io.ByteArrayOutputStream();
        DigestCountingStream d = new DigestCountingStream(sink);
        d.write(data, 0, 5);          // split a line across writes
        d.write(data, 5, data.length - 5);
        d.write('\n');
        d.flush();
        assertEquals(4, d.lines());
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
        byte[] want = md.digest("aaabbbccc".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        StringBuilder hex = new StringBuilder();
        for (byte b : want) {
            hex.append(String.format("%02x", b));
        }
        assertEquals(hex.toString(), d.hexDigest());
        assertEquals("an empty file has the empty hash", "", new DigestCountingStream(new java.io.ByteArrayOutputStream()).hexDigest());
    }
}
