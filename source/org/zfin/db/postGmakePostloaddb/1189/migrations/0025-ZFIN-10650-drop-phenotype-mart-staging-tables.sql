--liquibase formatted sql
--changeset rtaylor:ZFIN-10650-drop-phenotype-mart-staging-tables splitStatements:false

-- ZFIN-10650: regen_phenotype_mart() now builds the phenotype mart in real temp tables
-- and applies it in the same transaction, so the three permanent *_temp tables (named
-- *_staging on databases that ran an earlier version of this ticket) and
-- regen_phenotype_mart_populate_temp_tables() are no longer used.
--
-- The live tables' pg_id / psg_id defaults are nextval() on the staging tables' own
-- sequences, so hand those sequences over to the live tables before dropping the
-- staging tables: rename (the defaults follow, they reference the sequence by OID),
-- unlink, give the sequence the live table's owner (the staging tables are owned by
-- a different role, and OWNED BY requires the same owner), link to the live column.
-- Safe on any of the three states: *_temp names, *_staging names, or already done.
alter sequence if exists phenotype_source_generated_temp_pg_id_seq rename to phenotype_source_generated_pg_id_seq;
alter sequence if exists phenotype_source_generated_staging_pg_id_seq rename to phenotype_source_generated_pg_id_seq;
alter sequence if exists phenotype_observation_generated_temp_psg_id_seq rename to phenotype_observation_generated_psg_id_seq;
alter sequence if exists phenotype_observation_generated_staging_psg_id_seq rename to phenotype_observation_generated_psg_id_seq;

do $$
declare
    o text;
begin
    select pg_get_userbyid(relowner) into o from pg_class where oid = 'public.phenotype_source_generated'::regclass;
    alter sequence if exists public.phenotype_source_generated_pg_id_seq owned by none;
    execute format('alter sequence if exists public.phenotype_source_generated_pg_id_seq owner to %I', o);
    alter sequence if exists public.phenotype_source_generated_pg_id_seq owned by public.phenotype_source_generated.pg_id;

    select pg_get_userbyid(relowner) into o from pg_class where oid = 'public.phenotype_observation_generated'::regclass;
    alter sequence if exists public.phenotype_observation_generated_psg_id_seq owned by none;
    execute format('alter sequence if exists public.phenotype_observation_generated_psg_id_seq owner to %I', o);
    alter sequence if exists public.phenotype_observation_generated_psg_id_seq owned by public.phenotype_observation_generated.psg_id;
end $$;

drop table if exists phenotype_source_generated_temp;
drop table if exists phenotype_observation_generated_temp;
drop table if exists phenotype_generated_curated_mapping_temp;
drop table if exists phenotype_source_generated_staging;
drop table if exists phenotype_observation_generated_staging;
drop table if exists phenotype_generated_curated_mapping_staging;

-- Function files are only ever CREATE OR REPLACEd on deploy, so removing the file
-- doesn't remove the function.
drop function if exists regen_phenotype_mart_populate_temp_tables();
