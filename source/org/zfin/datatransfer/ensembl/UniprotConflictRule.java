package org.zfin.datatransfer.ensembl;

import java.util.Set;

import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.State;

/**
 * What counts as a UniProt conflict (the team's decision, ZFIN-10629): <b>a conflict when any UniProt accession Ensembl
 * lists for the ENSDARG is on a ZFIN gene other than the candidate gene A</b>. Whether A has UniProt accessions, or shares
 * one with the other gene, does not matter. Ensembl's accessions that are on no ZFIN gene, or none listed, are no opinion.
 *
 * <p>Wiki cases (A is the candidate, B another ZFIN gene): 1 paralog mix-up (A: P999; B: Q111; Ensembl: Q111); 2 several,
 * no overlap (A: P999, P888; B: Q222; Ensembl: Q111, Q222); 3 partial agreement (A: Q111; B: Q222; Ensembl: Q111, Q222);
 * 4 shared accession (A and B both Q111; Ensembl: Q111); 5 A has none (B: Q111; Ensembl: Q111): all conflicts.
 * 6 points nowhere (A: P999; Ensembl: Q111, on no gene) and 7 Ensembl lists none: no conflict.
 */
public final class UniprotConflictRule {

    private UniprotConflictRule() {
    }

    /**
     * @param candidate     the ZFIN gene A
     * @param uniprotGenes  the (resolved, known) ZFIN genes carrying any of the accessions Ensembl lists for the ENSDARG
     * @return CONFLICT if one of them is not A; AGREE if A is the only one; NONE if there are none
     */
    public static State evaluate(String candidate, Set<String> uniprotGenes) {
        for (String g : uniprotGenes) {
            if (!g.equals(candidate)) {
                return State.CONFLICT;
            }
        }
        return uniprotGenes.isEmpty() ? State.NONE : State.AGREE;
    }
}
