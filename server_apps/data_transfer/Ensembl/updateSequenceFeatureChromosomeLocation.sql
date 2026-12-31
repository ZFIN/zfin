-- ============================================================================
-- Refresh-GBrowse-Tracks_d — daily refresh of generated location rows.
-- ============================================================================
-- Invoked by load_knockdown_reagents.sh (in the parent
-- server_apps/data_transfer/Downloads/GFF3/knockdown_reagents/ directory),
-- which is the script the Refresh-GBrowse-Tracks_d Jenkins job runs.
--
-- This file is the canonical writer for UCSC, Ensembl, Zfin, and
-- DirectSubmission rows in sequence_feature_chromosome_location_generated.
-- The warehouse-side script
-- (server_apps/DB_maintenance/warehouse/chromosomeMartPostgres/
-- updateSequenceFeatureChromosomeLocationPostgres.sql) runs downstream of
-- this job and adds two extra pieces (ENSDARG-fallback Ensembl rows + zmp
-- track tag for an additional ZMP pub).
--
-- Section markers §A–§L below correspond to the same-named sections in the
-- warehouse script. Sections marked there as "REDUNDANT — handled by
-- refresh §X" point back here.
-- ============================================================================

begin work;

-- §A. Bulk DELETE of the five sources this script owns. -----------------------
delete from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'ZfinGbrowseStartEndLoader';

delete from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'ZfinGbrowseZv9StartEndLoader';

delete from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'DirectSubmission';

delete from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'EnsemblStartEndLoader';

delete from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'UCSCStartEndLoader';

-- ZFIN-10501. §G now emits 'ZFIN' instead of 'DirectSubmission' for the lifted
-- GRCz11 -> GRCz12tu locations, so those rows need deleting here too or the
-- next run's re-insert collides with uk_sfclg_unique_location, which includes
-- sfclg_location_source.
--
-- Restricted to rows §G owns. 'ZFIN' is also written by the gene-side loaders
-- (22,704 rows, all genes and gene-like records) and this script must not
-- touch those; selecting via sequence_feature_chromosome_location keeps the
-- delete to feature locations, which are ZDB-ALT, NCCR and ENHANCER ids
-- rather than any one prefix.
delete from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'ZFIN'
   and sfclg_data_zdb_id in (select sfcl_feature_zdb_id
                               from sequence_feature_chromosome_location);


-- §B. Build tmp_gff_start_end / tmp_gene from gff3 + ensdart_name_mapping. ---
-- Keys off gff_id (= ENSDART transcript ID), then derives transcript spans
-- via a self-join on gff_name. See the warehouse script's §B for an
-- alternative implementation keyed on gff_parent + ensdar_mapping.
create temp table
  tmp_gff_start_end (accnum varchar(50),chrom varchar(20), gene varchar(50),
       start int,
       endVal int
); 


insert into tmp_gff_start_end (accnum,chrom, gene)
select distinct gff_name, gff_seqname, enm_ensdarg_id
 from gff3, ensdart_name_mapping
 where gff_id like 'ENSDART%'
and gff_id = enm_ensdart_stable_id;

update tmp_gff_start_end
  set start = (select min(gff_start)
      	      	      from gff3
		      where gff_name = accnum
		      and gff_seqname = chrom);

update tmp_gff_start_end

  set endVal = (select max(gff_end)
      	      	      from gff3
		      where gff_name = accnum
		      and gff_seqname = chrom);

select count(*) from tmp_gff_start_end
 where endVal is null;

create index gene_index on tmp_gff_start_end (gene);

create index accnum_index on tmp_gff_start_end (accnum);


create temp table tmp_gene (accnum1 varchar(50) , chrom1 varchar(20), start int, endVal int);

insert into tmp_gene (accnum1, chrom1)
 select distinct gene, chrom
  from tmp_gff_start_end;


create index gene2_index on tmp_gene (accnum1);


update tmp_gene
 set start = (select min(start)
      	      	      from tmp_gff_start_end
		      where  gene = accnum1 
		      and chrom = chrom1);


update tmp_gene
 set endVal = (select max(endVal)
      	      	      from tmp_gff_start_end
		      where  gene = accnum1 
		      and chrom = chrom1);



-- §C. UCSC: one 'UCSCStartEndLoader' row per gene at its GRCz12tu NCBI location.
-- ZFIN-9812: the UCSC link goes to UCSC's GRCz12tu assembly hub (GenArk,
-- GCF_049306965.1) by position, see GenomeLocation.getUrl(). Linking by RefSeq
-- accession stops on a "select a position" page there, because an NM accession
-- matches three RefSeq tracks of the hub. Positions never 404, so there is no
-- allowlist prune any more.
-- The NCBILoader rows come from the NCBI gene load; this script does not touch
-- them (see §A). Their sfclg_acc_num is the NCBI Gene ID.
insert into sequence_feature_chromosome_location_generated (sfclg_data_zdb_id,
                                                            sfclg_chromosome,
                                                            sfclg_start,
                                                            sfclg_end,
                                                            sfclg_acc_num,
                                                            sfclg_location_source,
                                                            sfclg_location_subsource,
                                                            sfclg_assembly)
