package org.zfin.datatransfer.panther;

import org.junit.Test;
import org.zfin.datatransfer.panther.PantherFile.Entry;
import org.zfin.datatransfer.panther.PantherLinkDiff.ExistingLink;
import org.zfin.datatransfer.panther.PantherLinkDiff.Outcome;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PantherLinkDiffTest {

    private static final String LOAD = "ZDB-PUB-170810-14";
    private static final String CURATOR = "ZDB-PUB-111111-1";

    private static ExistingLink link(String id, String gene, String family, String... pubs) {
        return new ExistingLink(id, gene, family, Set.of(pubs));
    }

    private static PantherLinkDiff diff(List<Entry> desired, List<ExistingLink> existing) {
        return PantherLinkDiff.diff(desired, existing, LOAD);
    }

    @Test
    public void newPairIsAdded() {
        PantherLinkDiff diff = diff(List.of(new Entry("ZDB-GENE-1", "PTHR1")), List.of());
        assertEquals(1, diff.count(Outcome.ADDED));
        assertNull(diff.changes(Outcome.ADDED).get(0).linkZdbId());
        assertTrue(diff.changesAnything());
    }

    @Test
    public void ownedLinkStillInTheFileIsKeptUntouched() {
        PantherLinkDiff diff = diff(List.of(new Entry("ZDB-GENE-1", "PTHR1")), List.of(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD)));
        assertEquals(1, diff.count(Outcome.KEPT));
        assertEquals("ZDB-DBLINK-1", diff.changes(Outcome.KEPT).get(0).linkZdbId());
        assertFalse(diff.changesAnything());
    }

    @Test
    public void ownedLinkGoneFromTheFileIsRemoved() {
        PantherLinkDiff diff = diff(List.of(), List.of(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD)));
        assertEquals(1, diff.count(Outcome.REMOVED));
        assertEquals(1, diff.removals());
    }

    @Test
    public void curatorLinkThatTheFileConfirmsGainsTheLoadAttribution() {
        PantherLinkDiff diff = diff(List.of(new Entry("ZDB-GENE-1", "PTHR1")), List.of(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", CURATOR)));
        assertEquals(1, diff.count(Outcome.LOAD_ATTRIBUTION_ADDED));
        assertEquals(Set.of(CURATOR), diff.changes(Outcome.LOAD_ATTRIBUTION_ADDED).get(0).otherPubs());
        assertEquals(0, diff.removals());
    }

    @Test
    public void curatorLinkNotInTheFileIsNeverRemoved() {
        PantherLinkDiff diff = diff(List.of(), List.of(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR9", CURATOR)));
        assertEquals(1, diff.count(Outcome.MANUAL_LINK_NOT_IN_FILE));
        assertEquals(0, diff.count(Outcome.REMOVED));
        assertEquals(0, diff.removals());
        assertFalse(diff.changesAnything());
    }

    @Test
    public void linkWithBothAttributionsLeavingTheFileLosesOnlyTheLoadAttribution() {
        PantherLinkDiff diff = diff(List.of(), List.of(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD, CURATOR)));
        assertEquals(0, diff.count(Outcome.REMOVED));
        assertEquals(1, diff.count(Outcome.LOAD_ATTRIBUTION_REMOVED));
        assertEquals(Set.of(CURATOR), diff.changes(Outcome.LOAD_ATTRIBUTION_REMOVED).get(0).otherPubs());
        assertEquals(1, diff.removals());
    }

    @Test
    public void linkWithBothAttributionsStillInTheFileIsKept() {
        PantherLinkDiff diff = diff(List.of(new Entry("ZDB-GENE-1", "PTHR1")), List.of(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD, CURATOR)));
        assertEquals(1, diff.count(Outcome.KEPT));
        assertFalse(diff.changesAnything());
    }

    @Test
    public void sameFileAgainChangesNothing() {
        List<Entry> file = List.of(new Entry("ZDB-GENE-1", "PTHR1"), new Entry("ZDB-GENE-2", "PTHR2"));
        List<ExistingLink> afterFirstRun = new ArrayList<>();
        PantherLinkDiff first = diff(file, afterFirstRun);
        assertEquals(2, first.count(Outcome.ADDED));
        afterFirstRun.add(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD));
        afterFirstRun.add(link("ZDB-DBLINK-2", "ZDB-GENE-2", "PTHR2", LOAD));
        PantherLinkDiff second = diff(file, afterFirstRun);
        assertFalse(second.changesAnything());
        assertEquals(2, second.count(Outcome.KEPT));
    }

    @Test
    public void removalCapIsAShareOfTheOwnedLinks() {
        List<ExistingLink> existing = new ArrayList<>();
        List<Entry> file = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            existing.add(link("ZDB-DBLINK-" + i, "ZDB-GENE-" + i, "PTHR1", LOAD));
            if (i >= 10) {
                file.add(new Entry("ZDB-GENE-" + i, "PTHR1"));
            }
        }
        PantherLinkDiff tenPercent = diff(file, existing);
        assertEquals(10, tenPercent.removals());
        assertFalse("exactly at the limit is allowed", tenPercent.exceedsRemovalCap(10));
        assertTrue(tenPercent.exceedsRemovalCap(9.9));

        file.remove(0);
        assertTrue("11 of 100 is over 10%", diff(file, existing).exceedsRemovalCap(10));
    }

    @Test
    public void curatorLinksAreNotInTheCapBase() {
        List<ExistingLink> existing = new ArrayList<>();
        existing.add(link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD));
        for (int i = 0; i < 99; i++) {
            existing.add(link("ZDB-DBLINK-M" + i, "ZDB-GENE-M" + i, "PTHR9", CURATOR));
        }
        PantherLinkDiff diff = diff(List.of(), existing);
        assertEquals(1, diff.ownedBefore());
        assertTrue("the one owned link going is 100% of what the load owns", diff.exceedsRemovalCap(10));
    }

    @Test
    public void nothingOwnedMeansNoCap() {
        assertFalse(diff(List.of(new Entry("ZDB-GENE-1", "PTHR1")), List.of()).exceedsRemovalCap(0));
    }

    @Test
    public void everyOutcomeAtOnce() {
        List<ExistingLink> existing = List.of(
                link("ZDB-DBLINK-1", "ZDB-GENE-1", "PTHR1", LOAD),            // kept
                link("ZDB-DBLINK-2", "ZDB-GENE-2", "PTHR2", LOAD),            // removed
                link("ZDB-DBLINK-3", "ZDB-GENE-3", "PTHR3", CURATOR),         // confirmed
                link("ZDB-DBLINK-4", "ZDB-GENE-4", "PTHR4", LOAD, CURATOR),   // load attribution removed
                link("ZDB-DBLINK-5", "ZDB-GENE-5", "PTHR5", CURATOR));        // curator link, not in file
        List<Entry> file = List.of(new Entry("ZDB-GENE-1", "PTHR1"), new Entry("ZDB-GENE-3", "PTHR3"), new Entry("ZDB-GENE-6", "PTHR6"));
        PantherLinkDiff diff = diff(file, existing);
        assertEquals(1, diff.count(Outcome.KEPT));
        assertEquals(1, diff.count(Outcome.REMOVED));
        assertEquals(1, diff.count(Outcome.LOAD_ATTRIBUTION_ADDED));
        assertEquals(1, diff.count(Outcome.LOAD_ATTRIBUTION_REMOVED));
        assertEquals(1, diff.count(Outcome.MANUAL_LINK_NOT_IN_FILE));
        assertEquals(1, diff.count(Outcome.ADDED));
        assertEquals(2, diff.removals());
        assertEquals(3, diff.ownedBefore());
    }
}
