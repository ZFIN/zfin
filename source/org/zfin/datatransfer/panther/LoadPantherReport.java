package org.zfin.datatransfer.panther;

import org.zfin.datatransfer.panther.PantherLinkDiff.Change;
import org.zfin.datatransfer.panther.PantherLinkDiff.Outcome;
import org.zfin.report.Report;
import org.zfin.report.ReportNode;
import org.zfin.report.ReportTable;
import org.zfin.report.ReportWriter;

import java.io.File;
import java.io.IOException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The Panther load's HTML report, built as a shared {@link Report}: the outcome counts first, then a node for each
 * outcome that has rows, and the lines of the file that could not be used.
 */
class LoadPantherReport {

    static final int MAX_ROWS_PER_TABLE = 10_000;

    /** What the run came to. Anything but DRY_RUN_OK and LOADED fails the job. */
    enum Status {
        DRY_RUN_OK("DRY RUN: the changes below were made and rolled back; the database is unchanged."),
        LOADED("LOADED: the changes below are in the database."),
        INPUT_REFUSED("FAILED: the file was refused before anything was written."),
        REMOVAL_CAP_EXCEEDED("FAILED: the run would remove more than the allowed share of the links the load owns; nothing was written."),
        FAILED("FAILED: the run stopped on an error and was rolled back; nothing was written.");

        private final String text;

        Status(String text) {
            this.text = text;
        }

        String text() {
            return text;
        }

        boolean succeeded() {
            return this == DRY_RUN_OK || this == LOADED;
        }
    }

    /** A gene in the file that is not a gene in ZFIN (any more), so no link can be made for it. */
    record Skipped(String geneZdbId, String pantherId) {
    }

    private static final Map<Outcome, String> TITLES = new EnumMap<>(Outcome.class);
    private static final Map<Outcome, String> NOTES = new EnumMap<>(Outcome.class);

    static {
        TITLES.put(Outcome.ADDED, "Links added");
        TITLES.put(Outcome.REMOVED, "Links removed");
        TITLES.put(Outcome.LOAD_ATTRIBUTION_ADDED, "Curator links confirmed by the file");
        TITLES.put(Outcome.LOAD_ATTRIBUTION_REMOVED, "Curator links no longer in the file: needs curator review");
        TITLES.put(Outcome.MANUAL_LINK_NOT_IN_FILE, "Curator links the file never had");
        TITLES.put(Outcome.KEPT, "Links kept");
        NOTES.put(Outcome.ADDED, "New PANTHER links: the file has the pair and ZFIN has no link for it. Each has a new ZDB ID and the load's attribution.");
        NOTES.put(Outcome.REMOVED, "Links the load made (attributed only to its publication) whose pair is not in the file now. Deleted.");
        NOTES.put(Outcome.LOAD_ATTRIBUTION_ADDED, "A curator made these links (they have no attribution to the load's publication) and the file has them too. "
                + "They gained the load's attribution, so the load now keeps them current. Their other attributions are untouched.");
        NOTES.put(Outcome.LOAD_ATTRIBUTION_REMOVED, "The load had attributed these links, a curator attributed them too, and the file does not have the pair now. "
                + "Only the load's attribution was removed; the link and the curator's attribution stay. A curator should decide whether the link is still right.");
        NOTES.put(Outcome.MANUAL_LINK_NOT_IN_FILE, "Curator links that the load never attributed and the file does not have. Nothing was changed. "
                + "They are listed so a curator can see PANTHER does not agree with them.");
        NOTES.put(Outcome.KEPT, "The load's links that are still in the file. Not touched, same ZDB ID.");
    }

    void write(File output, Status status, String message, boolean dryRun, String file, String pubId, double maxRemovals,
               PantherFile.Parsed parsed, PantherLinkDiff diff, List<Skipped> skipped) throws IOException {
        Report html = new Report()
                .meta(new Report.Meta()
                        .title("Panther Load" + (dryRun ? " (dry run)" : ""))
                        .createdAt(System.currentTimeMillis())
                        .schemaVersion("1"))
                .definitions(definitions());

        StringBuilder text = new StringBuilder(status.text()).append('\n');
        if (message != null) {
            text.append('\n').append(message).append('\n');
        }
        text.append("\nFile: ").append(file).append('\n').append("Attributed to ").append(pubId == null ? "(unknown)" : pubId)
                .append(". Removals above ").append(maxRemovals).append("% of the links the load owns fail the job.\n");
        if (parsed != null) {
            text.append("File lines: ").append(parsed.lines()).append(", pairs: ").append(parsed.entries().size())
                    .append(", lines for something other than a ZFIN gene: ").append(parsed.notZfin())
                    .append(", repeated pairs: ").append(parsed.duplicates())
                    .append(", unreadable lines: ").append(parsed.rejected().size()).append('\n');
        }
        text.append("\nTables show at most ").append(MAX_ROWS_PER_TABLE).append(" rows; panther_load_changes.csv has every change.");

        ReportNode root = new ReportNode().id("_root").title("Panther Load").body(Report.Body.text(text.toString()));
        if (diff != null) {
            root.addTable(countsTable(diff, skipped.size()));
            for (Outcome outcome : new Outcome[]{Outcome.LOAD_ATTRIBUTION_REMOVED, Outcome.LOAD_ATTRIBUTION_ADDED, Outcome.REMOVED,
                    Outcome.ADDED, Outcome.MANUAL_LINK_NOT_IN_FILE}) {
                List<Change> changes = diff.changes(outcome);
                if (!changes.isEmpty()) {
                    root.addChild(outcomeNode(outcome, changes));
                }
            }
        }
        if (!skipped.isEmpty()) {
            root.addChild(skippedNode(skipped));
        }
        if (parsed != null && !parsed.rejected().isEmpty()) {
            root.addChild(rejectedNode(parsed.rejected()));
        }
        html.root(root);
        new ReportWriter().write(html, output);
    }

