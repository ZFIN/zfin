package org.zfin.uniprot;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.zfin.sequence.ForeignDB;
import org.zfin.uniprot.adapter.RichSequenceAdapter;
import org.zfin.uniprot.dto.UniProtLoadSummaryItemDTO;
import org.zfin.uniprot.handlers.DeleteAccessionsHandler;
import org.zfin.uniprot.handlers.RemoveVersionHandler;
import org.zfin.uniprot.task.UniProtLoadTask;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.*;

import static org.junit.Assert.*;

/**
 * ZFIN-10580: links to accessions that are not primary accessions in the load file are retired.
 * Pure unit test: no database. The context is built from JSON and the handlers are called directly
 * (not the whole pipeline, which calls NCBI).
 */
public class UniProtLoadNonCurrentAccessionsTest {

    // Building a report link looks up the foreign_db URL prefix. CI's unit job has no database, so supply the prefixes.
    @BeforeClass
    public static void supplyUrlPrefixesInsteadOfQueryingTheDatabase() {
        UniProtLoadLink.putUrlPrefixForTests(ForeignDB.AvailableName.UNIPROTKB, "https://www.uniprot.org/uniprotkb/");
        UniProtLoadLink.putUrlPrefixForTests(ForeignDB.AvailableName.REFSEQ, "https://www.ncbi.nlm.nih.gov/nuccore/");
    }

    @AfterClass
    public static void clearTheUrlPrefixCache() {
        UniProtLoadLink.clearUrlPrefixCacheForTests();
    }


    private static final String DAT = """
            ID   CUR100_DANRE            Unreviewed;       100 AA.
            AC   CUR100; OLDMERGED;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            DR   RefSeq; NP_000001.1; NM_000001.1.
            //
            ID   CUR200_DANRE            Unreviewed;       100 AA.
            AC   CUR200;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            DR   RefSeq; NP_000002.1; NM_000002.1.
            //
            ID   CUR300_DANRE            Unreviewed;       100 AA.
            AC   CUR300; OLDSPLIT1; OLDSPLIT2;
            AC   OLDLINE2;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            DR   RefSeq; NP_000003.1; NM_000003.1.
            //
            ID   CUR400_DANRE            Unreviewed;       100 AA.
            AC   CUR400;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            DR   RefSeq; NP_000004.1; NM_000004.1.
            //
            ID   CUR500_DANRE            Unreviewed;       100 AA.
            AC   CUR500;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            DR   RefSeq; NP_000005.1; NM_000005.1.
            //
            """;

    private static String link(String acc, String gene, String... pubs) {
        String pubList = String.join("\",\"", pubs);
        return "{\"accession\":\"" + acc + "\",\"dataZdbID\":\"" + gene + "\",\"markerAbbreviation\":\"" + gene.toLowerCase()
                + "\",\"dbName\":\"UNIPROTKB\",\"publicationIDs\":[" + (pubs.length == 0 ? "" : "\"" + pubList + "\"") + "]}";
    }

    private static String refseqLink(String acc, String gene) {
        return "{\"accession\":\"" + acc + "\",\"dataZdbID\":\"" + gene + "\",\"markerAbbreviation\":\"" + gene.toLowerCase()
                + "\",\"dbName\":\"REFSEQ\",\"publicationIDs\":[\"ZDB-PUB-230615-71\"]}";
    }

    private static String refseq(String acc, String gene) {
        return "\"" + acc + "\":[" + refseqLink(acc, gene) + "]";
    }

    private static final String LOAD_PUB = "ZDB-PUB-230615-71";
    private static final String CURATED_PUB = "ZDB-PUB-220705-2";

