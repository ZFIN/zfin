--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-expression-term-fast-search-natural-key

-- regen_expression_term_fast_search() now updates expression_term_fast_search
-- in place, matching on (etfs_xpatres_pk_id, etfs_term_zdb_id), instead of
-- building three copies and swapping them. That swap left xpatfs_old behind
-- (a full copy nothing reads) and lost the table's indexes to the copies.

DROP TABLE IF EXISTS xpatfs_temp;
DROP TABLE IF EXISTS xpatfs_working;
-- dropping xpatfs_old also frees the index names used below
DROP TABLE IF EXISTS xpatfs_old;

-- An ancestor term reached through both the super- and the subterm of a result
-- was inserted twice. Keep the lowest etfs_pk_id of each (result, term).
DELETE FROM expression_term_fast_search
WHERE etfs_pk_id IN (
    SELECT etfs_pk_id
    FROM (
        SELECT etfs_pk_id,
               row_number() OVER (PARTITION BY etfs_xpatres_pk_id, etfs_term_zdb_id
                                  ORDER BY etfs_pk_id) AS rn
        FROM expression_term_fast_search
    ) d
    WHERE d.rn > 1
);

CREATE UNIQUE INDEX IF NOT EXISTS expression_term_fast_search_natkey_uq
    ON expression_term_fast_search (etfs_xpatres_pk_id, etfs_term_zdb_id)
    NULLS NOT DISTINCT;

-- restore what the old swap lost
CREATE INDEX IF NOT EXISTS expression_term_fast_search_xpatres_id_index
    ON expression_term_fast_search (etfs_xpatres_pk_id);
CREATE UNIQUE INDEX IF NOT EXISTS etfs_pk_id_index
    ON expression_term_fast_search (etfs_pk_id);
-- the antibody search filters by term (HibernateAntibodyRepository); a no-op where the
-- table already has it
CREATE INDEX IF NOT EXISTS etfs_term_zdb_id_index
    ON expression_term_fast_search (etfs_term_zdb_id);
