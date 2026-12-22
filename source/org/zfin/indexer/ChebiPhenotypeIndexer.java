package org.zfin.indexer;

import jakarta.persistence.JoinTable;
import jakarta.persistence.Table;
import lombok.extern.log4j.Log4j2;
import org.hibernate.StatelessSession;
import org.zfin.expression.Experiment;
import org.zfin.expression.ExperimentCondition;
import org.zfin.expression.Figure;
import org.zfin.marker.Marker;
import org.zfin.mutant.Fish;
import org.zfin.mutant.PhenotypeStatement;
import org.zfin.mutant.PhenotypeStatementWarehouse;
import org.zfin.mutant.presentation.ChebiPhenotypeDisplay;
import org.zfin.ontology.GenericTerm;
import org.zfin.publication.Publication;
import org.zfin.repository.RepositoryFactory;

import org.zfin.framework.HibernateUtil;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.*;
import java.util.stream.Collectors;

import static java.util.stream.Collectors.toSet;
import static org.zfin.repository.RepositoryFactory.getOntologyRepository;

@Log4j2
public class ChebiPhenotypeIndexer extends UiIndexer<ChebiPhenotypeDisplay> {

    public ChebiPhenotypeIndexer(UiIndexerConfig config) {
        super(config);
    }

    @Override
    protected List<ChebiPhenotypeDisplay> inputOutput() {
        List<ChebiPhenotypeDisplay> resultList = getChebiPhenotypeDisplays();
        resultList.addAll(getChebiPhenotypeEQEDisplays());
        Set<String> termIds = resultList.stream()
            .filter(d -> d.getTerm() != null)
            .map(d -> d.getTerm().getZdbID())
            .collect(toSet());
        Map<String, String[]> ancestorMap = getOntologyRepository().getAncestorTermIdsBulk(termIds);
        resultList.forEach(d -> {
            if (d.getTerm() != null) {
                d.setAncestorTermIds(ancestorMap.getOrDefault(d.getTerm().getZdbID(), new String[0]));
            }
        });
        return resultList;
    }

    private static List<ChebiPhenotypeDisplay> getChebiPhenotypeDisplays() {
        Map<Fish, Map<Experiment, Map<GenericTerm, Set<PhenotypeStatementWarehouse>>>> figureMap = RepositoryFactory.getPublicationRepository().getAllChebiPhenotype();
        List<ChebiPhenotypeDisplay> resultList = new ArrayList<>();
        figureMap.forEach((fish, termMap) -> termMap.forEach((experiment, experimentMao) -> {
            experimentMao.forEach((term, phenotypeStatementWarehouses) -> {
                ChebiPhenotypeDisplay display = new ChebiPhenotypeDisplay(fish, term);
                List<PhenotypeStatementWarehouse> phenotypeStatements = (new ArrayList<>(phenotypeStatementWarehouses).stream().sorted()).toList();
                display.setPhenotypeStatements(phenotypeStatements);
                display.setExperiment(experiment);
                if (experiment.getExperimentConditions().size() > 1 &&
                    experiment.getExperimentConditions().stream().anyMatch(experimentCondition -> experimentCondition.getChebiTerm() != null)) {
                    display.setMultiChebiCondition(true);
                }
                display.setHasChebiInPhenotype(false);
                Set<String> phenotypeTags = phenotypeStatements.stream()
                    .filter(warehouse -> (warehouse.getTag().equals(PhenotypeStatement.Tag.AMELIORATED.toString()) ||
                                          warehouse.getTag().equals(PhenotypeStatement.Tag.EXACERBATED.toString())))
                    .map(PhenotypeStatementWarehouse::getTag)
                    .collect(toSet());
                if (phenotypeTags.size() > 0) {
                    display.setAmelioratedExacerbatedPhenoSearch(String.join(", ", phenotypeTags));
                }
                Set<Figure> figs = phenotypeStatementWarehouses.stream().map(warehouse -> warehouse.getPhenotypeWarehouse().getFigure()).collect(Collectors.toSet());
                display.setNumberOfFigs(figs.size());
                if (figs.size() == 1) {
                    display.setFigure(figs.iterator().next());
                }
                long imageCount = figs.stream().filter(figure -> !figure.isImgless()).map(figure -> figure.getImages().size()).count();
                if (imageCount > 0)
                    display.setHasImages(true);
                Set<Publication> pubs = phenotypeStatementWarehouses.stream().map(warehouse -> warehouse.getPhenotypeWarehouse().getFigure().getPublication()).collect(Collectors.toSet());
                display.setNumberOfPubs(pubs.size());
                if (pubs.size() == 1) {
                    display.setPublication(pubs.iterator().next());
                }
                display.setFishSearch(fish.getName().replaceAll("<[^>]*>", ""));
                display.setPhenotypeStatementSearch(phenotypeStatementWarehouses.stream().map(PhenotypeStatementWarehouse::getDisplayName).collect(Collectors.joining("|")));
                display.setGeneSymbolSearch(fish.getAffectedGenes().stream().map(Marker::getAbbreviation).sorted().collect(Collectors.joining("|")));
                display.setConditionSearch(experiment.getDisplayAllConditions());
                display.setExpConditionChebiSearch(experiment.getExperimentConditions().stream()
                    .map(ExperimentCondition::getChebiTerm)
                    .filter(Objects::nonNull)
                    .map(GenericTerm::getTermName)
                    .collect(Collectors.joining("|")));
                resultList.add(display);
            });
        }));
        return resultList;
    }

