package org.zfin.indexer;

import jakarta.persistence.Table;
import lombok.extern.log4j.Log4j2;
import org.zfin.expression.ExpressionResult2;
import org.zfin.expression.Figure;
import org.zfin.figure.presentation.ExpressionTableRow;

import org.zfin.framework.HibernateUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Arrays;
import java.util.List;

import static org.zfin.repository.RepositoryFactory.getExpressionRepository;

@Log4j2
public class PublicationExpressionIndexer extends UiIndexer<ExpressionTableRow> {

    public PublicationExpressionIndexer(UiIndexerConfig config) {
        super(config);
    }

    @Override
    protected List<ExpressionTableRow> inputOutput() {
        List<ExpressionResult2> expressionResults = getExpressionRepository().getAllExpressionResults();
        List<ExpressionTableRow> resultList = new ArrayList<>();
        expressionResults.forEach(expressionResult -> {
            Figure figure = expressionResult.getExpressionFigureStage().getFigure();
            ExpressionTableRow row = new ExpressionTableRow(expressionResult.getExpressionFigureStage(), expressionResult);
            row.setFigure(figure);
            row.setPublication(expressionResult.getExpressionFigureStage().getExpressionExperiment().getPublication());
            resultList.add(row);
        });
        return withoutDuplicates(resultList);
    }

    /**
     * Drops exact duplicates (rows with the same twelve identity columns as an earlier row;
     * 32 in the loaded data). Both the in-place path and the old clean-and-save path
     * (-Dzfin.uiIndexer.inPlace=false) need this, since the table has a unique index on them.
     */
    private static List<ExpressionTableRow> withoutDuplicates(List<ExpressionTableRow> rows) {
        Map<List<String>, ExpressionTableRow> byKey = new LinkedHashMap<>();
        for (ExpressionTableRow r : rows) {
            byKey.putIfAbsent(Arrays.asList(
                r.getGene() == null ? null : r.getGene().getZdbID(),
                r.getAntibody() == null ? null : r.getAntibody().getZdbID(),
                r.getFish() == null ? null : r.getFish().getZdbID(),
                r.getExperiment() == null ? null : r.getExperiment().getZdbID(),
                r.getFigure() == null ? null : r.getFigure().getZdbID(),
                r.getPublication() == null ? null : r.getPublication().getZdbID(),
                r.getSuperterm() == null ? null : r.getSuperterm().getZdbID(),
                r.getSubterm() == null ? null : r.getSubterm().getZdbID(),
                r.getStart() == null ? null : r.getStart().getZdbID(),
                r.getEnd() == null ? null : r.getEnd().getZdbID(),
                r.getAssay() == null ? null : r.getAssay().getName(),
                r.getQualifier()), r);
        }
        return new ArrayList<>(byKey.values());
    }

    @Override
    protected void cleanUiTables() {
        String schema = ExpressionTableRow.class.getAnnotation(Table.class).schema();
        String expressionPub = ExpressionTableRow.class.getAnnotation(Table.class).name();
        cleanoutTable(schema, expressionPub);
    }


    // ---------------------------------------------------------------------------------------
    // ZFIN-10368: update ui.publication_expression_display in place, the same way as
    // TermPhenotypeIndexer (desired rows into a temp table, then delete / update / insert in
    // SQL). Natural key: the twelve identity columns below, unique since migration
    // 1189/0090. ped_id and created_at of unchanged rows are kept. The source can list the
    // same row twice (exact duplicates, 32 in the loaded data); the desired set keeps one.
    // -Dzfin.uiIndexer.inPlace=false restores the old clean-and-save path.
    // ---------------------------------------------------------------------------------------

    private static final int BATCH = 2000;

    private static final String[] KEY_COLUMNS = {"gene", "antibody", "fish", "exp", "fig", "pub", "superterm", "subterm", "start_id", "end_id", "assay", "qualifier"};
    private static final String[] TABLE_KEY_COLUMNS = {"ped_gene_zdb_id", "ped_antibody_zdb_id", "ped_fish_zdb_id", "ped_exp_zdb_id", "ped_fig_zdb_id",
        "ped_pub_zdb_id", "ped_superterm_zdb_id", "ped_subterm_zdb_id", "ped_start_zdb_id", "ped_end_zdb_id", "ped_assay_id", "ped_qualifier"};

    // NULL-equal match that can still use a hash join (IS NOT DISTINCT FROM cannot). The values
    // are ids or the qualifier text, never the empty string.
    private static final String KEY_MATCH;

    static {
        StringBuilder sb = new StringBuilder(" ");
        for (int i = 0; i < KEY_COLUMNS.length; i++) {
            if (i > 0) sb.append(" and ");
            sb.append("coalesce(d.").append(KEY_COLUMNS[i]).append(", '') = coalesce(t.").append(TABLE_KEY_COLUMNS[i]).append(", '')");
        }
        KEY_MATCH = sb.append(" ").toString();
    }

