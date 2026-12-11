create or replace function regen_genofig_phenox(pgId int8)
returns void as $regen_genofig_phenox$

  -- ---------------------------------------------------------------------------------------------
  -- regenerates records in fast search table genotype_figure_fast_search for a given genotype.
  -- INPUT VARS:
  --   phenoxId    PK id of phenotype_experiment
  --
  -- OUTPUT VARS:
  --   none
  --
  -- RETURNS:
  --   Success: nothing
  --   Error:   throws whatever exception occurred.
  -- ---------------------------------------------------------------------------------------------
  declare genoxId text;

begin

  genoxId := (select pg_genox_zdb_id from phenotype_source_generated 
      	      		where pg_id = pgId);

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

  perform regen_genox_genox(genoxId);
  -- takes regen_genofig_input_zdb_id_temp as input, adds recs to regen_genofig_temp

  insert into  regen_genofig_input_zdb_id_temp ( rgfg_id )
     values (pgId);

  perform regen_genofig_process();

  -- Move from temp tables to permanent tables
  perform regen_genofig_finish('t',pgId);

end

$regen_genofig_phenox$ LANGUAGE plpgsql;
