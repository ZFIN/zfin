package org.zfin.db.snapshot;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Compares two snapshot directories (from {@link SnapshotRunner}) into a per-table
 * report, {@code comparison.csv}. Row status: added / removed (table on one side only),
 * changed (row count or content hash differs), unchanged.
 * <p>
 * When both snapshots have {@code hashes/}, the report has exact raw and real
 * rows_added / rows_removed (multiset difference of the sorted per-row hash files,
 * streamed). Real churn leaves out the churn columns; it is blank when the two sides
 * left out different columns. When both also have {@code rows/}, the rows behind each
 * real change are written to {@code <out>/rows/<schema>.<table>.added.tsv} (only in
 * after) and {@code .removed.tsv} (only in before), every column, COPY text format.
 */
public class CompareRunner {
    public static final String COMPARISON = "comparison.csv";
    static final String CHURN_HEADER = "schema_name,table_name,before_count,after_count,delta,rows_added,rows_removed,"
            + "real_rows_added,real_rows_removed,excluded_cols,status";
    static final String COUNTS_HEADER = "schema_name,table_name,before_count,after_count,delta,real_status,excluded_cols,status";

    /** One line of summary.csv. */
    static final class Snap {
        String schema;
        String table;
        long count;
        String contentHash;
        String excluded = "";
        String realHash = "";
        boolean hasReal;
    }

    /** One table's comparison. Counts are null where unknown (blank in the CSV). */
    static final class Row {
        String schema, table;
        Long before, after;
        long delta;
        String realStatus;   // changed | unchanged | n/a
        String excluded;
        String status;       // added | removed | changed | unchanged
        Long rowsAdded, rowsRemoved, realAdded, realRemoved;

        long total() {
            if (realAdded != null) {
                return realAdded + (realRemoved == null ? 0 : realRemoved);
            }
            return (rowsAdded == null ? 0 : rowsAdded) + (rowsRemoved == null ? 0 : rowsRemoved);
        }
    }

    private final Path before;
    private final Path after;
    private final Path outDir;
    private final boolean writeRows;
    private final PrintStream out;

    public CompareRunner(Path before, Path after, Path outDir, boolean writeRows, PrintStream out) {
        this.before = before;
        this.after = after;
        this.outDir = outDir;
        this.writeRows = writeRows;
        this.out = out;
    }

    static Map<String, Snap> readSummary(Path dir) throws IOException {
        Path f = dir.resolve(SnapshotRunner.SUMMARY);
        if (!Files.isRegularFile(f)) {
            throw new UsageException("not a snapshot directory (no " + SnapshotRunner.SUMMARY + "): " + dir);
        }
        Map<String, Snap> m = new TreeMap<>(CompareRunner::compareNames);
        CSVFormat in = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
        try (CSVParser p = in.parse(Files.newBufferedReader(f, StandardCharsets.UTF_8))) {
            boolean hasReal = p.getHeaderMap().containsKey("real_hash");
            for (CSVRecord c : p) {
                Snap s = new Snap();
                s.schema = c.get("schema_name");
                s.table = c.get("table_name");
                s.count = Long.parseLong(c.get("row_count"));
                s.contentHash = c.get("content_hash");
                s.hasReal = hasReal;
                if (hasReal) {
                    s.excluded = c.get("excluded_cols");
                    s.realHash = c.get("real_hash");
                }
                m.put(s.schema + "." + s.table, s);
            }
        }
        return m;
    }

    private static int compareNames(String a, String b) {
        return a.compareTo(b);
    }

