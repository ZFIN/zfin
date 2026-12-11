package org.zfin.db.snapshot;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Map;

/** Entry point of {@code compare-table-summaries}. Needs no database. */
public final class CompareTableSummariesCli {
    private CompareTableSummariesCli() {
    }

    static final String USAGE = String.join("\n",
            "usage: compare-table-summaries --before DIR --after DIR --out DIR [--no-rows]",
            "",
            "Compare two snapshots made by snapshot-table-summary. Writes under --out:",
            "  comparison.csv, and (when both snapshots have rows/) rows/<schema>.<table>.added.tsv",
            "  and .removed.tsv for each table whose meaningful content changed.",
            "  --before DIR   the snapshot directory before the change (required)",
            "  --after DIR    the snapshot directory after the change (required)",
            "  --out DIR      where to write the report (required; created with parents)",
            "  --no-rows      do not write the changed-row files");

    static CliArgs.Spec spec() {
        return new CliArgs.Spec().value("before", null).value("after", null).value("out", null)
                .bool("no-rows", null).bool("help", null);
    }

    public static int run(String[] argv, Map<String, String> env, PrintStream out, PrintStream err) {
        try {
            CliArgs a = CliArgs.parse(spec(), argv, env);
            if (a.has("help")) {
                out.println(USAGE);
                return 0;
            }
            for (String req : new String[]{"before", "after", "out"}) {
                if (a.get(req) == null) {
                    throw new UsageException("--" + req + " is required");
                }
            }
            new CompareRunner(Path.of(a.get("before")), Path.of(a.get("after")), Path.of(a.get("out")),
                    !a.has("no-rows"), out).run();
            return 0;
        } catch (UsageException e) {
            err.println("compare-table-summaries: " + e.getMessage());
            err.println("(--help shows usage)");
            return 2;
        } catch (Exception e) {
            err.println("compare-table-summaries: " + e);
            return 1;
        }
    }

    public static void main(String[] args) {
        System.exit(run(args, System.getenv(), System.out, System.err));
    }
}
