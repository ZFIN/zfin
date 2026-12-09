--liquibase formatted sql
--changeset rtaylor:ZFIN-10650-drop-leftover-backup-and-scratch-tables

-- ZFIN-10650: drop leftover backup copies and scratch tables (about 325 MB).
-- Copies exist in the production snapshots up to 2026.11.29.1.

-- backup copies of live or generated tables
drop table if exists expression_result_bkup;
drop table if exists xpat_results_generated_bkup;
drop table if exists expression_pattern_figure_bkup;
drop table if exists xpat_exp_details_generated_bkup;
drop table if exists genox_fish_annotation_search_bkup;
-- scratch and staging leftovers from past loads and fixes
drop table if exists pheno_term_old;
drop table if exists sanger_location_post;
drop table if exists sanger_flanking_sequence_post_proc;
drop table if exists ensdarg_tt_no_dups;
drop table if exists missing_varseq;
drop table if exists linkages_copy;
drop table if exists temp_existing_crispr_fmrel;
drop table if exists burgess_location_post;
drop table if exists missing_xpatfig;
drop table if exists remove_phenos_ids;
drop table if exists temp_existing_crispr_replaced_gene;
drop table if exists temp_existing_talen_fmrel;
-- stale expression mart working tables (ZFIN-9260)
drop table if exists expression_result_temp;
drop table if exists expression_experiment_temp;
drop table if exists expression_experiment_bkup;

--changeset rtaylor:ZFIN-10650-drop-expression-pattern-figure-temp

-- ZFIN-10650: the last expression mart working table. Only the expression mart
-- scripts removed above wrote it (populateTables.sql) or emptied it (dropTables.sql).
-- A separate changeset because the one above already ran on some databases.
drop table if exists expression_pattern_figure_temp;
