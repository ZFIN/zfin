package org.zfin.datatransfer.ensembl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;
import org.zfin.report.Report;
import org.zfin.report.ReportNode;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/** The report as built for the shared viewer: structure, counts, links. No database. */
public class EnsemblReportBuilderTest {

    private static final EnsemblLoadReport.RunInfo INFO = new EnsemblLoadReport.RunInfo(true, "EVERY_RUN", 10, "ZDB-PUB-1",
            Set.of("ZDB-PUB-1"), List.of("z12ab: NEW_RELEASE"), List.of(), List.of(), "NCBI", Map.of());

    private static EnsemblLoadReport.AssemblyRun run(String status, String note, EnsemblReportRow... rows) {
        EnsemblLoadReport.AssemblyRun r = new EnsemblLoadReport.AssemblyRun();
        r.assembly = "z12ab";
        r.release = "2025_12";
        r.status = status;
        r.note = note;
        r.rows.addAll(List.of(rows));
        return r;
    }

    private static EnsemblReportRow row(String outcome, String zdb, String ensdarg) {
        return new EnsemblReportRow("z12ab", "gene", outcome, zdb, "sym", ensdarg, "", "detail of " + ensdarg);
    }

    private static ReportNode find(ReportNode n, String id) {
        if (id.equals(n.getId())) {
            return n;
        }
        for (ReportNode c : n.getChildren() == null ? List.<ReportNode>of() : n.getChildren()) {
            ReportNode f = find(c, id);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    @Test
    public void everyRowIsInItsOutcomeNodeWithTheCountAndTheExplanation() {
        var run = run("DRY_RUN", "", row("XREF_CONFLICT", "ZDB-GENE-1", "ENSDARG1"), row("XREF_CONFLICT", "ZDB-GENE-2", "ENSDARG2"),
                row("LOADED_NEW", "ZDB-GENE-3", "ENSDARG3"));
        Report report = EnsemblReportBuilder.build(INFO, List.of(run), null);
        ReportNode conflict = find(report.getRoot(), "z12ab-gene-XREF_CONFLICT");
        assertEquals(Long.valueOf(2), conflict.getCount());
        assertEquals(2, conflict.getTables().get(0).getRows().size());
        assertEquals(EnsemblLoadReport.explain("gene XREF_CONFLICT"), conflict.getBody().getContent());
        assertEquals("NOT_LOADED", conflict.getCategoryRef());
        assertEquals("ADDED", find(report.getRoot(), "z12ab-gene-LOADED_NEW").getCategoryRef());
        // the per-assembly table of outcome counts agrees with the nodes
        var counts = find(report.getRoot(), "asm-z12ab").getTables().get(0).getRows();
        assertEquals(2, counts.size());
        assertTrue(find(report.getRoot(), "asm-z12ab").getBody().getContent().startsWith("== z12ab (release 2025_12): DRY_RUN"));
    }

    @Test
    public void theDryRunMarkerAndAnAbortAreOnTheFirstScreen() {
        var aborted = run("ABORTED_CAP", "removals reach 10%", row("REMOVED_NO_EVIDENCE", "ZDB-GENE-1", "ENSDARG1"));
        Report report = EnsemblReportBuilder.build(INFO, List.of(aborted), null);
        assertTrue(report.getMeta().getTitle().contains("dry run"));
        assertTrue(report.getRoot().getBody().getContent().startsWith("DRY RUN: nothing was written."));
        ReportNode problems = find(report.getRoot(), "problems");
        assertEquals("ERROR", problems.getCategoryRef());
        assertTrue(problems.getBody().getContent().contains("ABORTED: z12ab"));
        assertEquals("REMOVED", find(report.getRoot(), "z12ab-gene-REMOVED_NO_EVIDENCE").getCategoryRef());
    }

    @Test
    public void severalGenesInOneRowLinkTheFirstAndNameAll() {
        Report report = EnsemblReportBuilder.build(INFO, List.of(run("LOADED", "", row("N_TO_ONE", "ZDB-GENE-1 ZDB-GENE-2", "ENSDARG1"))), null);
        Map<String, Object> r = find(report.getRoot(), "z12ab-gene-N_TO_ONE").getTables().get(0).getRows().get(0);
        assertEquals("ZDB-GENE-1", r.get("gene"));
        assertTrue(r.get("detail").toString().startsWith("genes ZDB-GENE-1 ZDB-GENE-2;"));
    }

    @Test
    public void byGeneHasOneRowPerResultOnEveryAssemblyAndKeepsGenelessEnsdargs() {
        EnsemblLoadReport.AssemblyRun a = run("LOADED", "", row("LOADED_NEW", "ZDB-GENE-1", "ENSDARG1"));
        a.byGene.add(new String[EnsemblByGene.COLUMNS.length]);
        Arrays.fill(a.byGene.get(0), "");
        a.byGene.get(0)[1] = "ZDB-GENE-1";
        a.byGene.get(0)[3] = "ENSDARG1";
        EnsemblLoadReport.AssemblyRun b = run("LOADED", "", row("LOADED_NEW", "ZDB-GENE-1", "ENSDARG2"));
        String[] noGene = new String[EnsemblByGene.COLUMNS.length];
        Arrays.fill(noGene, "");
        noGene[3] = "ENSDARG9";
        noGene[4] = "NO_NCBI_CANDIDATE";
        b.byGene.add(noGene);
        ReportNode node = EnsemblReportBuilder.byGeneNode(List.of(a, b));
        assertEquals(2, node.getCount().intValue());
        var rows = node.getTables().get(0).getRows();
        assertTrue(rows.get(0).get("gene").toString().contains(">ZDB-GENE-1</a>"));        // an html link to the gene page, filterable by its text
        assertTrue(rows.get(0).get("gene").toString().contains("href=\"") && rows.get(0).get("gene").toString().contains("/ZDB-GENE-1\""));
        assertTrue(rows.get(1).get("ensdarg").toString().contains(">ENSDARG9</span>"));
        assertEquals("", rows.get(1).get("gene"));
        assertEquals("&lt;a&gt;", EnsemblReportBuilder.noBreak("symbol", "<a>").replaceAll("<[^>]*>", ""));
        assertTrue(rows.get(1).get("outcome").toString().contains(">NO_NCBI_CANDIDATE</span>"));
        assertEquals(7, EnsemblByGene.COLUMNS.length);   // seven columns, so it fits
        // not the INFO category ("Nothing was changed."), and the root does not count the By gene rows a second time
        assertNotEquals("INFO", node.getCategoryRef());
        Report report = EnsemblReportBuilder.build(INFO, List.of(a, b), null);
        assertEquals(2, report.getRoot().getCount().intValue());   // the two assemblies' rows, not 4
    }

    @Test
    public void theGeneLinksGoToTheZfinGenePageAndTheReportSerializes() throws Exception {
        Report report = EnsemblReportBuilder.build(INFO, List.of(run("LOADED", "", row("LOADED_NEW", "ZDB-GENE-1", "ENSDARG1"))), null);
        assertTrue(report.getDefinitions().getFields().get("gene").getHrefTemplate().endsWith("/{value}"));
        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsBytes(report));
        assertEquals("_root", json.get("root").get("id").asText());
        assertTrue(new org.zfin.report.ReportWriter().render(report).contains("window.REPORT_DATA_GZ"));
    }
}
