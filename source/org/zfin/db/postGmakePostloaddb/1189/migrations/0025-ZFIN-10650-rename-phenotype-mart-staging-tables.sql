--liquibase formatted sql
--changeset rtaylor:ZFIN-10650-rename-phenotype-mart-staging-tables

-- ZFIN-10650: the phenotype mart's *_temp tables are permanent staging tables, not
-- leftovers: regen_phenotype_mart_populate_temp_tables() fills and commits them, and
-- regen_phenotype_mart() applies them to the live tables in a separate transaction.
-- Name them *_staging (like sequence_feature_chromosome_location_generated_staging)
-- so they aren't mistaken for scratch tables. Data is unchanged.
alter table phenotype_source_generated_temp rename to phenotype_source_generated_staging;
alter table phenotype_observation_generated_temp rename to phenotype_observation_generated_staging;
alter table phenotype_generated_curated_mapping_temp rename to phenotype_generated_curated_mapping_staging;

alter sequence phenotype_source_generated_temp_pg_id_seq rename to phenotype_source_generated_staging_pg_id_seq;
alter sequence phenotype_observation_generated_temp_psg_id_seq rename to phenotype_observation_generated_staging_psg_id_seq;

-- Describe them in the catalog (\d+ shows it), with the follow-ups they need.
comment on table phenotype_source_generated_staging is
  'Phenotype mart staging for phenotype_source_generated. Filled and committed by regen_phenotype_mart_populate_temp_tables(), applied to the live table by regen_phenotype_mart() (Regenerate-Phenotype-Mart_d), which then truncates it. Permanent only so a failed apply can be retried without rebuilding; empty between runs. TODO: 1) if it must stay, move it to a staging schema; 2) better, refactor the regen so it is not needed at all (e.g. build and apply in one transaction with real temp tables).';
comment on table phenotype_observation_generated_staging is
  'Phenotype mart staging for phenotype_observation_generated. Filled and committed by regen_phenotype_mart_populate_temp_tables(), applied to the live table by regen_phenotype_mart() (Regenerate-Phenotype-Mart_d), which then truncates it. Permanent only so a failed apply can be retried without rebuilding; empty between runs. TODO: 1) if it must stay, move it to a staging schema; 2) better, refactor the regen so it is not needed at all (e.g. build and apply in one transaction with real temp tables).';
comment on table phenotype_generated_curated_mapping_staging is
  'Phenotype mart staging for phenotype_generated_curated_mapping. Filled and committed by regen_phenotype_mart_populate_temp_tables(), applied to the live table by regen_phenotype_mart() (Regenerate-Phenotype-Mart_d), which then truncates it. Permanent only so a failed apply can be retried without rebuilding; empty between runs. TODO: 1) if it must stay, move it to a staging schema; 2) better, refactor the regen so it is not needed at all (e.g. build and apply in one transaction with real temp tables).';
