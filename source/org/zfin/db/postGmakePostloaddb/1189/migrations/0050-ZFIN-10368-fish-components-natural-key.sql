--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-fish-components-natural-key

-- regen_fish_components() now updates fish_components in place, matching on
-- (fish, genotype, affector, gene, construct); fc_fish_name is updated.
-- Remove rows that repeat that key (keep the lowest fc_pk_id; there are none in
-- the current data), treating NULL gene/construct as equal, then enforce it.
DELETE FROM fish_components
WHERE fc_pk_id IN (
    SELECT fc_pk_id
    FROM (
        SELECT fc_pk_id,
               row_number() OVER (
                   PARTITION BY fc_fish_zdb_id, fc_genotype_zdb_id, fc_affector_zdb_id,
                                fc_gene_zdb_id, fc_construct_zdb_id
                   ORDER BY fc_pk_id) AS rn
        FROM fish_components
    ) d
    WHERE d.rn > 1
);

CREATE UNIQUE INDEX IF NOT EXISTS fish_components_natkey_uq
    ON fish_components
       (fc_fish_zdb_id, fc_genotype_zdb_id, fc_affector_zdb_id, fc_gene_zdb_id, fc_construct_zdb_id)
    NULLS NOT DISTINCT;
