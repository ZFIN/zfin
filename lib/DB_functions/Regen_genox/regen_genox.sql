create or replace function regen_genox() 
  returns text as $regen_genox$

  -- -------------------------------------------------------------------------
  -- regen_genox creates mutant_fast_search for phenotype data of
  --   markers and MOs; and create genotype_figure_fast_search table 
  --   for phenotype data of genotypes.
  -- --------------------------------------------------------------------------


    -- for the purpose of time testing	
    declare timeMsg text;
    	    errorHint text;

    begin 

      errorHint = 'create genox temp tables';
      perform regen_genox_create_temp_tables();
      

    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   Get new records into mutant_fast_search_new
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------

       errorHint = 'mutant_fast_search_new';

       insert into regen_genox_input_zdb_id_temp ( rggz_zdb_id )
          select mrkr_zdb_id from marker where mrkr_type in ('GENE','MRPHLNO','TALEN', 'CRISPR', 'LNCRNAG', 'LINCRNAG','MIRNAG','PIRNAG','SCRNAG','SNORNAG', 'TRNAG','RRNAG','NCRNAG','SRPRNAG');

       insert into regen_genox_input_zdb_id_temp ( rggz_zdb_id )
          select feature_zdb_id from feature;

       errorHint = 'insert into mutant_fast_search_new';

    -- takes regen_genox_input_zdb_id_temp as input, adds recs to regen_genox_temp

       perform regen_genox_process_marker();

    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   Move from temp tables to permanent tables
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
  
       errorHint = 'add any old mfs records in the case of regening a certain id instead of the entire table.';

       perform regen_genox_finish_marker();


    -- --------------------------------------------------------------------------------------
    -- --------------------------------------------------------------------------------------
    --   create regen_genofig_temp, regen_genofig_input_zdb_id_temp
    -- --------------------------------------------------------------------------------------
    -- --------------------------------------------------------------------------------------

       -- The two temp tables regen_genofig_process() and regen_genofig_finish() work on.
       -- Dropped first because a pooled session can still hold them from an earlier call, and
       -- created on commit drop so they do not outlive this call's transaction either.
       drop table if exists regen_genofig_input_zdb_id_temp;
       create temporary table regen_genofig_input_zdb_id_temp (rgfg_id int8) on commit drop;
       create index rgfg_id_index on regen_genofig_input_zdb_id_temp (rgfg_id);

       drop table if exists regen_genofig_temp;
       create temporary table regen_genofig_temp
         (rgf_geno_zdb_id	varchar(50) not null,
          rgf_fig_zdb_id	varchar(50) not null,
          rgf_morph_zdb_id	varchar(50),
          rgf_pg_id	int8,
          rgf_fish_zdb_id	varchar(50) not null,
          rgf_psg_id	int8,
          rgf_genox_zdb_id	varchar(50)
         ) on commit drop;

    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   Get new records for genotype_figure_fast_search (applied by regen_genofig_finish)
    -- -------------------------------------------------------------------
    -- -------------------------------------------------------------------

       --errorHint = 'populate regen_genofig_input_zdb_id_temp';

       insert into regen_genofig_input_zdb_id_temp ( rgfg_id )
         select pg_id from phenotype_source_generated;


       --errorHint = 'fill fast search tables genofig';
       perform regen_genofig_process();

      -- errorHint = 'regen_genofig_finish procedure';
       perform regen_genofig_finish('f',0);

    -- --------------------------------------------------------------------
    -- -------------------------------------------------------------------
    --   Make changes visible to the world
    -- -------------------------------------------------------------------
    -- --------------------------------------------------------------------

    -- To this point, we haven't done anything visible to actual users.
    -- Now we start to make visible changes, so we enclose it all in a
    -- transaction and have an exception handler ready to roll back
    -- if an error occurs.

  return 'regen_genox() completed without error; success!';
  exception when raise_exception then
  	    return errorHint;    

end ;
$regen_genox$ LANGUAGE plpgsql;
