package org.zfin.db.snapshot;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.QuoteMode;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyManager;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One CSV row per table (row count, content hash, real hash), optionally with each
 * table's sorted per-row hashes and rows. Layout under the output directory:
 * <pre>
 * summary.csv
 * hashes/&lt;schema&gt;.&lt;table&gt;.md5        sorted per-row hashes
 * hashes/&lt;schema&gt;.&lt;table&gt;.real.md5   same over the meaningful columns (tables with churn columns only)
 * rows/&lt;schema&gt;.&lt;table&gt;.rows.tsv      header, then real hash + every column, COPY text format
 * </pre>
 * The hashing and sorting happen in Postgres; the rows come back through COPY ... TO
 * STDOUT straight into files, so nothing a table-size is held in the JVM.
 * content_hash is md5 of the per-row hashes concatenated in hash (C) order.
 */
public class SnapshotRunner {
    public static final String SUMMARY = "summary.csv";
    public static final String HASHES = "hashes";
    public static final String ROWS = "rows";
    /** How both tools write CSV: comma, quote only when needed, "\n" line ends (Commons CSV defaults to "\r\n"). */
    static final CSVFormat CSV_FORMAT = CSVFormat.DEFAULT.builder()
            .setQuoteMode(QuoteMode.MINIMAL)
            .setRecordSeparator("\n")
            .get();

    public static final String SUMMARY_HEADER = "schema_name,table_name,row_count,content_hash,excluded_cols,real_hash";
    static final Pattern TABLE_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*\\.[A-Za-z_][A-Za-z0-9_]*$");

    public static class Options {
        public Path outdir;
        public List<String> tables = new ArrayList<>();
        public List<String> schemas = new ArrayList<>();
        public Pattern exclude;
        public boolean hashes;
        public boolean rows;
        public boolean force;
        public Path registry;

        /** Build from parsed flags (and their env fallbacks). Throws UsageException. */
        public static Options from(CliArgs a) {
            Options o = new Options();
            String outdir = a.get("outdir");
            if (outdir == null) {
                throw new UsageException("--outdir is required (there is no default output location)");
            }
            o.outdir = Path.of(outdir);
            o.tables = CliArgs.splitList(a.get("tables"));
            for (String t : o.tables) {
                if (!TABLE_NAME.matcher(t).matches()) {
                    throw new UsageException("--tables: not a schema.table name: " + t);
                }
            }
            o.schemas = CliArgs.splitList(a.get("schemas"));
            String ex = a.get("exclude");
            if (ex != null) {
                try {
                    o.exclude = Pattern.compile(ex);
                } catch (java.util.regex.PatternSyntaxException e) {
                    throw new UsageException("--exclude: bad regex: " + e.getMessage());
                }
            }
            o.rows = a.has("with-rows");
            o.hashes = a.has("with-hashes") || o.rows;   // rows are keyed by hash
            o.force = a.has("force");
            String reg = a.get("registry");
            o.registry = reg == null ? null : Path.of(reg);
            return o;
        }
    }

    private static final class TableRef {
        final String schema;
        final String table;
        final long oid;

        TableRef(String schema, String table, long oid) {
            this.schema = schema;
            this.table = table;
            this.oid = oid;
        }

        String fqn() {
            return schema + "." + table;
        }

        String quoted() {
            return ident(schema) + "." + ident(table);
        }
    }

    static String ident(String s) {
        return '"' + s.replace("\"", "\"\"") + '"';
    }