    private static List<ChebiPhenotypeDisplay> getChebiPhenotypeEQEDisplays() {
        Map<Fish, Map<Experiment, Map<GenericTerm, Set<PhenotypeStatementWarehouse>>>> figureMap = RepositoryFactory.getPublicationRepository().getAllPhenotypeWithChebiInEQE();
        List<ChebiPhenotypeDisplay> resultList = new ArrayList<>();
        figureMap.forEach((fish, termMap) -> termMap.forEach((experiment, experimentMao) -> {
            experimentMao.forEach((term, phenotypeStatementWarehouses) -> {
                ChebiPhenotypeDisplay display = new ChebiPhenotypeDisplay(fish, term);
                List<PhenotypeStatementWarehouse> phenotypeStatements = (new ArrayList<>(phenotypeStatementWarehouses).stream().sorted()).toList();
                display.setPhenotypeStatements(phenotypeStatements);
                display.setExperiment(experiment);
                if (experiment.getExperimentConditions().size() > 1 &&
                    experiment.getExperimentConditions().stream().anyMatch(experimentCondition -> experimentCondition.getChebiTerm() != null)) {
                    display.setMultiChebiCondition(true);
                }
                display.setHasChebiInPhenotype(true);
                Set<String> phenotypeTags = phenotypeStatements.stream()
                    .filter(warehouse -> (warehouse.getTag().equals(PhenotypeStatement.Tag.AMELIORATED.toString()) ||
                                          warehouse.getTag().equals(PhenotypeStatement.Tag.EXACERBATED.toString())))
                    .map(PhenotypeStatementWarehouse::getTag)
                    .collect(toSet());
                if (phenotypeTags.size() > 0) {
                    display.setAmelioratedExacerbatedPhenoSearch(String.join(", ", phenotypeTags));
                }
                Set<Figure> figs = phenotypeStatementWarehouses.stream().map(warehouse -> warehouse.getPhenotypeWarehouse().getFigure()).collect(Collectors.toSet());
                display.setNumberOfFigs(figs.size());
                if (figs.size() == 1) {
                    display.setFigure(figs.iterator().next());
                }
                long imageCount = figs.stream().filter(figure -> !figure.isImgless()).map(figure -> figure.getImages().size()).count();
                if (imageCount > 0)
                    display.setHasImages(true);
                Set<Publication> pubs = phenotypeStatementWarehouses.stream().map(warehouse -> warehouse.getPhenotypeWarehouse().getFigure().getPublication()).collect(Collectors.toSet());
                display.setNumberOfPubs(pubs.size());
                if (pubs.size() == 1) {
                    display.setPublication(pubs.iterator().next());
                }
                display.setFishSearch(fish.getName().replaceAll("<[^>]*>", ""));
                display.setPhenotypeStatementSearch(phenotypeStatementWarehouses.stream().map(PhenotypeStatementWarehouse::getDisplayName).collect(Collectors.joining("|")));
                display.setGeneSymbolSearch(fish.getAffectedGenes().stream().map(Marker::getAbbreviation).sorted().collect(Collectors.joining("|")));
                display.setConditionSearch(experiment.getDisplayAllConditions());
                display.setExpConditionChebiSearch(experiment.getExperimentConditions().stream()
                    .map(ExperimentCondition::getChebiTerm)
                    .filter(Objects::nonNull)
                    .map(GenericTerm::getTermName)
                    .collect(Collectors.joining("|")));
                resultList.add(display);
            });
        }));
        return resultList;
    }

