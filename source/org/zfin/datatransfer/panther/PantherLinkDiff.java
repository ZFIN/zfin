package org.zfin.datatransfer.panther;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Works out what the Panther load does to the PANTHER db_links, from the pairs in the file and the links in the
 * database. Pure: no database, so the rules can be tested on in-memory data.
 *
 * <p>The load owns the links attributed to its publication, and only those. A link a curator made (attributed to
 * another publication, with no attribution to the load's) is never removed. For each link and pair:
 * <ul>
 *   <li>in the file, no link: {@link Outcome#ADDED}</li>
 *   <li>in the file, owned link: {@link Outcome#KEPT}, untouched, the same ZDB ID</li>
 *   <li>in the file, curator link: {@link Outcome#LOAD_ATTRIBUTION_ADDED}, the link gains the load's attribution</li>
 *   <li>not in the file, owned link attributed only to the load: {@link Outcome#REMOVED}</li>
 *   <li>not in the file, owned link that also has another attribution: {@link Outcome#LOAD_ATTRIBUTION_REMOVED}, the
 *       link stays with its other attributions and a curator should look at it</li>
 *   <li>not in the file, curator link: {@link Outcome#MANUAL_LINK_NOT_IN_FILE}, nothing to do</li>
 * </ul>
 */
public final class PantherLinkDiff {

    public enum Outcome {
        ADDED,
        REMOVED,
        LOAD_ATTRIBUTION_ADDED,
        LOAD_ATTRIBUTION_REMOVED,
        MANUAL_LINK_NOT_IN_FILE,
        KEPT
    }

    /** A PANTHER db_link as it is in the database, with the publications that attribute it. */
    public record ExistingLink(String zdbId, String geneZdbId, String pantherId, Set<String> attributedTo) {
    }

    /**
     * @param linkZdbId  the existing link; null for {@link Outcome#ADDED}, whose ZDB ID the database gives it
     * @param otherPubs  the publications other than the load's that attribute the link
     */
    public record Change(Outcome outcome, String geneZdbId, String pantherId, String linkZdbId, Set<String> otherPubs) {
    }

    private final List<Change> changes;
    private final Map<Outcome, Integer> counts = new HashMap<>();
    private final int ownedBefore;

    private PantherLinkDiff(List<Change> changes, int ownedBefore) {
        this.changes = changes;
        this.ownedBefore = ownedBefore;
        for (Change change : changes) {
            counts.merge(change.outcome(), 1, Integer::sum);
        }
    }

    /**
     * @param desired the pairs in the file that may be loaded (genes that are not in ZFIN already left out)
     * @param existing every PANTHER db_link
     * @param loadPub the publication the load attributes its links to
     */
    public static PantherLinkDiff diff(Collection<PantherFile.Entry> desired, Collection<ExistingLink> existing, String loadPub) {
        Set<PantherFile.Entry> wanted = new LinkedHashSet<>(desired);
        Set<PantherFile.Entry> present = new LinkedHashSet<>();
        List<Change> changes = new ArrayList<>();
        int owned = 0;
        for (ExistingLink link : existing) {
            PantherFile.Entry key = new PantherFile.Entry(link.geneZdbId(), link.pantherId());
            present.add(key);
            boolean ownedLink = link.attributedTo().contains(loadPub);
            Set<String> others = new TreeSet<>(link.attributedTo());
            others.remove(loadPub);
            if (ownedLink) {
                owned++;
            }
            Outcome outcome;
            if (wanted.contains(key)) {
                outcome = ownedLink ? Outcome.KEPT : Outcome.LOAD_ATTRIBUTION_ADDED;
            } else if (!ownedLink) {
                outcome = Outcome.MANUAL_LINK_NOT_IN_FILE;
            } else {
                outcome = others.isEmpty() ? Outcome.REMOVED : Outcome.LOAD_ATTRIBUTION_REMOVED;
            }
            changes.add(new Change(outcome, link.geneZdbId(), link.pantherId(), link.zdbId(), others));
        }
        for (PantherFile.Entry entry : wanted) {
            if (!present.contains(entry)) {
                changes.add(new Change(Outcome.ADDED, entry.geneZdbId(), entry.pantherId(), null, Set.of()));
            }
        }
        return new PantherLinkDiff(changes, owned);
    }

    public List<Change> changes() {
        return changes;
    }

    public List<Change> changes(Outcome outcome) {
        return changes.stream().filter(c -> c.outcome() == outcome).toList();
    }

    public int count(Outcome outcome) {
        return counts.getOrDefault(outcome, 0);
    }

    /** The links attributed to the load's publication before the run. */
    public int ownedBefore() {
        return ownedBefore;
    }

    /** What the run takes away from what the load owns: links deleted, and load attributions taken off curator links. */
    public int removals() {
        return count(Outcome.REMOVED) + count(Outcome.LOAD_ATTRIBUTION_REMOVED);
    }

    /** True if the removals are more than {@code maxPercent} percent of the owned links. Nothing owned, nothing to cap. */
    public boolean exceedsRemovalCap(double maxPercent) {
        return ownedBefore > 0 && removals() * 100.0 > maxPercent * ownedBefore;
    }

    /** True if the run changes the database at all. */
    public boolean changesAnything() {
        return count(Outcome.ADDED) + count(Outcome.REMOVED) + count(Outcome.LOAD_ATTRIBUTION_ADDED)
                + count(Outcome.LOAD_ATTRIBUTION_REMOVED) > 0;
    }
}
