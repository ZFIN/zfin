----------------------------------------------------------------
-- This function populates feature_stats table
-- Need to store the xpates_zdb_id in the table as well in order to be able
-- to remove specific records. It could be that two xpatres_zdb_id records refer to
-- the same structure and fig.
-------------------------------------------------------------

-- The new contents are built in a temp table, and only the differences are applied to feature_stats.
-- Anatomy pages read the table while this runs, so it must not be renamed, and its indexes must not
-- be dropped: either one locks readers out until the function commits.


-- ---------------------------------------------------------------------
-- Regenerate the feature_stats table that contains all zdb IDs needed to
-- create a antibody section on the AO detail page:
-- 1) antibody ID or probe ID or ...
-- 2) gene ID
-- 3) superterm ID
-- 4) subterm ID
-- 5) figure ID
-- 6) publication ID
-- 7) xpatres ID
-- 8) type
-- It's like a fact table in a data warehouse
-- ---------------------------------------------------------------------


create or replace function regen_feature_term_fast_search()
returns void as $$

  declare
    removedCount bigint;
    addedCount bigint;
  begin

	drop table if exists feature_stats_new;

	create temp table feature_stats_new (
		fstat_feat_zdb_id text not null,
		fstat_superterm_zdb_id text not null,
		fstat_subterm_zdb_id text not null,
		fstat_gene_zdb_id text,
		fstat_fig_zdb_id text not null,
		fstat_pub_zdb_id text not null,
		fstat_xpatres_zdb_id int8 not null,
		fstat_type varchar(20),
		fstat_img_zdb_id text
	) on commit drop;

	-- Antibodies: insert records for xpatres_superterm_zdb_id
	insert into feature_stats_new( fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_type)
		select atb_zdb_id, alltermcon_container_zdb_id, xpatres_superterm_zdb_id, 
		       xpatex_gene_zdb_id, fig_zdb_id, xpatex_source_zdb_id, xpatres_pk_id,
		       'Antibody' 
		from antibody, fish_experiment, expression_experiment2, expression_result2, 
			  figure, expression_figure_stage, genotype, all_term_contains, fish
		where  xpatres_expression_found = 't'
		and genox_zdb_id = xpatex_genox_zdb_id
		and  xpatex_atb_zdb_id = atb_zdb_id
		   and efs_xpatex_zdb_id = xpatex_zdb_id
		and fig_zdb_id = efs_fig_zdb_id
		and efs_pk_id = xpatres_efs_id
		and genox_is_std_or_generic_control = 't'
		and fish_zdb_id = genox_fish_zdb_id
		and fish_genotype_zdb_id = geno_zdb_id
		and geno_is_wildtype = 't'
		and alltermcon_contained_zdb_id = xpatres_superterm_zdb_id
		and trim(xpatres_superterm_zdb_id) !='ZDB-TERM-100331-1055' ;

	-- Antibodies: insert records for xpatres_subterm_zdb_id

	insert into feature_stats_new( fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_type)
		select atb_zdb_id, alltermcon_container_zdb_id, xpatres_subterm_zdb_id, xpatex_gene_zdb_id, fig_zdb_id, 
		       xpatex_source_zdb_id, xpatres_pk_id, 'Antibody' 
		from antibody, fish_experiment, expression_experiment2, expression_result2, 
			  figure, expression_figure_stage, genotype, all_term_contains, fish
		where  xpatres_expression_found = 't'
			and genox_zdb_id = xpatex_genox_zdb_id
		and  xpatex_atb_zdb_id = atb_zdb_id
		and fig_zdb_id = efs_fig_zdb_id
		   and efs_xpatex_zdb_id = xpatex_zdb_id
		and xpatres_efs_id = efs_pk_id
		and genox_is_std_or_generic_control = 't'
		and fish_zdb_id = genox_fish_zdb_id
		and fish_genotype_zdb_id = geno_zdb_id
		and geno_is_wildtype = 't'
		and alltermcon_contained_zdb_id = xpatres_subterm_zdb_id
                and xpatres_subterm_zdb_id is not null ;

	-- High-Quality-Probes: insert records for xpatres_superterm_zdb_id
	insert into feature_stats_new (fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_img_zdb_id,
		       fstat_type) 
		select xpatex_probe_feature_zdb_id, alltermcon_container_zdb_id, xpatres_superterm_zdb_id, xpatex_gene_zdb_id, 
		       efs_fig_zdb_id, xpatex_source_zdb_id, xpatres_pk_id, img_zdb_id, 'High-Quality-Probe'
		  from clone, fish, fish_experiment, expression_experiment2, expression_result2, image, 
			  expression_figure_stage, genotype, all_term_contains
		   where  xpatres_expression_found = 't'
	           and genox_zdb_id = xpatex_genox_zdb_id
		   and genox_is_std_or_generic_control = 't'
		   and img_fig_zdb_id = efs_fig_zdb_id
		   and efs_pk_id = xpatres_efs_id
		   and fish_zdb_id = genox_fish_zdb_id
		   and efs_xpatex_zdb_id = xpatex_zdb_id
		   and fish_genotype_zdb_id = geno_zdb_id
		   and fish_is_wildtype = 't'
                   and geno_is_wildtype = 't'
		   and alltermcon_contained_zdb_id = xpatres_superterm_zdb_id
		   and trim(xpatres_superterm_zdb_id) !='ZDB-TERM-100331-1055'
		   and clone_mrkr_zdb_id = xpatex_probe_feature_zdb_id
		   and clone_rating = '4' ;

	-- High-Quality-Probes: insert records for xpatres_subterm_zdb_id
	insert into feature_stats_new (fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_img_zdb_id,
		       fstat_type)	
		select clone_mrkr_zdb_id, alltermcon_container_zdb_id, xpatres_subterm_zdb_id, xpatex_gene_zdb_id, 
		       efs_fig_zdb_id, xpatex_source_zdb_id, xpatres_pk_id, img_zdb_id, 'High-Quality-Probe'
		from clone, fish,fish_experiment, expression_experiment2, expression_result2, image,
			   expression_figure_stage, genotype, all_term_contains
		where  xpatres_expression_found = 't'
			and genox_zdb_id = xpatex_genox_zdb_id
		and img_fig_zdb_id = efs_fig_zdb_id
		and xpatres_efs_id = efs_pk_id
		   and efs_xpatex_zdb_id = xpatex_zdb_id
		   and genox_is_std_or_generic_control = 't'
		and fish_zdb_id = genox_fish_zdb_id
		and fish_genotype_zdb_id = geno_Zdb_id
		and geno_is_wildtype = 't'
    		and fish_is_wildtype = 't'
		and alltermcon_contained_zdb_id = xpatres_subterm_zdb_id
		and trim(xpatres_subterm_zdb_id) !='ZDB-TERM-100331-1055'
		and clone_mrkr_zdb_id = xpatex_probe_feature_zdb_id
		and clone_rating = '4'
                and xpatres_subterm_zdb_id is not null
		and xpatex_probe_feature_zdb_id is not null;

	analyze feature_stats_new;

	delete from feature_stats fstat
	 where not exists (
		select 1 from feature_stats_new new
		 where new.fstat_xpatres_zdb_id = fstat.fstat_xpatres_zdb_id
		   and new.fstat_feat_zdb_id = fstat.fstat_feat_zdb_id
		   and new.fstat_superterm_zdb_id = fstat.fstat_superterm_zdb_id
		   and new.fstat_subterm_zdb_id = fstat.fstat_subterm_zdb_id
		   and new.fstat_fig_zdb_id = fstat.fstat_fig_zdb_id
		   and new.fstat_pub_zdb_id = fstat.fstat_pub_zdb_id
		   and new.fstat_type = fstat.fstat_type
		   and new.fstat_gene_zdb_id is not distinct from fstat.fstat_gene_zdb_id
		   and new.fstat_img_zdb_id is not distinct from fstat.fstat_img_zdb_id);
	get diagnostics removedCount = row_count;

	insert into feature_stats ( fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_type,
		       fstat_img_zdb_id)
		select fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_type,
		       fstat_img_zdb_id
		  from feature_stats_new
		except
		select fstat_feat_zdb_id,
		       fstat_superterm_zdb_id,
		       fstat_subterm_zdb_id,
		       fstat_gene_zdb_id,
		       fstat_fig_zdb_id,
		       fstat_pub_zdb_id,
		       fstat_xpatres_zdb_id,
		       fstat_type,
		       fstat_img_zdb_id
		  from feature_stats;
	get diagnostics addedCount = row_count;

	raise notice 'feature_stats: % rows removed, % rows added', removedCount, addedCount;

 end
$$ LANGUAGE plpgsql;
