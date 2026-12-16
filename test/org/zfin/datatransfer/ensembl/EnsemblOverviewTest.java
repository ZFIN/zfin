package org.zfin.datatransfer.ensembl;

import org.junit.Test;
import org.zfin.report.Report;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/** The overview's arithmetic: totals across assemblies, added and removed from the sets, the check net = added - removed. */
public class EnsemblOverviewTest {

    private static EnsemblOverview.Slice slice(Set<String> links, Set<String> genes, Set<String> transcripts, Set<String> transcriptGenes) {
        return new EnsemblOverview.Slice(links, genes, transcripts, transcriptGenes);
    }

    private static EnsemblOverview overview(boolean projected) {
        // z12ab loses gene g2 (link l2) and gains g3 (link l3); z12tu is unchanged; g1 is on both before and after
        var b12ab = slice(Set.of("l1", "l2"), Set.of("g1", "g2"), Set.of("t1", "t2"), Set.of("g1", "g2"));
        var a12ab = slice(Set.of("l1", "l3"), Set.of("g1", "g3"), Set.of("t1", "t3"), Set.of("g1", "g3"));
        var tu = slice(Set.of("m1", "m2"), Set.of("g1", "g2"), Set.of("t1", "u1"), Set.of("g1"));
        return new EnsemblOverview(List.of("z12ab", "z12tu"), Map.of("z12ab", b12ab, "z12tu", tu), Map.of("z12ab", a12ab, "z12tu", tu), projected);
    }

    private static EnsemblOverview.Row row(EnsemblOverview o, String start) {
        return o.rows().stream().filter(r -> r.label().startsWith(start)).findFirst().orElseThrow();
    }

    @Test
    public void totalsAreUnionAndIntersectionOfTheAssembliesSets() {
        var o = overview(false);
        var any = row(o, "Genes with an ENSDARG on any");
        assertEquals(2, any.before());   // g1, g2
        assertEquals(3, any.after());    // g1, g2 (tu), g3
        var all = row(o, "Genes with an ENSDARG on all");
        assertEquals(2, all.before());
        assertEquals(1, all.after());    // only g1 is on both now
        assertEquals(3, row(o, "ENSDART transcripts, total").before());   // t1 counted once although on both: t1, t2, u1
        assertEquals(3, row(o, "ENSDART transcripts, total").after());    // t1, t3, u1
    }

    @Test
    public void linkRowsCarryAddedAndRemovedFromTheSetsAndNetIsTheirDifference() {
        var o = overview(false);
        var links = row(o, "Gene links on z12ab");
        assertEquals(1, links.added());
        assertEquals(1, links.removed());
        assertEquals(0, links.net());
        assertEquals(1, row(o, "Genes with an ENSDARG on z12ab").added());      // g3
        assertEquals(1, row(o, "Genes with an ENSDARG on z12ab").removed());    // g2
        assertEquals(1, row(o, "ENSDART transcripts, total").added());          // t3
        assertEquals(1, row(o, "ENSDART transcripts, total").removed());        // t2
        assertTrue(o.inconsistencies().isEmpty());
        for (var r : o.rows()) {
            assertEquals(r.label(), r.net(), r.added() - r.removed());           // net = added - removed on every row
        }
        assertEquals(0, row(o, "Gene links on z12tu").added());
        assertEquals("+1", new EnsemblOverview.Row("x", 2, 3, 1, 0).netText());
        // the gene links come before the transcript rows
        var labels = o.rows().stream().map(EnsemblOverview.Row::label).toList();
        assertTrue(labels.indexOf("Gene links on z12tu") < labels.indexOf("ENSDART transcripts, total (a transcript on two assemblies counts once)"));
    }

    @Test
    public void aDryRunLabelsAfterAsProjectedAndTheTextSaysSo() {
        assertEquals("After (projected)", overview(true).afterLabel());
        assertEquals("After", overview(false).afterLabel());
        assertTrue(overview(true).text().contains("projected"));
        assertTrue(overview(false).text().contains("GRCz11 links are not this load's"));
    }

    @Test
    public void thePercentIsOfBeforeAndBlankWhenBothAreZero() {
        assertEquals("+50.00%", new EnsemblOverview.Row("x", 2, 3, 0, 0).percent());
        assertEquals("", new EnsemblOverview.Row("x", 0, 0, 0, 0).percent());
        assertEquals("n/a", new EnsemblOverview.Row("x", 0, 5, 0, 0).percent());
    }

    @Test
    public void theOverviewIsTheFirstTableOnTheReportsFrontPage() {
        EnsemblLoadReport.RunInfo info = new EnsemblLoadReport.RunInfo(false, "EVERY_RUN", 10, "P", Set.of("P"), List.of("rc"), List.of(), List.of("frozen md5"), "NCBI", Map.of());
        Report report = EnsemblReportBuilder.build(info, List.of(), overview(false));
        var tables = report.getRoot().getTables();
        assertTrue(tables.get(0).getTitle().startsWith("Overview"));
        assertEquals("Needs attention", tables.get(1).getTitle());
        assertEquals("# Before", tables.get(0).getColumns().get(1).getTitle());
        // release check on the front page; the inputs are in their own node, last
        assertTrue(report.getRoot().getBody().getContent().contains("Release check"));
        assertFalse(report.getRoot().getBody().getContent().contains("frozen md5"));
        var children = report.getRoot().getChildren();
        assertEquals("inputs", children.get(children.size() - 1).getId());
        assertTrue(children.get(children.size() - 1).getBody().getContent().contains("frozen md5"));
    }
}
