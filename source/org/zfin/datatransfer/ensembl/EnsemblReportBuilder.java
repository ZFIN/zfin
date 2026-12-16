package org.zfin.datatransfer.ensembl;

import org.zfin.properties.ZfinPropertiesEnum;
import org.zfin.report.Report;
import org.zfin.report.ReportNode;
import org.zfin.report.ReportTable;

import java.util.*;

/**
 * The Ensembl load report as a {@link Report} for the shared HTML viewer ({@code report-template.html}, written by
 * {@link org.zfin.report.ReportWriter}), the same viewer the NCBI, GAF/GOA, GFF and UniProt loads use.
 *
 * <p>Layout: the root has the run information (the dry-run marker, the cap, the publications), the release check and, when an
 * assembly was aborted or skipped, a node for each of those. Below it, one node per assembly with its summary numbers, a table
 * of outcome counts, and one child node per outcome with {@link EnsemblLoadReport#explain(String)} as its text and every row
 * (the viewer shows 200 and a "show more" button, and filters, sorts and downloads CSV).
 */
final class EnsemblReportBuilder {

    private static final String SCHEMA_ROWS = "rows", SCHEMA_COUNT = "outcomeCount";
    private static final String CAT_ADDED = "ADDED", CAT_REMOVED = "REMOVED", CAT_NOT_LOADED = "NOT_LOADED", CAT_CHECK = "CHECK",
            CAT_ERROR = "ERROR", CAT_INFO = "INFO";

    private EnsemblReportBuilder() {
    }

    static Report build(EnsemblLoadReport.RunInfo info, List<EnsemblLoadReport.AssemblyRun> runs, String summary) {
        Report report = new Report()
                .meta(new Report.Meta().title("Ensembl load report" + (info.dryRun() ? " (dry run)" : ""))
                        .createdAt(System.currentTimeMillis()).schemaVersion("1"))
                .definitions(definitions());
        String[] sections = splitSummary(summary);
        ReportNode root = new ReportNode().id("_root").title("Ensembl load")
                .body(Report.Body.text((info.dryRun() ? "DRY RUN: nothing was written.\n" : "") + sections[0].substring(sections[0].indexOf('\n') + 1).strip()));
        report.root(root);

        List<EnsemblLoadReport.RunAssemblyAbort> aborts = EnsemblLoadReport.aborts(runs);
        List<EnsemblLoadReport.AssemblyRun> skipped = runs.stream().filter(r -> r.status.equals("SKIPPED") || r.status.equals("FAILED")).toList();
        if (!aborts.isEmpty() || !skipped.isEmpty()) {
            ReportNode problems = new ReportNode().id("problems").title("Aborted, skipped or failed assemblies").categoryRef(CAT_ERROR);
            StringBuilder text = new StringBuilder();
            aborts.forEach(a -> text.append("ABORTED: ").append(a.text()).append('\n'));
            skipped.forEach(r -> text.append(r.status).append(": ").append(r.assembly).append(" ").append(r.note).append('\n'));
            problems.body(Report.Body.text(text.toString().strip()));
            root.addChild(problems);
        }
        int index = 0;
        for (EnsemblLoadReport.AssemblyRun run : runs) {
            String assembly = run.assembly;
            ReportNode node = new ReportNode().id("asm-" + assembly).title(assembly + " (release " + run.release + "): " + run.status)
                    .categoryRef(run.status.equals("LOADED") || run.status.equals("DRY_RUN") ? CAT_INFO : CAT_ERROR)
                    .body(Report.Body.text(index + 1 < sections.length ? sections[index + 1].strip() : run.note));
            index++;
            Map<String, List<EnsemblReportRow>> byOutcome = new TreeMap<>();
            for (EnsemblReportRow r : run.rows) {
                byOutcome.computeIfAbsent(r.section() + " " + r.outcome(), k -> new ArrayList<>()).add(r);
            }
            ReportTable counts = new ReportTable().schemaRef(SCHEMA_COUNT).title("Outcomes of " + assembly);
            byOutcome.forEach((key, rows) -> counts.addRow("outcome", key, "count", rows.size()));
            if (!byOutcome.isEmpty()) {
                node.addTable(counts);
            }
            for (Map.Entry<String, List<EnsemblReportRow>> o : byOutcome.entrySet()) {
                node.addChild(outcomeNode(assembly, o.getKey(), o.getValue()));
            }
            root.addChild(node);
        }
        return report;
    }

    /** The report's text, cut at its "== assembly" lines: [header, first assembly, second assembly, ...]. */
    static String[] splitSummary(String summary) {
        return summary.split("\n== ", -1);
    }

