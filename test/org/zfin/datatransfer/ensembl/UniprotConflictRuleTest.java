package org.zfin.datatransfer.ensembl;

import org.junit.Test;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.State;

import java.util.*;

import static org.junit.Assert.assertEquals;

/** The UniProt conflict rule against the wiki's seven cases (A is the candidate gene, B another ZFIN gene). */
public class UniprotConflictRuleTest {

    /** zfin: gene to its accessions; ensembl: the accessions Ensembl lists for the ENSDARG. */
    private static State eval(Map<String, Set<String>> zfin, Set<String> ensembl) {
        Set<String> genes = new TreeSet<>();
        zfin.forEach((g, accs) -> {
            if (!Collections.disjoint(accs, ensembl)) {
                genes.add(g);
            }
        });
        return UniprotConflictRule.evaluate("A", genes);
    }

    @Test
    public void case1ParalogMixUp() {
        assertEquals(State.CONFLICT, eval(Map.of("A", Set.of("P999"), "B", Set.of("Q111")), Set.of("Q111")));
    }

    @Test
    public void case2SeveralNoOverlap() {
        assertEquals(State.CONFLICT, eval(Map.of("A", Set.of("P999", "P888"), "B", Set.of("Q222")), Set.of("Q111", "Q222")));
    }

    @Test
    public void case3PartialAgreement() {
        assertEquals(State.CONFLICT, eval(Map.of("A", Set.of("Q111"), "B", Set.of("Q222")), Set.of("Q111", "Q222")));
    }

    @Test
    public void case4SharedAccession() {
        assertEquals(State.CONFLICT, eval(Map.of("A", Set.of("Q111"), "B", Set.of("Q111")), Set.of("Q111")));
    }

    @Test
    public void case5CandidateHasNone() {
        assertEquals(State.CONFLICT, eval(Map.of("B", Set.of("Q111")), Set.of("Q111")));
    }

    @Test
    public void case6PointsNowhere() {
        assertEquals(State.NONE, eval(Map.of("A", Set.of("P999")), Set.of("Q111")));
    }

    @Test
    public void case7EnsemblListsNone() {
        assertEquals(State.NONE, eval(Map.of("A", Set.of("P999"), "B", Set.of("Q111")), Set.of()));
    }

    @Test
    public void agreeWhenOnlyTheCandidateCarriesEnsemblsAccessions() {
        assertEquals(State.AGREE, eval(Map.of("A", Set.of("Q111", "Q222")), Set.of("Q111", "Q222")));
    }
}
