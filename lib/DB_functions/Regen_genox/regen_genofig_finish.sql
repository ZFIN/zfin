create or replace function regen_genofig_finish(vUpdate boolean, pgId int8)
returns text as $regen_genofig_finish$
 declare
    n_desired bigint;
    n_deleted bigint;
    n_inserted bigint;
 begin 
   if (vUpdate != 't') then

    -- ZFIN-10368: full regen, applied incrementally. genotype_figure_fast_search_desired
    -- (a temporary table, created here) gets what the table should hold: the live rows
    -- of the pgs not being regenerated, minus rows whose observation is gone, plus the
    -- freshly generated rows. The live table is then brought to that state with
    -- deletes and inserts on its natural key (all columns but gffs_serial_id; NULLs equal;
    -- unique index genotype_figure_fast_search_natkey_uq, migration 1189/0060). The table is
    -- never renamed or recreated, so its indexes and foreign keys persist and readers are
    -- not blocked. gffs_serial_id and gffs_date_created are assigned only on insert.
    --
    -- The remainder is taken straight from the live table, with the pgs in
    -- regen_genofig_input_zdb_id_temp left out. regen_genox() puts every pg in that
    -- table, so on the nightly path the remainder is empty and the result is a full
    -- rebuild; given a subset of pgs, the other pgs' rows pass through untouched.
    drop table if exists genotype_figure_fast_search_desired;
    create temporary table genotype_figure_fast_search_desired
       (gffs_geno_zdb_id  text not null,
        gffs_fig_zdb_id text not null,
        gffs_morph_zdb_id text,
        gffs_pg_id int8 not null,
        gffs_psg_id int8,
        gffs_fish_zdb_id text not null,
        gffs_genox_zdb_id text
       );

    insert into genotype_figure_fast_search_desired(gffs_geno_zdb_id,
						gffs_fig_zdb_id,
						gffs_morph_zdb_id,
						gffs_pg_id,
						gffs_fish_zdb_id,
						gffs_psg_id,
						gffs_genox_Zdb_id)
      select distinct c.gffs_geno_zdb_id,
				c.gffs_fig_zdb_id,
				c.gffs_morph_zdb_id,
				c.gffs_pg_id,
				c.gffs_fish_zdb_id,
				c.gffs_psg_id,
				c.gffs_genox_Zdb_id 
        from genotype_Figure_fast_Search c
       where not exists (Select 'x' from regen_genofig_input_zdb_id_temp
   	 		  where c.gffs_pg_id = rgfg_id)
         and not (c.gffs_psg_id not in (select psg_id from phenotype_observation_generated));

    insert into genotype_figure_fast_search_desired
      (gffs_geno_zdb_id,
	gffs_fig_zdb_id,
	gffs_morph_zdb_id,
	gffs_pg_id,
	gffs_fish_zdb_id,
	gffs_psg_id,
	gffs_genox_Zdb_id)
    select distinct rgf_geno_zdb_id,
    	   rgf_fig_zdb_id,
	   rgf_morph_zdb_id,
	   rgf_pg_id,
	   rgf_fish_zdb_id,
	   rgf_psg_id,
	   rgf_genox_zdb_id
      from regen_genofig_temp;

    analyze genotype_figure_fast_search_desired;
    select count(*) into n_desired from genotype_figure_fast_search_desired;

    delete from genotype_figure_fast_search live
     where not exists (select 1 from genotype_figure_fast_search_desired d
                        where d.gffs_geno_zdb_id = live.gffs_geno_zdb_id
                          and d.gffs_fig_zdb_id = live.gffs_fig_zdb_id
                          and d.gffs_morph_zdb_id is not distinct from live.gffs_morph_zdb_id
                          and d.gffs_pg_id = live.gffs_pg_id
                          and d.gffs_psg_id is not distinct from live.gffs_psg_id
                          and d.gffs_fish_zdb_id = live.gffs_fish_zdb_id
                          and d.gffs_genox_zdb_id is not distinct from live.gffs_genox_zdb_id);
    get diagnostics n_deleted = row_count;

    insert into genotype_figure_fast_search
      (gffs_geno_zdb_id, gffs_fig_zdb_id, gffs_morph_zdb_id, gffs_pg_id,
       gffs_fish_zdb_id, gffs_psg_id, gffs_genox_zdb_id)
    select d.gffs_geno_zdb_id, d.gffs_fig_zdb_id, d.gffs_morph_zdb_id, d.gffs_pg_id,
           d.gffs_fish_zdb_id, d.gffs_psg_id, d.gffs_genox_zdb_id
      from genotype_figure_fast_search_desired d
     where not exists (select 1 from genotype_figure_fast_search live
                        where d.gffs_geno_zdb_id = live.gffs_geno_zdb_id
                          and d.gffs_fig_zdb_id = live.gffs_fig_zdb_id
                          and d.gffs_morph_zdb_id is not distinct from live.gffs_morph_zdb_id
                          and d.gffs_pg_id = live.gffs_pg_id
                          and d.gffs_psg_id is not distinct from live.gffs_psg_id
                          and d.gffs_fish_zdb_id = live.gffs_fish_zdb_id
                          and d.gffs_genox_zdb_id is not distinct from live.gffs_genox_zdb_id);
    get diagnostics n_inserted = row_count;

    raise notice 'ZFIN-10368: genotype_figure_fast_search desired=% deleted=% inserted=%',
        n_desired, n_deleted, n_inserted;

    drop table genotype_figure_fast_search_desired;

   else 
   	delete from genotype_figure_fast_search where gffs_pg_id = pgId;

        delete from genotype_figure_fast_search
 	       where gffs_psg_id not in (select psg_id from phenotype_observation_generated);
 
        insert into genotype_figure_fast_search
      	       (gffs_geno_zdb_id,
		gffs_fig_zdb_id,
		gffs_morph_zdb_id,
		gffs_pg_id,
		gffs_fish_zdb_id,
		gffs_psg_id,
		gffs_genox_Zdb_id)
           select distinct rgf_geno_zdb_id,
    	   	  rgf_fig_zdb_id,
	   	  rgf_morph_zdb_id,
	   	  rgf_pg_id,
	   	  rgf_fish_zdb_id,
	   	  rgf_psg_id,
	   	  rgf_genox_zdb_id
             from regen_genofig_temp
      	     where not exists (Select 'x' 
	     	       	      	      from genotype_figure_fast_Search
      	    	       	       	      where gffs_psg_id = rgf_psg_id);

  end if;

  delete from regen_genofig_temp;
  delete from regen_genofig_input_zdb_id_temp;

  return 'regen_genox() completed without error; success!';
  exception when raise_exception then
  	    return errorHint; 

end;

$regen_genofig_finish$ LANGUAGE plpgsql;
