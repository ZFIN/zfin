package org.zfin.db.snapshot;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.NoSuchElementException;

/**
 * Streaming work on files that Postgres has sorted in byte order (COLLATE "C"). Files
 * are read as ISO-8859-1 so every byte survives and String order is byte order.
 * Nothing is held in memory but the current line of each input.
 * <p>
 * Duplicates are a multiset, as in {@code comm}: a hash present 3 times on one side and
 * once on the other is 2 surplus on the first side.
 */
public final class SortedMerge {
    private SortedMerge() {
    }

    /** Lines of {@code a} left over after pairing off equal lines with {@code b} ({@code comm -23 a b}). */
    public static final class Surplus implements Closeable {
        private final BufferedReader a;
        private final BufferedReader b;
        private String la;
        private String lb;
        private String next;

        public Surplus(Reader a, Reader b) throws IOException {
            this.a = a instanceof BufferedReader ? (BufferedReader) a : new BufferedReader(a);
            this.b = b instanceof BufferedReader ? (BufferedReader) b : new BufferedReader(b);
            la = this.a.readLine();
            lb = this.b.readLine();
            advance();
        }

        private void advance() throws IOException {
            next = null;
            while (la != null) {
                if (lb == null) {
                    next = la;
                    la = a.readLine();
                    return;
                }
                int c = la.compareTo(lb);
                if (c < 0) {
                    next = la;
                    la = a.readLine();
                    return;
                } else if (c > 0) {
                    lb = b.readLine();
                } else {
                    la = a.readLine();
                    lb = b.readLine();
                }
            }
        }

        public boolean hasNext() {
            return next != null;
        }

        public String next() throws IOException {
            if (next == null) {
                throw new NoSuchElementException();
            }
            String r = next;
            advance();
            return r;
        }

        @Override
        public void close() throws IOException {
            a.close();
            b.close();
        }
    }

    /** {added, removed}: lines only in {@code after}, and only in {@code before}, in one pass. */
    public static long[] countDifferences(Reader before, Reader after) throws IOException {
        long added = 0;
        long removed = 0;
        try (BufferedReader b = new BufferedReader(before); BufferedReader a = new BufferedReader(after)) {
            String lb = b.readLine();
            String la = a.readLine();
            while (lb != null || la != null) {
                int c = lb == null ? 1 : la == null ? -1 : lb.compareTo(la);
                if (c < 0) {
                    removed++;
                    lb = b.readLine();
                } else if (c > 0) {
                    added++;
                    la = a.readLine();
                } else {
                    lb = b.readLine();
                    la = a.readLine();
                }
            }
        }
        return new long[]{added, removed};
    }

    /**
     * Copy the rows whose key is wanted. {@code rows} has a header line, then lines
     * {@code key<TAB>rest} sorted by key; {@code wanted} is the sorted keys (repeated for
     * duplicates). A key wanted k times yields the first k rows with that key. The key
     * column is dropped from the output, the header is kept.
     *
     * @return number of data rows written
     */
    public static long selectRows(Surplus wanted, Reader rows, Writer out) throws IOException {
        long n = 0;
        try (BufferedReader in = new BufferedReader(rows)) {
            BufferedWriter w = out instanceof BufferedWriter ? (BufferedWriter) out : new BufferedWriter(out);
            String header = in.readLine();
            if (header == null) {
                return 0;
            }
            writeDroppingKey(w, header);
            String want = wanted.hasNext() ? wanted.next() : null;
            String line;
            while (want != null && (line = in.readLine()) != null) {
                int tab = line.indexOf('\t');
                String key = tab < 0 ? line : line.substring(0, tab);
                int c = key.compareTo(want);
                while (c > 0 && want != null) {   // a wanted key with no row (should not happen): skip it
                    want = wanted.hasNext() ? wanted.next() : null;
                    c = want == null ? -1 : key.compareTo(want);
                }
                if (want != null && c == 0) {
                    writeDroppingKey(w, line);
                    n++;
                    want = wanted.hasNext() ? wanted.next() : null;
                }
            }
            w.flush();
        }
        return n;
    }

    private static void writeDroppingKey(Writer w, String line) throws IOException {
        int tab = line.indexOf('\t');
        w.write(tab < 0 ? "" : line.substring(tab + 1));
        w.write('\n');
    }
}
