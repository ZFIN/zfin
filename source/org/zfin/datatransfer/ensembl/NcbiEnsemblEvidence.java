package org.zfin.datatransfer.ensembl;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What NCBI says about which ENSDARGs belong to which NCBI Gene ID: {@code gene2ensembl} for the assemblies Ensembl
 * annotated recently, or the frozen union of two {@code zf_gene_info} builds for GRCz12tu (see
 * {@link FrozenNcbiEnsemblHistory}).
 *
 * @param ensdargsByGeneId NCBI Gene ID to ENSDARGs, unversioned
 * @param build55OnlyPairs pairs ({@link #pairKey}) that only the older NCBI build lists; empty for gene2ensembl
 * @param description      one line naming the source, for the reports
 */
public record NcbiEnsemblEvidence(Map<String, Set<String>> ensdargsByGeneId, Set<String> build55OnlyPairs,
                                  String description) {

    public static String pairKey(String ncbiGeneId, String ensdarg) {
        return ncbiGeneId + "|" + ensdarg;
    }

    public Set<String> ensdargs(String ncbiGeneId) {
        return ensdargsByGeneId.getOrDefault(ncbiGeneId, Set.of());
    }

    public boolean isBuild55Only(String ncbiGeneId, String ensdarg) {
        return build55OnlyPairs.contains(pairKey(ncbiGeneId, ensdarg));
    }

    /** Every pair, as sorted {@code geneId|ensdarg} keys. */
    public Set<String> allPairs() {
        Set<String> all = new TreeSet<>();
        ensdargsByGeneId.forEach((g, es) -> es.forEach(e -> all.add(pairKey(g, e))));
        return all;
    }
}