    private static ReportNode outcomeNode(String assembly, String key, List<EnsemblReportRow> rows) {
        String outcome = key.substring(key.indexOf(' ') + 1);
        ReportNode n = new ReportNode().id(assembly + "-" + key.replace(' ', '-')).title(key).count(rows.size())
                .categoryRef(category(outcome))
                .body(Report.Body.text(EnsemblLoadReport.explain(key)));
        ReportTable t = new ReportTable().schemaRef(SCHEMA_ROWS).title(assembly + " " + key);
        for (EnsemblReportRow r : rows) {
            String zdb = r.zdbId() == null ? "" : r.zdbId();
            String detail = r.detail() == null ? "" : r.detail();
            if (zdb.contains(" ")) {   // several genes: the first one links, all are named in the detail
                detail = "genes " + zdb + "; " + detail;
                zdb = zdb.substring(0, zdb.indexOf(' '));
            }
            t.addRow("gene", zdb, "symbol", r.symbol() == null ? "" : r.symbol(), "ensdarg", r.ensdarg() == null ? "" : r.ensdarg(),
                    "ensdart", r.ensdart() == null ? "" : r.ensdart(), "detail", detail);
        }
        return n.addTable(t);
    }

    static String category(String outcome) {
        if (outcome.startsWith("REMOVED_") || outcome.startsWith("TRANSCRIPT_DELETED_") || outcome.equals("LOAD_ATTRIBUTION_REMOVED")) {
            return CAT_REMOVED;
        }
        return switch (outcome) {
            case "LOADED_NEW", "LOADED_Z11_BRIDGE", "TRANSCRIPT_ADDED", "TRANSCRIPT_ASSEMBLY_OR_ATTRIBUTION_ADDED" -> CAT_ADDED;
            case "XREF_CONFLICT", "UNIPROT_CONFLICT", "TYPE_MISMATCH", "UNMAPPED_GENE_BIOTYPE", "BLOCKED_BY_MANUAL_LINK", "ONE_TO_N",
                 "N_TO_ONE", "N_TO_M", "GENE_NOT_LOADED", "NAME_TAKEN", "UNMAPPED_BIOTYPE", "NO_GENE" -> CAT_NOT_LOADED;
            case "MANUAL_LINK_DISAGREES", "MANUAL_LINK_UNCONFIRMED", "TYPE_WARNING", "TRANSCRIPT_CURATED_NOT_DELETED", "Z11_BRIDGE_CONFLICT" -> CAT_CHECK;
            default -> CAT_INFO;
        };
    }

    /** The load result page (root only), on this site's host when the properties know it. */
    static String pageUrlTemplate() {
        String host = "";
        try {
            host = ZfinPropertiesEnum.SECURE_HTTP.value() + ZfinPropertiesEnum.DOMAIN_NAME.value();
        } catch (RuntimeException | ExceptionInInitializerError e) {
            // properties not loaded (a unit test): the path alone
        }
        return host + EnsemblLoadReport.PAGE_PATH + "{value}";
    }

    private static Report.Definitions definitions() {
        return new Report.Definitions()
                .field("gene", Report.FieldDef.link("ZFIN gene (load result page)", pageUrlTemplate()))
                .field("count", Report.FieldDef.number("Count"))
                .tableSchema(SCHEMA_ROWS, new Report.TableSchema()
                        .description("One row per gene or transcript the load decided something about. The ZFIN gene links to its load result page "
                                + "(curators only). Every row is also in ensembl_load_report.csv.")
                        .addColumn(ReportTable.Column.of("gene", "ZFIN gene", "gene"))
                        .addColumn(ReportTable.Column.of("symbol", "Symbol"))
                        .addColumn(ReportTable.Column.of("ensdarg", "ENSDARG"))
                        .addColumn(ReportTable.Column.of("ensdart", "ENSDART"))
                        .addColumn(ReportTable.Column.of("detail", "Detail")))
                .tableSchema(SCHEMA_COUNT, new Report.TableSchema()
                        .addColumn(ReportTable.Column.of("outcome", "Outcome"))
                        .addColumn(ReportTable.Column.of("count", "Count", "count")))
                .category(CAT_ADDED, new Report.CategoryDef().label("Added").icon("➕").order(1).description("Links or transcripts the load added."))
                .category(CAT_REMOVED, new Report.CategoryDef().label("Removed").icon("🗑").order(2).description("Links, attributions or transcripts the load removed."))
                .category(CAT_NOT_LOADED, new Report.CategoryDef().label("Not loaded").icon("⛔").order(3).description("Candidates the load rejected."))
                .category(CAT_CHECK, new Report.CategoryDef().label("Check").icon("⚠️").order(4).description("Left as they were; a curator should look."))
                .category(CAT_ERROR, new Report.CategoryDef().label("Problem").icon("❌").order(5).description("An aborted, skipped or failed assembly."))
                .category(CAT_INFO, new Report.CategoryDef().label("Info").icon("ℹ️").order(6).description("Nothing was changed."));
    }
}
