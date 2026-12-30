package org.zfin.datatransfer.ensembl;

import org.junit.Test;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;

import java.util.*;

import static org.junit.Assert.*;

/** The matching rule of the Ensembl load (meeting 2026-12-04), case by case. No database, no files. */
public class EnsemblGeneMatcherTest {

    private static final String MANAGED = "ZDB-PUB-261020-6";
    private static final String CURATION = "ZDB-PUB-020723-5";

    /** Fixture builder; the defaults describe an empty assembly. */
    private static class Fixture {
        Map<String, String> biotypes = new TreeMap<>();
        Map<String, Set<String>> xref = new TreeMap<>();
        Map<String, Set<String>> xrefUniprot = new TreeMap<>();
        Map<String, Set<String>> ncbi = new TreeMap<>();
        Set<String> build55Only = new TreeSet<>();
        Map<String, Set<String>> bridge = new TreeMap<>();
        Map<String, List<Z11Z12Mapping.Row>> bridgeConflicts = new TreeMap<>();
        Map<String, ZfinGene> genes = new TreeMap<>();
        Map<String, String> replaced = new TreeMap<>();
        Map<String, Set<String>> zfinNcbi = new TreeMap<>();
        Map<String, Set<String>> zfinUniprot = new TreeMap<>();
        Map<String, Set<String>> zfinZ11 = new TreeMap<>();
        List<ExistingLink> links = new ArrayList<>();

        Fixture gene(String zdb, String type) {
            genes.put(zdb, new ZfinGene(zdb, zdb.toLowerCase(), type));
            return this;
        }

        /** ZFIN gene with an NCBI Gene ID; NCBI lists the ENSDARG (in the gene set, biotype protein_coding). */
        Fixture ncbiPair(String zdb, String geneId, String ensdarg) {
            zfinNcbi.computeIfAbsent(zdb, k -> new TreeSet<>()).add(geneId);
            ncbi.computeIfAbsent(geneId, k -> new TreeSet<>()).add(ensdarg);
            biotypes.putIfAbsent(ensdarg, "protein_coding");
            return this;
        }

        Fixture xref(String ensdarg, String... zdbIds) {
            xref.computeIfAbsent(ensdarg, k -> new TreeSet<>()).addAll(Arrays.asList(zdbIds));
            return this;
        }

        /** Ensembl lists accession for the ENSDARG; ZFIN genes carry the accession. */
        Fixture uniprot(String ensdarg, String accession, String... zfinGenes) {
            xrefUniprot.computeIfAbsent(ensdarg, k -> new TreeSet<>()).add(accession);
            zfinUniprot.computeIfAbsent(accession, k -> new TreeSet<>()).addAll(Arrays.asList(zfinGenes));
            return this;
        }

        /** The ZFIN gene carries an accession that Ensembl does not list for the ENSDARG. */
        Fixture carries(String zfinGene, String accession) {
            zfinUniprot.computeIfAbsent(accession, k -> new TreeSet<>()).add(zfinGene);
            return this;
        }

        Fixture link(String ensdarg, String zdb, String... attributions) {
            links.add(new ExistingLink(ensdarg, zdb, new TreeSet<>(Arrays.asList(attributions))));
            biotypes.putIfAbsent(ensdarg, "protein_coding");
            return this;
        }

        Fixture bridge(String zdb, String z11, String ensdarg) {
            zfinZ11.computeIfAbsent(zdb, k -> new TreeSet<>()).add(z11);
            bridge.computeIfAbsent(z11, k -> new TreeSet<>()).add(ensdarg);
            biotypes.putIfAbsent(ensdarg, "protein_coding");
            return this;
        }

        Input input() {
            return new Input("z12ab", biotypes, xref, xrefUniprot,
                    new NcbiEnsemblEvidence(ncbi, build55Only, "test"), bridge, bridgeConflicts, genes, replaced,
                    zfinNcbi, zfinUniprot, zfinZ11, links, Set.of(MANAGED));
        }

        Result run() {
            return EnsemblGeneMatcher.match(input());
        }

        /** The report rows the run would list for this fixture. */
        List<EnsemblReportRow> rows() {
            EnsemblLoadReport.AssemblyRun run = new EnsemblLoadReport.AssemblyRun();
            run.assembly = "z12ab";
            run.input = input();
            run.result = EnsemblGeneMatcher.match(run.input);
            EnsemblLoadReport.addGeneRows(run);
            return run.rows;
        }
    }

    private static EnsemblReportRow row(List<EnsemblReportRow> rows, String outcome) {
        List<EnsemblReportRow> found = rows.stream().filter(r -> r.outcome().equals(outcome)).toList();
        assertEquals(outcome + " rows in " + rows, 1, found.size());
        return found.get(0);
    }

