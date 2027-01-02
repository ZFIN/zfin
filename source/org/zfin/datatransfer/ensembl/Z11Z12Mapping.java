package org.zfin.datatransfer.ensembl;

import java.util.*;

/**
 * The GRCz11 to GRCz12 ENSDARG mapping (the "z11 bridge"), built when the load starts from two inputs, so that nobody has to
 * trust a file whose origin is a script:
 * <ol>
 *   <li>the frozen NCBI history ({@code ncbi-ensembl-xref-history.tsv.gz}): every Ensembl xref row of NCBI's
 *   {@code zf_gene_info} snapshots, one row per NCBI Gene ID, ZFIN gene, ENSDARG and assembly (z11, z12tu, z12ab). Over the
 *   snapshots NCBI swapped the Ensembl xrefs of its genes from GRCz11 IDs to GRCz12 IDs, so an old and a new ENSDARG that sat on
 *   the same NCBI gene (or the same ZFIN gene) are the same gene in two assemblies. The snapshots are NCBI-Gene-Load-Java builds
 *   54 to 59 (2026-08-14 to 2026-09-25): 54 to 56 carry the z11 and z12tu IDs, 57 to 59 the z12ab IDs;</li>
 *   <li>ZFIN's own links as they are now: each gene's GRCz11 ENSDARGs ({@code Ensembl(GRCz11)} links) and its NCBI Gene IDs.</li>
 * </ol>
 *
 * <p><b>The rule, in words.</b> Two ENSDARGs of different assemblies are <i>linked</i> when some gene holds both:
 * <ul>
 *   <li>{@code ncbi_gene}: the same NCBI Gene ID has both in the history;</li>
 *   <li>{@code zfin_gene}: the same ZFIN gene has both in the history;</li>
 *   <li>{@code zfin_db}: ZFIN has the z11 ID on the gene now, and the history gives that gene (by its ZDB ID, or by any of its NCBI
 *   Gene IDs in ZFIN) the z12 ID. This only links z11 to z12tu and z11 to z12ab, never z12tu to z12ab.</li>
 * </ul>
 * Links are collected for three pairs: z11-z12tu, z11-z12ab and z12tu-z12ab. The third pair is the <i>hop</i>: when the shared
 * gene changed between the z11-era and the z12ab-era snapshots, a z11 ID has no direct link to its z12ab ID, but it reaches
 * it through its z12tu ID, which is linked to both. A row is one z11 ID with one z12tu and one z12ab ID: take the z11 ID's direct
 * z12tu and z12ab IDs, add the z12tu IDs of its z12ab IDs and the z12ab IDs of its z12tu IDs (the hop), and keep a (z12tu, z12ab)
 * pair when the two are linked to each other, or both are direct. A direct ID that is in no kept pair gets a row of its own with
 * the other side empty.
 *
 * <p><b>Conflicts.</b> A z11 ID whose gene is in doubt is flagged, because its z12 targets may belong to another gene. Such a
 * row is not evidence (the matcher reports it as {@code Z11_BRIDGE_CONFLICT}):
 * {@code gene_mismatch}: the history lists the z11 ID with a ZFIN gene that ZFIN does not have it on now (ZFIN has it on some other
 * gene); {@code zfin_db_multi_gene}: ZFIN has the z11 ID on more than one gene.
 *
 * <p><b>Worked example</b> (a real gene the load keeps through the bridge, {@code KEPT_Z11_BRIDGE}). ZFIN gene
 * ZDB-GENE-110411-199 (si:ch211-274k16.2) has no NCBI Gene ID in ZFIN, so the matcher cannot go through NCBI's gene2ensembl; it uses
 * this mapping instead. ZFIN has the GRCz11 ID ENSDARG00000093862 on it. The history lists the gene with the z12tu ID ENSDARG00160028400
 * (build 55, NCBI Gene 100002907), so {@code zfin_db} links the z11 ID to that z12tu ID. The history never lists the z11 ID with the z12ab
 * ID, so there is no direct z11-z12ab link. But from build 56 the z12tu ID sits on NCBI Gene 147831474 (NCBI renumbered the gene), and
 * from build 57 that same NCBI gene holds the z12ab ID ENSDARG00180047865: the z12tu-z12ab pair is linked by {@code ncbi_gene}. The hop
 * joins them into one row: z11 ENSDARG00000093862, z12tu ENSDARG00160028400, z12ab ENSDARG00180047865. Without the hop this gene would
 * get no z12ab link. A gene that does have an NCBI Gene ID never needs the mapping.
 *
 * <p>Only what the load uses is built: the rows, their conflict flags and the genes behind a conflict (as ZDB IDs).
 */