    public void run() throws IOException {
        Map<String, Snap> bs = readSummary(before);
        Map<String, Snap> as = readSummary(after);
        boolean churn = Files.isDirectory(before.resolve(SnapshotRunner.HASHES))
                && Files.isDirectory(after.resolve(SnapshotRunner.HASHES));
        boolean rowsPossible = writeRows && churn && Files.isDirectory(before.resolve(SnapshotRunner.ROWS))
                && Files.isDirectory(after.resolve(SnapshotRunner.ROWS));
        Files.createDirectories(outDir);
        Path rowsOut = outDir.resolve(SnapshotRunner.ROWS);

        TreeMap<String, Snap> keys = new TreeMap<>(CompareRunner::compareNames);
        keys.putAll(bs);
        keys.putAll(as);
        // (schema, table) order, as the SQL ORDER BY gave
        List<Row> rows = new ArrayList<>();
        for (String k : keys.keySet()) {
            Snap b = bs.get(k);
            Snap a = as.get(k);
            Snap any = a != null ? a : b;
            Row r = new Row();
            r.schema = any.schema;
            r.table = any.table;
            r.before = b == null ? null : b.count;
            r.after = a == null ? null : a.count;
            r.delta = (a == null ? 0 : a.count) - (b == null ? 0 : b.count);
            r.excluded = a != null ? a.excluded : b.excluded;
            if (b == null || a == null) {
                r.realStatus = "changed";
            } else if (!(b.hasReal && a.hasReal) || !b.excluded.equals(a.excluded)) {
                r.realStatus = "n/a";
            } else {
                r.realStatus = b.realHash.equals(a.realHash) ? "unchanged" : "changed";
            }
            r.status = b == null ? "added" : a == null ? "removed" : !b.contentHash.equals(a.contentHash) ? "changed" : "unchanged";
            if (churn) {
                fillChurn(r);
                if (rowsPossible && !r.status.equals("unchanged") && r.realStatus.equals("changed")) {
                    writeChangedRows(r, rowsOut);
                }
            }
            rows.add(r);
        }

        List<Row> sorted = new ArrayList<>(rows);
        if (churn) {
            sorted.sort(Comparator.comparingLong(Row::total).reversed());   // stable: ties stay in name order
        } else {
            sorted.sort(Comparator.<Row>comparingInt(r -> r.status.equals("unchanged") ? 0 : 1).reversed()
                    .thenComparing(Comparator.comparingLong((Row r) -> Math.abs(r.delta)).reversed()));
        }
        Path csv = outDir.resolve(COMPARISON);
        try (CSVPrinter w = new CSVPrinter(Files.newBufferedWriter(csv, StandardCharsets.UTF_8), SnapshotRunner.CSV_FORMAT)) {
            w.printRecord((Object[]) (churn ? CHURN_HEADER : COUNTS_HEADER).split(","));
            for (Row r : sorted) {
                if (churn) {
                    w.printRecord(r.schema, r.table, r.before, r.after, r.delta, r.rowsAdded, r.rowsRemoved,
                            r.realAdded, r.realRemoved, r.excluded, r.status);
                } else {
                    w.printRecord(r.schema, r.table, r.before, r.after, r.delta, r.realStatus, r.excluded, r.status);
                }
            }
        }
        summarize(sorted, churn, csv, rowsPossible, rowsOut);
    }

    private static Reader open(Path p) throws IOException {
        if (!Files.isRegularFile(p)) {
            return new StringReader("");
        }
        return Files.newBufferedReader(p, StandardCharsets.ISO_8859_1);
    }

    private long[] diff(String fqn, String ext) throws IOException {
        Path bf = before.resolve(SnapshotRunner.HASHES).resolve(fqn + "." + ext);
        Path af = after.resolve(SnapshotRunner.HASHES).resolve(fqn + "." + ext);
        return SortedMerge.countDifferences(open(bf), open(af));
    }

    private boolean bothExist(String fqn, String ext) {
        return Files.isRegularFile(before.resolve(SnapshotRunner.HASHES).resolve(fqn + "." + ext))
                && Files.isRegularFile(after.resolve(SnapshotRunner.HASHES).resolve(fqn + "." + ext));
    }

    private void fillChurn(Row r) throws IOException {
        String fqn = r.schema + "." + r.table;
        boolean noExcl = r.excluded == null || r.excluded.isEmpty();
        switch (r.status) {
            case "changed": {
                if (bothExist(fqn, "md5")) {
                    long[] d = diff(fqn, "md5");
                    r.rowsAdded = d[0];
                    r.rowsRemoved = d[1];
                }
                if (r.realStatus.equals("unchanged")) {
                    r.realAdded = 0L;
                    r.realRemoved = 0L;
                } else if (r.realStatus.equals("changed") && noExcl) {
                    r.realAdded = r.rowsAdded;
                    r.realRemoved = r.rowsRemoved;
                } else if (r.realStatus.equals("changed") && bothExist(fqn, "real.md5")) {
                    long[] d = diff(fqn, "real.md5");
                    r.realAdded = d[0];
                    r.realRemoved = d[1];
                }
                break;
            }
            case "added":
                r.rowsAdded = r.after == null ? 0 : r.after;
                r.rowsRemoved = 0L;
                r.realAdded = r.rowsAdded;
                r.realRemoved = 0L;
                break;
            case "removed":
                r.rowsAdded = 0L;
                r.rowsRemoved = r.before == null ? 0 : r.before;
                r.realAdded = 0L;
                r.realRemoved = r.rowsRemoved;
                break;
            default:
                r.rowsAdded = 0L;
                r.rowsRemoved = 0L;
                r.realAdded = 0L;
                r.realRemoved = 0L;
        }
    }