    @Override
    protected void cleanUiTables() {
        try {
            String schema = ChebiPhenotypeDisplay.class.getDeclaredField("phenotypeStatements").getAnnotation(JoinTable.class).schema();
            String associationTable = ChebiPhenotypeDisplay.class.getDeclaredField("phenotypeStatements").getAnnotation(JoinTable.class).name();
            String chebiPhenotypeTable = ChebiPhenotypeDisplay.class.getAnnotation(Table.class).name();
            cleanoutTable(schema, associationTable, chebiPhenotypeTable);
        } catch (NoSuchFieldException e) {
            throw new RuntimeException(e);
        }
    }

    // ---------------------------------------------------------------------------------------
    // ZFIN-10368: update ui.chebi_phenotype_display and its association table in place, the
    // same way as TermPhenotypeIndexer (desired rows into temp tables, then delete / update /
    // insert in SQL). Natural key of a display row: (term, fish, experiment,
    // has_chebi_in_phenotype), unique since migration 1189/0080; of an association row:
    // (cpd_id, psg_id). cpd_id and the association rows of unchanged display rows are kept.
    // -Dzfin.uiIndexer.inPlace=false restores the old clean-and-save path.
    // ---------------------------------------------------------------------------------------

    private static final int BATCH = 2000;

    @Override
    protected String inPlaceTableNames() {
        return "ui.chebi_phenotype_display (with ui.chebi_phenotype_warehouse_association)";
    }

    @Override
    protected boolean appliesInPlace() {
        return !"false".equals(System.getProperty("zfin.uiIndexer.inPlace"));
    }

    // NULL-equal match that can still use a hash join (IS NOT DISTINCT FROM cannot). has_chebi is compared as it is:
    // cpd_has_chebi_in_phenotype is NOT NULL since migration 1189/0080, and a coalesce here would match a NULL row
    // and a false row for the same key together, which the unique index treats as two keys.
    private static final String KEY_MATCH =
        " coalesce(d.term, '') = coalesce(t.cpd_term_zdb_id, '') and coalesce(d.fish, '') = coalesce(t.cpd_fish_zdb_id, '') "
        + "and coalesce(d.exp, '') = coalesce(t.cpd_exp_zdb_id, '') and d.has_chebi = t.cpd_has_chebi_in_phenotype ";

    /**
     * The result is the union of two queries (has_chebi false and has_chebi true), and the apply deletes the rows of a
     * half that is missing from it. Both halves must have rows, not only the result as a whole.
     */
    @Override
    protected void requireNotEmpty(List<ChebiPhenotypeDisplay> desired) {
        super.requireNotEmpty(desired);
        requireBothSources(getLogPrefix(), inPlaceTableNames(),
            desired.stream().filter(d -> Boolean.TRUE.equals(d.getHasChebiInPhenotype())).count(),
            desired.stream().filter(d -> Boolean.FALSE.equals(d.getHasChebiInPhenotype())).count());
    }

    static void requireBothSources(String logPrefix, String tables, long withChebiInPhenotype, long withoutChebiInPhenotype) {
        if (withChebiInPhenotype == 0 || withoutChebiInPhenotype == 0) {
            throw new EmptyResultException(logPrefix + " the result for " + tables + " has no rows with has_chebi_in_phenotype = "
                + (withChebiInPhenotype == 0 ? "true (getAllPhenotypeWithChebiInEQE)" : "false (getAllChebiPhenotype)")
                + "; refusing to apply it, the tables are unchanged");
        }
    }

