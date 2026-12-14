create or replace function regen_genofig_finish(vUpdate boolean, pgId int8)
returns text as $regen_genofig_finish$
 declare
    n_desired bigint;
    n_deleted bigint;
    n_inserted bigint;
    skipped boolean := false;
 begin 
   if (vUpdate != 't') then

    -- ZFIN-10368: the web app's per-phenotype save (the else branch) writes this table
    -- too, so the two writers are serialized with a transaction-level advisory lock on
    -- the table name. This (nightly) side waits for the lock: the curator's transaction
    -- is short. The curator side only tries it, and skips its refresh (with a notice) if
    -- this transaction holds it; the next nightly regen then picks the change up. The lock is taken before the desired set is built so that set sees every row a
    -- curator committed before it. It is released when the transaction ends.
    perform pg_advisory_xact_lock(hashtext('genotype_figure_fast_search'));

    -- ZFIN-10368: full regen, applied incrementally. genotype_figure_fast_search_desired
    -- (a temporary table, created here) gets what the table should hold: the live rows
    -- of the pgs not being regenerated, minus rows whose observation is gone, plus the
    -- freshly generated rows. The live table is then brought to that state with
    -- deletes and inserts on its natural key (all columns but gffs_serial_id; NULLs equal;
    -- unique index genotype_figure_fast_search_natkey_uq, migration 1189/0060). The table is
    -- never renamed or recreated, so its indexes and foreign keys persist and readers are
    -- not blocked. gffs_serial_id and gffs_date_created are assigned only on insert.
    --
    -- gffs_pg_id and gffs_psg_id have foreign keys with on delete cascade (migration
    -- 1189/0070). The phenotype mart (regen_phenotype_mart) deletes the pgs / psgs that are
    -- gone, before regen_genox() runs, and that already removes their rows here. The
    -- "deleted" in the notice below counts only the rows still present when this runs
    -- (changed rows, and rows of pgs no longer generated); the cascaded ones are not in it.
    -- gffs_psg_id is NOT NULL (the same migration), so the filter on
    -- phenotype_observation_generated below is normally a no-op; it is cheap and stays as a guard.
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
        gffs_psg_id int8 not null,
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
         and c.gffs_psg_id in (select psg_id from phenotype_observation_generated);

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

   elsif not pg_try_advisory_xact_lock(hashtext('genotype_figure_fast_search')) then
        -- ZFIN-10368: see the lock above. The nightly regen is applying its changes right
        -- now. Do not wait and do not fail the curator's save: skip this refresh. The
        -- rows for this pg are picked up by the next nightly regen.
        raise warning 'ZFIN-10368: genotype_figure_fast_search refresh for pg_id % skipped: the nightly regen holds the table; the next nightly regen will pick the change up', pgId;
        skipped := true;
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

  if skipped then
    return 'regen_genofig_finish skipped for pg_id ' || pgId || ' (nightly regen running)';
  end if;
  return 'regen_genox() completed without error; success!';
  exception when raise_exception then
  	    return errorHint; 

end;

$regen_genofig_finish$ LANGUAGE plpgsql;
