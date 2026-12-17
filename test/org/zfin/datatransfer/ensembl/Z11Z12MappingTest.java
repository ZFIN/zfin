package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/** The z11 to z12 mapping rule, one method and one conflict flag at a time. No database, no files. */
public class Z11Z12MappingTest {

    private static Z11Z12Mapping.HistoryRow h(String ncbi, String zfin, String ensdarg, String assembly) {
        return new Z11Z12Mapping.HistoryRow(ncbi, zfin, ensdarg, assembly);
    }

    private static Map<String, Set<String>> m(String... kv) {
        Map<String, Set<String>> map = new TreeMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.computeIfAbsent(kv[i], k -> new TreeSet<>()).add(kv[i + 1]);
        }
        return map;
    }

    private static Set<String> rowsOf(Z11Z12Mapping mapping) {
        Set<String> out = new TreeSet<>();
        mapping.rows().forEach(r -> out.add(r.z11() + ">" + r.z12tu() + ">" + r.z12ab() + (r.conflict().isEmpty() ? "" : " [" + r.conflict() + "]")));
        return out;
    }

    private static final String Z = "ENSDARG00000000001", TU = "ENSDARG00160000001", AB = "ENSDARG00180000001";

    @Test
    public void ncbiGeneLinksIdsThatSharedAnNcbiGeneInTheHistory() {
        var mapping = Z11Z12Mapping.build(List.of(h("10", "", Z, "z11"), h("10", "", TU, "z12tu"), h("10", "", AB, "z12ab")), Map.of(), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">" + AB), rowsOf(mapping));
    }

    @Test
    public void zfinGeneLinksIdsThatSharedAZfinGeneEvenWithDifferentNcbiGenes() {
        var mapping = Z11Z12Mapping.build(List.of(h("10", "ZDB-GENE-1", Z, "z11"), h("11", "ZDB-GENE-1", TU, "z12tu"), h("12", "ZDB-GENE-1", AB, "z12ab")), Map.of(), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">" + AB), rowsOf(mapping));
    }

    @Test
    public void zfinDbLinksTheZ11IdZfinHasOnTheGeneToTheHistorysZ12IdsOfThatGene() {
        // the history never lists the z11 ID with a gene: only ZFIN's own link does, and the z12 IDs come by ZDB ID
        var byZdb = Z11Z12Mapping.build(List.of(h("10", "ZDB-GENE-1", TU, "z12tu")), m("ZDB-GENE-1", Z), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">"), rowsOf(byZdb));
        // ... or by the gene's NCBI Gene ID in ZFIN
        var byNcbi = Z11Z12Mapping.build(List.of(h("10", "", AB, "z12ab")), m("ZDB-GENE-1", Z), m("ZDB-GENE-1", "10"));
        assertEquals(Set.of(Z + ">>" + AB), rowsOf(byNcbi));
        // a z11 ID that is not a GRCz11 ID is ignored
        assertTrue(Z11Z12Mapping.build(List.of(h("10", "ZDB-GENE-1", TU, "z12tu")), m("ZDB-GENE-1", "ENSDARG00160000099"), Map.of()).rows().isEmpty());
    }

    @Test
    public void zfinDbNeverLinksZ12tuToZ12abThroughItself() {
        // both z12 IDs belong to ZFIN's gene by ZDB ID, but nothing in the history puts them on one gene: no hop, no pair
        var mapping = Z11Z12Mapping.build(List.of(h("10", "ZDB-GENE-1", TU, "z12tu"), h("11", "ZDB-GENE-1", AB, "z12ab")), m("ZDB-GENE-1", Z), Map.of());
        // the zfin_gene group of the history does link them (same ZFIN gene), so make the history unlinked instead:
        var unlinked = Z11Z12Mapping.build(List.of(h("10", "", TU, "z12tu"), h("11", "", AB, "z12ab")), m("ZDB-GENE-1", Z), m("ZDB-GENE-1", "10"));
        assertEquals(Set.of(Z + ">" + TU + ">"), rowsOf(unlinked));   // only the z12tu of NCBI gene 10; the z12ab of gene 11 is not on ZFIN's gene
        assertEquals(Set.of(Z + ">" + TU + ">" + AB), rowsOf(mapping));
    }

    @Test
    public void theHopReachesTheZ12abIdThroughTheZ12tuIdWhenTheZ11IdWasNeverListedWithIt() {
        // z11 and z12tu share NCBI gene 10; z12tu and z12ab share NCBI gene 20; z11 and z12ab are never together
        var mapping = Z11Z12Mapping.build(List.of(h("10", "", Z, "z11"), h("10", "", TU, "z12tu"), h("20", "", TU, "z12tu"), h("20", "", AB, "z12ab")), Map.of(), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">" + AB), rowsOf(mapping));
        // without the z12tu-z12ab link there is no z12ab on the row
        var noHop = Z11Z12Mapping.build(List.of(h("10", "", Z, "z11"), h("10", "", TU, "z12tu"), h("30", "", AB, "z12ab")), Map.of(), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">"), rowsOf(noHop));
    }

    @Test
    public void theHopAlsoGoesTheOtherWayFromZ12abToZ12tu() {
        var mapping = Z11Z12Mapping.build(List.of(h("10", "", Z, "z11"), h("10", "", AB, "z12ab"), h("20", "", AB, "z12ab"), h("20", "", TU, "z12tu")), Map.of(), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">" + AB), rowsOf(mapping));
    }

    @Test
    public void aDirectIdInNoPairGetsARowWithTheOtherSideEmpty() {
        String tu2 = "ENSDARG00160000002", ab2 = "ENSDARG00180000002";
        // z11 is directly linked to two z12tu IDs and two z12ab IDs; only TU-AB and tu2-ab2 are linked to each other ...
        var mapping = Z11Z12Mapping.build(List.of(h("10", "", Z, "z11"), h("10", "", TU, "z12tu"), h("10", "", tu2, "z12tu"), h("10", "", AB, "z12ab"), h("10", "", ab2, "z12ab")), Map.of(), Map.of());
        // ... both z12tu and both z12ab are direct, so all four combinations are kept (direct x direct)
        assertEquals(4, mapping.rows().size());
        // a direct z12tu with no z12ab partner keeps a row of its own
        var lone = Z11Z12Mapping.build(List.of(h("10", "", Z, "z11"), h("10", "", TU, "z12tu")), Map.of(), Map.of());
        assertEquals(Set.of(Z + ">" + TU + ">"), rowsOf(lone));
    }

    @Test
    public void geneMismatchFlagsAZ11IdTheHistoryListsWithAZfinGeneZfinDoesNotHaveItOn() {
        var history = List.of(h("10", "ZDB-GENE-1", Z, "z11"), h("10", "ZDB-GENE-1", TU, "z12tu"),
                h("11", "ZDB-GENE-2", Z, "z11"));   // the history also lists Z with GENE-2
        var mapping = Z11Z12Mapping.build(history, m("ZDB-GENE-1", Z), Map.of());
        var row = mapping.rows().get(0);
        assertEquals(Z11Z12Mapping.GENE_MISMATCH, row.conflict());
        assertEquals("ZDB-GENE-1", row.conflictZfinDbGenes());
        assertEquals("ZDB-GENE-1|ZDB-GENE-2", row.conflictNcbiGenes());
        // not a mismatch when ZFIN has no link for the z11 ID at all, or has all the history's genes
        assertEquals("", Z11Z12Mapping.build(history, Map.of(), Map.of()).rows().get(0).conflict());
        assertEquals("", Z11Z12Mapping.build(history, m("ZDB-GENE-1", Z, "ZDB-GENE-2", Z), Map.of()).rows().get(0).conflict().replace(Z11Z12Mapping.MULTI_GENE, ""));
    }

    @Test
    public void multiGeneFlagsAZ11IdZfinHasOnMoreThanOneGene() {
        var history = List.of(h("10", "ZDB-GENE-1", Z, "z11"), h("10", "ZDB-GENE-1", TU, "z12tu"), h("11", "ZDB-GENE-2", Z, "z11"));
        var mapping = Z11Z12Mapping.build(history, m("ZDB-GENE-1", Z, "ZDB-GENE-2", Z), Map.of());
        assertEquals(Z11Z12Mapping.MULTI_GENE, mapping.rows().get(0).conflict());
        // both flags at once
        var both = Z11Z12Mapping.build(List.of(h("10", "ZDB-GENE-1", Z, "z11"), h("10", "ZDB-GENE-1", TU, "z12tu"), h("12", "ZDB-GENE-3", Z, "z11")),
                m("ZDB-GENE-1", Z, "ZDB-GENE-2", Z), Map.of());
        assertEquals(Z11Z12Mapping.GENE_MISMATCH + "|" + Z11Z12Mapping.MULTI_GENE, both.rows().get(0).conflict());
    }

    @Test
    public void evidenceTakesRowsWithoutConflictAndConflictsKeepTheOthersForTheReport() {
        var history = List.of(h("10", "ZDB-GENE-1", Z, "z11"), h("10", "ZDB-GENE-1", TU, "z12tu"), h("10", "ZDB-GENE-1", AB, "z12ab"),
                h("20", "ZDB-GENE-2", "ENSDARG00000000002", "z11"), h("20", "ZDB-GENE-2", "ENSDARG00160000002", "z12tu"));
        var mapping = Z11Z12Mapping.build(history, m("ZDB-GENE-1", Z, "ZDB-GENE-2", "ENSDARG00000000002", "ZDB-GENE-9", "ENSDARG00000000002"), Map.of());
        assertEquals(Set.of(TU), mapping.evidence("z12tu").get(Z));
        assertEquals(Set.of(AB), mapping.evidence("z12ab").get(Z));
        assertFalse(mapping.evidence("z12tu").containsKey("ENSDARG00000000002"));    // multi-gene: not evidence
        assertEquals(1, mapping.conflicts("z12tu").get("ENSDARG00000000002").size());
        assertTrue(mapping.conflicts("z12ab").isEmpty());                              // no z12ab target on the conflicting row
        assertTrue(mapping.evidence("z13ab").isEmpty());
    }
}