public final class Z11Z12Mapping {

    static final String Z11 = "z11", Z12TU = "z12tu", Z12AB = "z12ab";
    private static final String[] ASSEMBLIES = {Z11, Z12TU, Z12AB};
    private static final String[][] PAIRS = {{Z11, Z12TU}, {Z11, Z12AB}, {Z12TU, Z12AB}};
    public static final String GENE_MISMATCH = "gene_mismatch", MULTI_GENE = "zfin_db_multi_gene";

    /** One line of the frozen NCBI history: an NCBI gene, its ZFIN gene (empty when NCBI lists none), an ENSDARG and its assembly. */
    public record HistoryRow(String ncbiGeneId, String zfinId, String ensdarg, String assembly) {
    }

    /** One mapping row: a z11 ENSDARG and its z12tu and z12ab ENSDARGs (empty when it has none there). */
    public record Row(String z11, String z12tu, String z12ab, String conflict, String conflictZfinDbGenes, String conflictNcbiGenes) {

        /** The row's GRCz12 ENSDARG for {@code z12tu} or {@code z12ab}; empty when it has none. */
        public String target(String assemblyColumn) {
            return switch (assemblyColumn) {
                case Z12TU -> z12tu;
                case Z12AB -> z12ab;
                default -> "";
            };
        }
    }

    private final List<Row> rows;

    private Z11Z12Mapping(List<Row> rows) {
        this.rows = rows;
    }

    public List<Row> rows() {
        return rows;
    }

    // ---------------------------------------------------------------- building

    /**
     * @param history   the frozen NCBI history rows
     * @param zfinZ11   ZFIN gene to the GRCz11 ENSDARGs ZFIN has on it now (read before this run changes anything)
     * @param zfinNcbi  ZFIN gene to its NCBI Gene IDs in ZFIN now
     */
    public static Z11Z12Mapping build(List<HistoryRow> history, Map<String, Set<String>> zfinZ11, Map<String, Set<String>> zfinNcbi) {
        History h = new History(history);
        // ZFIN's z11 links: only real GRCz11 IDs, and the genes behind each z11 ID
        Map<String, Set<String>> z11OfGene = new TreeMap<>();
        Map<String, Set<String>> genesOfZ11 = new TreeMap<>();
        zfinZ11.forEach((gene, ids) -> ids.stream().filter(id -> id.startsWith("ENSDARG00000")).forEach(id -> {
            z11OfGene.computeIfAbsent(gene, k -> new TreeSet<>()).add(id);
            genesOfZ11.computeIfAbsent(id, k -> new TreeSet<>()).add(gene);
        }));
        List<Group> groups = new ArrayList<>();
        groups.addAll(h.ncbiGeneGroups);
        groups.addAll(h.zfinGeneGroups);
        groups.addAll(zfinDbGroups(h, z11OfGene, zfinNcbi));
        PairLinks tu = new PairLinks(), ab = new PairLinks(), tuAb = new PairLinks();
        linkGroups(groups, new PairLinks[]{tu, ab, tuAb});
        return new Z11Z12Mapping(mappingRows(tu, ab, tuAb, h, genesOfZ11));
    }

    /** Groups of ENSDARGs by assembly that one gene holds. */
    private record Group(Method method, Map<String, Set<String>> byAssembly) {
    }

    private enum Method {NCBI_GENE, ZFIN_GENE, ZFIN_DB}

    /** The history, indexed: the ENSDARGs of each NCBI gene and of each ZFIN gene, and the ZFIN genes listed with each ENSDARG. */
    private static final class History {
        final Map<String, Map<String, Set<String>>> byNcbiGene = new TreeMap<>(), byZfinGene = new TreeMap<>();
        final Map<String, Set<String>> zfinGenesOfEnsdarg = new TreeMap<>();
        final List<Group> ncbiGeneGroups = new ArrayList<>(), zfinGeneGroups = new ArrayList<>();

