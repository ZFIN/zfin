package org.zfin.db.snapshot;

import java.io.PrintStream;
import java.sql.Connection;
import java.util.Map;

/** Entry point of {@code snapshot-table-summary}. */
public final class SnapshotTableSummaryCli {
    private SnapshotTableSummaryCli() {
    }

    static final String USAGE = String.join("\n",
            "usage: snapshot-table-summary --outdir DIR [options]",
            "",
            "Snapshot every table's row count and content hash. Writes under DIR:",
            "  summary.csv, hashes/<schema>.<table>.md5 (with --with-hashes or --with-rows),",
            "  rows/<schema>.<table>.rows.tsv (with --with-rows)",
            "",
            "  --outdir DIR       where to write (required; created with parents)       [OUTDIR]",
            "  --tables a.b,c.d   only these schema.table names                         [TABLES]",
            "  --schemas s1,s2    only these schemas (default: all user schemas)        [SCHEMAS]",
            "  --exclude REGEX    skip tables whose schema.table matches                [EXCLUDE]",
            "  --with-hashes      also write sorted per-row hashes",
            "  --with-rows        also write every table's rows (implies --with-hashes) [ROWS=1]",
            "  --force            replace an existing snapshot in DIR",
            "  --registry FILE    churn column rules (default: the bundled churn_columns.tsv) [REGISTRY]",
            "  --db NAME          database (default: the stack's own, from zfin.properties) [DBNAME]",
            "  --host HOST        database host                                         [PGHOST]",
            "  --user USER        database user                                         [PGUSER]",
            "  --jdbc-url URL     full JDBC URL instead of zfin.properties",
            "A flag wins over its environment variable (shown in brackets). PGPASSWORD is used if set.");

    static CliArgs.Spec spec() {
        return new CliArgs.Spec()
                .value("outdir", "OUTDIR").value("tables", "TABLES").value("schemas", "SCHEMAS")
                .value("exclude", "EXCLUDE").bool("with-hashes", null).bool("with-rows", "ROWS")
                .bool("force", null).value("registry", "REGISTRY").value("db", "DBNAME")
                .value("host", "PGHOST").value("user", "PGUSER").value("jdbc-url", null)
                .bool("help", null);
    }

    /** @return exit code: 0 ok, 1 failure, 2 usage error */
    public static int run(String[] argv, Map<String, String> env, PrintStream out, PrintStream err) {
        try {
            CliArgs a = CliArgs.parse(spec(), argv, env);
            if (a.has("help")) {
                out.println(USAGE);
                return 0;
            }
            SnapshotRunner.Options o = SnapshotRunner.Options.from(a);
            try (Connection c = SnapshotDb.connect(a, env)) {
                new SnapshotRunner(c, o, out).run();
            }
            return 0;
        } catch (UsageException e) {
            err.println("snapshot-table-summary: " + e.getMessage());
            err.println("(--help shows usage)");
            return 2;
        } catch (Exception e) {
            err.println("snapshot-table-summary: " + e);
            return 1;
        }
    }

    public static void main(String[] args) {
        System.exit(run(args, System.getenv(), System.out, System.err));
    }
}
