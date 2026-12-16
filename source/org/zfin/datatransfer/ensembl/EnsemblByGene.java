package org.zfin.datatransfer.ensembl;

import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;

import java.util.*;

/**
 * The "By gene" section of the load report: what the run decided for each ENSDARG and ZFIN gene on one assembly, with the evidence
 * behind it. Built from the matcher's in-memory result, nothing is stored. Rows: every candidate pair; every existing link that was
 * removed or is manual (links that are simply kept are not repeated); and every ENSDARG that Ensembl's xref gives a ZFIN gene but
 * that has no candidate and no link ({@code NO_NCBI_CANDIDATE}), so an ENSDARG with no gene can be found too.
 */
final class EnsemblByGene {

    /** The columns, in the order of {@link #rows}. */
    static final String[][] COLUMNS = {
            {"assembly", "Assembly"}, {"gene", "ZFIN gene"}, {"symbol", "Symbol"}, {"ensdarg", "ENSDARG"}, {"outcome", "Outcome"},
            {"detail", "Detail"}, {"source", "Source"}, {"sorting", "Sorting"}, {"ncbi", "NCBI Gene IDs"}, {"xrefState", "Xref"},
            {"xrefGenes", "Xref ZFIN genes"}, {"uniprotState", "UniProt"}, {"uniprotAccessions", "UniProt accessions"},
            {"uniprotGenes", "UniProt ZFIN genes"}, {"uniprotAgrees", "UniProt agrees with NCBI, not xref"},
            {"biotype", "Ensembl biotype"}, {"zfinType", "ZFIN type"}, {"build55Only", "Build 55 only"}, {"currentLink", "Current link"}};

    private EnsemblByGene() {
    }

    static List<String[]> rows(String assembly, Input input, Result result, EnsemblXrefFile xref) {
        Resolver ids = new Resolver(input);
        Map<String, Set<String>> ncbiIds = new TreeMap<>();
        input.zfinNcbiIds().forEach((g, v) -> ncbiIds.computeIfAbsent(ids.resolve(g), k -> new TreeSet<>()).addAll(v));
        Map<String, String> currentLink = new HashMap<>();
        for (LinkResult l : result.links()) {
            currentLink.put(l.zdbId() + "|" + l.ensdarg(), l.kind() + " link, attributions " + String.join("|", l.attributions()));
        }
        List<String[]> rows = new ArrayList<>();
        Set<String> seenEnsdargs = new HashSet<>();
        for (PairResult p : result.pairs()) {
            seenEnsdargs.add(p.ensdarg());
            ZfinGene g = input.zfinGenes().get(p.zdbId());
            rows.add(row(assembly, p.ensdarg(), p.zdbId(), g, p.outcome().name(), p.blockedBy() == null ? "" : "manual link: " + p.blockedBy(),
                    p.source().name(), p.sorting().name(), join(ncbiIds.get(p.zdbId())), p.xref().name(), join(p.xrefGenes()), p.uniprot().name(),
                    join(input.xrefUniprot().get(p.ensdarg())), join(p.uniprotGenes()), p.uniprotAgreesWithNcbiNotXref(),
                    input.geneBiotypes().get(p.ensdarg()), p.build55Only(), currentLink.getOrDefault(p.zdbId() + "|" + p.ensdarg(), "")));
        }
        for (LinkResult l : result.links()) {
            seenEnsdargs.add(l.ensdarg());
            if (l.outcome() == LinkOutcome.ALREADY_LOADED || l.outcome() == LinkOutcome.KEPT_Z11_BRIDGE) {
                continue;
            }
            String outcome = l.outcome() == LinkOutcome.REMOVED ? "REMOVED_" + l.reason() : l.outcome().name();
            String detail = l.kind() + " link, attributions " + String.join("|", l.attributions())
                    + (l.action() == Action.NONE ? "" : ", action " + l.action())
                    + (l.disagreeing().isEmpty() ? "" : ", disagreeing " + String.join("|", l.disagreeing()));
            rows.add(row(assembly, l.ensdarg(), l.zdbId(), input.zfinGenes().get(l.zdbId()), outcome, detail,
                    l.source() == null ? "" : l.source().name(), "", join(ncbiIds.get(l.zdbId())), "",
                    join(ids.genes(input.xrefZfinGenes().get(l.ensdarg()))), "", join(input.xrefUniprot().get(l.ensdarg())), "", false,
                    input.geneBiotypes().get(l.ensdarg()), l.build55Only(), currentLink.get(l.zdbId() + "|" + l.ensdarg())));
        }
        for (Map.Entry<String, Set<String>> x : xref.zfinIdsByEnsdarg().entrySet()) {
            if (seenEnsdargs.contains(x.getKey()) || !input.geneBiotypes().containsKey(x.getKey())) {
                continue;
            }
            Set<String> genes = ids.genes(x.getValue());
            if (genes.isEmpty()) {
                continue;
            }
            rows.add(row(assembly, x.getKey(), "", null, "NO_NCBI_CANDIDATE",
                    "Ensembl's xref names a ZFIN gene, but NCBI and the z11 bridge give this ENSDARG to none", "", "", "", "NONE", join(genes),
                    "", join(input.xrefUniprot().get(x.getKey())), "", false, input.geneBiotypes().get(x.getKey()), false, ""));
        }
        return rows;
    }

    private static String join(Collection<String> values) {
        return values == null ? "" : String.join("|", new TreeSet<>(values));
    }

    private static String[] row(String assembly, String ensdarg, String zdb, ZfinGene gene, String outcome, String detail, String source,
                                String sorting, String ncbi, String xrefState, String xrefGenes, String uniprotState, String accessions,
                                String uniprotGenes, boolean agrees, String biotype, boolean build55, String currentLink) {
        return new String[]{assembly, zdb == null ? "" : zdb, gene == null ? "" : gene.symbol(), ensdarg, outcome, detail, source, sorting, ncbi,
                xrefState, xrefGenes, uniprotState, accessions, uniprotGenes, agrees ? "yes" : "", biotype == null ? "" : biotype,
                gene == null ? "" : gene.type() == null ? "" : gene.type(), build55 ? "yes" : "", currentLink == null ? "" : currentLink};
    }
}