    /** Rows whose real hash is on one side only. A table on one side only counts the other side as empty. */
    private void writeChangedRows(Row r, Path rowsOut) throws IOException {
        String fqn = r.schema + "." + r.table;
        String ext = (r.excluded == null || r.excluded.isEmpty()) ? "md5" : "real.md5";
        Path bh = before.resolve(SnapshotRunner.HASHES).resolve(fqn + "." + ext);
        Path ah = after.resolve(SnapshotRunner.HASHES).resolve(fqn + "." + ext);
        Path brows = before.resolve(SnapshotRunner.ROWS).resolve(fqn + ".rows.tsv");
        Path arows = after.resolve(SnapshotRunner.ROWS).resolve(fqn + ".rows.tsv");
        if (!Files.isRegularFile(brows) && !Files.isRegularFile(arows)) {
            return;
        }
        selectInto(ah, bh, arows, rowsOut.resolve(fqn + ".added.tsv"));
        selectInto(bh, ah, brows, rowsOut.resolve(fqn + ".removed.tsv"));
    }

    /** Rows of {@code rows} whose key is in {@code mine} more often than in {@code theirs}; no file if none. */
    private void selectInto(Path mine, Path theirs, Path rows, Path target) throws IOException {
        if (!Files.isRegularFile(rows)) {
            return;
        }
        try (SortedMerge.Surplus wanted = new SortedMerge.Surplus(open(mine), open(theirs))) {
            if (!wanted.hasNext()) {
                return;
            }
            Files.createDirectories(target.getParent());
            try (BufferedWriter w = Files.newBufferedWriter(target, StandardCharsets.ISO_8859_1);
                 Reader in = open(rows)) {
                SortedMerge.selectRows(wanted, in, w);
            }
        }
    }

    private void summarize(List<Row> rows, boolean churn, Path csv, boolean rowsPossible, Path rowsOut) throws IOException {
        out.println();
        out.println("=== Totals by status ===");
        Map<String, long[]> byStatus = new TreeMap<>();
        for (Row r : rows) {
            long[] t = byStatus.computeIfAbsent(r.status, k -> new long[2]);
            t[0]++;
            t[1] += r.delta;
        }
        byStatus.forEach((s, t) -> out.printf("  %-10s %5d tables   net_row_delta %+d%n", s, t[0], t[1]));
        out.println();
        int n = 0;
        if (churn) {
            out.println("=== Top 40 real row churn (raw where real is n/a), changed/added/removed only ===");
            out.printf("  %-52s %11s %11s %11s %11s %9s  %s%n", "table", "real_added", "real_removed", "raw_added", "raw_removed", "delta", "status");
            for (Row r : rows) {
                if (!r.status.equals("unchanged") && ++n <= 40) {
                    out.printf("  %-52s %11s %11s %11s %11s %+9d  %s%n", r.schema + "." + r.table,
                            r.realAdded == null ? "n/a" : r.realAdded, r.realRemoved == null ? "n/a" : r.realRemoved,
                            r.rowsAdded == null ? "" : r.rowsAdded, r.rowsRemoved == null ? "" : r.rowsRemoved, r.delta, r.status);
                }
            }
        } else {
            out.println("=== Top 40 changed / added / removed tables (by |delta|) ===");
            out.printf("  %-52s %12s %12s %9s  %-9s  %s%n", "table", "before", "after", "delta", "real", "status");
            for (Row r : rows) {
                if (!r.status.equals("unchanged") && ++n <= 40) {
                    out.printf("  %-52s %12s %12s %+9d  %-9s  %s%n", r.schema + "." + r.table,
                            r.before == null ? "" : r.before, r.after == null ? "" : r.after, r.delta, r.realStatus, r.status);
                }
            }
        }
        out.println();
        out.println("wrote comparison CSV: " + csv);
        if (churn) {
            out.println("(with exact raw + real rows_added / rows_removed churn columns)");
        }
        if (rowsPossible) {
            long tables = 0;
            if (Files.isDirectory(rowsOut)) {
                try (var s = Files.list(rowsOut)) {
                    tables = s.map(p -> p.getFileName().toString().replaceAll("\\.(added|removed)\\.tsv$", "")).distinct().count();
                }
            }
            out.println("wrote changed rows for " + tables + " table(s) to: " + rowsOut);
        }
    }
}