select distinct sfclg_data_zdb_id,
       sfclg_chromosome,
       sfclg_start,
       sfclg_end,
       sfclg_acc_num,
       'UCSCStartEndLoader',
       'UCSCStartEndLoader',
       sfclg_assembly
  from sequence_feature_chromosome_location_generated
 where sfclg_location_source = 'NCBILoader'
   and sfclg_assembly = 'GRCz12tu'
   and sfclg_start is not null
   and sfclg_end is not null
on conflict do nothing;



-- §D. EnsemblStartEndLoader main path: one row per gene/chromosome from §B. --
INSERT INTO sequence_feature_chromosome_location_generated
(sfclg_data_zdb_id,
 sfclg_chromosome,
 sfclg_start,
 sfclg_end,
 sfclg_acc_num,
 sfclg_location_source,
 sfclg_fdb_db_id)
  SELECT DISTINCT dblink_linked_recid,
    chrom1,
    start,
    endval,
    accnum1,
    'EnsemblStartEndLoader',
    fdb_db_pk_id
  FROM   db_link,
    tmp_gene,
    foreign_db,
    foreign_db_contains
  WHERE  dblink_fdbcont_zdb_id = fdbcont_zdb_id
         AND dblink_acc_num = accnum1
         AND fdb_db_pk_id = fdbcont_fdb_db_id
         AND fdbcont_zdb_id !='ZDB-FDBCONT-200123-1'
         AND start IS NOT NULL
         AND endval IS NOT NULL;

-- §E lives only in the warehouse script (ENSDARG fallback for genes without
-- ENSDART transcripts). No equivalent here.

-- §F. ZfinGbrowseStartEndLoader from tmp_gene. ------------------------------
INSERT INTO sequence_feature_chromosome_location_generated
(sfclg_data_zdb_id,
 sfclg_chromosome,
 sfclg_start,
 sfclg_end,
 sfclg_acc_num,
 sfclg_location_source,
 sfclg_fdb_db_id)
  SELECT DISTINCT dblink_linked_recid,
    chrom1,
    start,
    endval,
    accnum1,
    'ZfinGbrowseStartEndLoader',
    fdb_db_pk_id
  FROM   db_link,
    tmp_gene,
    foreign_db,
    foreign_db_contains
  WHERE  dblink_fdbcont_zdb_id = fdbcont_zdb_id
         AND dblink_acc_num = accnum1
         AND fdb_db_pk_id = fdbcont_fdb_db_id
         AND start IS NOT NULL
         AND fdbcont_zdb_id !='ZDB-FDBCONT-200123-1'
         AND endval IS NOT NULL;

-- §G. DirectSubmission re-import from sequence_feature_chromosome_location. -
-- One location can carry more than one attribution (record_attribution), so the
-- left join fans a single location into one row per pub. The generated table's
-- uk_sfclg_unique_location key excludes the pub id, so those fan-out rows collide.
-- (Harmless while sfclg_acc_num was null -- NULLs are distinct in the unique key --
-- but a hard duplicate-key error once the accession is carried through.) DISTINCT ON
-- the unique-key columns keeps one row per location, picking the lowest pub id
-- deterministically; the authoritative attributions still live in record_attribution.
insert into sequence_feature_chromosome_location_generated (
  sfclg_chromosome, sfclg_data_zdb_id, sfclg_start, sfclg_end, sfclg_acc_num, sfclg_location_source, sfclg_location_subsource, sfclg_assembly, sfclg_pub_zdb_id)
select distinct on (sfcl_feature_zdb_id, sfcl_assembly, sfcl_chromosome_reference_accession_number, sfcl_start_position, sfcl_end_position)
       sfcl_chromosome, sfcl_feature_zdb_id, sfcl_start_position, sfcl_end_position, sfcl_chromosome_reference_accession_number,
       -- ZFIN-10501: locations we lifted from GRCz11 to GRCz12tu are ours, not
       -- a direct submission, so they are sourced 'ZFIN'. The liftover
       -- publication is what identifies them -- migration
       -- 1186/0010-ZFIN-10501 re-attributes exactly those rows to it, and it
       -- is the only attribution they carry afterwards, so the DISTINCT ON
       -- below cannot pick a different pub for them. Keying off the
       -- attribution rather than the ZDB ID date prefix keeps the one-off
       -- batch identifier out of the daily refresh, and means a future
       -- liftover attributed to the same pub is handled without touching this.
       case when recattrib_source_zdb_id = 'ZDB-PUB-261001-17'
            then 'ZFIN' else 'DirectSubmission' end, '', sfcl_assembly, recattrib_source_zdb_id
  from sequence_feature_chromosome_location
  left outer join record_attribution on recattrib_data_zdb_id = sfcl_zdb_id
 order by sfcl_feature_zdb_id, sfcl_assembly, sfcl_chromosome_reference_accession_number, sfcl_start_position, sfcl_end_position, recattrib_source_zdb_id;

