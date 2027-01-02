package org.zfin.datatransfer.ensembl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Decides which ENSDARGs of one Ensembl assembly are matched to which ZFIN genes, and what happens to the links ZFIN
 * already has. Pure: plain collections in, plain records out, no database, no files, no switches. Every case is a
 * unit test ({@code EnsemblGeneMatcherTest}).
 *
 * <p>The rule (meeting notes 2026-12-04):
 * <ol>
 *   <li><b>Candidate.</b> A ZFIN gene with an NCBI Gene ID: NCBI lists an ENSDARG of this assembly for that ID
 *       ({@code gene2ensembl}; for GRCz12tu the frozen union of two builds). A gene with <i>no</i> NCBI Gene ID in
 *       ZFIN: its GRCz11 ENSDARG (ZFIN's own link) maps through the frozen z11 to z12 mapping to an ENSDARG of this
 *       assembly (the "z11 bridge"; mapping rows with a conflict are not evidence).</li>
 *   <li><b>1:1.</b> Only a gene with exactly one candidate ENSDARG whose only candidate gene it is continues. The
 *       others are sorted {@link Sorting#ONE_TO_N}, {@link Sorting#N_TO_ONE} or {@link Sorting#N_TO_M} and not
 *       loaded.</li>
 *   <li><b>Xref.</b> Ensembl's own ZFIN gene(s) for the ENSDARG. A set that does not contain the candidate is a
 *       conflict.</li>
 *   <li><b>UniProt.</b> A conflict, defined in {@link #matchPair}, blocks too.</li>
 *   <li><b>Type.</b> The Ensembl gene biotype must allow the ZFIN gene type ({@link EnsemblTypeRules}).</li>
 * </ol>
 * Any conflict blocks; there is no override. An existing link the load owns (all its attributions are managed
 * publications) that is no longer supported is removed. A <i>manual</i> link (an attribution that is not a managed
 * publication) is never removed: it stays, its transcripts load, and it is only reported when NCBI or the xref
 * disagrees. Where everything agrees, the load's attribution is added to it.
 */
public final class EnsemblGeneMatcher {

    private EnsemblGeneMatcher() {
    }

    // ---------------------------------------------------------------- input

    /** A ZFIN gene (any gene-domain marker). */
    public record ZfinGene(String zdbId, String symbol, String type) {
    }

    /** A link ZFIN already has for the assembly, with the publications attributed to it. */
    public record ExistingLink(String ensdarg, String zdbId, Set<String> attributions) {
    }

    /**
     * Everything the matcher knows. Maps are keyed by unversioned ENSDARG, NCBI Gene ID, UniProt accession or ZDB ID.
     * ZFIN IDs that were merged are resolved through {@code replaced} wherever they appear.
     *
     * @param assembly             label for the reports, e.g. {@code z12ab}
     * @param geneBiotypes         the assembly's gene set from the cDNA file: ENSDARG to gene biotype
     * @param xrefZfinGenes        Ensembl's xref.tsv: ENSDARG to the ZFIN gene IDs it lists
     * @param xrefUniprot          Ensembl's xref.tsv: ENSDARG to the UniProt accessions it lists
     * @param ncbi                 NCBI Gene ID to ENSDARG evidence
     * @param z11ToAssembly        bridge evidence: GRCz11 ENSDARG to this assembly's ENSDARGs (rows without conflict)
     * @param z11ConflictRows      mapping rows with a conflict, by GRCz11 ENSDARG (for the report only)
     * @param zfinGenes            ZFIN genes by ZDB ID
     * @param replaced             merged ZDB ID to the ID it was merged into
     * @param zfinNcbiIds          ZFIN gene to the NCBI Gene IDs it carries
     * @param zfinGenesByUniprot   UniProt accession to the ZFIN genes carrying it
     * @param zfinZ11Ensdargs      ZFIN gene to the GRCz11 ENSDARGs it carries
     * @param existingLinks        the assembly's Ensembl links in ZFIN
     * @param managedPublications  the publications whose links the load owns
     */
    public record Input(String assembly,
                        Map<String, String> geneBiotypes,
                        Map<String, Set<String>> xrefZfinGenes,
                        Map<String, Set<String>> xrefUniprot,
                        NcbiEnsemblEvidence ncbi,
                        Map<String, Set<String>> z11ToAssembly,
                        Map<String, List<Z11Z12Mapping.Row>> z11ConflictRows,
                        Map<String, ZfinGene> zfinGenes,
                        Map<String, String> replaced,
                        Map<String, Set<String>> zfinNcbiIds,
                        Map<String, Set<String>> zfinGenesByUniprot,
                        Map<String, Set<String>> zfinZ11Ensdargs,
                        List<ExistingLink> existingLinks,
                        Set<String> managedPublications) {
    }

    // ---------------------------------------------------------------- output

    public enum Source {NCBI, Z11_BRIDGE}

    public enum Sorting {ONE_TO_ONE, ONE_TO_N, N_TO_ONE, N_TO_M}

    public enum State {AGREE, NONE, CONFLICT}

    /** What happens to a candidate pair. */
    public enum PairOutcome {
        LOADED_NEW, LOADED_Z11_BRIDGE, ALREADY_LOADED, KEPT_Z11_BRIDGE, MANUAL_LINK_CONFIRMED,
        ONE_TO_N, N_TO_ONE, N_TO_M,
        XREF_CONFLICT, UNIPROT_CONFLICT, TYPE_MISMATCH, UNMAPPED_GENE_BIOTYPE,
        BLOCKED_BY_MANUAL_LINK
    }

    /** Why an existing link the load owns is no longer supported. */
    public enum Reason {
        XREF_CONFLICT, UNIPROT_CONFLICT, TYPE_MISMATCH, UNMAPPED_GENE_BIOTYPE,
        NOT_ONE_TO_ONE, NCBI_CONTRADICTS, NO_EVIDENCE, NOT_IN_RELEASE, BLOCKED_BY_MANUAL_LINK
    }

    public enum LinkKind {OWNED, MANUAL, MIXED}

    public enum LinkOutcome {
        ALREADY_LOADED, KEPT_Z11_BRIDGE, REMOVED,
        MANUAL_LINK_CONFIRMED, MANUAL_LINK_DISAGREES, MANUAL_LINK_UNCONFIRMED
    }

    public enum Action {NONE, ADD_LOAD_ATTRIBUTION, REMOVE_LINK, REMOVE_LOAD_ATTRIBUTION}

    /**
     * One candidate pair of ZFIN gene and ENSDARG with the checks it went through.
     *
     * @param xrefGenes      the ZFIN genes Ensembl's xref names for the ENSDARG (resolved)
     * @param uniprotGenes   the ZFIN genes reached through Ensembl's UniProt accessions for the ENSDARG (resolved)
     * @param uniprotAgreesWithNcbiNotXref informational, only set on an xref conflict: UniProt names the candidate
     *                       and none of the xref's genes. It never changes the outcome.
     * @param build55Only    NCBI evidence for the pair is only in the earlier frozen build (NCBI_BUILD55_ONLY)
     * @param blockedBy      for {@link PairOutcome#BLOCKED_BY_MANUAL_LINK}: the manual link's ZFIN gene or ENSDARG
     */
    public record PairResult(String zdbId, String ensdarg, Source source, Sorting sorting, State xref, State uniprot,
                             EnsemblTypeRules.GeneTypeCheck type, Set<String> xrefGenes, Set<String> uniprotGenes,
                             boolean uniprotAgreesWithNcbiNotXref, boolean build55Only, PairOutcome outcome,
                             String blockedBy, boolean supported) {
    }

    /**
     * One link ZFIN already has.
     *
     * @param disagreeing for a manual link: which of NCBI, XREF, UNIPROT disagree (NCBI also stands for the z11 bridge)
     * @param reason      for a link that is removed, or loses the load's attribution
     */
    public record LinkResult(String ensdarg, String zdbId, Set<String> attributions, LinkKind kind,
                             LinkOutcome outcome, Action action, Reason reason, Set<String> disagreeing,
                             boolean build55Only, Source source) {
    }

    /** A z11 to z12 mapping row with a conflict that touches a gene that has no NCBI Gene ID. */
    public record BridgeConflict(String zdbId, String z11Ensdarg, Z11Z12Mapping.Row row) {
    }

    public record Result(String assembly, List<PairResult> pairs, List<LinkResult> links,
                         List<BridgeConflict> bridgeConflicts, int ensemblGenes, int ownedLinks) {

        /** Pairs to add as new links (not already linked in any way, not blocked). */
        public List<PairResult> additions() {
            return pairs.stream().filter(p -> p.outcome() == PairOutcome.LOADED_NEW
                    || p.outcome() == PairOutcome.LOADED_Z11_BRIDGE).toList();
        }

        /** Links whose load attribution goes (the link itself too unless it is mixed). */
        public List<LinkResult> removals() {
            return links.stream().filter(l -> l.action() == Action.REMOVE_LINK
                    || l.action() == Action.REMOVE_LOAD_ATTRIBUTION).toList();
        }

        /** Links of the assembly that carry a managed publication: the cap's denominator. */
        public int ownedLinks() {
            return ownedLinks;
        }

        public double removalPercent() {
            return ownedLinks == 0 ? 0.0 : 100.0 * removals().size() / ownedLinks;
        }

        /** True when removals are at or over {@code maxPercent} of the load's own links; the load must abort. */
        public boolean exceedsRemovalCap(int maxPercent) {
            int removals = removals().size();
            return removals > 0 && (long) removals * 100 >= (long) maxPercent * ownedLinks;
        }

        /** (ENSDARG, ZFIN gene) pairs whose transcripts load: new and kept matches and every manual link. */
        public Set<String> transcriptPairs() {
            Set<String> pairs = new TreeSet<>();
            for (PairResult p : this.pairs) {
                if (p.outcome() == PairOutcome.LOADED_NEW || p.outcome() == PairOutcome.LOADED_Z11_BRIDGE
                        || p.outcome() == PairOutcome.ALREADY_LOADED || p.outcome() == PairOutcome.KEPT_Z11_BRIDGE
                        || p.outcome() == PairOutcome.MANUAL_LINK_CONFIRMED) {
                    pairs.add(p.ensdarg() + "|" + p.zdbId());
                }
            }
            for (LinkResult l : links) {
                if (l.kind() != LinkKind.OWNED) {
                    pairs.add(l.ensdarg() + "|" + l.zdbId());
                }
            }
            return pairs;
        }
    }

    // ---------------------------------------------------------------- match

    private record Evidence(Source source, boolean build55Only) {
    }

    public static Result match(Input in) {
        Resolver ids = new Resolver(in);
        Map<String, Set<String>> ncbiIdsByGene = ids.resolveKeys(in.zfinNcbiIds());
        Map<String, Set<String>> z11ByGene = ids.resolveKeys(in.zfinZ11Ensdargs());

        // candidates: ensdarg -> gene -> evidence
        Map<String, Map<String, Evidence>> cand = new TreeMap<>();
        Map<String, Set<String>> inv = new TreeMap<>();
        for (String z : new TreeSet<>(in.zfinGenes().keySet())) {
            Set<String> ncbiIds = ncbiIdsByGene.getOrDefault(z, Set.of());
            if (!ncbiIds.isEmpty()) {
                Map<String, Boolean> only55 = new TreeMap<>();
                for (String id : ncbiIds) {
                    for (String e : in.ncbi().ensdargs(id)) {
                        if (in.geneBiotypes().containsKey(e)) {
                            only55.merge(e, in.ncbi().isBuild55Only(id, e), (a, b) -> a && b);
                        }
                    }
                }
                only55.forEach((e, flag) -> add(cand, inv, z, e, new Evidence(Source.NCBI, flag)));
            } else {
                for (String z11 : z11ByGene.getOrDefault(z, Set.of())) {
                    for (String e : in.z11ToAssembly().getOrDefault(z11, Set.of())) {
                        if (in.geneBiotypes().containsKey(e)) {
                            add(cand, inv, z, e, new Evidence(Source.Z11_BRIDGE, false));
                        }
                    }
                }
            }
        }

        // links by pair, manual links by side
        Set<String> managed = in.managedPublications();
        Map<String, ExistingLink> linkByPair = new TreeMap<>();
        Map<String, Set<String>> manualGenesByEnsdarg = new TreeMap<>();
        Map<String, Set<String>> manualEnsdargsByGene = new TreeMap<>();
        int owned = 0;
        for (ExistingLink l : in.existingLinks()) {
            linkByPair.put(pairKey(l.ensdarg(), l.zdbId()), l);
            if (isManual(l, managed)) {
                manualGenesByEnsdarg.computeIfAbsent(l.ensdarg(), k -> new TreeSet<>()).add(l.zdbId());
                manualEnsdargsByGene.computeIfAbsent(l.zdbId(), k -> new TreeSet<>()).add(l.ensdarg());
            }
            if (isOwned(l, managed)) {
                owned++;
            }
        }

        // pairs
        Map<String, PairResult> pairByKey = new TreeMap<>();
        for (Map.Entry<String, Map<String, Evidence>> en : cand.entrySet()) {
            String e = en.getKey();
            for (Map.Entry<String, Evidence> zn : en.getValue().entrySet()) {
                String z = zn.getKey();
                PairResult p = matchPair(in, ids, z, e, zn.getValue(), en.getValue().size(), inv.get(z).size());
                ExistingLink link = linkByPair.get(pairKey(e, z));
                p = finish(p, link, managed, manualGenesByEnsdarg, manualEnsdargsByGene);
                pairByKey.put(pairKey(e, z), p);
            }
        }

        // existing links
        List<LinkResult> links = new ArrayList<>();
        for (ExistingLink l : in.existingLinks()) {
            links.add(linkResult(in, ids, l, pairByKey.get(pairKey(l.ensdarg(), l.zdbId())), cand, inv, managed));
        }

        // bridge conflicts: mapping rows with a conflict that touch a gene with no NCBI Gene ID
        List<BridgeConflict> conflicts = new ArrayList<>();
        for (String z : new TreeSet<>(in.zfinGenes().keySet())) {
            if (!ncbiIdsByGene.getOrDefault(z, Set.of()).isEmpty()) {
                continue;
            }
            for (String z11 : z11ByGene.getOrDefault(z, Set.of())) {
                for (Z11Z12Mapping.Row row : in.z11ConflictRows().getOrDefault(z11, List.of())) {
                    conflicts.add(new BridgeConflict(z, z11, row));
                }
            }
        }
        return new Result(in.assembly(), new ArrayList<>(pairByKey.values()), links, conflicts,
                in.geneBiotypes().size(), owned);
    }

    private static void add(Map<String, Map<String, Evidence>> cand, Map<String, Set<String>> inv, String z, String e,
                            Evidence ev) {
        cand.computeIfAbsent(e, k -> new TreeMap<>()).put(z, ev);
        inv.computeIfAbsent(z, k -> new TreeSet<>()).add(e);
    }

    static String pairKey(String ensdarg, String zdbId) {
        return ensdarg + "|" + zdbId;
    }

    static boolean isOwned(ExistingLink l, Set<String> managed) {
        return l.attributions().stream().anyMatch(managed::contains);
    }

    static boolean isManual(ExistingLink l, Set<String> managed) {
        return l.attributions().isEmpty() || l.attributions().stream().anyMatch(a -> !managed.contains(a));
    }

    /**
     * Checks one candidate pair.
     *
     * <p><b>UniProt conflict</b> (it blocks): Ensembl lists UniProt accessions for the ENSDARG; ZFIN genes that carry
     * any of those accessions are the "UniProt genes". If there are any and the candidate is not one of them, that
     * is a conflict. No accession, or none that a ZFIN gene carries, is "no opinion"; it never blocks.
     */
    private static PairResult matchPair(Input in, Resolver ids, String z, String e, Evidence ev, int genesOfEnsdarg,
                                        int ensdargsOfGene) {
        Sorting sorting = genesOfEnsdarg == 1 && ensdargsOfGene == 1 ? Sorting.ONE_TO_ONE
                : genesOfEnsdarg == 1 ? Sorting.ONE_TO_N
                : ensdargsOfGene == 1 ? Sorting.N_TO_ONE : Sorting.N_TO_M;
        Set<String> xrefGenes = ids.genes(in.xrefZfinGenes().get(e));
        State xref = xrefGenes.isEmpty() ? State.NONE : xrefGenes.contains(z) ? State.AGREE : State.CONFLICT;
        Set<String> uniGenes = new TreeSet<>();
        Set<String> ensemblAccessions = in.xrefUniprot().getOrDefault(e, Set.of());
        for (String acc : ensemblAccessions) {
            uniGenes.addAll(ids.genes(in.zfinGenesByUniprot().get(acc)));
        }
        State uniprot = UniprotConflictRule.evaluate(z, uniGenes);
        boolean tiebreakInfo = false;
        if (xref == State.CONFLICT && uniprot == State.AGREE) {
            Set<String> both = new TreeSet<>(xrefGenes);
            both.retainAll(uniGenes);
            tiebreakInfo = both.isEmpty();
        }
        EnsemblTypeRules.GeneTypeCheck type = EnsemblTypeRules.checkGeneType(in.geneBiotypes().get(e),
                in.zfinGenes().get(z).type());
        PairOutcome outcome;
        if (sorting != Sorting.ONE_TO_ONE) {
            outcome = switch (sorting) {
                case ONE_TO_N -> PairOutcome.ONE_TO_N;
                case N_TO_ONE -> PairOutcome.N_TO_ONE;
                default -> PairOutcome.N_TO_M;
            };
        } else if (xref == State.CONFLICT) {
            outcome = PairOutcome.XREF_CONFLICT;
        } else if (uniprot == State.CONFLICT) {
            outcome = PairOutcome.UNIPROT_CONFLICT;
        } else if (type == EnsemblTypeRules.GeneTypeCheck.MISMATCH) {
            outcome = PairOutcome.TYPE_MISMATCH;
        } else if (type == EnsemblTypeRules.GeneTypeCheck.UNMAPPED_BIOTYPE) {
            outcome = PairOutcome.UNMAPPED_GENE_BIOTYPE;
        } else {
            outcome = null; // supported; finish() names it from the existing link
        }
        return new PairResult(z, e, ev.source(), sorting, xref, uniprot, type, xrefGenes, uniGenes, tiebreakInfo,
                ev.build55Only(), outcome, null, outcome == null);
    }

    /** Names the outcome of a supported pair from the links ZFIN has, and applies the manual-link block. */
    private static PairResult finish(PairResult p, ExistingLink link, Set<String> managed,
                                     Map<String, Set<String>> manualGenesByEnsdarg,
                                     Map<String, Set<String>> manualEnsdargsByGene) {
        if (!p.supported()) {
            return p;
        }
        PairOutcome outcome;
        String blockedBy = null;
        boolean bridge = p.source() == Source.Z11_BRIDGE;
        // a manual link on another gene (same ENSDARG) or another ENSDARG (same gene) wins over a candidate, whether the
        // candidate is new or the load already owns it (a manual link added later drops the owned one)
        Set<String> otherGenes = new TreeSet<>(manualGenesByEnsdarg.getOrDefault(p.ensdarg(), Set.of()));
        otherGenes.remove(p.zdbId());
        Set<String> otherEnsdargs = new TreeSet<>(manualEnsdargsByGene.getOrDefault(p.zdbId(), Set.of()));
        otherEnsdargs.remove(p.ensdarg());
        boolean blocked = !otherGenes.isEmpty() || !otherEnsdargs.isEmpty();
        boolean supported = true;
        if (link == null) {
            if (blocked) {
                outcome = PairOutcome.BLOCKED_BY_MANUAL_LINK;
                blockedBy = String.join("|", otherGenes.isEmpty() ? otherEnsdargs : otherGenes);
            } else {
                outcome = bridge ? PairOutcome.LOADED_Z11_BRIDGE : PairOutcome.LOADED_NEW;
            }
        } else if (blocked && isOwned(link, managed)) {
            outcome = PairOutcome.BLOCKED_BY_MANUAL_LINK;
            blockedBy = String.join("|", otherGenes.isEmpty() ? otherEnsdargs : otherGenes);
            supported = false; // linkResult removes the owned link (or only its load attribution, if it is mixed)
        } else if (isManual(link, managed)) {
            outcome = PairOutcome.MANUAL_LINK_CONFIRMED;
        } else {
            outcome = bridge ? PairOutcome.KEPT_Z11_BRIDGE : PairOutcome.ALREADY_LOADED;
        }
        return new PairResult(p.zdbId(), p.ensdarg(), p.source(), p.sorting(), p.xref(), p.uniprot(), p.type(),
                p.xrefGenes(), p.uniprotGenes(), p.uniprotAgreesWithNcbiNotXref(), p.build55Only(), outcome, blockedBy,
                supported);
    }

    private static LinkResult linkResult(Input in, Resolver ids, ExistingLink l, PairResult pair,
                                         Map<String, Map<String, Evidence>> cand, Map<String, Set<String>> inv,
                                         Set<String> managed) {
        boolean owned = isOwned(l, managed), manual = isManual(l, managed);
        LinkKind kind = owned && manual ? LinkKind.MIXED : owned ? LinkKind.OWNED : LinkKind.MANUAL;
        boolean supported = pair != null && pair.supported();
        boolean b55 = pair != null && pair.build55Only();
        Source source = pair == null ? null : pair.source();
        if (kind == LinkKind.OWNED) {
            if (supported) {
                return new LinkResult(l.ensdarg(), l.zdbId(), l.attributions(), kind,
                        source == Source.Z11_BRIDGE ? LinkOutcome.KEPT_Z11_BRIDGE : LinkOutcome.ALREADY_LOADED,
                        Action.NONE, null, Set.of(), b55, source);
            }
            return new LinkResult(l.ensdarg(), l.zdbId(), l.attributions(), kind, LinkOutcome.REMOVED,
                    Action.REMOVE_LINK, reason(in, ids, l, pair, cand, inv), Set.of(), b55, source);
        }
        // manual or mixed: never removed; only the load's attribution can go
        String z = ids.resolve(l.zdbId());
        Set<String> disagreeing = new TreeSet<>();
        State ncbi;
        if (pair != null) {
            ncbi = pair.sorting() == Sorting.ONE_TO_ONE ? State.AGREE : State.CONFLICT;
        } else {
            ncbi = cand.containsKey(l.ensdarg()) || inv.containsKey(z) ? State.CONFLICT : State.NONE;
        }
        Set<String> xrefGenes = ids.genes(in.xrefZfinGenes().get(l.ensdarg()));
        State xref = xrefGenes.isEmpty() ? State.NONE : xrefGenes.contains(z) ? State.AGREE : State.CONFLICT;
        Set<String> uniGenes = new TreeSet<>();
        Set<String> ensemblAccessions = in.xrefUniprot().getOrDefault(l.ensdarg(), Set.of());
        for (String acc : ensemblAccessions) {
            uniGenes.addAll(ids.genes(in.zfinGenesByUniprot().get(acc)));
        }
        State uniprot = UniprotConflictRule.evaluate(z, uniGenes);
        if (ncbi == State.CONFLICT) {
            disagreeing.add("NCBI");
        }
        if (xref == State.CONFLICT) {
            disagreeing.add("XREF");
        }
        if (uniprot == State.CONFLICT) {
            disagreeing.add("UNIPROT");
        }
        LinkOutcome outcome;
        Action action = Action.NONE;
        Reason reason = null;
        if (supported) {
            outcome = LinkOutcome.MANUAL_LINK_CONFIRMED;
            if (kind == LinkKind.MANUAL) {
                action = Action.ADD_LOAD_ATTRIBUTION;
            }
        } else {
            outcome = ncbi == State.CONFLICT || xref == State.CONFLICT ? LinkOutcome.MANUAL_LINK_DISAGREES
                    : LinkOutcome.MANUAL_LINK_UNCONFIRMED;
            if (kind == LinkKind.MIXED) {
                action = Action.REMOVE_LOAD_ATTRIBUTION;
                reason = reason(in, ids, l, pair, cand, inv);
            }
        }
        return new LinkResult(l.ensdarg(), l.zdbId(), l.attributions(), kind, outcome, action, reason, disagreeing,
                b55, source);
    }

    private static Reason reason(Input in, Resolver ids, ExistingLink l, PairResult pair,
                                 Map<String, Map<String, Evidence>> cand, Map<String, Set<String>> inv) {
        if (pair != null) {
            return switch (pair.outcome()) {
                case XREF_CONFLICT -> Reason.XREF_CONFLICT;
                case UNIPROT_CONFLICT -> Reason.UNIPROT_CONFLICT;
                case TYPE_MISMATCH -> Reason.TYPE_MISMATCH;
                case UNMAPPED_GENE_BIOTYPE -> Reason.UNMAPPED_GENE_BIOTYPE;
                case ONE_TO_N, N_TO_ONE, N_TO_M -> Reason.NOT_ONE_TO_ONE;
                case BLOCKED_BY_MANUAL_LINK -> Reason.BLOCKED_BY_MANUAL_LINK;
                default -> Reason.NO_EVIDENCE;
            };
        }
        String z = ids.resolve(l.zdbId());
        if (!in.geneBiotypes().containsKey(l.ensdarg())) {
            return Reason.NOT_IN_RELEASE;
        }
        return cand.containsKey(l.ensdarg()) || inv.containsKey(z) ? Reason.NCBI_CONTRADICTS : Reason.NO_EVIDENCE;
    }

    /** Resolves merged ZFIN IDs and keeps only known genes. */
    static final class Resolver {
        private final Map<String, String> replaced;
        private final Map<String, ZfinGene> genes;

        Resolver(Input in) {
            this.replaced = in.replaced();
            this.genes = in.zfinGenes();
        }

        String resolve(String id) {
            String cur = id;
            for (int i = 0; i < 20 && replaced.containsKey(cur); i++) {
                cur = replaced.get(cur);
            }
            return cur;
        }

        /** The current IDs of {@code raw} that are known ZFIN genes. */
        Set<String> genes(Collection<String> raw) {
            Set<String> out = new TreeSet<>();
            if (raw != null) {
                for (String id : raw) {
                    String cur = resolve(id);
                    if (genes.containsKey(cur)) {
                        out.add(cur);
                    }
                }
            }
            return out;
        }

        Map<String, Set<String>> resolveKeys(Map<String, Set<String>> byGene) {
            Map<String, Set<String>> out = new TreeMap<>();
            byGene.forEach((k, v) -> out.computeIfAbsent(resolve(k), x -> new TreeSet<>()).addAll(v));
            return out;
        }
    }
}