        History(List<HistoryRow> rows) {
            for (HistoryRow r : rows) {
                byNcbiGene.computeIfAbsent(r.ncbiGeneId(), k -> new TreeMap<>()).computeIfAbsent(r.assembly(), k -> new TreeSet<>()).add(r.ensdarg());
                if (!r.zfinId().isEmpty()) {
                    byZfinGene.computeIfAbsent(r.zfinId(), k -> new TreeMap<>()).computeIfAbsent(r.assembly(), k -> new TreeSet<>()).add(r.ensdarg());
                    zfinGenesOfEnsdarg.computeIfAbsent(r.ensdarg(), k -> new TreeSet<>()).add(r.zfinId());
                }
            }
            byNcbiGene.values().forEach(g -> ncbiGeneGroups.add(new Group(Method.NCBI_GENE, g)));
            byZfinGene.values().forEach(g -> zfinGeneGroups.add(new Group(Method.ZFIN_GENE, g)));
        }

        Set<String> ofNcbiGene(String gene, String assembly) {
            return byNcbiGene.getOrDefault(gene, Map.of()).getOrDefault(assembly, Set.of());
        }

        Set<String> ofZfinGene(String gene, String assembly) {
            return byZfinGene.getOrDefault(gene, Map.of()).getOrDefault(assembly, Set.of());
        }
    }

    /**
     * Method {@code zfin_db}: for each ZFIN gene that has GRCz11 ENSDARGs in ZFIN, those IDs together with the z12 IDs the
     * history gives that gene, by its ZDB ID or by any of its NCBI Gene IDs in ZFIN.
     */
    private static List<Group> zfinDbGroups(History h, Map<String, Set<String>> z11OfGene, Map<String, Set<String>> zfinNcbi) {
        List<Group> groups = new ArrayList<>();
        z11OfGene.forEach((gene, z11Ids) -> {
            Map<String, Set<String>> byAssembly = new TreeMap<>();
            byAssembly.put(Z11, new TreeSet<>(z11Ids));
            for (String assembly : new String[]{Z12TU, Z12AB}) {
                Set<String> ids = new TreeSet<>(h.ofZfinGene(gene, assembly));
                for (String ncbi : zfinNcbi.getOrDefault(gene, Set.of())) {
                    ids.addAll(h.ofNcbiGene(ncbi, assembly));
                }
                byAssembly.put(assembly, ids);
            }
            groups.add(new Group(Method.ZFIN_DB, byAssembly));
        });
        return groups;
    }

    /** The linked ENSDARG pairs of one assembly pair, indexed both ways. */
    private static final class PairLinks {
        final Map<String, Set<String>> forward = new TreeMap<>(), backward = new TreeMap<>();

        void add(String a, String b) {
            forward.computeIfAbsent(a, k -> new TreeSet<>()).add(b);
            backward.computeIfAbsent(b, k -> new TreeSet<>()).add(a);
        }

        boolean linked(String a, String b) {
            return forward.getOrDefault(a, Set.of()).contains(b);
        }

        Set<String> of(String a) {
            return forward.getOrDefault(a, Set.of());
        }

        Set<String> ofSecond(String b) {
            return backward.getOrDefault(b, Set.of());
        }
    }

    /** Links, for every group, each ENSDARG of one assembly with each ENSDARG of the other ({@code zfin_db} never links z12tu to z12ab). */
    private static void linkGroups(List<Group> groups, PairLinks[] links) {
        for (Group g : groups) {
            for (int p = 0; p < PAIRS.length; p++) {
                if (g.method() == Method.ZFIN_DB && !PAIRS[p][0].equals(Z11)) {
                    continue;
                }
                for (String a : g.byAssembly().getOrDefault(PAIRS[p][0], Set.of())) {
                    for (String b : g.byAssembly().getOrDefault(PAIRS[p][1], Set.of())) {
                        links[p].add(a, b);
                    }
                }
            }
        }
    }

