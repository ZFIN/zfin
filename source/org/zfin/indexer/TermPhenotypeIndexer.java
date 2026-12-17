package org.zfin.indexer;

import jakarta.persistence.JoinTable;
import jakarta.persistence.Table;
import lombok.extern.log4j.Log4j2;
import org.zfin.expression.Figure;
import org.zfin.marker.Marker;
import org.zfin.mutant.Fish;
import org.zfin.mutant.PhenotypeStatementWarehouse;
import org.zfin.mutant.presentation.FishStatistics;
import org.zfin.ontology.GenericTerm;
import org.zfin.publication.Publication;
import org.zfin.framework.HibernateUtil;
import org.zfin.repository.RepositoryFactory;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.*;
import java.util.stream.Collectors;

import static org.zfin.repository.RepositoryFactory.getOntologyRepository;
import static org.zfin.util.ZfinCollectionUtils.firstInEachGrouping;

@Log4j2
public class TermPhenotypeIndexer extends UiIndexer<FishStatistics> {

    public TermPhenotypeIndexer(UiIndexerConfig config) {
        super(config);
    }

    @Override
    protected List<FishStatistics> inputOutput() {
        Map<Fish, Map<GenericTerm, List<PhenotypeStatementWarehouse>>> figureMap = RepositoryFactory.getPublicationRepository().getAllFiguresForPhenotype();
        List<FishStatistics> resultList = new ArrayList<>();
        figureMap.forEach((fish, termMap) -> termMap.forEach((term, phenotypeStatementWarehouses) -> {
            FishStatistics stat = new FishStatistics(fish, term);
            stat.setAffectedGenes(new HashSet<>(fish.getAffectedGenes()));
            // remove phenotype statements with the same display name
            SortedSet<PhenotypeStatementWarehouse> set1 = new TreeSet<>(firstInEachGrouping(phenotypeStatementWarehouses, PhenotypeStatementWarehouse::getShortName));
            stat.setPhenotypeStatements(set1);
            Set<Figure> figs = phenotypeStatementWarehouses.stream().map(warehouse -> warehouse.getPhenotypeWarehouse().getFigure()).collect(Collectors.toSet());
            stat.setNumberOfFigs(figs.size());
            if (figs.size() == 1) {
                stat.setFigure(figs.iterator().next());
            }
            Set<Publication> pubs = phenotypeStatementWarehouses.stream().map(warehouse -> warehouse.getPhenotypeWarehouse().getFigure().getPublication()).collect(Collectors.toSet());
            stat.setNumberOfPubs(pubs.size());
            if (pubs.size() == 1) {
                stat.setPublication(pubs.iterator().next());
            }
            stat.setFishSearch(fish.getName().replaceAll("<[^>]*>", ""));
            stat.setPhenotypeStatementSearch(phenotypeStatementWarehouses.stream().map(PhenotypeStatementWarehouse::getShortName).collect(Collectors.joining("|")));
            stat.setGeneSymbolSearch(fish.getAffectedGenes().stream().map(Marker::getAbbreviation).sorted().collect(Collectors.joining("|")));
            resultList.add(stat);
        }));
        Set<String> termIds = resultList.stream()
            .filter(s -> s.getTerm() != null)
            .map(s -> s.getTerm().getZdbID())
            .collect(Collectors.toSet());
        Map<String, String[]> ancestorMap = getOntologyRepository().getAncestorTermIdsBulk(termIds);
        resultList.forEach(s -> {
            if (s.getTerm() != null) {
                s.setAncestorTermIds(ancestorMap.getOrDefault(s.getTerm().getZdbID(), new String[0]));
            }
        });
        return resultList;
    }

    @Override
    protected void cleanUiTables() {
        try {
            String schema = FishStatistics.class.getDeclaredField("affectedGenes").getAnnotation(JoinTable.class).schema();
            String associationTable = FishStatistics.class.getDeclaredField("affectedGenes").getAnnotation(JoinTable.class).name();
            String associationTable1 = FishStatistics.class.getDeclaredField("phenotypeStatements").getAnnotation(JoinTable.class).name();
            String fishStatsTable = FishStatistics.class.getAnnotation(Table.class).name();
            cleanoutTable(schema, associationTable, associationTable1, fishStatsTable);
        } catch (NoSuchFieldException e) {
            throw new RuntimeException(e);
        }
    }



    // ---------------------------------------------------------------------------------------
    // ZFIN-10368: update ui.term_phenotype_display and its two association tables in place.
    //
    // The desired rows are loaded into temp tables, then applied with deletes, updates and
    // inserts matched on the natural key (tpd_term_zdb_id, tpd_fish_zdb_id), unique since
    // migration 1189/0070. tpd_id and created_at are therefore kept for rows that did not
    // change, and the association rows (which reference tpd_id) change only when the
    // observations they list change. Associations are matched on (tpd_id, psg_id) and
    // (tpd_id, gene).
    // ---------------------------------------------------------------------------------------

