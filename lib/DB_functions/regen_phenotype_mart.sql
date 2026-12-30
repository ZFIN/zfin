-- Rebuild and apply the phenotype mart in ONE transaction:
--
--   SELECT regen_phenotype_mart();
--
-- 1. BUILD (regen_phenotype_mart_build): recompute the mart's rows from the source
--    tables into real temp tables (_psg_build, _pog_build, _pgcm_build; all
--    ON COMMIT DROP, so they exist only for this transaction). The build only reads
--    source tables and writes temp tables; the live tables are neither locked nor
--    written until it is done. Nothing is left behind between runs and there is no
--    stale or empty staging data to apply by mistake.
-- 2. GUARD: raise (rolling back everything) if the psg, pog or pgcm build is empty,
--    because the apply below would then delete every live row of that table.
-- 3. APPLY (the regen_phenotype_mart_apply_* helpers): incrementally apply the
--    build onto the live tables, matching on NATURAL keys so existing rows keep
--    their bigint pg_id / psg_id across runs: insert new rows, update changed
--    denormalised name columns in place, delete gone rows. No table swap and no
--    AccessExclusiveLock -- only row locks on the rows that change, which don't
--    block the read-only application (MVCC).
--
-- A failure at any point rolls back the whole call and leaves the live tables as
-- they were; the next call simply starts over.
--
-- Build details: the three observation inserts (expression / labeling / part-of)
-- and the two curated-mapping inserts SELECT DISTINCT: the joins fan out (a single
-- observation is backed by several result/statement rows) and project identical
-- tuples, which would otherwise leave pure duplicate rows in the mart. The
-- natural-key uniqueness this produces is what the incremental apply relies on.
--
-- Apply details:
--   psg  -- 4-col natural key; no non-key columns => insert / delete only.
--   pog  -- match on (resolved psg_pg_id + 11 identity cols) via
--           phenotype_mart_pog_key(); the 7 denormalised name columns are the
--           UPDATE payload.
--   pgcm -- (psg natural key + source + type); insert / delete only.
--
-- The temp build's surrogate ids (_psg_build.pg_id) differ from live's, so build
-- rows are resolved onto the live pg_id via the psg natural key before pog/pgcm
-- are matched. That resolution is done once, into the _psg_resolved
-- (temp_pg_id -> live_pg_id) mapping the orchestrator builds after the psg insert;
-- pog and pgcm then look up live_pg_id by a single join on it instead of repeating
-- the natural-key join. Assumes the live tables hold unique natural keys (enforced
-- by the *_natkey_uq indexes and the build's DISTINCT).
--
-- The work is split into helper functions below for readability;
-- regen_phenotype_mart() at the bottom is the orchestrator and owns the single
-- transaction, the FK-safe ordering (parent insert -> child delete/update/insert
-- -> parent delete) and the summary NOTICE. The helpers must only ever be called
-- from that orchestrator, in that order, within one transaction -- they are not
-- independently safe to run (the build must precede the apply; psg insert must
-- precede the _psg_resolved build, which the pog/pgcm helpers consume; psg delete
-- must follow the child deletes). All working tables are ON COMMIT DROP, and each
-- is dropped first by regen_phenotype_mart_drop_temp() (pg_temp only, so a permanent
-- table can never be hit) so the
-- function can also be called twice inside one explicit BEGIN ... COMMIT.

-- Drop one of the working temp tables if it is there (a no-op on the first call in a
-- session, when the session has no temp schema yet). Schema-qualified with pg_temp
-- so it can never touch a permanent table of the same name; checking first instead
-- of DROP ... IF EXISTS keeps "does not exist, skipping" notices off the console.
CREATE OR REPLACE FUNCTION regen_phenotype_mart_drop_temp(tbl text) RETURNS void AS $$
BEGIN
    IF to_regclass('pg_temp.' || quote_ident(tbl)) IS NOT NULL THEN
        EXECUTE 'DROP TABLE pg_temp.' || quote_ident(tbl);
    END IF;
END;
$$ LANGUAGE plpgsql;

-- BUILD: recompute the desired mart rows from the source tables into temp tables.
CREATE OR REPLACE FUNCTION regen_phenotype_mart_build() RETURNS void AS $$
BEGIN
    PERFORM regen_phenotype_mart_drop_temp('_pheno_sources');
    PERFORM regen_phenotype_mart_drop_temp('_psg_build');
    PERFORM regen_phenotype_mart_drop_temp('_pog_build');
    PERFORM regen_phenotype_mart_drop_temp('_pgcm_build');

    -- Shapes mirror the live tables; the ids here are throwaway (the apply maps
    -- _psg_build.pg_id to the live pg_id), so identity columns are fine.
    CREATE TEMP TABLE _psg_build (
        pg_id               bigint GENERATED ALWAYS AS IDENTITY,
        pg_genox_zdb_id     text,
        pg_fig_zdb_id       text,
        pg_start_stg_zdb_id text,
        pg_end_stg_zdb_id   text
    ) ON COMMIT DROP;

    CREATE TEMP TABLE _pog_build (
        psg_pg_id             bigint,
        psg_mrkr_zdb_id       text,
        psg_mrkr_abbrev       text,
        psg_mrkr_relation     text,
        psg_e1a_zdb_id        text,
        psg_e1a_name          text,
        psg_e1_relation_name  text,
        psg_e1b_zdb_id        text,
        psg_e1b_name          text,
        psg_e2a_zdb_id        text,
        psg_e2a_name          text,
        psg_e2_relation_name  text,
        psg_e2b_zdb_id        text,
        psg_e2b_name          text,
        psg_tag               text,
        psg_quality_zdb_id    text,
        psg_quality_name      text,
        psg_short_name        text,
        psg_pre_eap_phenotype boolean DEFAULT false
    ) ON COMMIT DROP;

    CREATE TEMP TABLE _pgcm_build (
        pgcm_pg_id     bigint,
        pgcm_source_id text,
        pgcm_id_type   text
    ) ON COMMIT DROP;

    CREATE TEMP TABLE _pheno_sources (genox_id text,
                                      fig_id text,
                                      start_id text,
                                      end_id text) ON COMMIT DROP;

    INSERT INTO _pheno_sources (genox_id, fig_id, start_id, end_id)
    select xpatex_genox_zdb_id as genox_id, efs_fig_zdb_id as fig_id, efs_start_stg_zdb_id as start_id, efs_end_stg_zdb_id as end_id
      from expression_experiment2, expression_figure_stage
      where xpatex_zdb_id = efs_xpatex_zdb_id
      and exists (select 'x' from expression_phenotype_term, expression_result2
                  where xpatres_efs_id = efs_pk_id
                  and xpatres_pk_id = ept_xpatres_id)
    union
    select phenox_genox_zdb_id, phenox_fig_zdb_id, phenox_start_Stg_zdb_id, phenox_end_stg_zdb_id
      from phenotype_experiment;

    insert into _psg_build (pg_genox_zdb_id, pg_fig_zdb_id, pg_start_stg_zdb_id, pg_end_stg_zdb_id)
    select distinct genox_id, fig_id, start_id, end_id
      from _pheno_sources;
    ANALYZE _psg_build;

    insert into _pog_build (psg_pg_id, psg_mrkr_Zdb_id, psg_mrkr_Relation, psg_e1a_zdb_id, psg_e1_relation_name,
                                                      psg_e1b_zdb_id, psg_e2a_zdb_id, psg_e2_relation_name,
                                                      psg_e2b_zdb_id, psg_tag, psg_quality_zdb_id, psg_pre_eap_phenotype)
      select distinct pg_id, xpatex_gene_zdb_id, 'expression', xpatres_superterm_zdb_id, ept_relational_term, xpatres_subterm_zdb_id, '', '', '', ept_tag, ept_quality_term_zdb_id, false
        from expression_experiment2, expression_figure_stage, expression_result2, expression_phenotype_term, _psg_build
        where xpatex_zdb_id = efs_xpatex_zdb_id
        and efs_pk_id = xpatres_efs_id
        and ept_xpatres_id = xpatres_pk_id
        and pg_genox_zdb_id = xpatex_genox_Zdb_id
        and pg_fig_zdb_id = efs_fig_Zdb_id
        and pg_start_Stg_zdb_id = efs_start_Stg_zdb_id
        and pg_end_stg_zdb_id = efs_end_stg_Zdb_id
        and xpatex_gene_zdb_id is not null;

    insert into _pog_build (psg_pg_id, psg_mrkr_Zdb_id,  psg_mrkr_Relation,psg_e1a_zdb_id, psg_e1_relation_name,
                                                      psg_e1b_zdb_id, psg_e2a_zdb_id, psg_e2_relation_name,
                                                      psg_e2b_zdb_id, psg_tag, psg_quality_zdb_id, psg_pre_eap_phenotype)
      select distinct pg_id, xpatex_atb_zdb_id, 'labeling', xpatres_superterm_zdb_id, ept_relational_term, xpatres_subterm_zdb_id, '', '', '', ept_tag, ept_quality_term_zdb_id, false
        from expression_experiment2, expression_figure_stage, expression_result2, expression_phenotype_term, _psg_build
        where xpatex_zdb_id = efs_xpatex_zdb_id
        and efs_pk_id = xpatres_efs_id
        and ept_xpatres_id = xpatres_pk_id
        and pg_genox_zdb_id = xpatex_genox_Zdb_id
        and pg_fig_zdb_id = efs_fig_Zdb_id
        and pg_start_Stg_zdb_id = efs_start_Stg_zdb_id
        and pg_end_stg_zdb_id = efs_end_stg_Zdb_id
        and xpatex_gene_zdb_id is null;

    insert into _pog_build (psg_pg_id,  psg_e1a_zdb_id, psg_e1_relation_name,
                                                      psg_e1b_zdb_id, psg_e2a_zdb_id, psg_e2_relation_name,
                                                      psg_e2b_zdb_id, psg_tag, psg_quality_zdb_id, psg_pre_eap_phenotype)
      select distinct pg_id, phenos_entity_1_superterm_zdb_id, 'part of', phenos_entity_1_subterm_Zdb_id,
             phenos_entity_2_superterm_zdb_id, 'part of', phenos_entity_2_subterm_Zdb_id,
             phenos_tag, phenos_quality_zdb_id, case when phenox_created_date < '2016-02-15 00:00:00'::date then true else false end
        from phenotype_experiment, phenotype_statement, _psg_build
        where phenox_genox_Zdb_id = pg_genox_Zdb_id
        and phenox_fig_Zdb_id =pg_fig_zdb_id
        and phenox_start_Stg_zdb_id =pg_start_Stg_zdb_id
        and phenox_end_Stg_zdb_id = pg_end_stg_zdb_id
        and phenos_phenox_pk_id = phenox_pk_id;

    update _pog_build
      set psg_mrkr_abbrev = (
        select case mrkr_type
          when 'GENE' then '<i>'||mrkr_abbrev||'</i>'
          else mrkr_abbrev
        end
        from marker
        where psg_mrkr_zdb_id = mrkr_zdb_id
      );

    update _pog_build
      set psg_e1a_name = (select term_name from term where psg_e1a_zdb_id = term_zdb_id);

    update _pog_build
      set psg_e1b_name = (select term_name from term where psg_e1b_zdb_id = term_zdb_id);

    update _pog_build
      set psg_e2a_name = (select term_name from term where psg_e2a_zdb_id = term_zdb_id);

    update _pog_build
      set psg_e2b_name = (select term_name from term where psg_e2b_zdb_id = term_zdb_id);

    update _pog_build
      set psg_quality_name = (select term_name from term where psg_quality_zdb_id = term_zdb_id);

    update _pog_build
      set psg_e1a_zdb_id = null
      where psg_e1a_Zdb_id = '';

    update _pog_build
      set psg_e1b_zdb_id = null
      where psg_e1b_Zdb_id = '';

    update _pog_build
      set psg_e2a_zdb_id = null
      where psg_e2a_Zdb_id = '';

    update _pog_build
      set psg_e2b_zdb_id = null
      where psg_e2b_Zdb_id = '';

    update _pog_build
      set psg_e1_relation_name = 'occurs in'
      where exists (Select 'x' from term where term_zdb_id = psg_e2b_zdb_id
                    and term_ontology = 'biological_process')
      and psg_e1b_zdb_id is not null;

    update _pog_build
      set psg_e2_relation_name = 'occurs in'
      where exists (Select 'x' from term where term_zdb_id = psg_e2b_zdb_id
                    and term_ontology = 'biological_process')
      and psg_e2b_zdb_id is not null;

    update _pog_build
      set psg_short_name =  psg_e1a_name||nvl(' '||psg_e1b_name,'')||nvl(' '||psg_quality_name,'')||nvl(' '||psg_e2a_name,'')||nvl(' '||psg_e2b_name,'')||', '||psg_tag
      where psg_mrkr_zdb_id is null;

    update _pog_build
      set psg_short_name = psg_e1a_name||nvl(' '||psg_e1b_name,'')||' '||psg_mrkr_Abbrev||nvl(' '||psg_mrkr_relation,'')||nvl(' '||psg_quality_name,'')||', '||psg_tag
      where psg_mrkr_zdb_id is not null;

    insert into _pgcm_build (pgcm_pg_id, pgcm_source_id, pgcm_id_type)
      select distinct pg_id, xpatex_zdb_id, 'expression'
        from _psg_build, expression_figure_stage, expression_experiment2, expression_result2, expression_phenotype_term
        where pg_genox_zdb_id = xpatex_genox_Zdb_id
        and pg_fig_zdb_id = efs_fig_zdb_id
        and pg_start_stg_zdb_id = efs_start_stg_zdb_id
        and pg_end_stg_Zdb_id = efs_end_stg_zdb_id
        and xpatex_zdb_id = efs_xpatex_zdb_id
        and xpatres_efs_id = efs_pk_id
        and xpatres_pk_id = ept_xpatres_id;

    insert into _pgcm_build (pgcm_pg_id, pgcm_source_id, pgcm_id_type)
      select distinct pg_id, phenox_pk_id, 'phenotype'
        from _psg_build, phenotype_experiment
        where pg_genox_zdb_id = phenox_genox_zdb_id
        and pg_fig_zdb_id = phenox_fig_zdb_id
        and pg_start_stg_zdb_id = phenox_start_stg_zdb_id
        and pg_end_stg_zdb_id = phenox_end_stg_zdb_id;
END;
$$ LANGUAGE plpgsql;

-- PSG insert: brand-new natural keys (pg_id from the live default sequence).
-- Must run first so pog/pgcm can resolve their temp rows onto live pg_ids.
CREATE OR REPLACE FUNCTION regen_phenotype_mart_apply_psg_insert() RETURNS int AS $$
DECLARE n int;
BEGIN
    INSERT INTO phenotype_source_generated (pg_genox_zdb_id, pg_fig_zdb_id, pg_start_stg_zdb_id, pg_end_stg_zdb_id)
    SELECT t.pg_genox_zdb_id, t.pg_fig_zdb_id, t.pg_start_stg_zdb_id, t.pg_end_stg_zdb_id
      FROM _psg_build t
     WHERE NOT EXISTS (
       SELECT 1 FROM phenotype_source_generated l
        WHERE coalesce(l.pg_genox_zdb_id,'')    = coalesce(t.pg_genox_zdb_id,'')
          AND coalesce(l.pg_fig_zdb_id,'')      = coalesce(t.pg_fig_zdb_id,'')
          AND coalesce(l.pg_start_stg_zdb_id,'') = coalesce(t.pg_start_stg_zdb_id,'')
          AND coalesce(l.pg_end_stg_zdb_id,'')   = coalesce(t.pg_end_stg_zdb_id,''));
    GET DIAGNOSTICS n = ROW_COUNT;
    RETURN n;
END;
$$ LANGUAGE plpgsql;

-- PSG delete: gone natural keys. Must run last, after pog/pgcm children for
-- those psg rows have been deleted (FK phenotype_warehouse_foreign_key).
CREATE OR REPLACE FUNCTION regen_phenotype_mart_apply_psg_delete() RETURNS int AS $$
DECLARE n int;
BEGIN
    DELETE FROM phenotype_source_generated l
     WHERE NOT EXISTS (
       SELECT 1 FROM _psg_build t
        WHERE coalesce(t.pg_genox_zdb_id,'')    = coalesce(l.pg_genox_zdb_id,'')
          AND coalesce(t.pg_fig_zdb_id,'')      = coalesce(l.pg_fig_zdb_id,'')
          AND coalesce(t.pg_start_stg_zdb_id,'') = coalesce(l.pg_start_stg_zdb_id,'')
          AND coalesce(t.pg_end_stg_zdb_id,'')   = coalesce(l.pg_end_stg_zdb_id,''));
    GET DIAGNOSTICS n = ROW_COUNT;
    RETURN n;
END;
$$ LANGUAGE plpgsql;

-- POG apply: resolve temp rows onto live psg ids (via _psg_resolved, keyed for
-- hashable matching), then delete-gone / update-changed-names / insert-new.
-- Match key excludes the 7 denormalised name columns, so a term/marker rename is
-- an in-place update. Consumes the orchestrator's _psg_resolved mapping.
CREATE OR REPLACE FUNCTION regen_phenotype_mart_apply_pog(OUT ins int, OUT upd int, OUT del int) AS $$
BEGIN
    PERFORM regen_phenotype_mart_drop_temp('_pog_desired');
    CREATE TEMP TABLE _pog_desired ON COMMIT DROP AS
    SELECT r.live_pg_id AS psg_pg_id,
           t.psg_mrkr_zdb_id, t.psg_mrkr_abbrev, t.psg_mrkr_relation,
           t.psg_e1a_zdb_id, t.psg_e1a_name, t.psg_e1_relation_name,
           t.psg_e1b_zdb_id, t.psg_e1b_name,
           t.psg_e2a_zdb_id, t.psg_e2a_name, t.psg_e2_relation_name,
           t.psg_e2b_zdb_id, t.psg_e2b_name,
           t.psg_tag, t.psg_quality_zdb_id, t.psg_quality_name,
           t.psg_short_name, t.psg_pre_eap_phenotype,
           phenotype_mart_pog_key(r.live_pg_id, t.psg_mrkr_zdb_id, t.psg_mrkr_relation,
                 t.psg_e1a_zdb_id, t.psg_e1_relation_name, t.psg_e1b_zdb_id,
                 t.psg_e2a_zdb_id, t.psg_e2_relation_name, t.psg_e2b_zdb_id,
                 t.psg_tag, t.psg_quality_zdb_id, t.psg_pre_eap_phenotype) AS k
      FROM _pog_build t
      JOIN _psg_resolved r ON r.temp_pg_id = t.psg_pg_id;
    CREATE INDEX ON _pog_desired (k);

    PERFORM regen_phenotype_mart_drop_temp('_pog_live');
    CREATE TEMP TABLE _pog_live ON COMMIT DROP AS
    SELECT psg_id,
           phenotype_mart_pog_key(psg_pg_id, psg_mrkr_zdb_id, psg_mrkr_relation,
                 psg_e1a_zdb_id, psg_e1_relation_name, psg_e1b_zdb_id,
                 psg_e2a_zdb_id, psg_e2_relation_name, psg_e2b_zdb_id,
                 psg_tag, psg_quality_zdb_id, psg_pre_eap_phenotype) AS k
      FROM phenotype_observation_generated;
    CREATE INDEX ON _pog_live (k);

    DELETE FROM phenotype_observation_generated l
     USING _pog_live lk
     WHERE l.psg_id = lk.psg_id
       AND NOT EXISTS (SELECT 1 FROM _pog_desired d WHERE d.k = lk.k);
    GET DIAGNOSTICS del = ROW_COUNT;

    UPDATE phenotype_observation_generated l
       SET psg_mrkr_abbrev  = d.psg_mrkr_abbrev,
           psg_e1a_name     = d.psg_e1a_name,
           psg_e1b_name     = d.psg_e1b_name,
           psg_e2a_name     = d.psg_e2a_name,
           psg_e2b_name     = d.psg_e2b_name,
           psg_quality_name = d.psg_quality_name,
           psg_short_name   = d.psg_short_name
      FROM _pog_live lk
      JOIN _pog_desired d ON d.k = lk.k
     WHERE l.psg_id = lk.psg_id
       AND ( l.psg_mrkr_abbrev  IS DISTINCT FROM d.psg_mrkr_abbrev
          OR l.psg_e1a_name     IS DISTINCT FROM d.psg_e1a_name
          OR l.psg_e1b_name     IS DISTINCT FROM d.psg_e1b_name
          OR l.psg_e2a_name     IS DISTINCT FROM d.psg_e2a_name
          OR l.psg_e2b_name     IS DISTINCT FROM d.psg_e2b_name
          OR l.psg_quality_name IS DISTINCT FROM d.psg_quality_name
          OR l.psg_short_name   IS DISTINCT FROM d.psg_short_name );
    GET DIAGNOSTICS upd = ROW_COUNT;

    INSERT INTO phenotype_observation_generated
       (psg_pg_id, psg_mrkr_zdb_id, psg_mrkr_abbrev, psg_mrkr_relation,
        psg_e1a_zdb_id, psg_e1a_name, psg_e1_relation_name, psg_e1b_zdb_id, psg_e1b_name,
        psg_e2a_zdb_id, psg_e2a_name, psg_e2_relation_name, psg_e2b_zdb_id, psg_e2b_name,
        psg_tag, psg_quality_zdb_id, psg_quality_name, psg_short_name, psg_pre_eap_phenotype)
    SELECT d.psg_pg_id, d.psg_mrkr_zdb_id, d.psg_mrkr_abbrev, d.psg_mrkr_relation,
           d.psg_e1a_zdb_id, d.psg_e1a_name, d.psg_e1_relation_name, d.psg_e1b_zdb_id, d.psg_e1b_name,
           d.psg_e2a_zdb_id, d.psg_e2a_name, d.psg_e2_relation_name, d.psg_e2b_zdb_id, d.psg_e2b_name,
           d.psg_tag, d.psg_quality_zdb_id, d.psg_quality_name, d.psg_short_name, d.psg_pre_eap_phenotype
      FROM _pog_desired d
     WHERE NOT EXISTS (SELECT 1 FROM _pog_live lk WHERE lk.k = d.k);
    GET DIAGNOSTICS ins = ROW_COUNT;
END;
$$ LANGUAGE plpgsql;

-- PGCM apply: resolve onto live psg ids (via _psg_resolved), then delete-gone /
-- insert-new. Every column is part of the key, so there is no update payload.
-- Consumes the orchestrator's _psg_resolved mapping.
CREATE OR REPLACE FUNCTION regen_phenotype_mart_apply_pgcm(OUT ins int, OUT del int) AS $$
BEGIN
    PERFORM regen_phenotype_mart_drop_temp('_pgcm_desired');
    CREATE TEMP TABLE _pgcm_desired ON COMMIT DROP AS
    SELECT r.live_pg_id AS pgcm_pg_id, t.pgcm_source_id, t.pgcm_id_type,
           concat_ws('|', r.live_pg_id::text, coalesce(t.pgcm_source_id,''), coalesce(t.pgcm_id_type,'')) AS k
      FROM _pgcm_build t
      JOIN _psg_resolved r ON r.temp_pg_id = t.pgcm_pg_id;
    CREATE INDEX ON _pgcm_desired (k);

    PERFORM regen_phenotype_mart_drop_temp('_pgcm_live');
    CREATE TEMP TABLE _pgcm_live ON COMMIT DROP AS
    SELECT ctid AS row_ctid,
           concat_ws('|', pgcm_pg_id::text, coalesce(pgcm_source_id,''), coalesce(pgcm_id_type,'')) AS k
      FROM phenotype_generated_curated_mapping;
    CREATE INDEX ON _pgcm_live (k);

    DELETE FROM phenotype_generated_curated_mapping l
     USING _pgcm_live lk
     WHERE l.ctid = lk.row_ctid
       AND NOT EXISTS (SELECT 1 FROM _pgcm_desired d WHERE d.k = lk.k);
    GET DIAGNOSTICS del = ROW_COUNT;

    INSERT INTO phenotype_generated_curated_mapping (pgcm_pg_id, pgcm_source_id, pgcm_id_type)
    SELECT d.pgcm_pg_id, d.pgcm_source_id, d.pgcm_id_type
      FROM _pgcm_desired d
     WHERE NOT EXISTS (SELECT 1 FROM _pgcm_live lk WHERE lk.k = d.k);
    GET DIAGNOSTICS ins = ROW_COUNT;
END;
$$ LANGUAGE plpgsql;

-- Orchestrator: owns the transaction, the build -> guard -> apply sequence, the
-- FK-safe ordering, and the summary NOTICE (which regenPhenotypeMart.sh tees to
-- the Jenkins console). The signature must stay parameterless: a defaulted
-- parameter would create a second overload and make the plain call ambiguous.
CREATE OR REPLACE FUNCTION regen_phenotype_mart() RETURNS void AS $$
DECLARE
    psg_ins int; psg_del int;
    pog_ins int; pog_upd int; pog_del int;
    pgcm_ins int; pgcm_del int;
    n_psg bigint; n_pog bigint; n_pgcm bigint;
BEGIN
    PERFORM regen_phenotype_mart_build();

    -- The apply deletes every live row that is not in the build, so an empty
    -- build (e.g. a source table emptied by a restore or a broken join) would wipe
    -- the mart. Refuse, which rolls back the call and leaves the live tables as is.
    SELECT count(*) INTO n_psg FROM _psg_build;
    SELECT count(*) INTO n_pog FROM _pog_build;
    SELECT count(*) INTO n_pgcm FROM _pgcm_build;
    IF n_psg = 0 THEN
        RAISE EXCEPTION 'phenotype mart build is empty (phenotype_source_generated: 0 rows); refusing to apply it';
    ELSIF n_pog = 0 THEN
        RAISE EXCEPTION 'phenotype mart build is empty (phenotype_observation_generated: 0 rows); refusing to apply it';
    ELSIF n_pgcm = 0 THEN
        RAISE EXCEPTION 'phenotype mart build is empty (phenotype_generated_curated_mapping: 0 rows); refusing to apply it';
    END IF;

    -- Set and cleared inside this one transaction, so no other session can see it
    -- as on (this was already the case when the apply was its own transaction).
    UPDATE zdb_flag SET (zflag_is_on, zflag_last_modified) = ('t', now())
     WHERE zflag_name = 'regen_phenotypemart';

    -- Parent inserts first, then children, then parent deletes last.
    psg_ins := regen_phenotype_mart_apply_psg_insert();

    -- Resolve every build psg id to its live pg_id, once. Built after the insert
    -- so live holds all build natural keys -> the join is total (no pog/pgcm rows
    -- dropped) and 1:1 (both sides have unique natural keys). pog/pgcm consume it.
    PERFORM regen_phenotype_mart_drop_temp('_psg_resolved');
    CREATE TEMP TABLE _psg_resolved ON COMMIT DROP AS
    SELECT tpsg.pg_id AS temp_pg_id, lpsg.pg_id AS live_pg_id
      FROM _psg_build tpsg
      JOIN phenotype_source_generated lpsg
        ON coalesce(lpsg.pg_genox_zdb_id,'')    = coalesce(tpsg.pg_genox_zdb_id,'')
       AND coalesce(lpsg.pg_fig_zdb_id,'')      = coalesce(tpsg.pg_fig_zdb_id,'')
       AND coalesce(lpsg.pg_start_stg_zdb_id,'') = coalesce(tpsg.pg_start_stg_zdb_id,'')
       AND coalesce(lpsg.pg_end_stg_zdb_id,'')   = coalesce(tpsg.pg_end_stg_zdb_id,'');
    CREATE INDEX ON _psg_resolved (temp_pg_id);

    SELECT ins, upd, del INTO pog_ins, pog_upd, pog_del FROM regen_phenotype_mart_apply_pog();
    SELECT ins, del INTO pgcm_ins, pgcm_del FROM regen_phenotype_mart_apply_pgcm();
    psg_del := regen_phenotype_mart_apply_psg_delete();

    UPDATE zdb_flag SET (zflag_is_on, zflag_last_modified) = ('f', now())
     WHERE zflag_name = 'regen_phenotypemart';

    UPDATE warehouse_run_tracking SET wrt_last_loaded_date = now()
     WHERE wrt_mart_name = 'phenotype mart';

    RAISE NOTICE 'phenotype mart built: psg %, pog %, pgcm % rows', n_psg, n_pog, n_pgcm;
    RAISE NOTICE 'phenotype mart applied: psg +% -%, pog +% ~% -%, pgcm +% -%',
        psg_ins, psg_del, pog_ins, pog_upd, pog_del, pgcm_ins, pgcm_del;
END;
$$ LANGUAGE plpgsql;
