--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-term-phenotype-display-natural-keys

-- TermPhenotypeIndexer now updates ui.term_phenotype_display and its two association
-- tables in place (see UiIndexer.applyInPlace), matching on these natural keys. They
-- must be unique. There are no duplicates in the current data (the dedups below are
-- no-ops; they keep the lowest id / one row if any appear), so no page changes.
-- The association rows of a duplicate display row go first: both association tables
-- have a foreign key to tpd_id without a cascade.

DELETE FROM ui.phenotype_warehouse_association
WHERE pwa_phenotype_id IN (
    SELECT tpd_id FROM (
        SELECT tpd_id, row_number() OVER (PARTITION BY tpd_term_zdb_id, tpd_fish_zdb_id ORDER BY tpd_id) rn
        FROM ui.term_phenotype_display) d
    WHERE d.rn > 1);

DELETE FROM ui.phenotype_zfin_association
WHERE pza_phenotype_id IN (
    SELECT tpd_id FROM (
        SELECT tpd_id, row_number() OVER (PARTITION BY tpd_term_zdb_id, tpd_fish_zdb_id ORDER BY tpd_id) rn
        FROM ui.term_phenotype_display) d
    WHERE d.rn > 1);

DELETE FROM ui.term_phenotype_display
WHERE tpd_id IN (
    SELECT tpd_id FROM (
        SELECT tpd_id, row_number() OVER (PARTITION BY tpd_term_zdb_id, tpd_fish_zdb_id ORDER BY tpd_id) rn
        FROM ui.term_phenotype_display) d
    WHERE d.rn > 1);

DELETE FROM ui.phenotype_warehouse_association a
USING (SELECT ctid AS c, row_number() OVER (PARTITION BY pwa_phenotype_id, pwa_phenotype_warehouse_id ORDER BY ctid) rn
         FROM ui.phenotype_warehouse_association) d
WHERE a.ctid = d.c AND d.rn > 1;

DELETE FROM ui.phenotype_zfin_association a
USING (SELECT ctid AS c, row_number() OVER (PARTITION BY pza_phenotype_id, pza_gene_zdb_id ORDER BY ctid) rn
         FROM ui.phenotype_zfin_association) d
WHERE a.ctid = d.c AND d.rn > 1;

CREATE UNIQUE INDEX IF NOT EXISTS term_phenotype_display_natkey_uq
    ON ui.term_phenotype_display (tpd_term_zdb_id, tpd_fish_zdb_id) NULLS NOT DISTINCT;
CREATE UNIQUE INDEX IF NOT EXISTS phenotype_warehouse_association_natkey_uq
    ON ui.phenotype_warehouse_association (pwa_phenotype_id, pwa_phenotype_warehouse_id) NULLS NOT DISTINCT;
CREATE UNIQUE INDEX IF NOT EXISTS phenotype_zfin_association_natkey_uq
    ON ui.phenotype_zfin_association (pza_phenotype_id, pza_gene_zdb_id) NULLS NOT DISTINCT;
