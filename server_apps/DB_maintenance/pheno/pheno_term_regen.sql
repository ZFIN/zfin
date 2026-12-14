-- Regenerate pheno_term_fast_search incrementally (ZFIN-10368), the same way
-- the phenotype mart tables are refreshed (ZFIN-10350): build the state the table
-- should be in (pheno_term_fast_search_desired), then delete the live rows that
-- are no longer wanted and insert the missing ones, in a single transaction.
--
-- Natural key (unique on both tables, NULLs equal):
--   (ptfs_psg_id, ptfs_term_zdb_id, ptfs_tag, ptfs_is_direct_annotation)
-- Direct rows have is_direct = true; ancestor rows (terms that contain a
-- direct term, via all_term_contains) have is_direct NULL. With is_direct in
-- the key there is nothing left to UPDATE: a row either exists or it doesn't.
-- ptfs_pk_id (not referenced by anything) and ptfs_phenos_created_date are only
-- assigned on insert, so unchanged rows keep both.
--
-- The live table is never renamed, truncated or recreated, so readers (the web,
-- the phenotype indexer) are never blocked; the apply takes only ROW EXCLUSIVE
-- and readers see either the old or the new state. Its FKs, PK and indexes
-- (including pheno_term_fast_search_natkey_uq, migration 1189/0030) stay as they are.
-- pheno_term_fast_search_psg_fk is ON DELETE CASCADE because the refresh of its
-- parent (phenotype_observation_generated) deletes incrementally.

DO $$
DECLARE
    n_desired bigint;
    n_deleted bigint;
    n_inserted bigint;
    t0 timestamptz := clock_timestamp();
    t_built timestamptz;
    t_deleted timestamptz;
BEGIN

-- ZFIN-10368: one writer at a time. This job can be started twice (the nightly job and the
-- manual one both run it); two concurrent applies would collide on the natural-key unique
-- index. Waits, and holds the lock until the transaction ends.
perform pg_advisory_xact_lock(hashtext('pheno_term_fast_search'));

drop table if exists pheno_term_fast_search_desired;

-- Direct annotations, plus every ancestor term (via all_term_contains) of each
-- of the four term slots. The slots are collapsed to distinct (psg, tag, term)
-- first, so an ancestor reached through more than one slot yields one row, not
-- one per path as the old rebuild produced. (Equi-joining the distinct slots is
-- about twice as fast as joining on "contained in (e1a, e1b, e2a, e2b)".)
create temporary table pheno_term_fast_search_desired as
with slots as (
    select psg_id, psg_tag, psg_e1a_zdb_id as term_id from phenotype_observation_generated
    union all
    select psg_id, psg_tag, psg_e1b_zdb_id from phenotype_observation_generated where psg_e1b_zdb_id is not null
    union all
    select psg_id, psg_tag, psg_e2a_zdb_id from phenotype_observation_generated where psg_e2a_zdb_id is not null
    union all
    select psg_id, psg_tag, psg_e2b_zdb_id from phenotype_observation_generated where psg_e2b_zdb_id is not null
), direct_terms as (
    select distinct psg_id, psg_tag, term_id from slots where term_id is not null
)
select psg_id as ptfs_psg_id,
       term_id as ptfs_term_zdb_id,
       psg_tag as ptfs_tag,
       true as ptfs_is_direct_annotation
from direct_terms
union
select d.psg_id,
       a.alltermcon_container_zdb_id,
       d.psg_tag,
       null::boolean
from direct_terms d
join all_term_contains a on a.alltermcon_contained_zdb_id = d.term_id;

-- (No index on the desired table: both applies below hash-join it, and the UNION
-- above already guarantees one row per natural key.)
analyze pheno_term_fast_search_desired;

select count(*) into n_desired from pheno_term_fast_search_desired;
t_built := clock_timestamp();

-- Delete live rows that are no longer wanted.
delete from pheno_term_fast_search live
where not exists (
    select 1
    from pheno_term_fast_search_desired d
    where d.ptfs_psg_id = live.ptfs_psg_id
      and d.ptfs_term_zdb_id = live.ptfs_term_zdb_id
      and d.ptfs_tag is not distinct from live.ptfs_tag
      and d.ptfs_is_direct_annotation is not distinct from live.ptfs_is_direct_annotation
);
get diagnostics n_deleted = row_count;
t_deleted := clock_timestamp();

-- Insert wanted rows that are missing.
insert into pheno_term_fast_search
    (ptfs_psg_id, ptfs_term_zdb_id, ptfs_tag, ptfs_is_direct_annotation, ptfs_phenos_created_date)
select d.ptfs_psg_id, d.ptfs_term_zdb_id, d.ptfs_tag, d.ptfs_is_direct_annotation, now()
from pheno_term_fast_search_desired d
where not exists (
    select 1
    from pheno_term_fast_search live
    where live.ptfs_psg_id = d.ptfs_psg_id
      and live.ptfs_term_zdb_id = d.ptfs_term_zdb_id
      and live.ptfs_tag is not distinct from d.ptfs_tag
      and live.ptfs_is_direct_annotation is not distinct from d.ptfs_is_direct_annotation
);
get diagnostics n_inserted = row_count;

RAISE NOTICE 'ZFIN-10368: pheno_term_fast_search desired=% deleted=% inserted=%',
    n_desired, n_deleted, n_inserted;
RAISE NOTICE 'ZFIN-10368: seconds: build desired %, delete %, insert %',
    round(extract(epoch from t_built - t0)::numeric, 1),
    round(extract(epoch from t_deleted - t_built)::numeric, 1),
    round(extract(epoch from clock_timestamp() - t_deleted)::numeric, 1);

drop table pheno_term_fast_search_desired;

END $$;