    // G1 matches CUR100 (which absorbed OLDMERGED) and also has the stale link
    // G2 matches CUR200 only, and has a stale link OLDSPLIT1 whose replacement CUR300 is not matched to G2
    // G3 matches CUR400 and has a stale link to an accession that is not in the file at all
    // G4 matches CUR500 and has a curated-only stale link
    // G5 matches CUR500 and has a stale link with a curated and a load pub
    // G6 matches nothing and has a link (the existing "gene lost its UniProts" path)
    // G7 matches only through the stale accession OLDLINE2 (CUR300's accession is not linked)
    private UniProtLoadContext context() throws Exception {
        String json = "{\"uniprotDbLinks\":{"
                + "\"CUR100\":[" + link("CUR100", "ZDB-GENE-1", LOAD_PUB) + "],"
                + "\"OLDMERGED\":[" + link("OLDMERGED", "ZDB-GENE-1", LOAD_PUB) + "],"
                + "\"CUR200\":[" + link("CUR200", "ZDB-GENE-2", LOAD_PUB) + "],"
                + "\"OLDSPLIT1\":[" + link("OLDSPLIT1", "ZDB-GENE-2", LOAD_PUB) + "],"
                + "\"GONE1\":[" + link("GONE1", "ZDB-GENE-3", LOAD_PUB) + "," + link("GONE1", "ZDB-GENE-3B") + "],"
                + "\"CUR400\":[" + link("CUR400", "ZDB-GENE-3", LOAD_PUB) + "],"
                + "\"GONE2\":[" + link("GONE2", "ZDB-GENE-4", CURATED_PUB) + "],"
                + "\"CUR500\":[" + link("CUR500", "ZDB-GENE-4", LOAD_PUB) + "],"
                + "\"GONE3\":[" + link("GONE3", "ZDB-GENE-5", CURATED_PUB, LOAD_PUB) + "],"
                + "\"LOSTACC\":[" + link("LOSTACC", "ZDB-GENE-6", LOAD_PUB) + "],"
                + "\"OLDLINE2\":[" + link("OLDLINE2", "ZDB-GENE-7", LOAD_PUB) + "]"
                + "},\"refseqDbLinks\":{"
                + refseq("NM_000001", "ZDB-GENE-1") + ","
                + refseq("NM_000002", "ZDB-GENE-2") + ","
                + refseq("NM_000004", "ZDB-GENE-3") + ","
                + "\"NM_000005\":[" + refseqLink("NM_000005", "ZDB-GENE-4") + "," + refseqLink("NM_000005", "ZDB-GENE-5") + "]"
                + "}}";
        return new ObjectMapper().readValue(json, UniProtLoadContext.class);
    }

    private Set<UniProtLoadAction> run(String dat, UniProtLoadContext context) throws Exception {
        Map<String, RichSequenceAdapter> entries;
        try (BufferedReader reader = new BufferedReader(new StringReader(dat))) {
            entries = UniProtFilterTask.readAllZebrafishEntriesFromSourceIntoMapWithoutDatabase(reader);
        }
        Set<UniProtLoadAction> actions = new TreeSet<>();
        new RemoveVersionHandler().handle(entries, actions, context);
        new DeleteAccessionsHandler().handle(entries, actions, context);
        return actions;
    }

    private static UniProtLoadAction find(Set<UniProtLoadAction> actions, String accession, String gene) {
        List<UniProtLoadAction> found = actions.stream()
                .filter(a -> accession.equals(a.getAccession()) && gene.equals(a.getGeneZdbID())).toList();
        assertTrue("expected at most one action for " + accession + "/" + gene + " but got " + found, found.size() <= 1);
        return found.isEmpty() ? null : found.get(0);
    }