    /** One row per z11 ID and (z12tu, z12ab) pair, as described in the class comment, in z11, z12tu, z12ab order. */
    private static List<Row> mappingRows(PairLinks tu, PairLinks ab, PairLinks tuAb, History h, Map<String, Set<String>> genesOfZ11) {
        Set<String> z11Ids = new TreeSet<>(tu.forward.keySet());
        z11Ids.addAll(ab.forward.keySet());
        List<Row> rows = new ArrayList<>();
        for (String z11 : z11Ids) {
            Set<String> directTu = tu.of(z11), directAb = ab.of(z11);
            Set<String> candidateTu = new TreeSet<>(directTu), candidateAb = new TreeSet<>(directAb);
            directAb.forEach(a -> candidateTu.addAll(tuAb.ofSecond(a)));   // the hop: z12ab to z12tu
            directTu.forEach(t -> candidateAb.addAll(tuAb.of(t)));         // the hop: z12tu to z12ab
            Set<String[]> pairs = new TreeSet<>((x, y) -> x[0].equals(y[0]) ? x[1].compareTo(y[1]) : x[0].compareTo(y[0]));
            for (String t : candidateTu) {
                for (String a : candidateAb) {
                    if (tuAb.linked(t, a) || (directTu.contains(t) && directAb.contains(a))) {
                        pairs.add(new String[]{t, a});
                    }
                }
            }
            Set<String> usedTu = new TreeSet<>(), usedAb = new TreeSet<>();
            pairs.forEach(p -> {
                usedTu.add(p[0]);
                usedAb.add(p[1]);
            });
            directTu.stream().filter(t -> !usedTu.contains(t)).forEach(t -> pairs.add(new String[]{t, ""}));
            directAb.stream().filter(a -> !usedAb.contains(a)).forEach(a -> pairs.add(new String[]{"", a}));
            String[] conflict = conflict(z11, h, genesOfZ11);
            for (String[] p : pairs) {
                rows.add(new Row(z11, p[0], p[1], conflict[0], conflict[1], conflict[2]));
            }
        }
        return rows;
    }

    /** [flags, ZFIN's genes for the z11 ID, the history's genes for it]; empty strings when the z11 ID has no conflict. */
    private static String[] conflict(String z11, History h, Map<String, Set<String>> genesOfZ11) {
        Set<String> zfinGenes = genesOfZ11.getOrDefault(z11, Set.of());
        Set<String> historyGenes = h.zfinGenesOfEnsdarg.getOrDefault(z11, Set.of());
        List<String> flags = new ArrayList<>();
        if (!zfinGenes.isEmpty() && !zfinGenes.containsAll(historyGenes)) {
            flags.add(GENE_MISMATCH);
        }
        if (zfinGenes.size() > 1) {
            flags.add(MULTI_GENE);
        }
        return flags.isEmpty() ? new String[]{"", "", ""}
                : new String[]{String.join("|", flags), String.join("|", zfinGenes), String.join("|", historyGenes)};
    }

    // ---------------------------------------------------------------- what the matcher reads

    /** GRCz11 ENSDARG to the GRCz12 ENSDARGs of rows with no conflict: the bridge evidence for the assembly column. */
    public Map<String, Set<String>> evidence(String assemblyColumn) {
        Map<String, Set<String>> map = new TreeMap<>();
        for (Row row : rows) {
            if (row.conflict().isEmpty() && !row.z11().isEmpty() && !row.target(assemblyColumn).isEmpty()) {
                map.computeIfAbsent(row.z11(), k -> new TreeSet<>()).add(row.target(assemblyColumn));
            }
        }
        return map;
    }

    /** GRCz11 ENSDARG to the rows with a conflict (that have a target in the assembly column). */
    public Map<String, List<Row>> conflicts(String assemblyColumn) {
        Map<String, List<Row>> map = new TreeMap<>();
        for (Row row : rows) {
            if (!row.conflict().isEmpty() && !row.z11().isEmpty() && !row.target(assemblyColumn).isEmpty()) {
                map.computeIfAbsent(row.z11(), k -> new ArrayList<>()).add(row);
            }
        }
        return map;
    }
}