    /** ';'-separated column names -> a quoted ROW(...) expression. */
    static String rowExpr(List<String> cols) {
        StringBuilder sb = new StringBuilder("ROW(");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ident(cols.get(i)));
        }
        return sb.append(')').toString();
    }

    private final Connection conn;
    private final Options opt;
    private final PrintStream out;

    public SnapshotRunner(Connection conn, Options opt, PrintStream out) {
        this.conn = conn;
        this.opt = opt;
        this.out = out;
    }

    public void run() throws IOException, SQLException {
        Path summary = opt.outdir.resolve(SUMMARY);
        if (Files.exists(summary)) {
            if (!opt.force) {
                throw new UsageException(summary + " already exists; use --force to replace that snapshot");
            }
            clearOldFiles();
        }
        Files.createDirectories(opt.outdir);
        if (opt.hashes) {
            Files.createDirectories(opt.outdir.resolve(HASHES));
        }
        if (opt.rows) {
            Files.createDirectories(opt.outdir.resolve(ROWS));
        }

        List<TableRef> tables = listTables();
        for (String t : opt.tables) {
            if (tables.stream().noneMatch(r -> r.fqn().equals(t))) {
                throw new UsageException("--tables: no such table: " + t);
            }
        }
        ChurnRules rules = ChurnColumns.loadRegistry(opt.registry);
        Map<String, ChurnRules.TableColumns> cols = ChurnColumns.resolve(conn, opt.schemas, opt.tables, rules);

        out.println("Snapshotting " + tables.size() + " tables to " + opt.outdir);
        Path tmp = opt.outdir.resolve(SUMMARY + ".tmp");
        try (CSVPrinter printer = new CSVPrinter(Files.newBufferedWriter(tmp, StandardCharsets.UTF_8), CSV_FORMAT)) {
            printer.printRecord((Object[]) SUMMARY_HEADER.split(","));
            for (TableRef t : tables) {
                if (opt.exclude != null && opt.exclude.matcher(t.fqn()).find()) {
                    out.println("skip   " + t.fqn());
                    continue;
                }
                ChurnRules.TableColumns tc = cols.get(t.fqn());
                List<String> excluded = tc == null ? List.of() : tc.excluded;
                List<String> meaningful = tc == null ? List.of() : tc.meaningful;
                String[] r = snapshot(t, excluded, meaningful);
                out.println("snap   " + t.fqn() + "  (rows=" + r[0] + ")");
                printer.printRecord(t.schema, t.table, r[0], r[1], String.join(";", excluded), r[2]);
            }
        }
        Files.move(tmp, summary, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        out.println("done. " + tables.size() + " tables in " + summary);
    }

    /** --force: remove the previous snapshot's files so none are left over to mislead a comparison. */
    private void clearOldFiles() throws IOException {
        for (String sub : new String[]{HASHES, ROWS}) {
            Path d = opt.outdir.resolve(sub);
            if (Files.isDirectory(d)) {
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(d)) {
                    for (Path p : ds) {
                        String n = p.getFileName().toString();
                        if (n.endsWith(".md5") || n.endsWith(".rows.tsv")) {
                            Files.delete(p);
                        }
                    }
                }
            }
        }
    }

    private List<TableRef> listTables() throws SQLException {
        String sql = "SELECT n.nspname, c.relname, c.oid FROM pg_class c\n"
                + "JOIN pg_namespace n ON n.oid = c.relnamespace\n"
                + "WHERE c.relkind = 'r'\n"
                + ChurnColumns.SchemaFilter.sql(opt.schemas)
                + (opt.tables.isEmpty() ? "" : "  AND n.nspname || '.' || c.relname = ANY (?)\n")
                + "ORDER BY 1, 2";
        List<TableRef> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int i = 1;
            if (!opt.schemas.isEmpty()) {
                ps.setArray(i++, conn.createArrayOf("text", opt.schemas.toArray()));
            }
            if (!opt.tables.isEmpty()) {
                ps.setArray(i, conn.createArrayOf("text", opt.tables.toArray()));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new TableRef(rs.getString(1), rs.getString(2), rs.getLong(3)));
                }
            }
        }
        return out;
    }

    /** @return {row_count, content_hash, real_hash} */
    private String[] snapshot(TableRef t, List<String> excluded, List<String> meaningful) throws IOException, SQLException {
        String realExpr = excluded.isEmpty() ? null : "md5(" + rowExpr(meaningful) + "::text)";
        String q = t.quoted();
        if (!opt.hashes) {
            // count + content hash in one pass, hashing and ordering inside Postgres.
            String sql = "SELECT count(*), coalesce(md5(string_agg(h, '' ORDER BY h COLLATE \"C\")), ''),\n"
                    + "       coalesce(md5(string_agg(r, '' ORDER BY r COLLATE \"C\")), '')\n"
                    + "FROM (SELECT md5(snap_row::text) AS h, " + (realExpr == null ? "NULL::text" : realExpr) + " AS r FROM " + q + " snap_row) s";
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                String hash = rs.getString(2);
                return new String[]{String.valueOf(rs.getLong(1)), hash, realExpr == null ? hash : rs.getString(3)};
            }
        }
        CopyManager cm = ((PGConnection) conn.unwrap(PGConnection.class)).getCopyAPI();
        Path hashes = opt.outdir.resolve(HASHES);
        long count;
        String hash;
        DigestCountingStream ds;
        try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(hashes.resolve(t.fqn() + ".md5")), 1 << 16)) {
            ds = new DigestCountingStream(os);
            cm.copyOut("COPY (SELECT md5(snap_row::text) FROM " + q + " snap_row ORDER BY md5(snap_row::text) COLLATE \"C\") TO STDOUT", ds);
            ds.flush();
        }
        count = ds.lines();
        hash = ds.hexDigest();
        String realHash = hash;
        if (realExpr != null) {
            DigestCountingStream rd;
            try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(hashes.resolve(t.fqn() + ".real.md5")), 1 << 16)) {
                rd = new DigestCountingStream(os);
                cm.copyOut("COPY (SELECT " + realExpr + " FROM " + q + " ORDER BY " + realExpr + " COLLATE \"C\") TO STDOUT", rd);
                rd.flush();
            }
            realHash = count == 0 ? "" : rd.hexDigest();
        }
        if (opt.rows) {
            String key = realExpr != null ? realExpr : "md5(snap_row::text)";
            String header;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT 'real_hash' || string_agg(E'\\t' || attname, '' ORDER BY attnum)"
                         + " FROM pg_attribute WHERE attrelid = " + t.oid + " AND attnum > 0 AND NOT attisdropped")) {
                rs.next();
                header = rs.getString(1);
            }
            try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(opt.outdir.resolve(ROWS).resolve(t.fqn() + ".rows.tsv")), 1 << 16)) {
                os.write(((header == null ? "" : header) + "\n").getBytes(StandardCharsets.UTF_8));
                cm.copyOut("COPY (SELECT " + key + ", snap_row.* FROM " + q + " snap_row ORDER BY " + key + " COLLATE \"C\") TO STDOUT", os);
            }
        }
        return new String[]{String.valueOf(count), hash, realHash};
    }
}