    @Override
    protected void applyInPlace(List<ChebiPhenotypeDisplay> desired) {
        HibernateUtil.createTransaction();
        int[] counts = new int[8];
        HibernateUtil.currentSession().doWork(conn -> {
            try {
                loadDesired(conn, desired);
                runApply(conn, counts);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        HibernateUtil.flushAndCommitCurrentSession();
        log.info(String.format("ZFIN-10368: ui.chebi_phenotype_display desired=%d deleted=%d updated=%d inserted=%d",
            desired.size(), counts[0], counts[1], counts[2]));
        log.info(String.format("ZFIN-10368: ui.chebi_phenotype_warehouse_association deleted=%d inserted=%d",
            counts[3], counts[4]));
    }

    private void loadDesired(Connection conn, List<ChebiPhenotypeDisplay> desired) throws SQLException {
        try (var st = conn.createStatement()) {
            st.execute("create temp table cpd_desired (term text, fish text, exp text, has_chebi boolean, fig text, pub text, "
                       + "pub_count int, fig_count int, fish_search text, gene_search text, phenotype_search text, condition_search text, "
                       + "is_multi boolean, amel_exac text, exp_chebi_search text, has_images boolean, ancestors text[]) on commit drop");
            st.execute("create temp table cpwa_desired (term text, fish text, exp text, has_chebi boolean, psg_id bigint) on commit drop");
        }
        try (PreparedStatement cpd = conn.prepareStatement("insert into cpd_desired values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)");
             PreparedStatement cpwa = conn.prepareStatement("insert into cpwa_desired values (?,?,?,?,?)")) {
            int nCpd = 0, nCpwa = 0;
            for (ChebiPhenotypeDisplay d : desired) {
                String term = d.getTerm() == null ? null : d.getTerm().getZdbID();
                String fish = d.getFish() == null ? null : d.getFish().getZdbID();
                String exp = d.getExperiment() == null ? null : d.getExperiment().getZdbID();
                cpd.setString(1, term);
                cpd.setString(2, fish);
                cpd.setString(3, exp);
                setBool(cpd, 4, d.getHasChebiInPhenotype());
                cpd.setString(5, d.getFigure() == null ? null : d.getFigure().getZdbID());
                cpd.setString(6, d.getPublication() == null ? null : d.getPublication().getZdbID());
                cpd.setInt(7, d.getNumberOfPubs());
                cpd.setInt(8, d.getNumberOfFigs());
                cpd.setString(9, d.getFishSearch());
                cpd.setString(10, d.getGeneSymbolSearch());
                cpd.setString(11, d.getPhenotypeStatementSearch());
                cpd.setString(12, d.getConditionSearch());
                cpd.setBoolean(13, d.isMultiChebiCondition());
                cpd.setString(14, d.getAmelioratedExacerbatedPhenoSearch());
                cpd.setString(15, d.getExpConditionChebiSearch());
                setBool(cpd, 16, d.getHasImages());
                if (d.getAncestorTermIds() == null) {
                    cpd.setNull(17, Types.ARRAY);
                } else {
                    Array a = conn.createArrayOf("text", d.getAncestorTermIds());
                    cpd.setArray(17, a);
                }
                cpd.addBatch();
                if (++nCpd % BATCH == 0) cpd.executeBatch();
                if (d.getPhenotypeStatements() != null) {
                    for (PhenotypeStatementWarehouse p : d.getPhenotypeStatements()) {
                        cpwa.setString(1, term);
                        cpwa.setString(2, fish);
                        cpwa.setString(3, exp);
                        setBool(cpwa, 4, d.getHasChebiInPhenotype());
                        cpwa.setLong(5, p.getId());
                        cpwa.addBatch();
                        if (++nCpwa % BATCH == 0) cpwa.executeBatch();
                    }
                }
            }
            cpd.executeBatch();
            cpwa.executeBatch();
        }
        try (var st = conn.createStatement()) {
            st.execute("analyze cpd_desired");
            st.execute("analyze cpwa_desired");
        }
    }

    private static void setBool(PreparedStatement ps, int i, Boolean b) throws SQLException {
        if (b == null) ps.setNull(i, Types.BOOLEAN);
        else ps.setBoolean(i, b);
    }

    private void runApply(Connection conn, int[] counts) throws SQLException {
        try (var st = conn.createStatement()) {
            // association rows of display rows that are going away (FK has no cascade)
            counts[3] += st.executeUpdate(
                "delete from ui.chebi_phenotype_warehouse_association a using ui.chebi_phenotype_display t "
                + "where a.cpwa_phenotype_id = t.cpd_id and not exists (select 1 from cpd_desired d where" + KEY_MATCH + ")");
            counts[0] = st.executeUpdate(
                "delete from ui.chebi_phenotype_display t where not exists (select 1 from cpd_desired d where" + KEY_MATCH + ")");

            counts[1] = st.executeUpdate(
                "update ui.chebi_phenotype_display t set cpd_fig_zdb_id = d.fig, cpd_pub_zdb_id = d.pub, cpd_pub_count = d.pub_count, "
                + "cpd_fig_count = d.fig_count, cpd_fish_search = d.fish_search, cpd_gene_search = d.gene_search, "
                + "cpd_phenotype_search = d.phenotype_search, cpd_condition_search = d.condition_search, "
                + "cpd_is_multi_chebi_condition = d.is_multi, cpd_ameliorated_exacerbated_phenotype_search = d.amel_exac, "
                + "cpd_exp_condition_chebi_search = d.exp_chebi_search, cpd_has_images = d.has_images, cpd_ancestor_term_ids = d.ancestors "
                + "from cpd_desired d where" + KEY_MATCH
                + "and (t.cpd_fig_zdb_id, t.cpd_pub_zdb_id, t.cpd_pub_count, t.cpd_fig_count, t.cpd_fish_search, t.cpd_gene_search, "
                + "t.cpd_phenotype_search, t.cpd_condition_search, t.cpd_is_multi_chebi_condition, "
                + "t.cpd_ameliorated_exacerbated_phenotype_search, t.cpd_exp_condition_chebi_search, t.cpd_has_images, t.cpd_ancestor_term_ids) "
                + "is distinct from (d.fig, d.pub, d.pub_count, d.fig_count, d.fish_search, d.gene_search, d.phenotype_search, "
                + "d.condition_search, d.is_multi, d.amel_exac, d.exp_chebi_search, d.has_images, d.ancestors)");

            counts[2] = st.executeUpdate(
                "insert into ui.chebi_phenotype_display (cpd_term_zdb_id, cpd_fish_zdb_id, cpd_exp_zdb_id, cpd_has_chebi_in_phenotype, "
                + "cpd_fig_zdb_id, cpd_pub_zdb_id, cpd_pub_count, cpd_fig_count, cpd_fish_search, cpd_gene_search, cpd_phenotype_search, "
                + "cpd_condition_search, cpd_is_multi_chebi_condition, cpd_ameliorated_exacerbated_phenotype_search, "
                + "cpd_exp_condition_chebi_search, cpd_has_images, cpd_ancestor_term_ids) "
                + "select d.term, d.fish, d.exp, d.has_chebi, d.fig, d.pub, d.pub_count, d.fig_count, d.fish_search, d.gene_search, "
                + "d.phenotype_search, d.condition_search, d.is_multi, d.amel_exac, d.exp_chebi_search, d.has_images, d.ancestors "
                + "from cpd_desired d where not exists (select 1 from ui.chebi_phenotype_display t where" + KEY_MATCH + ")");

            // associations of the display rows that stay or were added
            counts[3] += st.executeUpdate(
                "delete from ui.chebi_phenotype_warehouse_association a using ui.chebi_phenotype_display t "
                + "where a.cpwa_phenotype_id = t.cpd_id and not exists (select 1 from cpwa_desired d where" + KEY_MATCH
                + "and d.psg_id = a.cpwa_phenotype_warehouse_id)");
            // distinct: the same statement can be listed twice for one display row
            counts[4] = st.executeUpdate(
                "insert into ui.chebi_phenotype_warehouse_association (cpwa_phenotype_warehouse_id, cpwa_phenotype_id) "
                + "select distinct d.psg_id, t.cpd_id from cpwa_desired d join ui.chebi_phenotype_display t on" + KEY_MATCH
                + "where not exists (select 1 from ui.chebi_phenotype_warehouse_association a "
                + "where a.cpwa_phenotype_id = t.cpd_id and a.cpwa_phenotype_warehouse_id = d.psg_id)");
        }
    }

    protected void insertEntityGraph(StatelessSession session, ChebiPhenotypeDisplay entity) {
        entity.getPhenotypeStatements().forEach(session::insert);
        session.insert(entity);
    }

}
