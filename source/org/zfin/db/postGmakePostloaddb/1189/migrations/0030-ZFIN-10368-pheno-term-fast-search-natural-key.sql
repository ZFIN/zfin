--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-pheno-term-fast-search-natural-key

-- pheno_term_regen.sql now updates pheno_term_fast_search incrementally,
-- matching live rows to the desired rows on this natural key. It must be unique.
--
-- Until now the table was rebuilt wholesale and carried exact duplicates: an
-- ancestor term reached through more than one of e1a/e1b/e2a/e2b of the same
-- observation produced one row per path. Remove them (keep the lowest
-- ptfs_pk_id), treating NULL as equal to NULL (ancestor rows have a NULL
-- ptfs_is_direct_annotation). A direct row and an ancestor row for the same
-- psg/term/tag differ in is_direct, so both stay: query results are unchanged.

DELETE FROM pheno_term_fast_search
WHERE ptfs_pk_id IN (
    SELECT ptfs_pk_id
    FROM (
        SELECT ptfs_pk_id,
               row_number() OVER (
                   PARTITION BY ptfs_psg_id, ptfs_term_zdb_id, ptfs_tag, ptfs_is_direct_annotation
                   ORDER BY ptfs_pk_id) AS rn
        FROM pheno_term_fast_search
    ) d
    WHERE d.rn > 1
);

-- NULLS NOT DISTINCT (PG 15+; production is 18.x) so NULL is_direct values
-- collide, matching the IS NOT DISTINCT FROM match in pheno_term_regen.sql.
CREATE UNIQUE INDEX IF NOT EXISTS pheno_term_fast_search_natkey_uq
    ON pheno_term_fast_search
       (ptfs_psg_id, ptfs_term_zdb_id, ptfs_tag, ptfs_is_direct_annotation)
    NULLS NOT DISTINCT;
