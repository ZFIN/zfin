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

    private static final String SCHEMA_ROWS = "rows", SCHEMA_COUNT = "outcomeCount", SCHEMA_BY_GENE = "byGene";
    private static final String CAT_ADDED = "ADDED", CAT_REMOVED = "REMOVED", CAT_NOT_LOADED = "NOT_LOADED", CAT_CHECK = "CHECK",
            CAT_ERROR = "ERROR", CAT_INFO = "INFO", CAT_RUN = "RUN";

    private EnsemblReportBuilder() {
    }

    static Report build(EnsemblLoadReport.RunInfo info, List<EnsemblLoadReport.AssemblyRun> runs, EnsemblOverview overview) {
        Report report = new Report()
                .meta(new Report.Meta().title("Ensembl load report" + (info.dryRun() ? " (dry run)" : ""))
                        .createdAt(System.currentTimeMillis()).schemaVersion("1"))
                .definitions(definitions());
        // the front page: the header, the overview and what needs attention, then the release check
        String header = EnsemblLoadReport.headerText(info, runs);
        ReportNode root = new ReportNode().id("_root").title("Ensembl load")
                .body(Report.Body.text((info.dryRun() ? "DRY RUN: nothing was written.\n" : "")
                        + header.substring(header.indexOf('\n') + 1).strip() + "\n\n" + EnsemblLoadReport.releaseText(info).strip()));
        report.root(root);
        // the By gene table repeats the assemblies' rows: the root counts the assemblies' rows only
        root.count(runs.stream().mapToLong(r -> r.rows.size()).sum());
        if (overview != null) {
            root.addTable(overviewTable(overview));
            overview.inconsistencies().forEach(i -> root.addTable(new ReportTable().title("COUNT MISMATCH").description(i)));
        }
        root.addTable(attentionTable(runs));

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
        for (EnsemblLoadReport.AssemblyRun run : runs) {
            String assembly = run.assembly;
            ReportNode node = new ReportNode().id("asm-" + assembly).title(assembly + " (release " + run.release + "): " + run.status)
                    .categoryRef(run.status.equals("LOADED") || run.status.equals("DRY_RUN") ? CAT_RUN : CAT_ERROR)
                    .body(Report.Body.text(EnsemblLoadReport.assemblyText(run).strip()));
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
        root.addChild(byGeneNode(runs));
        // the inputs, last: what the evidence was and which frozen files were read
        root.addChild(new ReportNode().id("inputs").title("Inputs").categoryRef(CAT_RUN)
                .body(Report.Body.text(EnsemblLoadReport.inputsText(info).strip()
                        + (info.unmappedBiotypes().isEmpty() ? "" : "\n\n" + EnsemblLoadReport.biotypeText(info).strip()))));
        return report;
    }

    /**
     * "By gene": one table with a row per ENSDARG and ZFIN gene the run decided something about, on every assembly, with the
     * evidence. Type a ZDB ID, symbol or ENSDARG in the filter box to see all of a gene's results; ENSDARGs with no gene are in it too.
     */
    static ReportNode byGeneNode(List<EnsemblLoadReport.AssemblyRun> runs) {
        ReportTable t = new ReportTable().schemaRef(SCHEMA_BY_GENE).title("By gene");
        int rows = 0;
        for (EnsemblLoadReport.AssemblyRun run : runs) {
            for (String[] r : run.byGene) {
                Object[] cells = new Object[EnsemblByGene.COLUMNS.length * 2];
                for (int i = 0; i < EnsemblByGene.COLUMNS.length; i++) {
                    cells[2 * i] = EnsemblByGene.COLUMNS[i][0];
                    cells[2 * i + 1] = noBreak(EnsemblByGene.COLUMNS[i][0], r[i]);
                }
                t.addRow(cells);
                rows++;
            }
        }
        return new ReportNode().id("by-gene").title("By gene").count(rows).categoryRef(CAT_RUN)
                .body(Report.Body.text("What the run decided for each gene and ENSDARG, on every assembly (added, removed, kept and rejected), "
                        + "with the evidence behind it: the source and NCBI Gene IDs with the 1:1 / N:1 shape, the Ensembl xref and UniProt state "
                        + "and the ZFIN genes they name, the Ensembl biotype and ZFIN type, build 55. \"Link before this run\" is the link ZFIN had "
                        + "before the run: a removed link shows a link that is gone now, a newly loaded one shows none. Type a ZFIN ID, a symbol or "
                        + "an ENSDARG in the filter box. ENSDARGs with no gene (NO_NCBI_CANDIDATE) are in the table, too. The gene links to its ZFIN page."))
                .addTable(t);
    }

    /**
     * The identifying columns are html cells that do not break inside a word (the viewer lets any cell break anywhere, which in a
     * table this wide cuts ENSDARGs and ZDB IDs to one or two letters per line); the evidence text takes the squeeze instead.
     * Values are escaped. The gene is a link to the ZFIN gene page.
     */
    static String noBreak(String column, String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
        String nowrap = "white-space:nowrap";
        return switch (column) {
            case "gene" -> "<a href=\"" + pageUrlTemplate().replace("{value}", text) + "\" target=\"_blank\" rel=\"noopener\" style=\"" + nowrap + "\">" + text + "</a>";
            case "assembly" -> "<span style=\"" + nowrap + ";display:inline-block;min-width:5.5em\">" + text + "</span>";
            case "symbol" -> "<span style=\"" + nowrap + ";display:inline-block;min-width:4.5em\">" + text + "</span>";
            case "ensdarg", "outcome" -> "<span style=\"" + nowrap + "\">" + text + "</span>";
            default -> value;
        };
    }

    /** Before and after, in the layout of the GAF report's totals (Before, After, Net change, % change) plus Added and Removed. */
    static ReportTable overviewTable(EnsemblOverview overview) {
        ReportTable t = new ReportTable().title("Overview" + (overview.projected() ? " (dry run: After is the projected state)" : ""))
                .description(EnsemblOverview.NOTE)
                .addColumn(ReportTable.Column.of("label", "Metric"))
                .addColumn(ReportTable.Column.of("before", "# Before", "count"))
                .addColumn(ReportTable.Column.of("after", "# " + overview.afterLabel(), "count"))
                .addColumn(ReportTable.Column.of("added", "Added", "count"))
                .addColumn(ReportTable.Column.of("removed", "Removed", "count"))
                .addColumn(ReportTable.Column.of("change", "Net change"))
                .addColumn(ReportTable.Column.of("percent", "% change"));
        for (EnsemblOverview.Row r : overview.rows()) {
            t.addRow("label", r.label(), "before", r.before(), "after", r.after(), "added", r.added(),
                    "removed", r.removed(), "change", r.netText(), "percent", r.percent());
        }
        return t;
    }

    /** Per assembly: candidates not loaded, manual links that disagree, removals against the cap. */
    static ReportTable attentionTable(List<EnsemblLoadReport.AssemblyRun> runs) {
        ReportTable t = new ReportTable().title("Needs attention")
                .description("Per assembly: gene candidates the load did not load, manually added links that NCBI or the xref disagrees with, "
                        + "and the links the run removes as a share of the links the load owns, against the cap (MAX_REMOVALS). "
                        + "Open the assembly in the tree for the rows.")
                .addColumn(ReportTable.Column.of("assembly", "Assembly"))
                .addColumn(ReportTable.Column.of("status", "Status"))
                .addColumn(ReportTable.Column.of("notLoaded", "Candidates not loaded", "count"))
                .addColumn(ReportTable.Column.of("disagree", "Manual links that disagree", "count"))
                .addColumn(ReportTable.Column.of("removals", "Link removals", "count"))
                .addColumn(ReportTable.Column.of("removalPercent", "Removals of owned links (cap)"));
        for (EnsemblLoadReport.AssemblyRun run : runs) {
            if (run.result == null) {
                t.addRow("assembly", run.assembly, "status", run.status, "notLoaded", "", "disagree", "", "removals", "", "removalPercent", "");
                continue;
            }
            long notLoaded = run.result.pairs().stream().filter(p -> NOT_LOADED.contains(p.outcome())).count();
            long disagree = run.result.links().stream().filter(l -> l.outcome() == EnsemblGeneMatcher.LinkOutcome.MANUAL_LINK_DISAGREES).count();
            t.addRow("assembly", run.assembly, "status", run.status, "notLoaded", notLoaded, "disagree", disagree,
                    "removals", run.result.removals().size(),
                    "removalPercent", String.format("%.2f%% of %d (cap %d%%)", run.result.removalPercent(), run.result.ownedLinks(), run.maxRemovals));
        }
        return t;
    }

    private static final Set<EnsemblGeneMatcher.PairOutcome> NOT_LOADED = EnumSet.of(EnsemblGeneMatcher.PairOutcome.ONE_TO_N,
            EnsemblGeneMatcher.PairOutcome.N_TO_ONE, EnsemblGeneMatcher.PairOutcome.N_TO_M, EnsemblGeneMatcher.PairOutcome.XREF_CONFLICT,
            EnsemblGeneMatcher.PairOutcome.UNIPROT_CONFLICT, EnsemblGeneMatcher.PairOutcome.TYPE_MISMATCH,
            EnsemblGeneMatcher.PairOutcome.UNMAPPED_GENE_BIOTYPE, EnsemblGeneMatcher.PairOutcome.BLOCKED_BY_MANUAL_LINK);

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

    /** The ZFIN gene page, on this site's host when the properties know it. */
    static String pageUrlTemplate() {
        String host = "";
        try {
            host = ZfinPropertiesEnum.SECURE_HTTP.value() + ZfinPropertiesEnum.DOMAIN_NAME.value();
        } catch (RuntimeException | ExceptionInInitializerError e) {
            // properties not loaded (a unit test): the path alone
        }
        return host + EnsemblLoadReport.PAGE_PATH + "{value}";
    }

    private static Report.TableSchema byGeneSchema() {
        Report.TableSchema schema = new Report.TableSchema().description("One row per ENSDARG and ZFIN gene the load decided something about.");
        for (String[] c : EnsemblByGene.COLUMNS) {
            boolean html = c[0].equals("gene") || c[0].equals("assembly") || c[0].equals("symbol") || c[0].equals("ensdarg") || c[0].equals("outcome");
            schema.addColumn(html ? ReportTable.Column.of(c[0], c[1], "html") : ReportTable.Column.of(c[0], c[1]));
        }
        return schema;
    }

    private static Report.Definitions definitions() {
        return new Report.Definitions()
                .field("gene", Report.FieldDef.link("ZFIN gene", pageUrlTemplate()))
                .field("count", Report.FieldDef.number("Count"))
                .field("html", Report.FieldDef.html("Text that does not break inside a word"))
                .tableSchema(SCHEMA_ROWS, new Report.TableSchema()
                        .description("One row per gene or transcript the load decided something about. The ZFIN gene links to its ZFIN page. "
                                + "Every row is also in ensembl_load_report.csv.")
                        .addColumn(ReportTable.Column.of("gene", "ZFIN gene", "gene"))
                        .addColumn(ReportTable.Column.of("symbol", "Symbol"))
                        .addColumn(ReportTable.Column.of("ensdarg", "ENSDARG"))
                        .addColumn(ReportTable.Column.of("ensdart", "ENSDART"))
                        .addColumn(ReportTable.Column.of("detail", "Detail")))
                .tableSchema(SCHEMA_BY_GENE, byGeneSchema())
                .tableSchema(SCHEMA_COUNT, new Report.TableSchema()
                        .addColumn(ReportTable.Column.of("outcome", "Outcome"))
                        .addColumn(ReportTable.Column.of("count", "Count", "count")))
                .category(CAT_ADDED, new Report.CategoryDef().label("Added").icon("➕").order(1).description("Links or transcripts the load added."))
                .category(CAT_REMOVED, new Report.CategoryDef().label("Removed").icon("🗑").order(2).description("Links, attributions or transcripts the load removed."))
                .category(CAT_NOT_LOADED, new Report.CategoryDef().label("Not loaded").icon("⛔").order(3).description("Candidates the load rejected."))
                .category(CAT_CHECK, new Report.CategoryDef().label("Check").icon("⚠️").order(4).description("Left as they were; a curator should look."))
                .category(CAT_ERROR, new Report.CategoryDef().label("Problem").icon("❌").order(5).description("An aborted, skipped or failed assembly."))
                .category(CAT_RUN, new Report.CategoryDef().label("Run").icon("🧬").order(7))
                .category(CAT_INFO, new Report.CategoryDef().label("Info").icon("ℹ️").order(6).description("Nothing was changed."));
    }
}