    @Test
    public void parsedRecordsAreKeyedOnPrimaryAccessionsAndExposeSecondaries() throws Exception {
        Map<String, RichSequenceAdapter> entries;
        try (BufferedReader reader = new BufferedReader(new StringReader(DAT))) {
            entries = UniProtFilterTask.readAllZebrafishEntriesFromSourceIntoMapWithoutDatabase(reader);
        }
        assertEquals(Set.of("CUR100", "CUR200", "CUR300", "CUR400", "CUR500"), entries.keySet());
        assertEquals(Set.of("OLDMERGED"), entries.get("CUR100").getSecondaryAccessions());
        assertTrue(entries.get("CUR200").getSecondaryAccessions().isEmpty());
        // secondaries on a continuation AC line are found too
        assertEquals(Set.of("OLDSPLIT1", "OLDSPLIT2", "OLDLINE2"), entries.get("CUR300").getSecondaryAccessions());
    }

    @Test
    public void mergedAccessionOnAMatchedGeneIsDeletedAndSaysReplacementIsLinked() throws Exception {
        UniProtLoadAction action = find(run(DAT, context()), "OLDMERGED", "ZDB-GENE-1");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.Type.DELETE, action.getType());
        assertEquals(UniProtLoadAction.SubType.NON_CURRENT_UNIPROT, action.getSubType());
        assertTrue(action.getDetails(), action.getDetails().contains("merged into CUR100"));
        assertTrue(action.getDetails(), action.getDetails().contains("The replacement CUR100 is already linked to this gene."));
    }

    @Test
    public void mergedAccessionWhoseReplacementIsNotLinkedToTheGeneSaysSo() throws Exception {
        UniProtLoadAction action = find(run(DAT, context()), "OLDSPLIT1", "ZDB-GENE-2");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.SubType.NON_CURRENT_UNIPROT, action.getSubType());
        assertTrue(action.getDetails(), action.getDetails().contains("merged into CUR300"));
        assertTrue(action.getDetails(), action.getDetails().contains("The replacement CUR300 is not linked to this gene."));
    }

    @Test
    public void accessionNotInTheFileIsDeleted() throws Exception {
        Set<UniProtLoadAction> actions = run(DAT, context());
        UniProtLoadAction action = find(actions, "GONE1", "ZDB-GENE-3");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.Type.DELETE, action.getType());
        assertEquals(UniProtLoadAction.SubType.NON_CURRENT_UNIPROT, action.getSubType());
        assertTrue(action.getDetails(), action.getDetails().contains("not in this UniProt release"));
        assertFalse(action.getDetails(), action.getDetails().contains("merged"));
    }

    @Test
    public void curatedAccessionIsNeverDeleted() throws Exception {
        UniProtLoadAction action = find(run(DAT, context()), "GONE2", "ZDB-GENE-4");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.Type.INFO, action.getType());
        assertEquals(UniProtLoadAction.SubType.MANUALLY_CURATED_ACCESSION_WOULD_BE_LOST, action.getSubType());
    }

    @Test
    public void curatedAccessionWithALoadAttributionOnlyLosesTheLoadAttribution() throws Exception {
        UniProtLoadAction action = find(run(DAT, context()), "GONE3", "ZDB-GENE-5");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.Type.DELETE, action.getType());
        assertEquals(UniProtLoadAction.SubType.REMOVE_ATTRIBUTION, action.getSubType());
    }

    @Test
    public void currentAccessionsAreLeftAlone() throws Exception {
        Set<UniProtLoadAction> actions = run(DAT, context());
        for (String acc : List.of("CUR100", "CUR200", "CUR400", "CUR500")) {
            assertTrue(acc + " is current and must not be deleted", actions.stream()
                    .noneMatch(a -> acc.equals(a.getAccession()) && UniProtLoadAction.Type.DELETE.equals(a.getType())));
        }
    }

    @Test
    public void geneThatLostEverythingStillUsesTheExistingLostUniProtPath() throws Exception {
        UniProtLoadAction action = find(run(DAT, context()), "LOSTACC", "ZDB-GENE-6");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.SubType.LOST_UNIPROT, action.getSubType());
    }

    @Test
    public void geneWithOnlyAStaleLinkAndNoCurrentMatchIsHandledAsLostNotNonCurrent() throws Exception {
        // G7 matches nothing in the file (CUR300's RefSeq is not on G7), so this is the existing path
        UniProtLoadAction action = find(run(DAT, context()), "OLDLINE2", "ZDB-GENE-7");
        assertNotNull(action);
        assertEquals(UniProtLoadAction.SubType.LOST_UNIPROT, action.getSubType());
    }

    @Test
    public void summaryCountsRowsAndOnlyActionsThatAddOrRemoveRows() throws Exception {
        UniProtLoadContext context = context();
        // 11 accession keys, 12 rows: GONE1 has two genes
        assertEquals(11, context.getUniprotDbLinks().size());
        assertEquals(12, context.getUniprotDbLinks().values().stream().mapToInt(List::size).sum());

        context.setUniprotDbLinksByGeneID(new HashMap<>());
        Set<UniProtLoadAction> actions = new TreeSet<>();
        actions.add(action(UniProtLoadAction.Type.LOAD, UniProtLoadAction.SubType.MATCH_BY_REFSEQ, "N1"));
        actions.add(action(UniProtLoadAction.Type.LOAD, UniProtLoadAction.SubType.MATCH_BY_REFSEQ, "N2"));
        actions.add(action(UniProtLoadAction.Type.LOAD, UniProtLoadAction.SubType.ADD_ATTRIBUTION, "A1"));
        actions.add(action(UniProtLoadAction.Type.DELETE, UniProtLoadAction.SubType.LOST_UNIPROT, "D1"));
        actions.add(action(UniProtLoadAction.Type.DELETE, UniProtLoadAction.SubType.NON_CURRENT_UNIPROT, "D2"));
        actions.add(action(UniProtLoadAction.Type.DELETE, UniProtLoadAction.SubType.NON_CURRENT_UNIPROT, "D3"));
        actions.add(action(UniProtLoadAction.Type.DELETE, UniProtLoadAction.SubType.REMOVE_ATTRIBUTION, "R1"));
        actions.add(action(UniProtLoadAction.Type.WARNING, UniProtLoadAction.SubType.LOST_UNIPROT, "W1"));

        UniProtLoadSummaryItemDTO row = UniProtLoadTask.calculateSummary(actions, context).get(0);
        assertEquals(12L, (long) row.beforeLoadCount());
        assertEquals(12L + 2 - 3, (long) row.afterLoadCount());
    }

    private static UniProtLoadAction action(UniProtLoadAction.Type type, UniProtLoadAction.SubType subType, String accession) {
        UniProtLoadAction a = new UniProtLoadAction();
        a.setType(type);
        a.setSubType(subType);
        a.setAccession(accession);
        a.setGeneZdbID("ZDB-GENE-X");
        return a;
    }

    @Test
    public void fileWithTooFewEntriesAbortsWithCountAndFloor() {
        try {
            UniProtLoadTask.checkMinimumEntries(1200, 50_000);
            fail("expected an abort");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("1200"));
            assertTrue(e.getMessage(), e.getMessage().contains("50000"));
        }
        UniProtLoadTask.checkMinimumEntries(50_000, 50_000);
        UniProtLoadTask.checkMinimumEntries(78_189, 50_000);
    }

    @Test
    public void minimumEntriesSettingNeverLowersOnBlank() {
        assertEquals(50_000, UniProtTools.resolveNumericSetting("X", null, null, 50_000));
        assertEquals(60_000, UniProtTools.resolveNumericSetting("X", "", "60000", 50_000));
        assertEquals(60_000, UniProtTools.resolveNumericSetting("X", "  ", "60000", 50_000));
        assertEquals(1, UniProtTools.resolveNumericSetting("X", "1", "60000", 50_000));
        assertEquals(50_000, UniProtTools.resolveNumericSetting("X", " ", " ", 50_000));
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonNumericSettingIsRejected() {
        UniProtTools.resolveNumericSetting("X", "lots", null, 50_000);
    }
}
