--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-genotype-figure-fast-search-natural-key

-- One-time: regen_genofig_finish() used to build genotype_figure_fast_search_new; a
-- build that died could leave it behind. Nothing creates it any more.
DROP TABLE IF EXISTS genotype_figure_fast_search_new;

-- regen_genofig_create_temp_tables() is gone; regen_genox() and regen_genofig_phenox() create
-- their temp tables inline.
DROP FUNCTION IF EXISTS regen_genofig_create_temp_tables();

-- regen_genofig_finish() now updates genotype_figure_fast_search in place, matching
-- on every column except gffs_serial_id and gffs_date_created. Remove exact
-- duplicates (keep the lowest gffs_serial_id; there are none in the current
-- data), treating NULL as equal, then enforce uniqueness. The table was recreated by
-- every regen before, so the index could not be kept; it can now.
DELETE FROM genotype_figure_fast_search
WHERE gffs_serial_id IN (
    SELECT gffs_serial_id
    FROM (
        SELECT gffs_serial_id,
               row_number() OVER (
                   PARTITION BY gffs_geno_zdb_id, gffs_fig_zdb_id, gffs_morph_zdb_id, gffs_pg_id,
                                gffs_psg_id, gffs_fish_zdb_id, gffs_genox_zdb_id
                   ORDER BY gffs_serial_id) AS rn
        FROM genotype_figure_fast_search
    ) d
    WHERE d.rn > 1
);

CREATE UNIQUE INDEX IF NOT EXISTS genotype_figure_fast_search_natkey_uq
    ON genotype_figure_fast_search
       (gffs_geno_zdb_id, gffs_fig_zdb_id, gffs_morph_zdb_id, gffs_pg_id,
        gffs_psg_id, gffs_fish_zdb_id, gffs_genox_zdb_id)
    NULLS NOT DISTINCT;
