package org.zfin.datatransfer.ensembl;

import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;

import org.hibernate.Session;
import org.zfin.framework.HibernateUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Step 7b: fills {@code ensembl_load_gene_result}, what the run decided for each ENSDARG and ZFIN gene, which the
 * per-gene page reads. A committed run brings the rows of its assembly up to date and touches only the ones that
 * differ: the run's rows go into a temporary table, then rows that are gone are deleted and new ones inserted; identical rows are
 * left alone (same {@code elgr_pk_id}, same {@code elgr_run_date}, which therefore means "when this result last changed").
 * Rows have no natural key (several rows can share assembly, ENSDARG, gene and outcome), so the comparison is on the whole row,
 * NULL-safe, as a multiset (identical rows are matched one to one). A dry run is rolled back with everything else. Rows: every candidate pair; every existing link that was removed or is manual; and every ENSDARG that
 * Ensembl's xref gives a ZFIN gene but that has no candidate and no link ({@code NO_NCBI_CANDIDATE}).
 */
final class EnsemblResultWriter {

    private EnsemblResultWriter() {
    }

    /** What a run did to the table of one assembly. */
    record Counts(int desired, int deleted, int inserted) {
        @Override
        public String toString() {
            return "gene results desired=" + desired + " deleted=" + deleted + " inserted=" + inserted;
        }
    }

    /** The columns compared (everything except the key and the date). */
    static final String COLUMNS = "elgr_assembly, elgr_ensdarg, elgr_zdb_id, elgr_outcome, elgr_detail, elgr_source, elgr_sorting, "
            + "elgr_ncbi_gene_ids, elgr_xref_state, elgr_xref_zfin_ids, elgr_uniprot_state, elgr_uniprot_accessions, elgr_uniprot_zfin_ids, "
            + "elgr_uniprot_agrees_ncbi_not_xref, elgr_gene_biotype, elgr_zfin_type, elgr_build55_only";

    /**
     * A row's identity: md5 of the row's text form, which tells NULL from the empty string. {@code rn} numbers identical rows so
     * that duplicates are matched one to one.
     */
    private static String keyed(String table) {
        return "select md5(cast(row(" + COLUMNS + ") as text)) as h, row_number() over (partition by md5(cast(row(" + COLUMNS
                + ") as text)) order by " + (table.equals("elgr_new") ? "ctid" : "elgr_pk_id") + ") as rn, "
                + (table.equals("elgr_new") ? "" : "elgr_pk_id, ") + COLUMNS + " from " + table
                + (table.equals("elgr_new") ? "" : " where elgr_assembly = ?");
    }

