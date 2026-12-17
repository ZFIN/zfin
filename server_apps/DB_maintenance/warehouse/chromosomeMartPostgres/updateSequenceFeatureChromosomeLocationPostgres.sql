-- ============================================================================
-- Regenerate-Chromosome-Mart_d — runs downstream of Refresh-GBrowse-Tracks_d.
-- ============================================================================
-- The downstream-trigger wiring is in
-- server_apps/jenkins/jobs/Refresh-GBrowse-Tracks_d/config.xml
-- (hudson.tasks.BuildTrigger). The refresh job runs
-- server_apps/data_transfer/Ensembl/updateSequenceFeatureChromosomeLocation.sql,
-- which DELETE+INSERTs the bulk of UCSC, Ensembl, Zfin, and DirectSubmission
-- rows in sequence_feature_chromosome_location_generated. By the time this
-- script starts, the table is already in its post-refresh state, so this
-- script's only remaining work is the pieces the refresh path doesn't cover:
--
--   §E. ENSDARG-fallback EnsemblStartEndLoader rows for genes whose ENSDARG
--       accession has no ENSDART transcript link, kept in line
--       with the current data (stale ones are deleted, missing ones inserted).
--   §H. zmp gbrowse-track tag (kept belt-and-suspenders for both ZMP pubs;
--       the refresh handles ZDB-PUB-130425-4 — re-tagging it here is a no-op
--       in steady state but acts as a fallback if refresh §H ever skips).
--
-- Section markers §A–§K below correspond to the same-named sections in the
-- refresh script. Sections marked "REDUNDANT — handled by refresh" are
-- commented out here; a follow-up PR will fully delete them.
-- ============================================================================

begin work;