    private static final int BATCH = 2000;

    @Override
    protected String inPlaceTableNames() {
        return "ui.term_phenotype_display (with ui.phenotype_warehouse_association and ui.phenotype_zfin_association)";
    }

    /**
     * In place unless -Dzfin.uiIndexer.inPlace=false is given, which falls back to the old
     * clean-and-save path (a kill switch, and the oracle used to verify the in-place apply).
     */
    @Override
    protected boolean appliesInPlace() {
        return !"false".equals(System.getProperty("zfin.uiIndexer.inPlace"));
    }

    // NULL-equal match that can still use a hash join (IS NOT DISTINCT FROM cannot): a NULL
    // term or fish matches a NULL one, as the NULLS NOT DISTINCT unique index treats them.
    // The ids are 'ZDB-...' strings, never the empty string.
    private static final String KEY_MATCH =
        " coalesce(d.term, '') = coalesce(t.tpd_term_zdb_id, '') and coalesce(d.fish, '') = coalesce(t.tpd_fish_zdb_id, '') ";

    @Override
    protected void applyInPlace(List<FishStatistics> desired) {
        HibernateUtil.createTransaction();
        int[] counts = new int[10];
        HibernateUtil.currentSession().doWork(conn -> {
            try {
                loadDesired(conn, desired);
                runApply(conn, counts);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        HibernateUtil.flushAndCommitCurrentSession();
        log.info(String.format("ZFIN-10368: ui.term_phenotype_display desired=%d deleted=%d updated=%d inserted=%d",
            desired.size(), counts[0], counts[1], counts[2]));
        log.info(String.format("ZFIN-10368: ui.phenotype_warehouse_association deleted=%d inserted=%d",
            counts[3], counts[4]));
        log.info(String.format("ZFIN-10368: ui.phenotype_zfin_association deleted=%d inserted=%d",
            counts[5], counts[6]));
    }

    private void loadDesired(Connection conn, List<FishStatistics> desired) throws SQLException {
        try (var st = conn.createStatement()) {
            st.execute("create temp table tpd_desired (term text, fish text, fig text, pub text, pub_count int, fig_count int, "
                       + "fish_search text, gene_search text, phenotype_search text, ancestors text[]) on commit drop");
            st.execute("create temp table pwa_desired (term text, fish text, psg_id bigint) on commit drop");
            st.execute("create temp table pza_desired (term text, fish text, gene text) on commit drop");
        }
        try (PreparedStatement tpd = conn.prepareStatement("insert into tpd_desired values (?,?,?,?,?,?,?,?,?,?)");
             PreparedStatement pwa = conn.prepareStatement("insert into pwa_desired values (?,?,?)");
             PreparedStatement pza = conn.prepareStatement("insert into pza_desired values (?,?,?)")) {
            int nTpd = 0, nPwa = 0, nPza = 0;
            for (FishStatistics s : desired) {
                String term = s.getTerm() == null ? null : s.getTerm().getZdbID();
                String fish = s.getFish() == null ? null : s.getFish().getZdbID();
                tpd.setString(1, term);
                tpd.setString(2, fish);
                tpd.setString(3, s.getFigure() == null ? null : s.getFigure().getZdbID());
                tpd.setString(4, s.getPublication() == null ? null : s.getPublication().getZdbID());
                tpd.setInt(5, s.getNumberOfPubs());
                tpd.setInt(6, s.getNumberOfFigs());
                tpd.setString(7, s.getFishSearch());
                tpd.setString(8, s.getGeneSymbolSearch());
                tpd.setString(9, s.getPhenotypeStatementSearch());
                if (s.getAncestorTermIds() == null) {
                    tpd.setNull(10, Types.ARRAY);
                } else {
                    Array a = conn.createArrayOf("text", s.getAncestorTermIds());
                    tpd.setArray(10, a);
                }
                tpd.addBatch();
                if (++nTpd % BATCH == 0) tpd.executeBatch();
                if (s.getPhenotypeStatements() != null) {
                    for (PhenotypeStatementWarehouse p : s.getPhenotypeStatements()) {
                        pwa.setString(1, term);
                        pwa.setString(2, fish);
                        pwa.setLong(3, p.getId());
                        pwa.addBatch();
                        if (++nPwa % BATCH == 0) pwa.executeBatch();
                    }
                }
                if (s.getAffectedGenes() != null) {
                    for (Marker m : s.getAffectedGenes()) {
                        pza.setString(1, term);
                        pza.setString(2, fish);
                        pza.setString(3, m.getZdbID());
                        pza.addBatch();
                        if (++nPza % BATCH == 0) pza.executeBatch();
                    }
                }
            }
            tpd.executeBatch();
            pwa.executeBatch();
            pza.executeBatch();
        }
        try (var st = conn.createStatement()) {
            st.execute("analyze tpd_desired");
            st.execute("analyze pwa_desired");
            st.execute("analyze pza_desired");
        }
    }

    private void runApply(Connection conn, int[] counts) throws SQLException {
        try (var st = conn.createStatement()) {
            // association rows of display rows that are going away (FK has no cascade)
            int goneAssoc = st.executeUpdate(
                "delete from ui.phenotype_warehouse_association a using ui.term_phenotype_display t "
                + "where a.pwa_phenotype_id = t.tpd_id and not exists (select 1 from tpd_desired d where" + KEY_MATCH + ")");
            counts[3] += goneAssoc;
            counts[5] += st.executeUpdate(
                "delete from ui.phenotype_zfin_association a using ui.term_phenotype_display t "
                + "where a.pza_phenotype_id = t.tpd_id and not exists (select 1 from tpd_desired d where" + KEY_MATCH + ")");

            counts[0] = st.executeUpdate(
                "delete from ui.term_phenotype_display t where not exists (select 1 from tpd_desired d where" + KEY_MATCH + ")");

            counts[1] = st.executeUpdate(
                "update ui.term_phenotype_display t set tpd_fig_zdb_id = d.fig, tpd_pub_zdb_id = d.pub, tpd_pub_count = d.pub_count, "
                + "tpd_fig_count = d.fig_count, tpd_fish_search = d.fish_search, tpd_gene_search = d.gene_search, "
                + "tpd_phenotype_search = d.phenotype_search, tpd_ancestor_term_ids = d.ancestors "
                + "from tpd_desired d where" + KEY_MATCH
                + "and (t.tpd_fig_zdb_id, t.tpd_pub_zdb_id, t.tpd_pub_count, t.tpd_fig_count, t.tpd_fish_search, t.tpd_gene_search, "
                + "t.tpd_phenotype_search, t.tpd_ancestor_term_ids) is distinct from "
                + "(d.fig, d.pub, d.pub_count, d.fig_count, d.fish_search, d.gene_search, d.phenotype_search, d.ancestors)");

            counts[2] = st.executeUpdate(
                "insert into ui.term_phenotype_display (tpd_term_zdb_id, tpd_fish_zdb_id, tpd_fig_zdb_id, tpd_pub_zdb_id, tpd_pub_count, "
                + "tpd_fig_count, tpd_fish_search, tpd_gene_search, tpd_phenotype_search, tpd_ancestor_term_ids) "
                + "select d.term, d.fish, d.fig, d.pub, d.pub_count, d.fig_count, d.fish_search, d.gene_search, d.phenotype_search, d.ancestors "
                + "from tpd_desired d where not exists (select 1 from ui.term_phenotype_display t where" + KEY_MATCH + ")");

            // associations of the display rows that stay or were added
            counts[3] += st.executeUpdate(
                "delete from ui.phenotype_warehouse_association a using ui.term_phenotype_display t "
                + "where a.pwa_phenotype_id = t.tpd_id and not exists (select 1 from pwa_desired d where" + KEY_MATCH
                + "and d.psg_id = a.pwa_phenotype_warehouse_id)");
            counts[4] = st.executeUpdate(
                "insert into ui.phenotype_warehouse_association (pwa_phenotype_warehouse_id, pwa_phenotype_id) "
                + "select d.psg_id, t.tpd_id from pwa_desired d join ui.term_phenotype_display t on" + KEY_MATCH
                + "where not exists (select 1 from ui.phenotype_warehouse_association a "
                + "where a.pwa_phenotype_id = t.tpd_id and a.pwa_phenotype_warehouse_id = d.psg_id)");

            counts[5] += st.executeUpdate(
                "delete from ui.phenotype_zfin_association a using ui.term_phenotype_display t "
                + "where a.pza_phenotype_id = t.tpd_id and not exists (select 1 from pza_desired d where" + KEY_MATCH
                + "and d.gene = a.pza_gene_zdb_id)");
            counts[6] = st.executeUpdate(
                "insert into ui.phenotype_zfin_association (pza_gene_zdb_id, pza_phenotype_id) "
                + "select d.gene, t.tpd_id from pza_desired d join ui.term_phenotype_display t on" + KEY_MATCH
                + "where not exists (select 1 from ui.phenotype_zfin_association a "
                + "where a.pza_phenotype_id = t.tpd_id and a.pza_gene_zdb_id = d.gene)");
        }
    }
}
