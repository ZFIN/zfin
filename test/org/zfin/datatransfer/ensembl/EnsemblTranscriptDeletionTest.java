package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The guard (what the load may delete) and the cap, both pure. */
public class EnsemblTranscriptDeletionTest {

    private static final Set<String> PUBS = Set.of("ZDB-PUB-261208-1", EnsemblDatabase.OLD_LOAD_PUBLICATION);

    private static EnsemblTranscriptDeletion.Facts clean() {
        return new EnsemblTranscriptDeletion.Facts(EnsemblTranscriptLoader.OWNER_ZDB_ID, "TSCRIPT", Set.of("ZDB-PUB-261208-1"),
                List.of(), List.of(), Set.of());
    }

    @Test
    public void aTranscriptTheLoadCreatedAndNobodyTouchedMayBeDeleted() {
        assertTrue(EnsemblTranscriptDeletion.holds(clean(), PUBS).isEmpty());
    }

    @Test
    public void bothLoadPublicationsAreTheLoads() {
        var f = new EnsemblTranscriptDeletion.Facts(EnsemblTranscriptLoader.OWNER_ZDB_ID, "TSCRIPT",
                Set.of("ZDB-PUB-261208-1", EnsemblDatabase.OLD_LOAD_PUBLICATION), List.of(), List.of(), Set.of());
        assertTrue(EnsemblTranscriptDeletion.holds(f, PUBS).isEmpty());
    }

    @Test
    public void anotherOwnerBlocks() {
        var f = new EnsemblTranscriptDeletion.Facts("ZDB-PERS-1", "TSCRIPT", Set.of(), List.of(), List.of(), Set.of());
        assertEquals(1, EnsemblTranscriptDeletion.holds(f, PUBS).size());
        assertTrue(EnsemblTranscriptDeletion.holds(f, PUBS).get(0).contains("ZDB-PERS-1"));
    }

    @Test
    public void aNonLoadAttributionBlocksAndIsNamed() {
        var f = new EnsemblTranscriptDeletion.Facts(EnsemblTranscriptLoader.OWNER_ZDB_ID, "TSCRIPT",
                Set.of("ZDB-PUB-261208-1", "ZDB-PUB-990101-1"), List.of(), List.of(), Set.of());
        var holds = EnsemblTranscriptDeletion.holds(f, PUBS);
        assertEquals(1, holds.size());
        assertTrue(holds.get(0).contains("ZDB-PUB-990101-1"));
    }

    @Test
    public void anotherRelationshipOrLinkBlocks() {
        var f = new EnsemblTranscriptDeletion.Facts(EnsemblTranscriptLoader.OWNER_ZDB_ID, "TSCRIPT", Set.of(),
                List.of("'clone contains transcript' ZDB-CLONE-1 -> ZDB-TSCRIPT-1"), List.of("OTTDART0001"), Set.of());
        assertEquals(2, EnsemblTranscriptDeletion.holds(f, PUBS).size());
    }

    @Test
    public void aRowInAnyOtherTableBlocksAndNamesTheTable() {
        var f = new EnsemblTranscriptDeletion.Facts(EnsemblTranscriptLoader.OWNER_ZDB_ID, "TSCRIPT", Set.of(), List.of(), List.of(),
                Set.of("data_alias.dalias_data_zdb_id"));
        var holds = EnsemblTranscriptDeletion.holds(f, PUBS);
        assertEquals(1, holds.size());
        assertTrue(holds.get(0).contains("data_alias.dalias_data_zdb_id"));
    }

    @Test
    public void capIsAtOrAboveThePercentOfTheOwnedTranscripts() {
        assertFalse(EnsemblTranscriptDeletion.exceedsCap(0, 100, 10));
        assertFalse(EnsemblTranscriptDeletion.exceedsCap(9, 100, 10));
        assertTrue(EnsemblTranscriptDeletion.exceedsCap(10, 100, 10));
        assertTrue(EnsemblTranscriptDeletion.exceedsCap(1, 0, 10));
        assertFalse(EnsemblTranscriptDeletion.exceedsCap(0, 0, 10));
    }