    @Test
    public void unconfirmedManualLinkHasAReportRowForCuratorReview() {
        List<EnsemblReportRow> rows = new Fixture().gene("ZDB-GENE-1", "GENE").link("ENSDARG1", "ZDB-GENE-1", CURATION).rows();
        EnsemblReportRow r = row(rows, "MANUAL_LINK_UNCONFIRMED");
        assertTrue(r.detail(), r.detail().contains("needs curator review"));
        assertTrue(r.detail(), r.detail().contains("no evidence for or against"));
        assertEquals(1, rows.size());   // nothing was removed: no second row
    }

    @Test
    public void mixedLinkWithNoEvidenceSaysTheLoadAttributionWasRemovedAndTheManualKept() {
        List<EnsemblReportRow> rows = new Fixture().gene("ZDB-GENE-1", "GENE").link("ENSDARG1", "ZDB-GENE-1", MANAGED, CURATION).rows();
        assertTrue(row(rows, "MANUAL_LINK_UNCONFIRMED").detail().contains("the load's attribution was removed and the manual attribution kept"));
        assertTrue(row(rows, "LOAD_ATTRIBUTION_REMOVED").detail().contains("manual attribution kept"));
    }

    @Test
    public void mixedLinkContradictedByNcbiSaysTheLoadAttributionWasRemovedAndTheManualKept() {
        List<EnsemblReportRow> rows = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG2")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED, CURATION).rows();
        EnsemblReportRow r = row(rows, "MANUAL_LINK_DISAGREES");
        assertTrue(r.detail(), r.detail().contains("needs curator review"));
        assertTrue(r.detail(), r.detail().contains("the load's attribution was removed and the manual attribution kept"));
        row(rows, "LOAD_ATTRIBUTION_REMOVED");
    }

    @Test
    public void manualOnlyLinkContradictedIsKeptWithoutARemovalWording() {
        List<EnsemblReportRow> rows = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG2")
                .link("ENSDARG1", "ZDB-GENE-1", CURATION).rows();
        EnsemblReportRow r = row(rows, "MANUAL_LINK_DISAGREES");
        assertTrue(r.detail().contains("needs curator review"));
        assertFalse(r.detail().contains("was removed"));
    }

    private static PairResult pair(Result r, String zdb, String ensdarg) {
        return r.pairs().stream().filter(p -> p.zdbId().equals(zdb) && p.ensdarg().equals(ensdarg)).findFirst()
                .orElseThrow(() -> new AssertionError("no pair " + zdb + " " + ensdarg));
    }

    private static LinkResult link(Result r, String ensdarg, String zdb) {
        return r.links().stream().filter(l -> l.zdbId().equals(zdb) && l.ensdarg().equals(ensdarg)).findFirst()
                .orElseThrow(() -> new AssertionError("no link " + zdb + " " + ensdarg));
    }

    @Test
    public void candidateWithNoUniprotAccessionIsInConflictWhenAnotherGeneCarriesEnsemblsAccession() {
        // wiki case 5
        Result r = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").uniprot("ENSDARG1", "P1", "ZDB-GENE-2").run();
        assertEquals(State.CONFLICT, pair(r, "ZDB-GENE-1", "ENSDARG1").uniprot());
        assertEquals(PairOutcome.UNIPROT_CONFLICT, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
    }

    @Test
    public void oneToOneWithNoXrefIsLoaded() {
        Result r = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "100", "ENSDARG1").run();
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(1, r.additions().size());
        assertEquals(Set.of("ENSDARG1|ZDB-GENE-1"), r.transcriptPairs());
    }

