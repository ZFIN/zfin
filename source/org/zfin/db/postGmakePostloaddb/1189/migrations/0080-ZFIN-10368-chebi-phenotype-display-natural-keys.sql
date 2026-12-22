--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-chebi-phenotype-display-natural-keys

-- ChebiPhenotypeIndexer now updates ui.chebi_phenotype_display and
-- ui.chebi_phenotype_warehouse_association in place (see UiIndexer.applyInPlace), matching on
-- these natural keys, so they must be unique:
--   display rows:     (term, fish, experiment, has_chebi_in_phenotype)
--   association rows: (cpd_id, phenotype_warehouse_id)
-- Exact duplicates (same key) are removed, keeping the lowest id; the association rows of a
-- removed display row go with it. The association table has no id: one row of each
-- duplicate group is kept (all columns but created_at are the key).

-- cpd_has_chebi_in_phenotype is part of the key and the indexer always sets it (true or false), so it is NOT NULL:
-- a NULL row and a false row would be two keys for the unique index below but one for the indexer's match.
-- (A NULL becomes false before the duplicates are looked for.)
UPDATE ui.chebi_phenotype_display SET cpd_has_chebi_in_phenotype = false WHERE cpd_has_chebi_in_phenotype IS NULL;
ALTER TABLE ui.chebi_phenotype_display ALTER COLUMN cpd_has_chebi_in_phenotype SET NOT NULL;

DELETE FROM ui.chebi_phenotype_warehouse_association
WHERE cpwa_phenotype_id IN (
    SELECT cpd_id FROM (
        SELECT cpd_id, row_number() OVER (PARTITION BY cpd_term_zdb_id, cpd_fish_zdb_id, cpd_exp_zdb_id, cpd_has_chebi_in_phenotype
                                          ORDER BY cpd_id) rn
        FROM ui.chebi_phenotype_display) d
    WHERE d.rn > 1);

DELETE FROM ui.chebi_phenotype_display
WHERE cpd_id IN (
    SELECT cpd_id FROM (
        SELECT cpd_id, row_number() OVER (PARTITION BY cpd_term_zdb_id, cpd_fish_zdb_id, cpd_exp_zdb_id, cpd_has_chebi_in_phenotype
                                          ORDER BY cpd_id) rn
        FROM ui.chebi_phenotype_display) d
    WHERE d.rn > 1);

DELETE FROM ui.chebi_phenotype_warehouse_association a
USING (SELECT ctid AS c, row_number() OVER (PARTITION BY cpwa_phenotype_id, cpwa_phenotype_warehouse_id ORDER BY ctid) rn
         FROM ui.chebi_phenotype_warehouse_association) d
WHERE a.ctid = d.c AND d.rn > 1;

CREATE UNIQUE INDEX IF NOT EXISTS chebi_phenotype_display_natkey_uq
    ON ui.chebi_phenotype_display (cpd_term_zdb_id, cpd_fish_zdb_id, cpd_exp_zdb_id, cpd_has_chebi_in_phenotype) NULLS NOT DISTINCT;
CREATE UNIQUE INDEX IF NOT EXISTS chebi_phenotype_warehouse_association_natkey_uq
    ON ui.chebi_phenotype_warehouse_association (cpwa_phenotype_id, cpwa_phenotype_warehouse_id) NULLS NOT DISTINCT;
