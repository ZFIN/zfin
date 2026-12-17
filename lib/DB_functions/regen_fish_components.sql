-- Regenerate fish_components incrementally (ZFIN-10368): the rows the table should hold
-- are built in tmp_fish_components_distinct; the live table then gets the missing rows
-- inserted, the vanished ones deleted and renamed fish updated, instead of being
-- emptied and refilled. Natural key (unique, migration 1189/0050), NULLs equal:
--   (fc_fish_zdb_id, fc_genotype_zdb_id, fc_affector_zdb_id, fc_gene_zdb_id, fc_construct_zdb_id)
-- fc_fish_name is the one non-key column and is updated in place. fc_pk_id is assigned
-- only on insert.
create or replace function regen_fish_components()
 returns void as $$
  declare
    n_desired bigint;
    n_deleted bigint;
    n_updated bigint;
    n_inserted bigint;
  begin
    -- ZFIN-10368: one writer at a time. This job can be started twice (the nightly job and the
    -- manual one both run it); two concurrent applies would collide on the natural-key unique
    -- index. Waits, and holds the lock until the transaction ends.
    perform pg_advisory_xact_lock(hashtext('fish_components'));

	drop table if exists tmp_fish_components;
	create temporary table tmp_fish_components (fish_id text,
	       	    	  		       affector_id text, 
			  		       gene_id text,
					       construct_id text,
					       fish_name text,
					       genotype_id text
					       );

	drop table if exists tmp_fish_components_distinct;
	create temporary table tmp_fish_components_distinct (fish_id text,
	       	    	  		       affector_id text, 
			  		       gene_id text,
					       construct_id text,
					       fish_name text,
					       genotype_id text);


   --FEATURES
       insert into tmp_fish_components (fish_id, affector_id, gene_id, fish_name, genotype_id) 
       	     select fish_zdb_id, feature_zdb_id, mrkr_zdb_id, fish_name, fish_genotype_zdb_id
	      	from fish
   		 join genotype_feature on genofeat_geno_zdb_id = fish_genotype_zdb_id
   		 join feature on genofeat_feature_zdb_id = feature_zdb_id
		 left outer join (feature_marker_relationship left outer join marker on mrkr_zdb_id = fmrel_mrkr_zdb_id ) on fmrel_ftr_Zdb_id = genofeat_feature_zdb_id and fmrel_type in ('markers missing','markers absent','is allele of','markers moved')
		where feature_Type != 'TRANSGENIC_INSERTION';

		  
   --CONSTRUCTS
      insert into tmp_fish_components (fish_id, affector_id, gene_id, construct_id, fish_name, genotype_id)
      	      select fish_zdb_id, genofeat_feature_zdb_id, a.mrkr_Zdb_id, b.mrkr_zdb_id, fish_name, fish_genotype_zdb_id
	      	from fish
 		join genotype_feature on fish_genotype_zdb_id = genofeat_geno_zdb_id
		left outer join (feature_marker_relationship c left outer join marker a on a.mrkr_zdb_id = c.fmrel_mrkr_zdb_id) on c.fmrel_ftr_zdb_id = genofeat_feature_zdb_id and c.fmrel_type in ('markers missing','markers absent','is allele of','markers moved')
     		left outer join (feature_marker_relationship d left outer join marker b on b.mrkr_zdb_id = d.fmrel_mrkr_zdb_id) on d.fmrel_ftr_zdb_id = genofeat_feature_zdb_id and d.fmrel_type like 'contains%';

   --STRS
   insert into tmp_fish_components (fish_id, affector_id, gene_id, fish_name, genotype_id)
      	      select fish_zdb_id, fishstr_str_zdb_id, mrel_mrkr_2_zdb_id, fish_name, fish_genotype_zdb_id
	      	from fish ,fish_str,marker_relationship
		where fishstr_str_zdb_id = mrel_mrkr_1_zdb_id
		and  fish_zdb_id = fishstr_fish_zdb_id;
		

    insert into tmp_fish_components_distinct (fish_id, affector_id, gene_id, construct_id, fish_name, genotype_id)	 
    	   select distinct fish_id, affector_id, gene_id, construct_id, fish_name, genotype_id
             from tmp_fish_components;


    -- tmp_fish_components_distinct is already distinct, and fish_name belongs to the fish
    -- (one name per fish_id), so a key cannot repeat with two names today. The distinct on
    -- stays as a guard: it keeps the unique index on the key safe whatever the build above
    -- is later changed to produce.
    drop table if exists tmp_fish_components_desired;
    create temporary table tmp_fish_components_desired as
      select distinct on (fish_id, genotype_id, affector_id, gene_id, construct_id)
             fish_id, genotype_id, affector_id, gene_id, construct_id, fish_name
        from tmp_fish_components_distinct
       order by fish_id, genotype_id, affector_id, gene_id, construct_id, fish_name;
    analyze tmp_fish_components_desired;
    select count(*) into n_desired from tmp_fish_components_desired;

    delete from fish_components live
     where not exists (select 1 from tmp_fish_components_desired d
                        where d.fish_id = live.fc_fish_zdb_id
                          and d.genotype_id = live.fc_genotype_zdb_id
                          and d.affector_id = live.fc_affector_zdb_id
                          and d.gene_id is not distinct from live.fc_gene_zdb_id
                          and d.construct_id is not distinct from live.fc_construct_zdb_id);
    get diagnostics n_deleted = row_count;

    update fish_components live
       set fc_fish_name = d.fish_name
      from tmp_fish_components_desired d
     where d.fish_id = live.fc_fish_zdb_id
       and d.genotype_id = live.fc_genotype_zdb_id
       and d.affector_id = live.fc_affector_zdb_id
       and d.gene_id is not distinct from live.fc_gene_zdb_id
       and d.construct_id is not distinct from live.fc_construct_zdb_id
       and live.fc_fish_name is distinct from d.fish_name;
    get diagnostics n_updated = row_count;

    insert into fish_components (fc_fish_zdb_id, fc_affector_zdb_id, fc_gene_zdb_id, fc_construct_zdb_id, fc_fish_name, fc_genotype_zdb_id)
       select d.fish_id, d.affector_id, d.gene_id, d.construct_id, d.fish_name, d.genotype_id
         from tmp_fish_components_desired d
        where not exists (select 1 from fish_components live
                           where d.fish_id = live.fc_fish_zdb_id
                             and d.genotype_id = live.fc_genotype_zdb_id
                             and d.affector_id = live.fc_affector_zdb_id
                             and d.gene_id is not distinct from live.fc_gene_zdb_id
                             and d.construct_id is not distinct from live.fc_construct_zdb_id);
    get diagnostics n_inserted = row_count;

    raise notice 'ZFIN-10368: fish_components desired=% deleted=% updated=% inserted=%',
        n_desired, n_deleted, n_updated, n_inserted;

    drop table tmp_fish_components_desired;
    drop table tmp_fish_components_distinct;
    drop table tmp_fish_components;
end;
$$ LANGUAGE plpgsql;