    @Test
    public void sortsOneToNNToOneAndNToM() {
        Fixture f = new Fixture()
                .gene("ZDB-GENE-A", "GENE").gene("ZDB-GENE-B", "GENE").gene("ZDB-GENE-C", "GENE")
                .gene("ZDB-GENE-D", "GENE").gene("ZDB-GENE-E", "GENE").gene("ZDB-GENE-F", "GENE")
                // A has two ENSDARGs: 1:N
                .ncbiPair("ZDB-GENE-A", "1", "ENSDARGA1").ncbiPair("ZDB-GENE-A", "1", "ENSDARGA2")
                // B and C share one ENSDARG: N:1
                .ncbiPair("ZDB-GENE-B", "2", "ENSDARGBC").ncbiPair("ZDB-GENE-C", "3", "ENSDARGBC")
                // D and E share one ENSDARG and D has another: the pair (D, shared) is N:M, (E, shared) is N:1,
                // (D, own) is 1:N: each pair is sorted from its own two sides
                .ncbiPair("ZDB-GENE-D", "4", "ENSDARGDE").ncbiPair("ZDB-GENE-E", "5", "ENSDARGDE")
                .ncbiPair("ZDB-GENE-D", "4", "ENSDARGD2")
                // F is 1:1
                .ncbiPair("ZDB-GENE-F", "6", "ENSDARGF");
        Result r = f.run();
        assertEquals(PairOutcome.ONE_TO_N, pair(r, "ZDB-GENE-A", "ENSDARGA1").outcome());
        assertEquals(PairOutcome.ONE_TO_N, pair(r, "ZDB-GENE-A", "ENSDARGA2").outcome());
        assertEquals(PairOutcome.N_TO_ONE, pair(r, "ZDB-GENE-B", "ENSDARGBC").outcome());
        assertEquals(PairOutcome.N_TO_ONE, pair(r, "ZDB-GENE-C", "ENSDARGBC").outcome());
        assertEquals(PairOutcome.N_TO_M, pair(r, "ZDB-GENE-D", "ENSDARGDE").outcome());
        assertEquals(PairOutcome.N_TO_ONE, pair(r, "ZDB-GENE-E", "ENSDARGDE").outcome());
        assertEquals(PairOutcome.ONE_TO_N, pair(r, "ZDB-GENE-D", "ENSDARGD2").outcome());
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-F", "ENSDARGF").outcome());
        assertEquals(1, r.additions().size());
    }

