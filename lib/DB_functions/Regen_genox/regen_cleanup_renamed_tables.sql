-- call this method to clean up tables and indexes that were renamed by the regen process
create or replace function regen_cleanup_renamed_tables(table_prefix varchar)
    returns text as $BODY$
DECLARE
    table_name text;
    result text;
BEGIN

    --if table_prefix doesn't match a known renamed-table pattern, reject it
    --(ZFIN-10368: raise instead of returning a message, so a caller run with ON_ERROR_STOP fails)
    if (table_prefix not like '%_fast_search_old_%'
        and table_prefix not like 'all_term_contains_old_%'
        and table_prefix not like 'phenotype_source_generated_old_%'
        and table_prefix not like 'phenotype_observation_generated_old_%'
        and table_prefix not like 'phenotype_generated_curated_mapping_old_%'
        and table_prefix not like 'pheno_term_fast_search_old_%') then
        raise exception 'regen_cleanup_renamed_tables: refusing prefix "%"; it should only be used to clean up tables named like ..._fast_search_old_..., all_term_contains_old_..., pheno_term_fast_search_old_..., or phenotype_*_old_...', table_prefix;
    end if;

    result := 'tables dropped: ';

    -- Drop Tables along with dependent objects
    FOR table_name IN (SELECT tablename FROM pg_tables
                       WHERE tablename LIKE table_prefix || '%'
                         AND schemaname = 'public')
        LOOP
            raise notice 'dropping table %', table_name;
            perform remove_foreign_keys('public', table_name);
            EXECUTE 'DROP TABLE IF EXISTS ' || table_name || ' CASCADE';
            result := result || ' ' || table_name;
        END LOOP;

    RETURN result;
END;
$BODY$ LANGUAGE plpgsql;