    private ReportTable countsTable(PantherLinkDiff diff, int skipped) {
        ReportTable table = new ReportTable().schemaRef("counts").title("What the load did");
        for (Outcome outcome : new Outcome[]{Outcome.ADDED, Outcome.REMOVED, Outcome.KEPT, Outcome.LOAD_ATTRIBUTION_ADDED,
                Outcome.LOAD_ATTRIBUTION_REMOVED, Outcome.MANUAL_LINK_NOT_IN_FILE}) {
            table.addRow("outcome", outcome.name(), "count", diff.count(outcome), "meaning", TITLES.get(outcome));
        }
        table.addRow("outcome", "SKIPPED_NOT_A_GENE", "count", skipped, "meaning", "In the file, but not a gene in ZFIN");
        table.addRow("outcome", "OWNED_BEFORE", "count", diff.ownedBefore(), "meaning", "Links attributed to the load before the run");
        return table;
    }

    private ReportNode outcomeNode(Outcome outcome, List<Change> changes) {
        ReportTable table = new ReportTable().schemaRef("changes")
                .title(TITLES.get(outcome) + " (" + changes.size() + ")");
        for (Change c : changes.subList(0, Math.min(changes.size(), MAX_ROWS_PER_TABLE))) {
            table.addRow("gene", c.geneZdbId(), "pantherId", c.pantherId(), "link", c.linkZdbId() == null ? "" : c.linkZdbId(),
                    "otherPubs", String.join(", ", c.otherPubs()));
        }
        return new ReportNode().id(outcome.name().toLowerCase().replace('_', '-')).title(TITLES.get(outcome)).count(changes.size())
                .body(Report.Body.text(NOTES.get(outcome))).addTable(table);
    }

    private ReportNode skippedNode(List<Skipped> skipped) {
        ReportTable table = new ReportTable().schemaRef("skipped").title("Not a gene in ZFIN (" + skipped.size() + ")");
        for (Skipped s : skipped.subList(0, Math.min(skipped.size(), MAX_ROWS_PER_TABLE))) {
            table.addRow("gene", s.geneZdbId(), "pantherId", s.pantherId());
        }
        return new ReportNode().id("skipped-not-a-gene").title("SKIPPED_NOT_A_GENE").count(skipped.size())
                .body(Report.Body.text("The file names these ZDB IDs, but ZFIN has no gene with that ID (it may have been merged, or it is another kind of marker such as a pseudogene). No link was made."))
                .addTable(table);
    }

    private ReportNode rejectedNode(List<PantherFile.Rejected> rejected) {
        ReportTable table = new ReportTable().schemaRef("rejected").title("Unreadable lines (" + rejected.size() + ")");
        for (PantherFile.Rejected r : rejected.subList(0, Math.min(rejected.size(), MAX_ROWS_PER_TABLE))) {
            table.addRow("line", r.lineNumber(), "reason", r.reason());
        }
        return new ReportNode().id("rejected").title("REJECTED").count(rejected.size())
                .body(Report.Body.text("Lines that name a ZFIN gene (or look like PANTHER lines) but could not be read. They were left out."))
                .addTable(table);
    }

    private Report.Definitions definitions() {
        return new Report.Definitions()
                .field("zdbID", Report.FieldDef.link("ZDB ID", "https://zfin.org/{value}"))
                .field("pantherId", Report.FieldDef.link("PANTHER family", "https://www.pantherdb.org/panther/family.do?clsAccession={value}"))
                .tableSchema("counts", new Report.TableSchema()
                        .addColumn(ReportTable.Column.of("outcome", "Outcome"))
                        .addColumn(ReportTable.Column.of("count", "Count"))
                        .addColumn(ReportTable.Column.of("meaning", "Meaning")))
                .tableSchema("changes", new Report.TableSchema()
                        .addColumn(ReportTable.Column.of("gene", "Gene", "zdbID"))
                        .addColumn(ReportTable.Column.of("pantherId", "PANTHER family", "pantherId"))
                        .addColumn(ReportTable.Column.of("link", "Link"))
                        .addColumn(ReportTable.Column.of("otherPubs", "Other attributions")))
                .tableSchema("skipped", new Report.TableSchema()
                        .addColumn(ReportTable.Column.of("gene", "Gene", "zdbID"))
                        .addColumn(ReportTable.Column.of("pantherId", "PANTHER family", "pantherId")))
                .tableSchema("rejected", new Report.TableSchema()
                        .addColumn(ReportTable.Column.of("line", "Line"))
                        .addColumn(ReportTable.Column.of("reason", "Reason")));
    }
}