    @Override
    protected String inPlaceTableNames() {
        return "ui.publication_expression_display";
    }

    @Override
    protected boolean appliesInPlace() {
        return !"false".equals(System.getProperty("zfin.uiIndexer.inPlace"));
    }

    @Override
    protected void applyInPlace(List<ExpressionTableRow> desired) {
        HibernateUtil.createTransaction();
        int[] counts = new int[4];
        HibernateUtil.currentSession().doWork(conn -> {
            try {
                loadDesired(conn, desired);
                runApply(conn, counts);
            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
        HibernateUtil.flushAndCommitCurrentSession();
        log.info(String.format("ZFIN-10368: ui.publication_expression_display desired=%d distinct=%d deleted=%d updated=%d inserted=%d",
            desired.size(), counts[3], counts[0], counts[1], counts[2]));
    }

    private void loadDesired(Connection conn, List<ExpressionTableRow> desired) throws SQLException {
        try (var st = conn.createStatement()) {
            st.execute("create temp table ped_raw (gene text, antibody text, fish text, exp text, fig text, pub text, superterm text, subterm text, "
                       + "start_id text, end_id text, assay text, qualifier text, anatomy text, exp_display text) on commit drop");
        }
        try (PreparedStatement ps = conn.prepareStatement("insert into ped_raw values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            int n = 0;
            for (ExpressionTableRow r : desired) {
                ps.setString(1, r.getGene() == null ? null : r.getGene().getZdbID());
                ps.setString(2, r.getAntibody() == null ? null : r.getAntibody().getZdbID());
                ps.setString(3, r.getFish() == null ? null : r.getFish().getZdbID());
                ps.setString(4, r.getExperiment() == null ? null : r.getExperiment().getZdbID());
                ps.setString(5, r.getFigure() == null ? null : r.getFigure().getZdbID());
                ps.setString(6, r.getPublication() == null ? null : r.getPublication().getZdbID());
                ps.setString(7, r.getSuperterm() == null ? null : r.getSuperterm().getZdbID());
                ps.setString(8, r.getSubterm() == null ? null : r.getSubterm().getZdbID());
                ps.setString(9, r.getStart() == null ? null : r.getStart().getZdbID());
                ps.setString(10, r.getEnd() == null ? null : r.getEnd().getZdbID());
                ps.setString(11, r.getAssay() == null ? null : r.getAssay().getName());
                ps.setString(12, r.getQualifier());
                ps.setString(13, r.getAnatomyDisplay());
                ps.setString(14, r.getExperimentDisplay());
                ps.addBatch();
                if (++n % BATCH == 0) ps.executeBatch();
            }
            ps.executeBatch();
        }
        try (var st = conn.createStatement()) {
            // one row per key (the display texts are derived from the key's ids)
            String keyList = String.join(", ", KEY_COLUMNS);
            String coalesced = Arrays.stream(KEY_COLUMNS).map(c -> "coalesce(" + c + ", '')").collect(java.util.stream.Collectors.joining(", "));
            st.execute("create temp table ped_desired on commit drop as select distinct on (" + coalesced + ") "
                       + keyList + ", anatomy, exp_display from ped_raw order by " + coalesced + ", anatomy, exp_display");
            st.execute("analyze ped_desired");
        }
    }

    private void runApply(Connection conn, int[] counts) throws SQLException {
        try (var st = conn.createStatement()) {
            try (var rs = st.executeQuery("select count(*) from ped_desired")) {
                rs.next();
                counts[3] = rs.getInt(1);
            }
            counts[0] = st.executeUpdate(
                "delete from ui.publication_expression_display t where not exists (select 1 from ped_desired d where" + KEY_MATCH + ")");

            counts[1] = st.executeUpdate(
                "update ui.publication_expression_display t set ped_anatomy_display = d.anatomy, ped_experiment_display = d.exp_display "
                + "from ped_desired d where" + KEY_MATCH
                + "and (t.ped_anatomy_display, t.ped_experiment_display) is distinct from (d.anatomy, d.exp_display)");

            // ids come from the sequence the entity mapping uses (public.publication_expression_display_seq),
            // not the column default (ui.publication_expression_display_ped_id_seq, which is far behind)
            counts[2] = st.executeUpdate(
                "insert into ui.publication_expression_display (ped_id, " + String.join(", ", TABLE_KEY_COLUMNS) + ", ped_anatomy_display, ped_experiment_display) "
                + "select nextval('public.publication_expression_display_seq'), " + String.join(", ", prefixed("d.", KEY_COLUMNS)) + ", d.anatomy, d.exp_display "
                + "from ped_desired d where not exists (select 1 from ui.publication_expression_display t where" + KEY_MATCH + ")");
        }
    }

    private static String[] prefixed(String prefix, String[] cols) {
        return Arrays.stream(cols).map(c -> prefix + c).toArray(String[]::new);
    }
}
