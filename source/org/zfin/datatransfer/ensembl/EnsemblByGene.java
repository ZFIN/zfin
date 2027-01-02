package org.zfin.datatransfer.ensembl;

import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;

import java.util.*;

/**
 * The "By gene" section of the load report: what the run decided for each ENSDARG and ZFIN gene on one assembly, with the evidence
 * behind it. Built from the matcher's in-memory result, nothing is stored. Rows: every candidate pair; every existing link that was
 * removed or is manual (links that are simply kept are not repeated); and every ENSDARG that Ensembl's xref gives a ZFIN gene but
 * that has no candidate and no link ({@code NO_NCBI_CANDIDATE}), so an ENSDARG with no gene can be found too.
 *
 * <p>Seven columns, so the table fits a screen: the evidence (source and NCBI Gene IDs with the 1:1 / N:1 shape, the xref and UniProt
 * state and the genes they name, biotype and ZFIN type, build 55) is one short labelled text, empty parts left out. "Link before this
 * run" is the kind of the link ZFIN had before the run (OWNED, MANUAL or MIXED), so a removed link shows a link that is gone now and
 * a newly loaded one shows none.
 */
final class EnsemblByGene {

    /** The columns, in the order of {@link #rows}: key and title. */
    static final String[][] COLUMNS = {
            {"assembly", "Assembly"}, {"gene", "ZFIN gene"}, {"symbol", "Symbol"}, {"ensdarg", "ENSDARG"}, {"outcome", "Outcome"},
            {"evidence", "Evidence"}, {"linkBefore", "Link before this run"}};

    private EnsemblByGene() {
    }

