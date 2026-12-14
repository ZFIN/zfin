--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-genotype-figure-fast-search-pg-psg-fk splitStatements:false

-- genotype_figure_fast_search points at the phenotype mart with gffs_pg_id and gffs_psg_id
-- but had no foreign keys on them (only the indexes that are named like foreign-key
-- indexes). The table is now updated in place, so a constraint can stay on it, and with
-- ON DELETE CASCADE the rows of a pg / psg the phenotype mart deletes go with it, as
-- pheno_term_fast_search_psg_fk (ZFIN-10350) already does for pheno_term_fast_search.
-- The existing indexes genotype_figure_fast_search_pg_id_foreign_key_index and
-- ..._psg_id_foreign_key_index serve the cascade; no new index is needed.
--
-- gffs_psg_id also becomes NOT NULL: a row only means something with a statement, and
-- nothing writes a NULL there (both inserts in regen_genofig_process() join
-- phenotype_observation_generated).
--
-- The table is regenerated data. Rows with a NULL gffs_psg_id, or whose pg / psg no longer
-- exists, are removed first so the constraints cannot fail on a database that has them
-- (none on the development stack), and the counts are logged. The nightly regen would
-- remove or rebuild those rows anyway.
DO $$
DECLARE
    n_null bigint;
    n_orphans bigint;
BEGIN
    DELETE FROM genotype_figure_fast_search WHERE gffs_psg_id IS NULL;
    GET DIAGNOSTICS n_null = ROW_COUNT;
    RAISE NOTICE 'ZFIN-10368: genotype_figure_fast_search rows with a NULL gffs_psg_id deleted before SET NOT NULL: %', n_null;

    DELETE FROM genotype_figure_fast_search g
     WHERE NOT EXISTS (SELECT 1 FROM phenotype_source_generated p WHERE p.pg_id = g.gffs_pg_id)
        OR NOT EXISTS (SELECT 1 FROM phenotype_observation_generated o WHERE o.psg_id = g.gffs_psg_id);
    GET DIAGNOSTICS n_orphans = ROW_COUNT;
    RAISE NOTICE 'ZFIN-10368: genotype_figure_fast_search orphan rows deleted before adding the pg/psg foreign keys: %', n_orphans;
END $$;

ALTER TABLE genotype_figure_fast_search ALTER COLUMN gffs_psg_id SET NOT NULL;

ALTER TABLE genotype_figure_fast_search DROP CONSTRAINT IF EXISTS gffs_pg_id_foreign_key;
ALTER TABLE genotype_figure_fast_search ADD CONSTRAINT gffs_pg_id_foreign_key
    FOREIGN KEY (gffs_pg_id) REFERENCES phenotype_source_generated (pg_id)
    ON DELETE CASCADE;

ALTER TABLE genotype_figure_fast_search DROP CONSTRAINT IF EXISTS gffs_psg_id_foreign_key;
ALTER TABLE genotype_figure_fast_search ADD CONSTRAINT gffs_psg_id_foreign_key
    FOREIGN KEY (gffs_psg_id) REFERENCES phenotype_observation_generated (psg_id)
    ON DELETE CASCADE;