    @Test
    public void planCountsOnlyTheDeletableOnes() {
        var c = new EnsemblTranscriptDeletion.Candidate("ENSDARG1", "ENSDART1", "ZDB-TSCRIPT-1", EnsemblTranscriptDeletion.Kind.UNLINKED, Set.of("ZDB-GENE-1"), null);
        var plan = new EnsemblTranscriptDeletion.Plan(List.of(
                new EnsemblTranscriptDeletion.Decision(c, List.of(), List.of("ZDB-TSCRIPT-1")),
                new EnsemblTranscriptDeletion.Decision(c, List.of("owner"), List.of("ZDB-TSCRIPT-1"))), 20);
        assertEquals(1, plan.deletions());
        assertEquals(1, plan.blocked());
        assertEquals(5.0, plan.percent(), 0.001);
        assertFalse(plan.exceedsCap(10));
        assertTrue(plan.exceedsCap(5));
    }

    @Test
    public void everyManagedPublicationIsTheLoadsNotOnlyTheCurrentOne() {
        // review 4928524509: transcripts attributed to another managed publication must not be held as curated
        var f = new EnsemblTranscriptDeletion.Facts(EnsemblTranscriptLoader.OWNER_ZDB_ID, "TSCRIPT", Set.of("ZDB-PUB-261208-14", "ZDB-PUB-261211-1"),
                List.of(), List.of(), Set.of());
        assertFalse(EnsemblTranscriptDeletion.holds(f, Set.of("ZDB-PUB-261208-14", EnsemblDatabase.OLD_LOAD_PUBLICATION)).isEmpty());
        assertTrue(EnsemblTranscriptDeletion.holds(f, Set.of("ZDB-PUB-261208-14", "ZDB-PUB-261211-1", EnsemblDatabase.OLD_LOAD_PUBLICATION)).isEmpty());
    }

    @Test
    public void theReplacedDataTableIsExpectedOnALoadTranscript() {
        // review 4928524525: the load's own (old -> new) row must not count as curation
        assertTrue(EnsemblTranscriptDeletion.EXPECTED_TABLES.contains("zdb_replaced_data"));
    }

    private static EnsemblTranscriptDeletion.Candidate cand(EnsemblTranscriptDeletion.Kind kind) {
        return new EnsemblTranscriptDeletion.Candidate("ENSDARG1", "ENSDART00000000001", "ZDB-TSCRIPT-1", kind, Set.of("ZDB-GENE-A"),
                kind == EnsemblTranscriptDeletion.Kind.MOVED ? "ZDB-GENE-B" : null);
    }

    @Test
    public void aMovedTranscriptWhoseNewNameIsTakenByAnotherMarkerIsHeld() {
        // review 4928524552
        var holds = EnsemblTranscriptDeletion.nameHolds(List.of(cand(EnsemblTranscriptDeletion.Kind.MOVED)), java.util.Map.of("ensdart00000000001", "ZDB-TSCRIPT-9"));
        assertEquals(Set.of("ZDB-TSCRIPT-1"), holds.keySet());
        assertTrue(holds.get("ZDB-TSCRIPT-1").contains("ZDB-TSCRIPT-9"));
        assertTrue(holds.get("ZDB-TSCRIPT-1").contains("ZDB-GENE-B"));
    }

    @Test
    public void theNameHeldByTheTranscriptItselfOrByNobodyOrAnUnlinkedCandidateHoldsNothing() {
        assertTrue(EnsemblTranscriptDeletion.nameHolds(List.of(cand(EnsemblTranscriptDeletion.Kind.MOVED)), java.util.Map.of("ensdart00000000001", "ZDB-TSCRIPT-1")).isEmpty());
        assertTrue(EnsemblTranscriptDeletion.nameHolds(List.of(cand(EnsemblTranscriptDeletion.Kind.MOVED)), java.util.Map.of()).isEmpty());
        assertTrue(EnsemblTranscriptDeletion.nameHolds(List.of(cand(EnsemblTranscriptDeletion.Kind.UNLINKED)), java.util.Map.of("ensdart00000000001", "ZDB-TSCRIPT-9")).isEmpty());
    }
}