    static List<String[]> rows(String assembly, Input input, Result result, EnsemblXrefFile xref) {
        Resolver ids = new Resolver(input);
        Map<String, Set<String>> ncbiIds = new TreeMap<>();
        input.zfinNcbiIds().forEach((g, v) -> ncbiIds.computeIfAbsent(ids.resolve(g), k -> new TreeSet<>()).addAll(v));
        // the links ZFIN had before this run (LinkResult describes the existing links), by gene and ENSDARG
        Map<String, LinkResult> linkBefore = new HashMap<>();
        for (LinkResult l : result.links()) {
            linkBefore.put(l.zdbId() + "|" + l.ensdarg(), l);
        }
        List<String[]> rows = new ArrayList<>();
        Set<String> seenEnsdargs = new HashSet<>();
        for (PairResult p : result.pairs()) {
            seenEnsdargs.add(p.ensdarg());
            ZfinGene g = input.zfinGenes().get(p.zdbId());
            List<String> evidence = new ArrayList<>();
            if (p.blockedBy() != null) {
                evidence.add("manual link: " + p.blockedBy());
            }
            String ncbi = join(ncbiIds.get(p.zdbId()));
            evidence.add((p.source() == Source.NCBI ? "NCBI " + ncbi : "z11 bridge" + (ncbi.isEmpty() ? "" : ", NCBI " + ncbi)) + " (" + shape(p.sorting()) + ")");
            evidence.add("xref " + p.xref() + (p.xrefGenes().isEmpty() ? "" : ": " + join(p.xrefGenes())));
            evidence.add("UniProt " + p.uniprot() + (join(input.xrefUniprot().get(p.ensdarg())).isEmpty() ? "" : ": " + join(input.xrefUniprot().get(p.ensdarg())))
                    + (p.uniprotGenes().isEmpty() ? "" : " (ZFIN " + join(p.uniprotGenes()) + ")"));
            if (p.uniprotAgreesWithNcbiNotXref()) {
                evidence.add("UniProt agrees with NCBI, not the xref");
            }
            types(evidence, input.geneBiotypes().get(p.ensdarg()), g);
            if (p.build55Only()) {
                evidence.add("build 55 only");
            }
            LinkResult before = linkBefore.get(p.zdbId() + "|" + p.ensdarg());
            rows.add(row(assembly, p.ensdarg(), p.zdbId(), g, p.outcome().name(), evidence, before));
        }
        for (LinkResult l : result.links()) {
            seenEnsdargs.add(l.ensdarg());
            if (l.outcome() == LinkOutcome.ALREADY_LOADED || l.outcome() == LinkOutcome.KEPT_Z11_BRIDGE) {
                continue;
            }
            String outcome = l.outcome() == LinkOutcome.REMOVED ? "REMOVED_" + l.reason() : l.outcome().name();
            List<String> evidence = new ArrayList<>();
            if (l.action() != Action.NONE) {
                evidence.add("action " + l.action());
            }
            if (!l.disagreeing().isEmpty()) {
                evidence.add("disagreeing: " + String.join("|", l.disagreeing()));
            }
            if (l.source() != null) {
                evidence.add("source " + l.source().name());
            }
            String ncbi = join(ncbiIds.get(l.zdbId()));
            if (!ncbi.isEmpty()) {
                evidence.add("NCBI " + ncbi);
            }
            String xrefGenes = join(ids.genes(input.xrefZfinGenes().get(l.ensdarg())));
            if (!xrefGenes.isEmpty()) {
                evidence.add("xref: " + xrefGenes);
            }
            String uniprot = join(input.xrefUniprot().get(l.ensdarg()));
            if (!uniprot.isEmpty()) {
                evidence.add("UniProt " + uniprot);
            }
            ZfinGene g = input.zfinGenes().get(l.zdbId());
            types(evidence, input.geneBiotypes().get(l.ensdarg()), g);
            if (l.build55Only()) {
                evidence.add("build 55 only");
            }
            rows.add(row(assembly, l.ensdarg(), l.zdbId(), g, outcome, evidence, l));
        }
        for (Map.Entry<String, Set<String>> x : xref.zfinIdsByEnsdarg().entrySet()) {
            if (seenEnsdargs.contains(x.getKey()) || !input.geneBiotypes().containsKey(x.getKey())) {
                continue;
            }
            Set<String> genes = ids.genes(x.getValue());
            if (genes.isEmpty()) {
                continue;
            }
            List<String> evidence = new ArrayList<>();
            evidence.add("Ensembl's xref names " + join(genes) + ", but NCBI and the z11 bridge give this ENSDARG to no gene");
            String uniprot = join(input.xrefUniprot().get(x.getKey()));
            if (!uniprot.isEmpty()) {
                evidence.add("UniProt " + uniprot);
            }
            types(evidence, input.geneBiotypes().get(x.getKey()), null);
            rows.add(row(assembly, x.getKey(), "", null, "NO_NCBI_CANDIDATE", evidence, null));
        }
        return rows;
    }

    private static String shape(Sorting sorting) {
        return switch (sorting.name()) {
            case "ONE_TO_ONE" -> "1:1";
            case "ONE_TO_N" -> "1:N";
            case "N_TO_ONE" -> "N:1";
            case "N_TO_M" -> "N:M";
            default -> sorting.name();
        };
    }

    private static void types(List<String> evidence, String biotype, ZfinGene gene) {
        List<String> t = new ArrayList<>();
        if (biotype != null && !biotype.isEmpty()) {
            t.add("biotype " + biotype);
        }
        if (gene != null && gene.type() != null && !gene.type().isEmpty()) {
            t.add("ZFIN type " + gene.type());
        }
        if (!t.isEmpty()) {
            evidence.add(String.join(", ", t));
        }
    }

    private static String join(Collection<String> values) {
        return values == null ? "" : String.join("|", new TreeSet<>(values));
    }

    private static String[] row(String assembly, String ensdarg, String zdb, ZfinGene gene, String outcome, List<String> evidence, LinkResult before) {
        return new String[]{assembly, zdb == null ? "" : zdb, gene == null ? "" : gene.symbol(), ensdarg, outcome, String.join("; ", evidence),
                before == null ? "" : before.kind().toString()};
    }
}
