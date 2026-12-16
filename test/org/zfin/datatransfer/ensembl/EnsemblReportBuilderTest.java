package org.zfin.datatransfer.ensembl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;
import org.zfin.report.Report;
import org.zfin.report.ReportNode;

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
        Report report = EnsemblReportBuilder.build(INFO, List.of(run), "Ensembl load (DRY RUN)\nrun\n\n== z12ab (release 2025_12): DRY_RUN\n  numbers\n");
        ReportNode conflict = find(report.getRoot(), "z12ab-gene-XREF_CONFLICT");
        assertEquals(Long.valueOf(2), conflict.getCount());
        assertEquals(2, conflict.getTables().get(0).getRows().size());
        assertEquals(EnsemblLoadReport.explain("gene XREF_CONFLICT"), conflict.getBody().getContent());
        assertEquals("NOT_LOADED", conflict.getCategoryRef());
        assertEquals("ADDED", find(report.getRoot(), "z12ab-gene-LOADED_NEW").getCategoryRef());
        // the per-assembly table of outcome counts agrees with the nodes
        var counts = find(report.getRoot(), "asm-z12ab").getTables().get(0).getRows();
        assertEquals(2, counts.size());
        assertTrue(find(report.getRoot(), "asm-z12ab").getBody().getContent().contains("numbers"));
    }

    @Test
    public void theDryRunMarkerAndAnAbortAreOnTheFirstScreen() {
        var aborted = run("ABORTED_CAP", "removals reach 10%", row("REMOVED_NO_EVIDENCE", "ZDB-GENE-1", "ENSDARG1"));
        Report report = EnsemblReportBuilder.build(INFO, List.of(aborted), "Ensembl load (DRY RUN)\n\n== z12ab (release 2025_12): ABORTED_CAP\n  removals reach 10%\n");
        assertTrue(report.getMeta().getTitle().contains("dry run"));
        assertTrue(report.getRoot().getBody().getContent().startsWith("DRY RUN: nothing was written."));
        ReportNode problems = find(report.getRoot(), "problems");
        assertEquals("ERROR", problems.getCategoryRef());
        assertTrue(problems.getBody().getContent().contains("ABORTED: z12ab"));
        assertEquals("REMOVED", find(report.getRoot(), "z12ab-gene-REMOVED_NO_EVIDENCE").getCategoryRef());
    }

    @Test
    public void severalGenesInOneRowLinkTheFirstAndNameAll() {
        Report report = EnsemblReportBuilder.build(INFO, List.of(run("LOADED", "", row("N_TO_ONE", "ZDB-GENE-1 ZDB-GENE-2", "ENSDARG1"))), "h\n\n== z12ab (release 2025_12): LOADED\n  x");
        Map<String, Object> r = find(report.getRoot(), "z12ab-gene-N_TO_ONE").getTables().get(0).getRows().get(0);
        assertEquals("ZDB-GENE-1", r.get("gene"));
        assertTrue(r.get("detail").toString().startsWith("genes ZDB-GENE-1 ZDB-GENE-2;"));
    }

    @Test
    public void theGeneLinksGoToTheLoadResultPageAndTheReportSerializes() throws Exception {
        Report report = EnsemblReportBuilder.build(INFO, List.of(run("LOADED", "", row("LOADED_NEW", "ZDB-GENE-1", "ENSDARG1"))), "h\n\n== z12ab (release 2025_12): LOADED\n  x");
        assertTrue(report.getDefinitions().getFields().get("gene").getHrefTemplate().endsWith("/action/marker/ensembl-match/{value}"));
        JsonNode json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsBytes(report));
        assertEquals("_root", json.get("root").get("id").asText());
        assertTrue(new org.zfin.report.ReportWriter().render(report).contains("window.REPORT_DATA_GZ"));
    }
}
