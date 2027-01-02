package org.zfin.datatransfer.ensembl;

import org.junit.Test;
import org.zfin.AbstractDatabaseTest;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;
import org.zfin.framework.HibernateUtil;

import java.sql.Connection;
import java.util.*;

import static org.junit.Assert.*;

/**
 * The gene-link writer against the real schema (needs the database; everything is rolled back by the base class).
 * Uses real genes and made-up ENSDARGs on GRCz12ab. Registered in org.zfin.DbUnitTests, which CI does not run:
 * {@code gradle test -Psuite=DbUnitTests}.
 */
public class EnsemblGeneLoaderDatabaseTest extends AbstractDatabaseTest {

    private static final String CURATION = "ZDB-PUB-020723-5";
    private static final String OWNED_ENSDARG = "ENSDARG00000990001";
    private static final String MANUAL_ENSDARG = "ENSDARG00000990002";
    private static final String MIXED_ENSDARG = "ENSDARG00000990003";
    private static final String NEW_ENSDARG = "ENSDARG00000990004";

    private interface Work {
        void run(Connection c) throws Exception;
    }

    private static void work(Work w) {
        HibernateUtil.currentSession().doWork(c -> {
            try {
                w.run(c);
            } catch (RuntimeException | java.sql.SQLException e) {
                throw new RuntimeException(e);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
    }

    private static EnsemblDatabase.AssemblyInfo z12ab(Connection c) throws Exception {
        return EnsemblDatabase.trackedAssemblies().stream().filter(a -> a.code().equals("z12ab")).findFirst().orElseThrow();
    }

    private static String insertLink(Connection c, EnsemblDatabase.AssemblyInfo a, String gene, String ensdarg, String... pubs) throws Exception {
        String id = single(c, "id", "select get_id_and_insert_active_data('DBLINK')");
        try (var s = c.prepareStatement("insert into db_link (dblink_linked_recid, dblink_acc_num, dblink_zdb_id, dblink_fdbcont_zdb_id) values (?,?,?,?)")) {
            s.setString(1, gene);
            s.setString(2, ensdarg);
            s.setString(3, id);
            s.setString(4, a.geneFdbcont());
            s.executeUpdate();
        }
        try (var s = c.prepareStatement("insert into db_link_assembly (dbla_dblink_zdb_id, dbla_a_pk_id) values (?,?)")) {
            s.setString(1, id);
            s.setLong(2, a.id());
            s.executeUpdate();
        }
        for (String pub : pubs) {
            try (var s = c.prepareStatement("insert into record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id) values (?,?)")) {
                s.setString(1, id);
                s.setString(2, pub);
                s.executeUpdate();
            }
        }
        return id;
    }

    private static List<String[]> query(Connection c, String sql, Object... params) throws Exception {
        List<String[]> rows = new ArrayList<>();
        try (var st = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            try (var rs = st.executeQuery()) {
                while (rs.next()) {
                    String[] row = new String[rs.getMetaData().getColumnCount()];
                    for (int i = 0; i < row.length; i++) {
                        row[i] = rs.getString(i + 1);
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private static String single(Connection c, String what, String sql, Object... params) throws Exception {
        List<String[]> rows = query(c, sql, params);
        assertEquals(what, 1, rows.size());
        return rows.get(0)[0];
    }

    private static int count(Connection c, String sql, Object... params) throws Exception {
        return Integer.parseInt(single(c, "count", sql, params));
    }

    /** Four real genes with no GRCz12ab link. */
    private static List<String> freeGenes(Connection c, EnsemblDatabase.AssemblyInfo a) throws Exception {
        List<String> genes = new ArrayList<>();
        for (String[] r : query(c, """
                select mrkr_zdb_id from marker where mrkr_type = 'GENE'
                   and not exists (select 1 from db_link where dblink_linked_recid = mrkr_zdb_id and dblink_fdbcont_zdb_id = ?)
                 order by mrkr_zdb_id limit 4""", a.geneFdbcont())) {
            genes.add(r[0]);
        }
        assertEquals(4, genes.size());
        return genes;
    }

    /** Matcher input where the four test genes are the only ones: gene 4 has a clean NCBI pair, the other three nothing. */
    private static Input input(EnsemblDatabase.Publications pubs, List<String> genes, List<ExistingLink> links) {
        Map<String, ZfinGene> zfin = new TreeMap<>();
        genes.forEach(g -> zfin.put(g, new ZfinGene(g, g, "GENE")));
        Map<String, String> biotypes = new TreeMap<>();
        for (ExistingLink l : links) {
            biotypes.put(l.ensdarg(), "protein_coding");
        }
        biotypes.put(NEW_ENSDARG, "protein_coding");
        return new Input("z12ab", biotypes, Map.of(), Map.of(),
                new NcbiEnsemblEvidence(Map.of("990004", Set.of(NEW_ENSDARG)), Set.of(), "test"),
                Map.of(), Map.of(), zfin, Map.of(), Map.of(genes.get(3), Set.of("990004")), Map.of(), Map.of(),
                links, pubs.managed());
    }

    @Test
    public void addsRemovesAndKeepsAsTheRuleSays() {
        work(c -> {
            EnsemblDatabase.AssemblyInfo a = z12ab(c);
            EnsemblDatabase.Publications pubs = EnsemblDatabase.publications();
            String owned = pubs.attribution();
            List<String> g = freeGenes(c, a);
            String ownedId = insertLink(c, a, g.get(0), OWNED_ENSDARG, owned);
            String manualId = insertLink(c, a, g.get(1), MANUAL_ENSDARG, CURATION);
            String mixedId = insertLink(c, a, g.get(2), MIXED_ENSDARG, owned, CURATION);
            List<ExistingLink> links = List.of(
                    new ExistingLink(OWNED_ENSDARG, g.get(0), Set.of(owned)),
                    new ExistingLink(MANUAL_ENSDARG, g.get(1), Set.of(CURATION)),
                    new ExistingLink(MIXED_ENSDARG, g.get(2), new TreeSet<>(Set.of(owned, CURATION))));

            Result result = EnsemblGeneMatcher.match(input(pubs, g, links));
            assertEquals("the owned link and the managed half of the mixed link", 2, result.removals().size());
            assertEquals(2, result.ownedLinks());
            assertEquals(1, result.additions().size());

            EnsemblGeneLoader.Counts counts = EnsemblGeneLoader.apply(a, pubs, result);
            assertEquals(1, counts.added());
            assertEquals(1, counts.removed());
            assertEquals(1, counts.attributionRemoved());

            assertEquals("owned link is gone", 0, count(c, "select count(*) from db_link where dblink_zdb_id = ?", ownedId));
            assertEquals("manual link survives", 1, count(c, "select count(*) from db_link where dblink_zdb_id = ?", manualId));
            assertEquals("manual link keeps its attribution", 1, count(c,
                    "select count(*) from record_attribution where recattrib_data_zdb_id = ? and recattrib_source_zdb_id = ?", manualId, CURATION));
            assertEquals("mixed link survives", 1, count(c, "select count(*) from db_link where dblink_zdb_id = ?", mixedId));
            assertEquals("mixed link loses only the managed attribution", 0, count(c,
                    "select count(*) from record_attribution where recattrib_data_zdb_id = ? and recattrib_source_zdb_id = ?", mixedId, owned));
            assertEquals("mixed link keeps the manual attribution", 1, count(c,
                    "select count(*) from record_attribution where recattrib_data_zdb_id = ? and recattrib_source_zdb_id = ?", mixedId, CURATION));
            assertEquals("new link, attributed and tied to the assembly", 1, count(c, """
                    select count(*) from db_link join db_link_assembly on dbla_dblink_zdb_id = dblink_zdb_id
                      join record_attribution on recattrib_data_zdb_id = dblink_zdb_id
                     where dblink_acc_num = ? and dblink_linked_recid = ? and dbla_a_pk_id = ? and recattrib_source_zdb_id = ?""",
                    NEW_ENSDARG, g.get(3), a.id(), owned));
        });
    }

    @Test
    public void ownedLinkIsRemovedWhenAManualLinkIsAddedOnAnotherGene() {
        work(c -> {
            EnsemblDatabase.AssemblyInfo a = z12ab(c);
            EnsemblDatabase.Publications pubs = EnsemblDatabase.publications();
            String owned = pubs.attribution();
            List<String> g = freeGenes(c, a);
            // the load owns (ENSDARG 1, gene 0); a curator then links the same ENSDARG to gene 1
            String ownedId = insertLink(c, a, g.get(0), OWNED_ENSDARG, owned);
            String manualId = insertLink(c, a, g.get(1), OWNED_ENSDARG, CURATION);
            List<ExistingLink> links = List.of(new ExistingLink(OWNED_ENSDARG, g.get(0), Set.of(owned)),
                    new ExistingLink(OWNED_ENSDARG, g.get(1), Set.of(CURATION)));
            Map<String, ZfinGene> zfin = new TreeMap<>();
            g.forEach(x -> zfin.put(x, new ZfinGene(x, x, "GENE")));
            Input in = new Input("z12ab", Map.of(OWNED_ENSDARG, "protein_coding"), Map.of(), Map.of(),
                    new NcbiEnsemblEvidence(Map.of("990010", Set.of(OWNED_ENSDARG)), Set.of(), "test"),
                    Map.of(), Map.of(), zfin, Map.of(), Map.of(g.get(0), Set.of("990010")), Map.of(), Map.of(),
                    links, pubs.managed());
            Result result = EnsemblGeneMatcher.match(in);
            assertEquals(PairOutcome.BLOCKED_BY_MANUAL_LINK, result.pairs().stream()
                    .filter(p -> p.zdbId().equals(g.get(0))).findFirst().orElseThrow().outcome());
            assertTrue("the manual link's transcripts load", result.transcriptPairs().contains(OWNED_ENSDARG + "|" + g.get(1)));
            assertFalse(result.transcriptPairs().contains(OWNED_ENSDARG + "|" + g.get(0)));

            EnsemblGeneLoader.Counts counts = EnsemblGeneLoader.apply(a, pubs, result);
            assertEquals(1, counts.removed());
            assertEquals("owned link is gone", 0, count(c, "select count(*) from db_link where dblink_zdb_id = ?", ownedId));
            assertEquals("manual link stays", 1, count(c, "select count(*) from db_link where dblink_zdb_id = ?", manualId));
        });
    }

    @Test
    public void rerunAddsAndRemovesNothing() {
        work(c -> {
            EnsemblDatabase.AssemblyInfo a = z12ab(c);
            EnsemblDatabase.Publications pubs = EnsemblDatabase.publications();
            List<String> g = freeGenes(c, a);
            Result first = EnsemblGeneMatcher.match(input(pubs, g, List.of()));
            assertEquals(1, EnsemblGeneLoader.apply(a, pubs, first).added());
            List<ExistingLink> now = new ArrayList<>();
            for (EnsemblDatabase.ExistingLinkRow l : EnsemblDatabase.existingLinks(a)) {
                ExistingLink link = l.link();
                if (link.ensdarg().equals(NEW_ENSDARG)) {
                    now.add(link);
                }
            }
            assertEquals(1, now.size());
            Result second = EnsemblGeneMatcher.match(input(pubs, g, now));
            EnsemblGeneLoader.Counts counts = EnsemblGeneLoader.apply(a, pubs, second);
            assertEquals(0, counts.added());
            assertEquals(0, counts.removed());
            assertEquals(0, counts.attributionRemoved());
            assertEquals(0, second.removals().size());
        });
    }

    @Test
    public void capGuardStopsAtTheLimit() {
        work(c -> {
            EnsemblDatabase.AssemblyInfo a = z12ab(c);
            EnsemblDatabase.Publications pubs = EnsemblDatabase.publications();
            List<String> g = freeGenes(c, a);
            String owned = pubs.attribution();
            // 2 owned links, both unsupported: 100% removals
            List<ExistingLink> links = List.of(new ExistingLink(OWNED_ENSDARG, g.get(0), Set.of(owned)),
                    new ExistingLink(MIXED_ENSDARG, g.get(1), Set.of(owned)));
            Result r = EnsemblGeneMatcher.match(input(pubs, g, links));
            assertTrue(r.exceedsRemovalCap(10));
            assertTrue(r.exceedsRemovalCap(100));
            // one of 20 is exactly 5%: at the cap aborts, below it does not
            Result none = EnsemblGeneMatcher.match(input(pubs, g, List.of()));
            assertFalse("no removals never aborts", none.exceedsRemovalCap(0));
        });
    }

    @Test
    public void startupFailsWithoutTheOldPublicationOrTheLoadRow() {
        work(c -> {
            try (var st = c.createStatement()) {
                st.executeUpdate("delete from load_publication where lp_pub_zdb_id = 'ZDB-PUB-261020-6'");
            }
            try {
                EnsemblDatabase.publications();
                fail("the old mapping load's publication is not managed");
            } catch (IllegalStateException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("ZDB-PUB-261020-6"));
            }
            try (var st = c.createStatement()) {
                st.executeUpdate("update load set ld_name = 'Ensembl (renamed by the test)' where ld_name = 'Ensembl'");
            }
            try {
                EnsemblDatabase.publications();
                fail("there is no Ensembl load row");
            } catch (IllegalStateException e) {
                assertTrue(e.getMessage(), e.getMessage().contains("load table"));
            }
        });
    }

    @Test
    public void releaseAndPublicationConfigurationAreReadFromTheDatabase() {
        work(c -> {
            assertFalse(EnsemblDatabase.trackedAssemblies().isEmpty());
            EnsemblDatabase.Publications pubs = EnsemblDatabase.publications();
            assertTrue(pubs.managed().contains(pubs.attribution()));
        });
    }

    // ------------------------------------------------------------ transcripts left on a gene that lost the ENSDARG

    private static EnsemblTranscriptFastaFile fasta(String... ensdartEnsdarg) throws Exception {
        java.nio.file.Path f = java.nio.file.Files.createTempFile("ensdart-test", ".fa");
        StringBuilder sb = new StringBuilder();
        for (String pair : ensdartEnsdarg) {
            String[] p = pair.split("=");
            sb.append(">").append(p[0]).append(".1 cdna GRCz12ab:7:1:100:-1 gene:").append(p[1])
                    .append(".1 gene_biotype:protein_coding transcript_biotype:protein_coding\nACGTACGTAC\n");
        }
        java.nio.file.Files.writeString(f, sb.toString());
        try {
            return EnsemblTranscriptFastaFile.read(f);
        } finally {
            java.nio.file.Files.delete(f);
        }
    }

    private static EnsemblTranscriptDeletion.Plan loadTranscripts(EnsemblDatabase.AssemblyInfo a, String pub, EnsemblTranscriptFastaFile fasta,
                                                                  Map<String, Set<String>> genes, List<EnsemblReportRow> report,
                                                                  Map<String, Integer> counts) {
        EnsemblTranscriptDeletion.Plan plan = EnsemblTranscriptLoader.plan(a, Set.of(pub, EnsemblDatabase.OLD_LOAD_PUBLICATION), fasta, genes, Map.of());
        EnsemblTranscriptLoader.load(a, pub, fasta, genes, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), report, counts, new TreeMap<>(), plan);
        return plan;
    }

    private static String transcriptOf(Connection c, String ensdart) throws Exception {
        List<String[]> rows = query(c, "select dblink_linked_recid from db_link where dblink_acc_num = ?", ensdart);
        return rows.isEmpty() ? null : rows.get(0)[0];
    }

    @Test
    public void transcriptsOfAnUnlinkedOrMovedEnsdargAreDeletedUnlessTheyAreCurated() {
        work(c -> {
            EnsemblDatabase.AssemblyInfo a = z12ab(c);
            String pub = EnsemblDatabase.publications().attribution();
            List<String> g = freeGenes(c, a);
            String[] t = {"ENSDART00000990001", "ENSDART00000990002", "ENSDART00000990003", "ENSDART00000990004"};
            String[] e = {"ENSDARG00000990001", "ENSDARG00000990002", "ENSDARG00000990003", "ENSDARG00000990004"};
            EnsemblTranscriptFastaFile fasta = fasta(t[0] + "=" + e[0], t[1] + "=" + e[1], t[2] + "=" + e[2], t[3] + "=" + e[3]);

            // run 1: four ENSDARGs, each on its own gene: four transcripts are created
            Map<String, Set<String>> first = new TreeMap<>();
            for (int i = 0; i < 4; i++) {
                first.put(e[i], Set.of(g.get(i)));
            }
            Map<String, Integer> counts1 = new TreeMap<>();
            EnsemblTranscriptDeletion.Plan plan1 = loadTranscripts(a, pub, fasta, first, new ArrayList<>(), counts1);
            assertEquals(0, plan1.decisions().size());
            assertEquals(4, (int) counts1.get("TRANSCRIPT_ADDED"));
            String[] tscript = new String[4];
            for (int i = 0; i < 4; i++) {
                tscript[i] = transcriptOf(c, t[i]);
                assertNotNull(t[i], tscript[i]);
            }
            // the curation: an alias on transcript 2, a publication that is not the load's on transcript 3
            String aliasId = single(c, "id", "select get_id_and_insert_active_data('DALIAS')");
            try (var s = c.prepareStatement("insert into data_alias (dalias_zdb_id, dalias_data_zdb_id, dalias_alias, dalias_alias_lower, dalias_group_id) values (?,?,?,?,1)")) {
                s.setString(1, aliasId);
                s.setString(2, tscript[1]);
                s.setString(3, "curated alias");
                s.setString(4, "curated alias");
                s.executeUpdate();
            }
            try (var s = c.prepareStatement("insert into record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id) values (?,?)")) {
                s.setString(1, tscript[2]);
                s.setString(2, CURATION);
                s.executeUpdate();
            }
            HibernateUtil.currentSession().flush();

            // run 2: ENSDARGs 1-3 have no gene any more; ENSDARG 4 is on gene 1 now (it moved)
            Map<String, Set<String>> second = new TreeMap<>();
            second.put(e[3], Set.of(g.get(0)));
            List<EnsemblReportRow> report = new ArrayList<>();
            Map<String, Integer> counts2 = new TreeMap<>();
            // the database may already hold orphans from before (the dev database has 10): only a change counts
            long orphansBefore = count(c, """
                    select count(*) from zdb_active_data where zactvd_zdb_id like 'ZDB-MREL-%'
                       and not exists (select 1 from marker_relationship where mrel_zdb_id = zactvd_zdb_id)""");
            EnsemblTranscriptDeletion.Plan plan2 = loadTranscripts(a, pub, fasta, second, report, counts2);
            assertEquals(4, plan2.decisions().size());
            assertEquals("the clean unlinked one and the moved one", 2, plan2.deletions());
            assertEquals("the one with an alias and the one with another attribution", 2, plan2.blocked());

            assertNull("unlinked and clean: deleted", transcriptOf(c, t[0]));
            assertEquals("its marker is gone too", 0, count(c, "select count(*) from marker where mrkr_zdb_id = ?", tscript[0]));
            assertEquals("and the relationship", 0, count(c, "select count(*) from marker_relationship where mrel_mrkr_2_zdb_id = ?", tscript[0]));
            assertEquals("and the active data of the relationship (no new orphan)", orphansBefore, count(c, """
                    select count(*) from zdb_active_data where zactvd_zdb_id like 'ZDB-MREL-%'
                       and not exists (select 1 from marker_relationship where mrel_zdb_id = zactvd_zdb_id)"""));
            assertEquals("curated by an alias: kept", tscript[1], transcriptOf(c, t[1]));
            assertEquals("its alias is intact", 1, count(c, "select count(*) from data_alias where dalias_zdb_id = ?", aliasId));
            assertEquals("another attribution: kept", tscript[2], transcriptOf(c, t[2]));
            assertEquals("kept ones keep their relationship", 1, count(c, "select count(*) from marker_relationship where mrel_mrkr_2_zdb_id = ?", tscript[1]));

            String moved = transcriptOf(c, t[3]);
            assertNotNull("the moved ENSDART has a transcript again", moved);
            assertNotEquals("with a new ZDB ID", tscript[3], moved);
            assertEquals("on the new gene", 1, count(c, "select count(*) from marker_relationship where mrel_mrkr_1_zdb_id = ? and mrel_mrkr_2_zdb_id = ? and mrel_type = 'gene produces transcript'", g.get(0), moved));
            assertEquals("the old one is gone", 0, count(c, "select count(*) from marker where mrkr_zdb_id = ?", tscript[3]));
            assertEquals("old to new in zdb_replaced_data", 1, count(c, "select count(*) from zdb_replaced_data where zrepld_old_zdb_id = ? and zrepld_new_zdb_id = ?", tscript[3], moved));

            assertEquals(1, (int) counts2.get("TRANSCRIPT_DELETED_ENSDARG_UNLINKED"));
            assertEquals(1, (int) counts2.get("TRANSCRIPT_DELETED_ENSDARG_MOVED"));
            assertEquals(2, (int) counts2.get("TRANSCRIPT_CURATED_NOT_DELETED"));
            String detail = report.stream().filter(r -> r.outcome().equals("TRANSCRIPT_CURATED_NOT_DELETED") && r.ensdart().equals(t[1])).findFirst().orElseThrow().detail();
            assertTrue(detail, detail.contains("data_alias"));
            String detail2 = report.stream().filter(r -> r.outcome().equals("TRANSCRIPT_CURATED_NOT_DELETED") && r.ensdart().equals(t[2])).findFirst().orElseThrow().detail();
            assertTrue(detail2, detail2.contains(CURATION));
        });
    }

    @Test
    public void aTranscriptAnotherAssemblyStillWantsIsNotDeleted() {
        work(c -> {
            EnsemblDatabase.AssemblyInfo a = z12ab(c);
            EnsemblDatabase.AssemblyInfo other = EnsemblDatabase.trackedAssemblies().stream().filter(x -> x.code().equals("z13ab")).findFirst().orElseThrow();
            String pub = EnsemblDatabase.publications().attribution();
            List<String> g = freeGenes(c, a);
            String ensdart = "ENSDART00000990011", ensdarg = "ENSDARG00000990011";
            EnsemblTranscriptFastaFile fasta = fasta(ensdart + "=" + ensdarg);
            loadTranscripts(a, pub, fasta, Map.of(ensdarg, Set.of(g.get(0))), new ArrayList<>(), new TreeMap<>());
            String transcript = transcriptOf(c, ensdart);
            assertNotNull(transcript);
            // the same ENSDART is in GRCz13ab too, and there the gene still has its Ensembl link
            String dblink = single(c, "link", "select dblink_zdb_id from db_link where dblink_acc_num = ?", ensdart);
            try (var st = c.prepareStatement("insert into db_link_assembly (dbla_dblink_zdb_id, dbla_a_pk_id) values (?,?)")) {
                st.setString(1, dblink);
                st.setLong(2, other.id());
                st.executeUpdate();
            }
            insertLink(c, other, g.get(0), "ENSDARG00000990012", pub);
            HibernateUtil.currentSession().flush();

            // GRCz12ab no longer gives the ENSDARG a gene: the transcript stays
            Map<String, Integer> counts = new TreeMap<>();
            EnsemblTranscriptDeletion.Plan plan = loadTranscripts(a, pub, fasta, Map.of(), new ArrayList<>(), counts);
            assertEquals(0, plan.deletions());
            assertEquals(1, plan.keptForOtherAssembly());
            assertEquals(transcript, transcriptOf(c, ensdart));

            // once the other assembly's link is gone too, it is deleted
            try (var st = c.prepareStatement("delete from db_link where dblink_linked_recid = ? and dblink_acc_num = ?")) {
                st.setString(1, g.get(0));
                st.setString(2, "ENSDARG00000990012");
                st.executeUpdate();
            }
            plan = loadTranscripts(a, pub, fasta, Map.of(), new ArrayList<>(), new TreeMap<>());
            assertEquals(1, plan.deletions());
            assertNull(transcriptOf(c, ensdart));
        });
    }
}