-- ----------------------------------------------------------------------------
-- §A. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §A
--     Bulk DELETE of the five sources we'd otherwise own here.
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §B. ACTIVE — build tmp_gff_start_end / tmp_gene from gff3 + ensdar_mapping.
--     Only tmp_gene.accnum1 is used downstream (by §E's "not in" filter); the
--     start / ender columns and the full structure here mirror refresh §B and
--     would be needed if any of §C / §D / §F were re-activated in this file.
-- ----------------------------------------------------------------------------
create temp table tmp_gff_start_end (accnum varchar(50),chrom varchar(20), gene varchar(50),
       start int,
       ender int
) ;

CREATE INDEX tmp_gff_start_end_acc ON tmp_gff_start_end (accnum);
CREATE INDEX tmp_gff_start_end_chrom ON tmp_gff_start_end (chrom);
CREATE INDEX tmp_gff_start_end_gene ON tmp_gff_start_end (gene);

insert into tmp_gff_start_end (accnum,chrom, gene)
select distinct gff_parent, gff_seqname, ensm_ensdarg_id
 from gff3, ensdar_mapping
 where gff_parent like 'ENSDART%'
and gff_parent = ensm_ensdart_id;

update tmp_gff_start_end
  set start = (select min(gff_start)
      	      	      from gff3
		      where gff_parent = accnum
		      and gff_seqname = chrom);

update tmp_gff_start_end
  set ender = (select max(gff_end)
      	      	      from gff3
		      where gff_parent = accnum
		      and gff_seqname = chrom);

select count(*) from tmp_gff_start_end
 where ender is null;

create index gene_index on tmp_gff_start_end (gene)
;
create index accnum_index on tmp_gff_start_end (accnum)
;
create temp table tmp_gene (accnum1 varchar(50) , chrom1 varchar(20), start int, ender int)
;

insert into tmp_gene (accnum1, chrom1)
 select distinct gene, chrom
  from tmp_gff_start_end;


create index gene2_index on tmp_gene (accnum1)
;
update tmp_gene
 set start = (select min(start)
      	      	      from tmp_gff_start_end
		      where  gene = accnum1 
		      and chrom = chrom1);


update tmp_gene
 set ender = (select max(ender)
      	      	      from tmp_gff_start_end
		      where  gene = accnum1 
		      and chrom = chrom1);

select count(*) from tmp_gene
 where start is null;

select count(*) from tmp_gene
 where ender is null;

-- ----------------------------------------------------------------------------
-- §C. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §C
--     UCSC: build tmp_ucsc / tmp_ucsc_all and INSERT 'UCSCStartEndLoader' rows.
--     The UCSC INSERT here was already disabled before this branch
--     (commit 1c246db2, ZFIN-9989) because the refresh path was the canonical
--     writer. The pruneUcscLinks.sh post-step in regenChromosomeMart.sh removes
--     any UCSC rows whose accession isn't in UCSC's danRer11 refGene track.
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §D. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §D
--     EnsemblStartEndLoader main path: insert one row per gene/chromosome
--     using start/ender from §B.
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §E. ACTIVE — ENSDARG-fallback EnsemblStartEndLoader rows.
--     Warehouse-unique; no equivalent in refresh.sql. Introduced by ZFIN-9989
--     (PR #1619) for genes whose ENSDARG accession has no ENSDART transcript
--     link (so refresh §D's ENSDART path produces nothing for them).
--
--     ZFIN-10368: the fallback rows are kept in line with the query below, not just added to. The
--     wanted set goes into tmp_sfclg_fallback_desired; fallback rows (evidence code ZDB-TERM-170419-250)
--     that are no longer wanted are deleted, wanted ones that are missing are inserted, the rest keep
--     their sfclg_pk_id and sfclg_date_created. A row stops being wanted when its gene gets an ENSDART
--     transcript (refresh §D then writes the main-path row, which has no evidence code), when the
--     ENSDARG db_link goes, or when its gff3 coordinates change. Before this, refresh §A deleted every
--     Ensembl row daily and this section re-added the fallback set; refresh §M now leaves the
--     evidence-coded rows alone, so this section has to remove the stale ones.
--     A fallback row is not wanted where the main path already has a row for the same gene, accession
--     and location (an Ensembl row without evidence code): refresh and this script find ENSDART
--     transcripts through different mapping tables, so the two can disagree.
--     Fallback rows on the AB / U / 0 chromosomes are not wanted either. Refresh §K drops every Ensembl
--     row on them, so adding them here only made them come and go every day.
--
--     (Background: uk_sfclg_unique_location + ON CONFLICT does not help here, because that
--     constraint covers sfclg_assembly and sfclg_location_subsource, both NULL in fallback rows;
--     PostgreSQL treats NULLs in unique indexes as distinct, so it does not fire on rerun.)
-- ----------------------------------------------------------------------------
create temp table tmp_sfclg_fallback_desired as
select distinct dblink_linked_recid as data_zdb_id,
       gff_seqname as chromosome,
       gff_start as start_pos,
       gff_end as end_pos,
       dblink_acc_num as acc_num,
       fdb_db_pk_id as fdb_db_id
  from db_link, foreign_db, foreign_db_contains, gff3
  where dblink_fdbcont_zdb_id = fdbcont_zdb_id
  and dblink_acc_num = gff_id
  and fdb_db_pk_id = fdbcont_fdb_db_id
  and dblink_acc_num like 'ENSDARG%'
  and gff_feature = 'gene'
  -- Only include genes not already processed by the ENSDART logic in refresh §D
  and not exists (
    select 1
    from db_link l2, tmp_gene, foreign_db_contains f2
    where l2.dblink_linked_recid = db_link.dblink_linked_recid
    and l2.dblink_fdbcont_zdb_id = f2.fdbcont_zdb_id
    and l2.dblink_acc_num = accnum1
  )
  -- don't include fdb_db_display_name = 'ExpressionAtlas'
  and fdb_db_pk_id != 91
  -- refresh §K drops Ensembl rows on these chromosomes
  and gff_seqname not in ('AB', 'U', '0')
  -- the main path (refresh §D) already has this location
  and not exists (
    select 1 from sequence_feature_chromosome_location_generated main_row
     where main_row.sfclg_data_zdb_id = dblink_linked_recid
       and main_row.sfclg_location_source = 'EnsemblStartEndLoader'
       and main_row.sfclg_evidence_code is null
       and main_row.sfclg_acc_num = dblink_acc_num
       and main_row.sfclg_chromosome = gff_seqname
       and main_row.sfclg_start = gff_start
       and main_row.sfclg_end = gff_end
  );

do $$
declare
  n_desired bigint;
  n_deleted bigint;
  n_inserted bigint;
begin
  select count(*) into n_desired from tmp_sfclg_fallback_desired;

  delete from sequence_feature_chromosome_location_generated s
   where s.sfclg_location_source = 'EnsemblStartEndLoader'
     and s.sfclg_evidence_code = 'ZDB-TERM-170419-250'
     and not exists (
       select 1 from tmp_sfclg_fallback_desired d
        where d.data_zdb_id = s.sfclg_data_zdb_id
          and d.chromosome = s.sfclg_chromosome
          and d.start_pos = s.sfclg_start
          and d.end_pos = s.sfclg_end
          and d.acc_num = s.sfclg_acc_num
          and d.fdb_db_id = s.sfclg_fdb_db_id
     );
  get diagnostics n_deleted = row_count;

  insert into sequence_feature_chromosome_location_generated (sfclg_data_Zdb_id,
         	    			       sfclg_chromosome,
  				       sfclg_start,
  				       sfclg_end,
  				       sfclg_acc_num,
  				       sfclg_location_source,
  				       sfclg_fdb_db_id,sfclg_evidence_code)
  select d.data_zdb_id, d.chromosome, d.start_pos, d.end_pos, d.acc_num,
         'EnsemblStartEndLoader', d.fdb_db_id, 'ZDB-TERM-170419-250'
    from tmp_sfclg_fallback_desired d
   where not exists (
     select 1 from sequence_feature_chromosome_location_generated s
      where s.sfclg_location_source = 'EnsemblStartEndLoader'
        and s.sfclg_evidence_code = 'ZDB-TERM-170419-250'
        and s.sfclg_data_zdb_id = d.data_zdb_id
        and s.sfclg_chromosome = d.chromosome
        and s.sfclg_start = d.start_pos
        and s.sfclg_end = d.end_pos
        and s.sfclg_acc_num = d.acc_num
        and s.sfclg_fdb_db_id = d.fdb_db_id
   );
  get diagnostics n_inserted = row_count;

  raise notice 'ZFIN-10368: sfclg ENSDARG fallback desired=% deleted=% inserted=%', n_desired, n_deleted, n_inserted;
end
$$;

-- ----------------------------------------------------------------------------
-- §F. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §F
--     ZfinGbrowseStartEndLoader from tmp_gene joined with zfin_ensembl_gene.
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §G. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §G
--     DirectSubmission re-import from sequence_feature_chromosome_location.
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §H. ACTIVE — zmp gbrowse-track tag.
--     Refresh §H tags ZDB-PUB-130425-4. We re-tag both ZMP pubs here as
--     belt-and-suspenders: re-tagging ZDB-PUB-130425-4 is a no-op in steady
--     state, but acts as a fallback if refresh §H ever silently skips, and
--     ZDB-PUB-250905-18 is genuinely warehouse-unique work.
-- ----------------------------------------------------------------------------
update sequence_feature_chromosome_location_generated
set sfclg_gbrowse_track = 'zmp'
where sfclg_pub_zdb_id in ('ZDB-PUB-130425-4', 'ZDB-PUB-250905-18');

-- ----------------------------------------------------------------------------
-- §I. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §I
--     BurgessLin Zv9 insertion features.
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §J. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §J
--     KnockdownReagentLoader (ZFIN_knockdown_reagent + GRCz12tu variant in
--     refresh; only the non-GRCz12tu variant was here historically).
-- ----------------------------------------------------------------------------

-- ----------------------------------------------------------------------------
-- §K. REDUNDANCY REMOVED — handled by Refresh-GBrowse-Tracks_d §K
--     Cleanup deletes for AB / U / 0 chromosomes across the source set.
-- ----------------------------------------------------------------------------

commit work;
-- commit or rollback is appended externally
--rollback work;commit work;
