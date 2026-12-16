--drop FKs.

delete from linkage_membership_search;

update zdb_flag
  set (zflag_is_on,zflag_last_modified) = ('t', now())
 where zflag_name = 'regen_chromosomemart' ;

-- ZFIN-10368: update the 'other map location' / 'General Load' rows in place. They used to be deleted
-- and re-inserted from the staging table every run, which gave each of them a new sfclg_pk_id and
-- sfclg_date_created. Now the rows the staging table wants are compared with the rows in the table on
-- every column except id and date (the uq_sfclg_unique_location key, NULLs equal): rows that are no longer
-- wanted are deleted, rows that are missing are inserted, the rest keep their id and date.
-- The old insert did not name sfclg_assembly, sfclg_pub_zdb_id, sfclg_gbrowse_track or sfclg_strand, so the
-- wanted rows carry the table's default assembly ('GRCz11') and NULL for the others; the comparison does too.
-- The two checks are NOT EXISTS anti joins on k (the md5 of the row text): a Hash Anti Join however large the
-- set is, where NOT IN is a hashed subplan only while the set fits in work_mem. k is never NULL.
create temp table tmp_sfclg_mart_desired as
 select distinct sfclg_chromosome, sfclg_data_zdb_id, sfclg_acc_num, sfclg_start, sfclg_end,
        sfclg_location_source, sfclg_location_subsource, sfclg_fdb_db_id,
        null::text as sfclg_pub_zdb_id, 'GRCz11'::text as sfclg_assembly, null::text as sfclg_gbrowse_track,
        sfclg_evidence_code, null::text as sfclg_strand
   from sequence_feature_chromosome_location_generated_staging
  where trim(sfclg_location_source) in ('other map location','General Load');

alter table tmp_sfclg_mart_desired add column k text;
update tmp_sfclg_mart_desired
   set k = md5(row(sfclg_chromosome, sfclg_data_zdb_id, sfclg_acc_num, sfclg_start, sfclg_end, sfclg_location_source,
                   sfclg_location_subsource, sfclg_fdb_db_id, sfclg_pub_zdb_id, sfclg_assembly, sfclg_gbrowse_track,
                   sfclg_evidence_code, sfclg_strand)::text);
create index tmp_sfclg_mart_desired_k on tmp_sfclg_mart_desired (k);

do $$
declare
  n_desired bigint;
  n_deleted bigint;
  n_inserted bigint;
begin
  select count(*) into n_desired from tmp_sfclg_mart_desired;

  delete from sequence_feature_chromosome_location_generated s
   where trim(s.sfclg_location_source) in ('other map location','General Load')
     and not exists (select 1 from tmp_sfclg_mart_desired d
                      where d.k = md5(row(s.sfclg_chromosome, s.sfclg_data_zdb_id, s.sfclg_acc_num, s.sfclg_start,
                                          s.sfclg_end, s.sfclg_location_source, s.sfclg_location_subsource,
                                          s.sfclg_fdb_db_id, s.sfclg_pub_zdb_id, s.sfclg_assembly,
                                          s.sfclg_gbrowse_track, s.sfclg_evidence_code, s.sfclg_strand)::text));
  get diagnostics n_deleted = row_count;

  insert into sequence_feature_chromosome_location_generated
         (sfclg_chromosome, sfclg_data_zdb_id, sfclg_acc_num, sfclg_start, sfclg_end, sfclg_location_source,
          sfclg_location_subsource, sfclg_fdb_db_id, sfclg_evidence_code)
  select d.sfclg_chromosome, d.sfclg_data_zdb_id, d.sfclg_acc_num, d.sfclg_start, d.sfclg_end,
         d.sfclg_location_source, d.sfclg_location_subsource, d.sfclg_fdb_db_id, d.sfclg_evidence_code
    from tmp_sfclg_mart_desired d
   where not exists (select 1 from sequence_feature_chromosome_location_generated s
                      where trim(s.sfclg_location_source) in ('other map location','General Load')
                        and md5(row(s.sfclg_chromosome, s.sfclg_data_zdb_id, s.sfclg_acc_num, s.sfclg_start,
                                    s.sfclg_end, s.sfclg_location_source, s.sfclg_location_subsource,
                                    s.sfclg_fdb_db_id, s.sfclg_pub_zdb_id, s.sfclg_assembly,
                                    s.sfclg_gbrowse_track, s.sfclg_evidence_code, s.sfclg_strand)::text) = d.k);
  get diagnostics n_inserted = row_count;

  raise notice 'ZFIN-10368: sfclg chromosome-mart refresh desired=% deleted=% inserted=%', n_desired, n_deleted, n_inserted;
end
$$;

insert into linkage_membership_search
  select * from linkage_membership_search_temp;

-- cleanup "temp" tables after no longer needed
delete from linkage_membership_search_temp;
delete from sequence_feature_chromosome_location_generated_staging;

update linkage_membership set lnkgm_metric = null where
lnkgm_metric is not null and lnkgm_distance is null;

update linkage_membership_search set lms_units = null where
lms_units is not null and lms_distance is null;

update zdb_flag
  set (zflag_is_on,zflag_last_modified) = ('f', now())
 where zflag_name = 'regen_chromosomemart' ;

update warehouse_run_tracking
 set wrt_last_loaded_date = now()
 where wrt_mart_name = 'chromosome mart';
