-- Regenerate clean_expression_fast_search incrementally (ZFIN-10368): build the rows
-- the table should hold in clean_expression_fast_search_desired, then delete the live
-- rows that are gone and insert the new ones, in this one function call (one
-- transaction). The live table is never renamed or recreated, so readers are not
-- blocked and its primary key, indexes and foreign keys persist.
-- Natural key (already the primary key): (cefs_mrkr_zdb_id, cefs_genox_zdb_id). Both
-- columns are the key, so there is nothing to UPDATE; cefs_pk_id is assigned on insert.
create or replace function regen_clean_expression()
returns int as $log$
DECLARE
    n_desired bigint;
    n_deleted bigint;
    n_inserted bigint;
  begin 
    -- ZFIN-10368: one writer at a time. This job can be started twice (the nightly job and the
    -- manual one both run it); two concurrent applies would collide on the natural-key unique
    -- index. Waits, and holds the lock until the transaction ends.
    perform pg_advisory_xact_lock(hashtext('clean_expression_fast_search'));


    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   CREATE clean_expression_fast_search_new (clean_expression_fast_search) TABLE
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------

    -- Contains all the gene zdbIDs/MO zdbIDs and their expression-data-related 
    --   genox_zdb_id

 

    drop table if exists clean_expression_fast_search_desired;

    create temporary table clean_expression_fast_search_desired 
      ( cefs_mrkr_zdb_id text not null,
        cefs_genox_zdb_id text not null
      );
    


    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   create regen_cleanExpression_input_zdb_id_temp, regen_cleanExpression_temp
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------

   
    perform regen_clean_expression_create_temp_tables();
      

    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   Get the desired records into clean_expression_fast_search_desired
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------

     insert into regen_ce_input_zdb_id_temp ( rggz_mrkr_zdb_id, rggz_genox_zdb_id )
      select mrkr_zdb_id, genox_Zdb_id from marker, expression_experiment2, fish_experiment 
       where mrkr_type in ('GENE','GENEP')
        and  xpatex_gene_Zdb_id = mrkr_Zdb_id
			   and xpatex_genox_zdb_id = genox_zdb_id
			   and (genox_is_std_or_generic_control = 't' or not exists (Select 'x' from experiment_condition
			       					       	   	  	  where genox_exp_Zdb_id =expcond_Exp_zdb_id))
  	and not exists (Select 'x' from fish_str
			       where genox_fish_zdb_id = fishstr_fish_Zdb_id) ;



    insert into regen_ce_input_zdb_id_temp ( rggz_mrkr_zdb_id, rggz_genox_zdb_id )
      select mrkr_zdb_id, genox_Zdb_id from marker,fish_str, fish_experiment, expression_experiment2 
        where mrkr_type in ('MRPHLNO','CRISPR','TALEN')
          and fishstr_fish_Zdb_id = genox_fish_zdb_id
	  and genox_zdb_id = xpatex_genox_zdb_id
          and mrkr_Zdb_id = fishstr_Str_zdb_id
	  and (genox_is_std_or_generic_control = 't' or not exists (Select 'x' from experiment_condition
			       					       	      where genox_exp_Zdb_id =expcond_Exp_zdb_id));
  
 
    -- takes regen_cleanExpression_input_zdb_id_temp as input, adds recs to regen_cleanExpression_temp
    perform regen_clean_expression_process();

    delete from regen_ce_input_zdb_id_temp;


    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   Move from temp tables to permanent tables
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------

    insert into clean_expression_fast_search_desired 
        ( cefs_mrkr_zdb_id, cefs_genox_zdb_id )
      select distinct rggt_mrkr_zdb_id, rggt_genox_zdb_id
        from regen_ce_temp;

    -- Be paranoid and delete everything from the temp tables.  Shouldn't
    -- need to do this, as this routine is called in it's own session
    -- and therefore the temp tables will be dropped when the routine ends.

    delete from regen_ce_temp;


    -- -------------------------------------------------------------------
    --   apply the desired state to the live table
    -- -------------------------------------------------------------------

    analyze clean_expression_fast_search_desired;
    select count(*) into n_desired from clean_expression_fast_search_desired;

    delete from clean_expression_fast_search live
     where not exists (select 1 from clean_expression_fast_search_desired d
                        where d.cefs_mrkr_zdb_id = live.cefs_mrkr_zdb_id
                          and d.cefs_genox_zdb_id = live.cefs_genox_zdb_id);
    get diagnostics n_deleted = row_count;

    insert into clean_expression_fast_search (cefs_mrkr_zdb_id, cefs_genox_zdb_id)
    select d.cefs_mrkr_zdb_id, d.cefs_genox_zdb_id
      from clean_expression_fast_search_desired d
     where not exists (select 1 from clean_expression_fast_search live
                        where live.cefs_mrkr_zdb_id = d.cefs_mrkr_zdb_id
                          and live.cefs_genox_zdb_id = d.cefs_genox_zdb_id);
    get diagnostics n_inserted = row_count;

    raise notice 'ZFIN-10368: clean_expression_fast_search desired=% deleted=% inserted=%',
        n_desired, n_deleted, n_inserted;

    drop table clean_expression_fast_search_desired;

  return 0;

end;
$log$ LANGUAGE plpgsql