    static Counts write(EnsemblDatabase.AssemblyInfo assembly, EnsemblGeneMatcher.Input input, Result result,
                        EnsemblXrefFile xref) {
        Session session = HibernateUtil.currentSession();
        Map<String, Set<String>> ncbiIds = new TreeMap<>();
        EnsemblGeneMatcher.Resolver ids = new EnsemblGeneMatcher.Resolver(input);
        input.zfinNcbiIds().forEach((g, v) -> ncbiIds.computeIfAbsent(ids.resolve(g), k -> new TreeSet<>()).addAll(v));
        // JDBC, not entities: the key is an identity column, which Hibernate cannot batch (see EnsemblLoadGeneResult)
        Counts[] counts = new Counts[1];
        session.doWork(c -> {
            try {
                try (var st = c.createStatement()) {
                    st.execute("drop table if exists elgr_new");
                    st.execute("create temporary table elgr_new on commit drop as select " + COLUMNS
                            + " from ensembl_load_gene_result with no data");
                }
                int desired = insert(c, assembly, input, result, xref, ids, ncbiIds);
                int deleted, inserted;
                try (var del = c.prepareStatement("delete from ensembl_load_gene_result where elgr_pk_id in ("
                        + "select e.elgr_pk_id from (" + keyed("ensembl_load_gene_result") + ") e "
                        + "left join (" + keyed("elgr_new") + ") n on n.h = e.h and n.rn = e.rn where n.h is null)")) {
                    del.setString(1, assembly.code());
                    deleted = del.executeUpdate();
                }
                try (var ins = c.prepareStatement("insert into ensembl_load_gene_result (" + COLUMNS + ") "
                        + "select n." + COLUMNS.replace(", ", ", n.") + " from (" + keyed("elgr_new") + ") n "
                        + "left join (" + keyed("ensembl_load_gene_result") + ") e on n.h = e.h and n.rn = e.rn where e.h is null")) {
                    ins.setString(1, assembly.code());
                    inserted = ins.executeUpdate();
                }
                try (var st = c.createStatement()) {
                    st.execute("drop table elgr_new");
                }
                counts[0] = new Counts(desired, deleted, inserted);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        return counts[0];
    }

    private static int insert(Connection c, EnsemblDatabase.AssemblyInfo assembly, EnsemblGeneMatcher.Input input, Result result,
                              EnsemblXrefFile xref, EnsemblGeneMatcher.Resolver ids, Map<String, Set<String>> ncbiIds) throws SQLException {
        int rows = 0;
        Set<String> seenEnsdargs = new HashSet<>();
        try (PreparedStatement ins = c.prepareStatement("""
                insert into elgr_new (elgr_assembly, elgr_ensdarg, elgr_zdb_id, elgr_outcome, elgr_detail,
                    elgr_source, elgr_sorting, elgr_ncbi_gene_ids, elgr_xref_state, elgr_xref_zfin_ids, elgr_uniprot_state,
                    elgr_uniprot_accessions, elgr_uniprot_zfin_ids,
                    elgr_uniprot_agrees_ncbi_not_xref, elgr_gene_biotype, elgr_zfin_type, elgr_build55_only)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""")) {
            for (PairResult p : result.pairs()) {
                seenEnsdargs.add(p.ensdarg());
                String detail = p.blockedBy() == null ? "" : "manual link: " + p.blockedBy();
                row(ins, assembly, p.ensdarg(), p.zdbId(), p.outcome().name(), detail, p.source().name(), p.sorting().name(),
                        String.join("|", ncbiIds.getOrDefault(p.zdbId(), Set.of())), p.xref().name(), String.join("|", p.xrefGenes()),
                        p.uniprot().name(),
                        String.join("|", input.xrefUniprot().getOrDefault(p.ensdarg(), Set.of())), String.join("|", p.uniprotGenes()),
                        p.uniprotAgreesWithNcbiNotXref(), input.geneBiotypes().get(p.ensdarg()),
                        input.zfinGenes().get(p.zdbId()) == null ? null : input.zfinGenes().get(p.zdbId()).type(), p.build55Only());
                rows++;
            }
            for (LinkResult l : result.links()) {
                seenEnsdargs.add(l.ensdarg());
                if (l.outcome() == LinkOutcome.ALREADY_LOADED || l.outcome() == LinkOutcome.KEPT_Z11_BRIDGE) {
                    continue;
                }
                String outcome = l.outcome() == LinkOutcome.REMOVED ? "REMOVED_" + l.reason() : l.outcome().name();
                String detail = (l.kind() + " link, attributions " + String.join("|", l.attributions())
                        + (l.action() == Action.NONE ? "" : ", action " + l.action())
                        + (l.disagreeing().isEmpty() ? "" : ", disagreeing " + String.join("|", l.disagreeing())));
                ZfinGene g = input.zfinGenes().get(l.zdbId());
                row(ins, assembly, l.ensdarg(), l.zdbId(), outcome, detail, l.source() == null ? null : l.source().name(), null,
                        String.join("|", ncbiIds.getOrDefault(l.zdbId(), Set.of())), null,
                        String.join("|", ids.genes(input.xrefZfinGenes().get(l.ensdarg()))), null,
                        String.join("|", input.xrefUniprot().getOrDefault(l.ensdarg(), Set.of())), null, false,
                        input.geneBiotypes().get(l.ensdarg()), g == null ? null : g.type(), l.build55Only());
                rows++;
            }
            for (Map.Entry<String, Set<String>> x : xref.zfinIdsByEnsdarg().entrySet()) {
                if (seenEnsdargs.contains(x.getKey()) || !input.geneBiotypes().containsKey(x.getKey())) {
                    continue;
                }
                Set<String> genes = ids.genes(x.getValue());
                if (genes.isEmpty()) {
                    continue;
                }
                row(ins, assembly, x.getKey(), null, "NO_NCBI_CANDIDATE", "Ensembl's xref names a ZFIN gene, but NCBI and the z11 bridge give this ENSDARG to none",
                        null, null, "", "NONE", String.join("|", genes), null,
                        String.join("|", input.xrefUniprot().getOrDefault(x.getKey(), Set.of())), "", false,
                        input.geneBiotypes().get(x.getKey()), null, false);
                rows++;
            }
            ins.executeBatch();
        }
        return rows;
    }

    private static void row(PreparedStatement ins, EnsemblDatabase.AssemblyInfo a, String ensdarg, String zdb, String outcome,
                            String detail, String source, String sorting, String ncbi, String xrefState, String xrefIds,
                            String uniprotState, String accessions, String uniprotIds, boolean agrees,
                            String biotype, String zfinType, boolean b55) throws SQLException {
        Object[] v = {a.code(), ensdarg, zdb, outcome, detail, source, sorting, ncbi, xrefState, xrefIds, uniprotState,
                accessions, uniprotIds, agrees, biotype, zfinType, b55};
        for (int i = 0; i < v.length; i++) {
            ins.setObject(i + 1, v[i]);
        }
        ins.addBatch();
    }
}
