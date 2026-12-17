--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-publication-expression-display-natural-key

-- PublicationExpressionIndexer now updates ui.publication_expression_display in place (see
-- UiIndexer.applyInPlace), matching on the twelve identity columns below, so they must be
-- unique. Exact duplicates (same twelve values) are removed, keeping the lowest ped_id.
-- (The display text columns are derived from these ids, so duplicates are identical rows.)

DELETE FROM ui.publication_expression_display
WHERE ped_id IN (
    SELECT ped_id FROM (
        SELECT ped_id, row_number() OVER (PARTITION BY ped_gene_zdb_id, ped_antibody_zdb_id, ped_fish_zdb_id, ped_exp_zdb_id,
                                                       ped_fig_zdb_id, ped_pub_zdb_id, ped_superterm_zdb_id, ped_subterm_zdb_id,
                                                       ped_start_zdb_id, ped_end_zdb_id, ped_assay_id, ped_qualifier
                                          ORDER BY ped_id) rn
        FROM ui.publication_expression_display) d
    WHERE d.rn > 1);

CREATE UNIQUE INDEX IF NOT EXISTS publication_expression_display_natkey_uq
    ON ui.publication_expression_display (ped_gene_zdb_id, ped_antibody_zdb_id, ped_fish_zdb_id, ped_exp_zdb_id, ped_fig_zdb_id,
                                          ped_pub_zdb_id, ped_superterm_zdb_id, ped_subterm_zdb_id, ped_start_zdb_id, ped_end_zdb_id,
                                          ped_assay_id, ped_qualifier) NULLS NOT DISTINCT;
