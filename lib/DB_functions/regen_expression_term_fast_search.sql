-- Regenerate expression_term_fast_search incrementally (ZFIN-10368), as the
-- phenotype mart tables are (ZFIN-10350): build the state the table should be in
-- (expression_term_fast_search_desired), then delete the live rows no longer
-- wanted, update the changed ones and insert the new ones, in this one
-- function call (one transaction). The live table is never renamed or
-- recreated, so readers are not blocked and its indexes persist.
--
-- Natural key (unique, migration 1189/0040): (etfs_xpatres_pk_id, etfs_term_zdb_id).
-- etfs_is_xpatres_term is not part of the key, so it can be UPDATEd.
-- etfs_pk_id and etfs_created_date are assigned only on insert.
create or replace function regen_expression_term_fast_search()
  returns int as $log$
  declare
    n_desired bigint;
    n_deleted bigint;
    n_updated bigint;
    n_inserted bigint;
  begin
    -- ZFIN-10368: one writer at a time. This job can be started twice (the nightly job and the
    -- manual one both run it); two concurrent applies would collide on the natural-key unique
    -- index. Waits, and holds the lock until the transaction ends.
    perform pg_advisory_xact_lock(hashtext('expression_term_fast_search'));

    drop table if exists expression_term_fast_search_desired;

    -- Every ancestor term (via all_term_contains, which includes the term itself) of the
    -- super- and subterm of each expression result in a wild-type, standard-or-generic-control
    -- experiment with an antibody. The flag marks the result's own super/sub term.
    create temporary table expression_term_fast_search_desired as
    select xpatres_pk_id as etfs_xpatres_pk_id,
           alltermcon_container_zdb_id as etfs_term_zdb_id,
           -- coalesce: a NULL subterm must give false, not NULL
           coalesce(bool_or(alltermcon_container_zdb_id = xpatres_superterm_zdb_id
                            or alltermcon_container_zdb_id is not distinct from xpatres_subterm_zdb_id), false) as etfs_is_xpatres_term
    from (
        select xpatres_pk_id, xpatres_superterm_zdb_id, xpatres_subterm_zdb_id,
               alltermcon_container_zdb_id
        from expression_result2
        join all_term_contains on alltermcon_contained_zdb_id = xpatres_superterm_zdb_id
        join expression_figure_stage on xpatres_efs_id = efs_pk_id
        join expression_experiment2 on xpatex_zdb_id = efs_xpatex_zdb_id
        join fish_experiment on genox_zdb_id = xpatex_genox_zdb_id
        join fish on genox_fish_zdb_id = fish_zdb_id
        join genotype on fish_genotype_zdb_id = geno_zdb_id
        where xpatres_expression_found = 't'
          and xpatex_atb_zdb_id is not null
          and genox_is_std_or_generic_control = 't'
          and fish.fish_is_wildtype = 't'
          and geno_is_wildtype = 't'
        union all
        select xpatres_pk_id, xpatres_superterm_zdb_id, xpatres_subterm_zdb_id,
               alltermcon_container_zdb_id
        from expression_result2
        join all_term_contains on alltermcon_contained_zdb_id = xpatres_subterm_zdb_id
        join expression_figure_stage on xpatres_efs_id = efs_pk_id
        join expression_experiment2 on xpatex_zdb_id = efs_xpatex_zdb_id
        join fish_experiment on genox_zdb_id = xpatex_genox_zdb_id
        join fish on genox_fish_zdb_id = fish_zdb_id
        join genotype on fish_genotype_zdb_id = geno_zdb_id
        where xpatres_expression_found = 't'
          and xpatex_atb_zdb_id is not null
          and genox_is_std_or_generic_control = 't'
          and fish.fish_is_wildtype = 't'
          and geno_is_wildtype = 't'
    ) s
    group by xpatres_pk_id, alltermcon_container_zdb_id;

    analyze expression_term_fast_search_desired;
    select count(*) into n_desired from expression_term_fast_search_desired;

    delete from expression_term_fast_search live
    where not exists (
        select 1 from expression_term_fast_search_desired d
        where d.etfs_xpatres_pk_id = live.etfs_xpatres_pk_id
          and d.etfs_term_zdb_id = live.etfs_term_zdb_id);
    get diagnostics n_deleted = row_count;

    update expression_term_fast_search live
       set etfs_is_xpatres_term = d.etfs_is_xpatres_term
      from expression_term_fast_search_desired d
     where d.etfs_xpatres_pk_id = live.etfs_xpatres_pk_id
       and d.etfs_term_zdb_id = live.etfs_term_zdb_id
       and live.etfs_is_xpatres_term is distinct from d.etfs_is_xpatres_term;
    get diagnostics n_updated = row_count;

    insert into expression_term_fast_search (etfs_xpatres_pk_id, etfs_term_zdb_id, etfs_is_xpatres_term)
    select d.etfs_xpatres_pk_id, d.etfs_term_zdb_id, d.etfs_is_xpatres_term
      from expression_term_fast_search_desired d
     where not exists (
        select 1 from expression_term_fast_search live
        where live.etfs_xpatres_pk_id = d.etfs_xpatres_pk_id
          and live.etfs_term_zdb_id = d.etfs_term_zdb_id);
    get diagnostics n_inserted = row_count;

    raise notice 'ZFIN-10368: expression_term_fast_search desired=% deleted=% updated=% inserted=%',
        n_desired, n_deleted, n_updated, n_inserted;

    drop table expression_term_fast_search_desired;
    return 0;
  end;
$log$ LANGUAGE plpgsql