    @Test
    public void ensdargOutsideTheGeneSetIsNotACandidate() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "100", "ENSDARG1");
        f.biotypes.remove("ENSDARG1");
        assertTrue(f.run().pairs().isEmpty());
    }

    // ------------------------------------------------------------ xref

    @Test
    public void xrefAgreeingOrSilentLoadsAndXrefNamingAnotherGeneBlocks() {
        Fixture f = new Fixture()
                .gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE").gene("ZDB-GENE-3", "GENE").gene("ZDB-GENE-9", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-1")
                .ncbiPair("ZDB-GENE-2", "2", "ENSDARG2")
                .ncbiPair("ZDB-GENE-3", "3", "ENSDARG3").xref("ENSDARG3", "ZDB-GENE-9");
        Result r = f.run();
        assertEquals(State.AGREE, pair(r, "ZDB-GENE-1", "ENSDARG1").xref());
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(State.NONE, pair(r, "ZDB-GENE-2", "ENSDARG2").xref());
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-2", "ENSDARG2").outcome());
        assertEquals(State.CONFLICT, pair(r, "ZDB-GENE-3", "ENSDARG3").xref());
        assertEquals(PairOutcome.XREF_CONFLICT, pair(r, "ZDB-GENE-3", "ENSDARG3").outcome());
    }

    @Test
    public void xrefOfAnUnknownGeneIsNotAConflict() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .xref("ENSDARG1", "ZDB-GENE-DOESNOTEXIST");
        Result r = f.run();
        assertEquals(State.NONE, pair(r, "ZDB-GENE-1", "ENSDARG1").xref());
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
    }

    @Test
    public void mergedIdsAreResolvedBeforeComparing() {
        // Ensembl's xref still names ZDB-GENE-OLD, which ZFIN merged into ZDB-GENE-1: that agrees, not conflicts.
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .xref("ENSDARG1", "ZDB-GENE-OLD");
        f.replaced.put("ZDB-GENE-OLD", "ZDB-GENE-MID");
        f.replaced.put("ZDB-GENE-MID", "ZDB-GENE-1");
        Result r = f.run();
        assertEquals(State.AGREE, pair(r, "ZDB-GENE-1", "ENSDARG1").xref());
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
    }

    @Test
    public void ncbiLinkOnAMergedGeneCountsForTheSurvivor() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE");
        f.zfinNcbi.put("ZDB-GENE-OLD", new TreeSet<>(Set.of("1")));
        f.ncbi.put("1", new TreeSet<>(Set.of("ENSDARG1")));
        f.biotypes.put("ENSDARG1", "protein_coding");
        f.replaced.put("ZDB-GENE-OLD", "ZDB-GENE-1");
        assertEquals(PairOutcome.LOADED_NEW, pair(f.run(), "ZDB-GENE-1", "ENSDARG1").outcome());
    }

    @Test
    public void xrefConflictRemovesTheOwnedLinkAndAddsNothing() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-9", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-9")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED);
        Result r = f.run();
        LinkResult l = link(r, "ENSDARG1", "ZDB-GENE-1");
        assertEquals(Action.REMOVE_LINK, l.action());
        assertEquals(Reason.XREF_CONFLICT, l.reason());
        assertTrue(r.additions().isEmpty());
        assertTrue(r.transcriptPairs().isEmpty());
    }

    // ------------------------------------------------------------ UniProt

    @Test
    public void uniprotAgreeingOrSilentLoads() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").uniprot("ENSDARG1", "P1", "ZDB-GENE-1")
                .ncbiPair("ZDB-GENE-2", "2", "ENSDARG2").uniprot("ENSDARG2", "P2");  // accession no ZFIN gene carries
        Result r = f.run();
        assertEquals(State.AGREE, pair(r, "ZDB-GENE-1", "ENSDARG1").uniprot());
        assertEquals(State.NONE, pair(r, "ZDB-GENE-2", "ENSDARG2").uniprot());
        assertEquals(2, r.additions().size());
    }

    @Test
    public void uniprotConflictBlocksAndRemovesAnOwnedLink() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").uniprot("ENSDARG1", "P1", "ZDB-GENE-2").carries("ZDB-GENE-1", "PX")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED);
        Result r = f.run();
        assertEquals(State.CONFLICT, pair(r, "ZDB-GENE-1", "ENSDARG1").uniprot());
        assertEquals(PairOutcome.UNIPROT_CONFLICT, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(Reason.UNIPROT_CONFLICT, link(r, "ENSDARG1", "ZDB-GENE-1").reason());
    }

    @Test
    public void uniprotSharedAccessionIsAConflict() {
        // wiki case 4: two ZFIN genes carry the accession Ensembl lists; the candidate is one of them
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").uniprot("ENSDARG1", "P1", "ZDB-GENE-1", "ZDB-GENE-2");
        PairResult p = pair(f.run(), "ZDB-GENE-1", "ENSDARG1");
        assertEquals(PairOutcome.UNIPROT_CONFLICT, p.outcome());
    }

    @Test
    public void uniprotNeverOverridesAnXrefConflict() {
        // xref names gene 9; UniProt agrees with NCBI (gene 1) and not with the xref: informational only
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-9", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-9")
                .uniprot("ENSDARG1", "P1", "ZDB-GENE-1").link("ENSDARG1", "ZDB-GENE-1", MANAGED);
        Result r = f.run();
        PairResult p = pair(r, "ZDB-GENE-1", "ENSDARG1");
        assertTrue(p.uniprotAgreesWithNcbiNotXref());
        assertEquals(PairOutcome.XREF_CONFLICT, p.outcome());
        assertEquals(Action.REMOVE_LINK, link(r, "ENSDARG1", "ZDB-GENE-1").action());
    }

    @Test
    public void uniprotAgreeingWithBothSidesIsNotFlagged() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-9", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-9")
                .uniprot("ENSDARG1", "P1", "ZDB-GENE-1", "ZDB-GENE-9");
        assertFalse(pair(f.run(), "ZDB-GENE-1", "ENSDARG1").uniprotAgreesWithNcbiNotXref());
    }

    // ------------------------------------------------------------ types

    @Test
    public void geneTypeMismatchAndUnmappedBiotypeAreNotLoaded() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").ncbiPair("ZDB-GENE-2", "2", "ENSDARG2");
        f.biotypes.put("ENSDARG1", "lncRNA");        // GENE is not accepted for an Ensembl lncRNA (curators to review)
        f.biotypes.put("ENSDARG2", "novel_biotype");
        Result r = f.run();
        assertEquals(PairOutcome.TYPE_MISMATCH, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(PairOutcome.UNMAPPED_GENE_BIOTYPE, pair(r, "ZDB-GENE-2", "ENSDARG2").outcome());
        assertTrue(r.additions().isEmpty());
    }

    // ------------------------------------------------------------ existing links

    @Test
    public void supportedOwnedLinkIsKept() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED);
        Result r = f.run();
        assertEquals(PairOutcome.ALREADY_LOADED, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(LinkOutcome.ALREADY_LOADED, link(r, "ENSDARG1", "ZDB-GENE-1").outcome());
        assertTrue(r.additions().isEmpty());
        assertTrue(r.removals().isEmpty());
        assertEquals(1, r.ownedLinks());
    }

    @Test
    public void removalReasonsForOwnedLinksWithNoSupport() {
        Fixture f = new Fixture()
                .gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE").gene("ZDB-GENE-3", "GENE").gene("ZDB-GENE-4", "GENE")
                .gene("ZDB-GENE-5", "GENE").gene("ZDB-GENE-6", "GENE").gene("ZDB-GENE-7", "GENE")
                // no NCBI id, no bridge: no evidence
                .link("ENSDARGNOEVID", "ZDB-GENE-1", MANAGED)
                // NCBI says gene 2 has another ENSDARG
                .ncbiPair("ZDB-GENE-2", "2", "ENSDARGOTHER").link("ENSDARGOLD", "ZDB-GENE-2", MANAGED)
                // NCBI says the ENSDARG belongs to gene 4, the link says gene 3
                .ncbiPair("ZDB-GENE-4", "4", "ENSDARGX").link("ENSDARGX", "ZDB-GENE-3", MANAGED)
                // the ENSDARG left the release
                .link("ENSDARGGONE", "ZDB-GENE-5", MANAGED)
                // not 1:1
                .ncbiPair("ZDB-GENE-6", "6", "ENSDARG61").ncbiPair("ZDB-GENE-6", "6", "ENSDARG62")
                .link("ENSDARG61", "ZDB-GENE-6", MANAGED);
        f.biotypes.remove("ENSDARGGONE");
        f.biotypes.remove("ENSDARGNOEVID");
        f.biotypes.put("ENSDARGNOEVID", "protein_coding");
        Result r = f.run();
        assertEquals(Reason.NO_EVIDENCE, link(r, "ENSDARGNOEVID", "ZDB-GENE-1").reason());
        assertEquals(Reason.NCBI_CONTRADICTS, link(r, "ENSDARGOLD", "ZDB-GENE-2").reason());
        assertEquals(Reason.NCBI_CONTRADICTS, link(r, "ENSDARGX", "ZDB-GENE-3").reason());
        assertEquals(Reason.NOT_IN_RELEASE, link(r, "ENSDARGGONE", "ZDB-GENE-5").reason());
        assertEquals(Reason.NOT_ONE_TO_ONE, link(r, "ENSDARG61", "ZDB-GENE-6").reason());
        assertEquals(5, r.removals().size());
    }

    @Test
    public void removalCapIsAtLeastNotOver() {
        Fixture f = new Fixture();
        for (int i = 1; i <= 20; i++) {
            f.gene("ZDB-GENE-" + i, "GENE");
            f.link("ENSDARG" + i, "ZDB-GENE-" + i, MANAGED);   // no evidence for any: all 20 would go
        }
        Result all = f.run();
        assertEquals(20, all.removals().size());
        assertTrue(all.exceedsRemovalCap(10));

        // 2 of 20 = exactly 10%: aborts (>= cap); 1 of 20 = 5%: goes ahead
        Fixture g = new Fixture();
        for (int i = 1; i <= 20; i++) {
            g.gene("ZDB-GENE-" + i, "GENE");
            g.link("ENSDARG" + i, "ZDB-GENE-" + i, MANAGED);
            if (i > 2) {
                g.ncbiPair("ZDB-GENE-" + i, "" + i, "ENSDARG" + i);
            }
        }
        assertEquals(2, g.run().removals().size());
        assertTrue(g.run().exceedsRemovalCap(10));
        g.ncbiPair("ZDB-GENE-2", "2", "ENSDARG2");
        assertEquals(1, g.run().removals().size());
        assertFalse(g.run().exceedsRemovalCap(10));
    }

    @Test
    public void nothingToRemoveNeverExceedsTheCap() {
        assertFalse(new Fixture().run().exceedsRemovalCap(0));
        assertFalse(new Fixture().run().exceedsRemovalCap(10));
    }

    // ------------------------------------------------------------ manual links

    @Test
    public void manualLinkWhereEverythingAgreesGainsTheLoadAttribution() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .xref("ENSDARG1", "ZDB-GENE-1").link("ENSDARG1", "ZDB-GENE-1", CURATION);
        Result r = f.run();
        LinkResult l = link(r, "ENSDARG1", "ZDB-GENE-1");
        assertEquals(LinkKind.MANUAL, l.kind());
        assertEquals(LinkOutcome.MANUAL_LINK_CONFIRMED, l.outcome());
        assertEquals(Action.ADD_LOAD_ATTRIBUTION, l.action());
        assertEquals(PairOutcome.MANUAL_LINK_CONFIRMED, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertTrue(r.additions().isEmpty());
        assertEquals(0, r.ownedLinks());
        assertTrue(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));
    }

    @Test
    public void manualLinkIsNeverRemovedAndItsTranscriptsLoadWhenNcbiDisagrees() {
        // NCBI says ENSDARG1 belongs to gene 2; the curators linked it to gene 1
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-2", "2", "ENSDARG1").link("ENSDARG1", "ZDB-GENE-1", CURATION);
        Result r = f.run();
        LinkResult l = link(r, "ENSDARG1", "ZDB-GENE-1");
        assertEquals(LinkOutcome.MANUAL_LINK_DISAGREES, l.outcome());
        assertEquals(Set.of("NCBI"), l.disagreeing());
        assertEquals(Action.NONE, l.action());
        assertTrue(r.removals().isEmpty());
        assertTrue(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));
        // the conflicting candidate (gene 2 for ENSDARG1) is not added
        assertEquals(PairOutcome.BLOCKED_BY_MANUAL_LINK, pair(r, "ZDB-GENE-2", "ENSDARG1").outcome());
        assertTrue(r.additions().isEmpty());
        assertFalse(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-2"));
    }

    @Test
    public void manualLinkDisagreeingWithTheXrefIsReported() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-9", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-9")
                .uniprot("ENSDARG1", "P1", "ZDB-GENE-9").carries("ZDB-GENE-1", "PX").link("ENSDARG1", "ZDB-GENE-1", CURATION);
        LinkResult l = link(f.run(), "ENSDARG1", "ZDB-GENE-1");
        assertEquals(LinkOutcome.MANUAL_LINK_DISAGREES, l.outcome());
        assertEquals(Set.of("XREF", "UNIPROT"), l.disagreeing());
    }

    @Test
    public void manualLinkOnlyUniprotOrTypeDisagreesIsNotReportedAsDisagreeing() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").uniprot("ENSDARG1", "P1", "ZDB-GENE-2").carries("ZDB-GENE-1", "PX")
                .link("ENSDARG1", "ZDB-GENE-1", CURATION)
                .ncbiPair("ZDB-GENE-2", "2", "ENSDARG2").link("ENSDARG2", "ZDB-GENE-2", CURATION);
        f.biotypes.put("ENSDARG2", "lncRNA");   // type mismatch: the manual link still stands
        Result r = f.run();
        assertEquals(LinkOutcome.MANUAL_LINK_UNCONFIRMED, link(r, "ENSDARG1", "ZDB-GENE-1").outcome());
        assertEquals(Set.of("UNIPROT"), link(r, "ENSDARG1", "ZDB-GENE-1").disagreeing());
        assertEquals(LinkOutcome.MANUAL_LINK_UNCONFIRMED, link(r, "ENSDARG2", "ZDB-GENE-2").outcome());
        assertTrue(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));
        assertTrue(r.transcriptPairs().contains("ENSDARG2|ZDB-GENE-2"));
    }

    @Test
    public void manualOnlyLinkWithNoNcbiCandidateGetsItsTranscripts() {
        // ZFIN has a manual link; NCBI and the xref know nothing about it: its ENSDARTs still load under the gene
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").link("ENSDARG1", "ZDB-GENE-1", CURATION);
        Result r = f.run();
        assertTrue(r.pairs().isEmpty());
        assertEquals(LinkOutcome.MANUAL_LINK_UNCONFIRMED, link(r, "ENSDARG1", "ZDB-GENE-1").outcome());
        assertEquals(Set.of("ENSDARG1|ZDB-GENE-1"), r.transcriptPairs());
    }

    @Test
    public void mixedLinkGetsItsTranscriptsEvenWhenTheMatcherRejectsThePair() {
        // managed and manual attribution on one link; NCBI names another ENSDARG for the gene
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG2")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED, CURATION);
        Result r = f.run();
        assertEquals(LinkKind.MIXED, link(r, "ENSDARG1", "ZDB-GENE-1").kind());
        assertTrue(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));
    }

    @Test
    public void manualLinkWithNoEvidenceAtAllIsUnconfirmedAndKept() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").link("ENSDARG1", "ZDB-GENE-1", CURATION);
        LinkResult l = link(f.run(), "ENSDARG1", "ZDB-GENE-1");
        assertEquals(LinkOutcome.MANUAL_LINK_UNCONFIRMED, l.outcome());
        assertEquals(Action.NONE, l.action());
    }

    @Test
    public void candidateForAGeneThatHasAManualLinkToAnotherEnsdargIsNotAdded() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARGNCBI")
                .link("ENSDARGMANUAL", "ZDB-GENE-1", CURATION);
        Result r = f.run();
        assertEquals(PairOutcome.BLOCKED_BY_MANUAL_LINK, pair(r, "ZDB-GENE-1", "ENSDARGNCBI").outcome());
        assertEquals("ENSDARGMANUAL", pair(r, "ZDB-GENE-1", "ENSDARGNCBI").blockedBy());
        assertTrue(r.additions().isEmpty());
        assertEquals(LinkOutcome.MANUAL_LINK_DISAGREES, link(r, "ENSDARGMANUAL", "ZDB-GENE-1").outcome());
    }

    @Test
    public void ownedLinkIsRemovedWhenACuratorLaterLinksTheEnsdargToAnotherGene() {
        // the load owns (ENSDARG1, gene 1); a curator then linked ENSDARG1 to gene 2
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED).link("ENSDARG1", "ZDB-GENE-2", CURATION);
        Result r = f.run();
        PairResult p = pair(r, "ZDB-GENE-1", "ENSDARG1");
        assertEquals(PairOutcome.BLOCKED_BY_MANUAL_LINK, p.outcome());
        assertEquals("ZDB-GENE-2", p.blockedBy());
        LinkResult owned = link(r, "ENSDARG1", "ZDB-GENE-1");
        assertEquals(Action.REMOVE_LINK, owned.action());
        assertEquals(EnsemblGeneMatcher.Reason.BLOCKED_BY_MANUAL_LINK, owned.reason());
        assertEquals("it counts toward the cap", 1, r.removals().size());
        assertFalse("the ENSDARG is on one gene only", r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));
        assertTrue(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-2"));
        assertEquals(Action.NONE, link(r, "ENSDARG1", "ZDB-GENE-2").action());
    }

    @Test
    public void ownedLinkIsRemovedWhenACuratorLaterLinksTheGeneToAnotherEnsdarg() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED).link("ENSDARGM", "ZDB-GENE-1", CURATION);
        Result r = f.run();
        PairResult p = pair(r, "ZDB-GENE-1", "ENSDARG1");
        assertEquals(PairOutcome.BLOCKED_BY_MANUAL_LINK, p.outcome());
        assertEquals("ENSDARGM", p.blockedBy());
        assertEquals(Action.REMOVE_LINK, link(r, "ENSDARG1", "ZDB-GENE-1").action());
        assertTrue(r.transcriptPairs().contains("ENSDARGM|ZDB-GENE-1"));
        assertFalse(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));
    }

    @Test
    public void mixedLinkLosesOnlyTheLoadAttributionWhenAManualLinkBlocksIt() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED, CURATION).link("ENSDARG1", "ZDB-GENE-2", CURATION);
        Result r = f.run();
        LinkResult mixed = link(r, "ENSDARG1", "ZDB-GENE-1");
        assertEquals(Action.REMOVE_LOAD_ATTRIBUTION, mixed.action());
        assertEquals(EnsemblGeneMatcher.Reason.BLOCKED_BY_MANUAL_LINK, mixed.reason());
        assertEquals(PairOutcome.BLOCKED_BY_MANUAL_LINK, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
    }

    @Test
    public void ownedLinkWithNoManualLinkOnEitherSideIsKept() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").link("ENSDARG1", "ZDB-GENE-1", MANAGED)
                .link("ENSDARG2", "ZDB-GENE-2", CURATION);
        Result r = f.run();
        assertEquals(PairOutcome.ALREADY_LOADED, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(Action.NONE, link(r, "ENSDARG1", "ZDB-GENE-1").action());
    }

    @Test
    public void linkWithBothAttributionsLosesOnlyTheLoadAttributionWhenUnsupported() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-9", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-9")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED, CURATION);
        Result r = f.run();
        LinkResult l = link(r, "ENSDARG1", "ZDB-GENE-1");
        assertEquals(LinkKind.MIXED, l.kind());
        assertEquals(Action.REMOVE_LOAD_ATTRIBUTION, l.action());
        assertEquals(Reason.XREF_CONFLICT, l.reason());
        assertEquals(1, r.removals().size());            // counts toward the cap
        assertEquals(1, r.ownedLinks());
        assertTrue(r.transcriptPairs().contains("ENSDARG1|ZDB-GENE-1"));   // the manual attribution still holds
    }

    @Test
    public void linkWithBothAttributionsIsLeftAloneWhenSupported() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").ncbiPair("ZDB-GENE-1", "1", "ENSDARG1")
                .link("ENSDARG1", "ZDB-GENE-1", MANAGED, CURATION);
        LinkResult l = link(f.run(), "ENSDARG1", "ZDB-GENE-1");
        assertEquals(Action.NONE, l.action());
        assertEquals(LinkOutcome.MANUAL_LINK_CONFIRMED, l.outcome());
    }

    // ------------------------------------------------------------ z11 bridge

    @Test
    public void z11BridgeLoadsAndKeepsForAGeneWithNoNcbiGeneId() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .bridge("ZDB-GENE-1", "ENSDARG-Z11-1", "ENSDARG1")
                .bridge("ZDB-GENE-2", "ENSDARG-Z11-2", "ENSDARG2").link("ENSDARG2", "ZDB-GENE-2", MANAGED);
        Result r = f.run();
        assertEquals(PairOutcome.LOADED_Z11_BRIDGE, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(Source.Z11_BRIDGE, pair(r, "ZDB-GENE-1", "ENSDARG1").source());
        assertEquals(PairOutcome.KEPT_Z11_BRIDGE, pair(r, "ZDB-GENE-2", "ENSDARG2").outcome());
        assertEquals(LinkOutcome.KEPT_Z11_BRIDGE, link(r, "ENSDARG2", "ZDB-GENE-2").outcome());
        assertEquals(1, r.additions().size());
        assertTrue(r.removals().isEmpty());
    }

    @Test
    public void z11BridgeIsNotUsedForAGeneThatHasAnNcbiGeneId() {
        // the gene's NCBI id is not in gene2ensembl for this assembly: still "has an NCBI Gene ID", no bridge
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").bridge("ZDB-GENE-1", "ENSDARG-Z11-1", "ENSDARG1");
        f.zfinNcbi.put("ZDB-GENE-1", new TreeSet<>(Set.of("999")));
        assertTrue(f.run().pairs().isEmpty());
    }

    @Test
    public void z11BridgeGoesThroughTheSameChecks() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-9", "GENE").gene("ZDB-GENE-2", "GENE")
                .gene("ZDB-GENE-3", "GENE")
                .bridge("ZDB-GENE-1", "Z11-1", "ENSDARG1").xref("ENSDARG1", "ZDB-GENE-9")       // xref conflict
                .bridge("ZDB-GENE-2", "Z11-2", "ENSDARG2").uniprot("ENSDARG2", "P", "ZDB-GENE-9").carries("ZDB-GENE-2", "PX")   // uniprot conflict
                .bridge("ZDB-GENE-3", "Z11-3", "ENSDARG3").bridge("ZDB-GENE-3", "Z11-3b", "ENSDARG3B");  // 1:N
        Result r = f.run();
        assertEquals(PairOutcome.XREF_CONFLICT, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(PairOutcome.UNIPROT_CONFLICT, pair(r, "ZDB-GENE-2", "ENSDARG2").outcome());
        assertEquals(PairOutcome.ONE_TO_N, pair(r, "ZDB-GENE-3", "ENSDARG3").outcome());
    }

    @Test
    public void bridgeAndNcbiCandidatesAreSortedTogether() {
        // gene 1 (bridge) and gene 2 (NCBI) both reach ENSDARG1: N:1 for both
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .bridge("ZDB-GENE-1", "Z11-1", "ENSDARG1").ncbiPair("ZDB-GENE-2", "2", "ENSDARG1");
        Result r = f.run();
        assertEquals(PairOutcome.N_TO_ONE, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertEquals(PairOutcome.N_TO_ONE, pair(r, "ZDB-GENE-2", "ENSDARG1").outcome());
    }

    @Test
    public void mappingRowsWithAConflictAreReportedForGenesWithNoNcbiId() {
        Z11Z12Mapping.Row row = new Z11Z12Mapping.Row("Z11-1", "", "ENSDARG1", "gene_mismatch", "a", "b");
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE");
        f.zfinZ11.put("ZDB-GENE-1", new TreeSet<>(Set.of("Z11-1")));
        f.zfinZ11.put("ZDB-GENE-2", new TreeSet<>(Set.of("Z11-1")));
        f.zfinNcbi.put("ZDB-GENE-2", new TreeSet<>(Set.of("5")));    // has an NCBI id: not a bridge gene
        f.bridgeConflicts.put("Z11-1", List.of(row));
        Result r = f.run();
        assertTrue(r.pairs().isEmpty());                              // not evidence
        assertEquals(1, r.bridgeConflicts().size());
        assertEquals("ZDB-GENE-1", r.bridgeConflicts().get(0).zdbId());
    }

    // ------------------------------------------------------------ frozen evidence flag

    @Test
    public void build55OnlyEvidenceIsUsedAndFlagged() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE").gene("ZDB-GENE-2", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").ncbiPair("ZDB-GENE-2", "2", "ENSDARG2");
        f.build55Only.add(NcbiEnsemblEvidence.pairKey("1", "ENSDARG1"));
        Result r = f.run();
        assertEquals(PairOutcome.LOADED_NEW, pair(r, "ZDB-GENE-1", "ENSDARG1").outcome());
        assertTrue(pair(r, "ZDB-GENE-1", "ENSDARG1").build55Only());
        assertFalse(pair(r, "ZDB-GENE-2", "ENSDARG2").build55Only());
    }

    @Test
    public void flagNeedsEveryNcbiIdOfTheGeneToBeBuild55Only() {
        Fixture f = new Fixture().gene("ZDB-GENE-1", "GENE")
                .ncbiPair("ZDB-GENE-1", "1", "ENSDARG1").ncbiPair("ZDB-GENE-1", "2", "ENSDARG1");
        f.build55Only.add(NcbiEnsemblEvidence.pairKey("1", "ENSDARG1"));
        assertFalse(pair(f.run(), "ZDB-GENE-1", "ENSDARG1").build55Only());
    }
}