-- §H. zmp gbrowse-track tag for ZDB-PUB-130425-4. The warehouse script's §H
-- re-tags both ZMP pubs (belt-and-suspenders); the additional pub
-- ZDB-PUB-250905-18 is genuinely warehouse-unique work.
update sequence_feature_chromosome_location_generated
set sfclg_gbrowse_track = 'zmp'
where sfclg_pub_zdb_id = 'ZDB-PUB-130425-4';

-- §I. BurgessLin Zv9 insertion features. ------------------------------------
insert into sequence_feature_chromosome_location_generated (sfclg_chromosome, sfclg_data_zdb_id,
  sfclg_start, sfclg_end, sfclg_location_source, sfclg_location_subsource, sfclg_assembly, sfclg_gbrowse_track)
select gff3.gff_seqname, feature.feature_zdb_id, gff3.gff_start, gff3.gff_end, 'ZfinGbrowseZv9StartEndLoader', 'BurgessLin', 'Zv9', 'insertion'
from gff3
inner join feature on (gff3.gff_id || 'Tg') = feature.feature_abbrev
where gff3.gff_source = 'BurgessLin';

-- §J. KnockdownReagentLoader (ZFIN_knockdown_reagent + GRCz12tu variant). --
insert into sequence_feature_chromosome_location_generated (sfclg_chromosome, sfclg_data_zdb_id,
  sfclg_start, sfclg_end, sfclg_location_source, sfclg_location_subsource)
select gff_seqname, gff_name, gff_start, gff_end, 'ZfinGbrowseStartEndLoader', 'KnockdownReagentLoader'
from gff3
where gff_source = 'ZFIN_knockdown_reagent';

-- The GRCz12tu file is the only gff3 source whose gff_name is inserted here as
-- a ZDB ID while containing ids that are no longer active, so this is the only
-- insert in the script that needs the guard. It failed the whole job on
--
--   violates foreign key constraint "sfclg_zdb_active_data_fk"
--   Key (sfclg_data_zdb_id)=(ZDB-CRISPR-160128-195) is not present in zdb_active_data
--
-- 1,649 of its 46,394 rows name a non-active id, against 0 of the 41,988 rows
-- in the plain ZFIN_knockdown_reagent source above -- so the GRCz12tu file was
-- generated before a round of merges and has not been regenerated since. The
-- real fix is upstream, in whatever produces E_zfin_knockdown_reagents_grcz12tu.gff3;
-- this stops one stale id aborting the entire refresh.
--
-- Skipping loses nothing. Of the 1,649, 429 were merged into a replacement that
-- is active AND already present in this same file under its new id, so those
-- rows are duplicates of work the load is doing anyway. The other 1,220 name
-- records that no longer exist in any form. Re-mapping the 429 through
-- zdb_replaced_data would therefore insert a second copy of each, which is why
-- this filters rather than remaps.
insert into sequence_feature_chromosome_location_generated (sfclg_chromosome, sfclg_data_zdb_id,
  sfclg_start, sfclg_end, sfclg_location_source, sfclg_location_subsource, sfclg_assembly)
select gff_seqname, gff_name, gff_start, gff_end, 'ZfinGbrowseStartEndLoader', 'KnockdownReagentLoader', 'GRCz12tu'
from gff3
where gff_source = 'ZFIN_knockdown_reagent_GRCz12tu'
  and exists (select 1 from zdb_active_data where zactvd_zdb_id = gff_name);


-- §K. AB / U / 0 chromosome cleanup deletes. -------------------------------
delete from sequence_feature_chromosome_location_generated
 where sfclg_chromosome in ('AB','U','0')
 and sfclg_location_source = 'UCSCStartEndLoader';

delete from sequence_feature_chromosome_location_generated
 where sfclg_chromosome in ('AB','U','0')
 and (
  sfclg_location_source = 'ZfinGbrowseStartEndLoader'
  OR sfclg_location_source = 'ZfinGbrowseZv9StartEndLoader'
);

delete from sequence_feature_chromosome_location_generated
 where sfclg_chromosome in ('AB','U','0')
 and sfclg_location_source = 'EnsemblStartEndLoader';

-- §L. GRCv10 → GRCz11 assembly migration update. ---------------------------
update sequence_feature_chromosome_location_generated
  set sfclg_assembly = 'GRCz11'
where sfclg_assembly = 'GRCv10'
and sfclg_location_source = 'ZfinGbrowseStartEndLoader';

update sequence_feature_chromosome_location_generated
  set sfclg_assembly = 'GRCz11'
where sfclg_assembly = 'GRCv10'
and sfclg_location_source = 'EnsemblStartEndLoader';


commit work;
-- commit or rollback is appended externally
--rollback work;commit work;

