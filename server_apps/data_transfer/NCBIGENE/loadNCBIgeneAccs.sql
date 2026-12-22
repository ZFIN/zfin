-- loadNCBIgeneAccs.sql
--
-- This SQL script deletes the db_link records according to the delete list, toDelete.unl.
-- And it loads all the following kinds of db_link records according to the add list, toLoad.unl.
-- 1) NCBI Gene Ids
-- 2) RefSeq accessioons (including RefSeq RNA, RefPept, RefSeq DNA)
-- 3) GenBank accessions (including GenBank RNA, GenPept, GenBank DNA)
-- The script also attribute the manually curated GenBank accessions to 1 of the load publications, if the accession is found with the load.

begin work;

-- The publications the NCBI Gene load attributes its records to, from load_publication.
create temp table ncbi_load_pub as
select lp.lp_pub_zdb_id as pub_zdb_id, lp.lp_precedence as precedence, lp.lp_load_managed as load_managed
  from load_publication lp
  join load l on l.ld_id = lp.lp_ld_id
 where l.ld_name = 'NCBI Gene';

-- Without them every record would rank the same and every attribution would look curated, so stop here instead.
do $$
begin
    if not exists (select 1 from ncbi_load_pub where load_managed)
       or not exists (select 1 from ncbi_load_pub where precedence is not null) then
        raise exception 'load_publication is missing the NCBI Gene load publications';
    end if;
end $$;

drop table if exists tmp_pre_ncbi_gene_delete;

-- Loaded from toDelete.unl
create temporary table ncbi_gene_delete (
  delete_dblink_zdb_id    text not null
);
create temp table pre_ncbi_gene_delete (
    delete_dblink_zdb_id    text not null,
    dblink_acc_num          varchar(255)
);

create index t_id_index on ncbi_gene_delete (delete_dblink_zdb_id);

\copy pre_ncbi_gene_delete from 'toDelete.unl' (delimiter '|');
insert into ncbi_gene_delete (delete_dblink_zdb_id)
 select distinct delete_dblink_zdb_id
   from pre_ncbi_gene_delete;

-- Loaded from toPreserve.unl
create temp table ncbi_dblink_to_preserve_preload (
  prsv_dblink_zdb_id    text not null,
    -- columns included in toPreserve.unl for debugging, but we ignore them for the load:
    col1 text, col2 text, col3 text, col4 text, col5 text
);
\copy ncbi_dblink_to_preserve_preload from 'toPreserve.unl' (delimiter '|');

create temp table ncbi_dblink_to_preserve as select distinct prsv_dblink_zdb_id from ncbi_dblink_to_preserve_preload;
create index prsv_id_index on ncbi_dblink_to_preserve (prsv_dblink_zdb_id);

-- Loaded from toLoad.unl
create temporary table ncbi_gene_load (
  mapped_zdb_gene_id    text not null,
  ncbi_accession        varchar(50),
  zdb_id                text,
  sequence_length        text,      
  fdbcont_zdb_id        text not null,
  load_pub_zdb_id       text not null
);

\copy ncbi_gene_load from 'toLoad.unl' (delimiter '|');

-- Every record to load must be attributed to a publication that load_publication lists, with a precedence. The
-- ranking of duplicate matches below relies on it; a publication the table does not know would silently rank last.
do $$
declare
    unlisted text;
begin
    select string_agg(distinct l.load_pub_zdb_id, ', ')
      into unlisted
      from ncbi_gene_load l
     where not exists (select 1
                         from ncbi_load_pub p
                        where p.pub_zdb_id = l.load_pub_zdb_id
                          and p.precedence is not null);
    if unlisted is not null then
        raise exception 'toLoad.unl names publications that load_publication does not list for the NCBI Gene load: %', unlisted;
    end if;
end $$;

update ncbi_gene_load 
 set sequence_length = null
 where sequence_length = '';

alter table ncbi_gene_load 
  alter column sequence_length type integer USING sequence_length::integer;

-- ZFIN-10368: zdb_id is not allocated here any more. Links that already exist keep their id (matched below);
-- ids are allocated only for the links that are really new.

-- If there are any duplicates in the load file but with different load_pub_zdb_id, we want to keep the one with the highest priority load pub
-- Priority order is the precedence in load_publication: the RNA publication, then the Ensembl supplements (GRCz11, then GRCz12), then Vega.
--
-- Dropping the losing row, and with it its attribution, is the point rather than a side
-- effect: once a stronger strategy finds a link, it is no longer a Vega-based mapping and
-- should stop being attributed to the Vega pub. That is why a count of ZDB-PUB-130725-2
-- links means "Vega and nothing else has found this" - do not "preserve" the losing pubs
-- as extra attributions, it would silently change what that count means.
create temporary table ncbi_gene_load_dedup as
 select distinct on (mapped_zdb_gene_id, ncbi_accession) *
   from ncbi_gene_load
  order by mapped_zdb_gene_id, ncbi_accession,
           coalesce((select precedence from ncbi_load_pub where pub_zdb_id = load_pub_zdb_id), 99);
drop table ncbi_gene_load;
alter table ncbi_gene_load_dedup rename to ncbi_gene_load;


--!echo 'CHECK: how many RefSeq and GenBank accessions missing length before the load'

select count(dblink_zdb_id) as noLengthBefore
  from db_link
 where dblink_length is null
   and dblink_fdbcont_zdb_id in ('ZDB-FDBCONT-040412-38','ZDB-FDBCONT-040412-39','ZDB-FDBCONT-040527-1','ZDB-FDBCONT-040412-37','ZDB-FDBCONT-040412-42','ZDB-FDBCONT-040412-36')
   and (dblink_linked_recid like 'ZDB-GENE%' or dblink_linked_recid like '%RNAG%');

-- ▄▖▄▖▄▖▄▖▄▖▄▖▖▖▄▖  ▄ ▄▖▖ ▄▖▄▖▄▖▄▖▖ ▖▄▖
-- ▙▌▙▘▙▖▚ ▙▖▙▘▌▌▙▖  ▌▌▙▖▌ ▙▖▐ ▐ ▌▌▛▖▌▚
-- ▌ ▌▌▙▖▄▌▙▖▌▌▚▘▙▖  ▙▘▙▖▙▖▙▖▐ ▟▖▙▌▌▝▌▄▌

-- In general, we are deleting everything in toDelete.unl (ncbi_gene_delete table) and loading everything in toLoad.unl (ncbi_gene_load table).
-- However, we do want to preserve some of the accessions in toDelete.unl.
--
-- For example, if a gene has an ncbi gene id that is "not in current..." AND the ncbi gene id is in toDelete.unl,
-- then we may want to keep that gene id -- with the following conditions: if it is getting deleted, but also getting
-- replaced by something in toLoad.unl, then we should just delete it.
--
-- And if there are any ncbi gene ids that are getting deleted due to an N-to-N matching issue, those should just be
-- deleted too (even if they are in the "not in current..." list).


-- Load from notInCurrentReleaseGeneIDs.unl - contains NCBI Gene IDs that are not in current annotation release
\echo 'Loading NCBI Gene IDs that are not in current annotation release';
CREATE TEMP TABLE not_in_current_release (
     ncbi_gene_id    varchar(50) NOT NULL
);
\copy not_in_current_release from 'notInCurrentReleaseGeneIDs.unl';

\echo 'Load N-to-All conflicts from file (N-to-One, One-to-N and N-to-N)';
CREATE TEMP TABLE n_to_all_conflicts (
     gene_id    text NOT NULL,
     ncbi_id    varchar(50) NOT NULL
);
\copy n_to_all_conflicts from 'reportNtoAll.unl' (delimiter '|');


-- Preserve NCBI gene IDs that are:
-- 1. Marked for deletion
-- 2. Not in current release
-- 3. NOT being replaced by a new load
-- 4. NOT involved in N-to-N matching conflicts
-- 5. NOT attributed to a publication that ranks below the RNA publication (the Ensembl supplements and Vega).
--
-- 5 is ZFIN-10368. The Java used to delete those links before this script ran, so they never reached this step:
-- a supplement link the run no longer finds is gone, and a Vega link the run contradicts is gone (the run's own
-- link for that NCBI Gene ID loads in its place). They are on the delete list now, and preserving them would keep
-- a supplement link for ever and, being non-load-managed, make the Vega link look curated to the conflict step
-- below, which would drop the new link instead. A link that also carries the RNA publication is excluded too:
-- the Java deleted it when it carried either of the others. The links this step is for are the ones only the
-- RNA publication attributes.

CREATE TEMP TABLE ncbi_gene_delete_to_preserve AS
SELECT
    dblink_linked_recid as gene_zdb_id,
    dblink_acc_num as ncbi_gene_id,
    dblink_zdb_id
FROM db_link
         JOIN not_in_current_release
              ON dblink_acc_num = ncbi_gene_id
                  AND dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
WHERE dblink_zdb_id IN (
    SELECT delete_dblink_zdb_id
    FROM ncbi_gene_delete
)
-- Exclude genes being replaced
  AND (dblink_linked_recid, 'ZDB-FDBCONT-040412-1') NOT IN (
    SELECT mapped_zdb_gene_id, fdbcont_zdb_id
    FROM ncbi_gene_load
)
-- Exclude genes with N-to-N conflicts
  AND dblink_linked_recid NOT IN (
    SELECT gene_id
    FROM n_to_all_conflicts
)
-- Exclude links the supplement and Vega publications also attribute (every load publication but the top-ranked one)
  AND NOT EXISTS (
    SELECT 1
    FROM record_attribution ra
    WHERE ra.recattrib_data_zdb_id = dblink_zdb_id
      AND ra.recattrib_source_zdb_id IN (SELECT pub_zdb_id
                                           FROM ncbi_load_pub
                                          WHERE precedence > (SELECT min(precedence) FROM ncbi_load_pub))
);

DELETE FROM ncbi_gene_delete
 WHERE delete_dblink_zdb_id IN (
    SELECT dblink_zdb_id
    FROM ncbi_gene_delete_to_preserve
);

-- ZFIN-10368: the conflict resolution now runs before the deletes: it has to finish before we decide which existing
-- links the load list still contains. It looks at links attributed to a publication that is not load-managed, which
-- includes the legacy Vega links. Those are on the delete list (the Java adds them) and used to be deleted before this
-- script ran, so they must not count as existing links here: a Vega link this run contradicts would otherwise make
-- the gene's own NCBI Gene ID look like a conflict, and both would be dropped. Links on the delete list are skipped.
--
-- ▄▖▄▖▖ ▖▄▖▖ ▄▖▄▖▄▖▄▖
-- ▌ ▌▌▛▖▌▙▖▌ ▐ ▌ ▐ ▚
-- ▙▖▙▌▌▝▌▌ ▙▖▟▖▙▖▐ ▄▌
--
-- BEGIN CONFLICT RESOLUTION FOR NCBI GENE IDS
-- We need to remove anything that exists in the ncbi_gene_load table (accessions to load) if they are:
-- 1. NCBI Gene IDs
-- 2. Conflict with existing NCBI Gene IDs in the DB
--    a. same gene, different ncbi id
--    b. different gene, same ncbi id
-- 3. These conflicts must be such that the existing db_link is under a manually curated pub (not a load pub)

-- To resolve these conflicts, we will delete the records from ncbi_gene_load table (the load list) . They eventually get
-- dumped out for review in the many_to_many_conflicts table (logged to 'post_run_n_to_1_zdb_to_ncbi.csv')
-- They will also end up in the ncbi_report.html report for review.

-- NCBI Gene IDs that are in the load list, but already exist in db_link table for the same gene under a manually curated pub (or vice-versa)
\echo 'Deleting from ncbi_gene_load for those NCBI GeneID records that are in the load list but already exist in db_link table for the same gene (with different ncbi id) under a manually curated pub';

-- This temp table gathers the conflicts from both sides of the conflict
-- The columns will be:
--  mapped_zdb_gene_id,ncbi_accession,zdb_id,sequence_length,fdbcont_zdb_id,load_pub_zdb_id,    (from ncbi_gene_load)
--  dblink_linked_recid,dblink_acc_num,dblink_info,dblink_zdb_id,dblink_acc_num_display,dblink_length,dblink_fdbcont_zdb_id    (from db_link)
CREATE TEMP TABLE tmp_conflicts AS
SELECT
    *
FROM
    ncbi_gene_load
    INNER JOIN db_link ON
        ((mapped_zdb_gene_id = dblink_linked_recid AND ncbi_accession <> dblink_acc_num) -- same gene, different ncbi id
            OR
         (mapped_zdb_gene_id <> dblink_linked_recid AND ncbi_accession = dblink_acc_num)) -- different gene, same ncbi id
        AND fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
        AND dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
WHERE
    NOT EXISTS (SELECT 1 FROM ncbi_gene_delete x WHERE x.delete_dblink_zdb_id = dblink_zdb_id)
    AND EXISTS (
        SELECT 'x' FROM record_attribution
        WHERE recattrib_data_zdb_id = dblink_zdb_id
            AND recattrib_source_zdb_id NOT IN (SELECT pub_zdb_id FROM ncbi_load_pub WHERE load_managed));

-- Combine conflicts into a single table for reporting
-- This table will be dumped out to 'post_run_n_to_1_zdb_to_ncbi.csv' for review
-- It is essentially a union of the conflicts from both sides of the above tmp_conflicts table.
-- In other words, it adds the conflicting records from the ncbi_gene_load table and the db_link table as separate rows
-- The columns will be: gene_id,ncbi_id,dblink_zdb_id,load_pub,existing
CREATE temp TABLE many_to_many_conflicts AS
-- (a link to load has no id yet: it is allocated only for the links that are really new, so the report says 'new')
SELECT mapped_zdb_gene_id as gene_id, ncbi_accession as ncbi_id, coalesce(zdb_id, 'new') as dblink_zdb_id, load_pub_zdb_id as load_pub, FALSE as existing, 'to load' as source FROM tmp_conflicts
UNION
SELECT dblink_linked_recid, dblink_acc_num, dblink_zdb_id, '' as pub, TRUE as existing, 'manual curation' as source FROM tmp_conflicts;

-- Now delete the records from the load list and zdb_active_data table if they conflict
DELETE FROM ncbi_gene_load WHERE fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
    AND (
        (mapped_zdb_gene_id IN (SELECT gene_id FROM many_to_many_conflicts)) OR
        (ncbi_accession IN (SELECT ncbi_id FROM many_to_many_conflicts))
    );

-- We don't want to delete the manually curated records from db_link table, just the load records (I think?)
-- DELETE FROM zdb_active_data WHERE
--     zactvd_zdb_id IN (SELECT dblink_zdb_id FROM many_to_many_conflicts);

-- END CONFLICT RESOLUTION FOR NCBI GENE IDS

-- ZFIN-10368: match first, then act.
-- An existing link in the delete list whose key (gene, accession, foreign db) is also in the load list is not
-- deleted and re-created with a new id: it keeps its dblink_zdb_id, and its dblink_info text and date
-- ("uncurated: NCBI gene load <date>") now mean "first loaded", not "last confirmed". Only its length and its
-- attribution (which load publication found it) are brought up to date.
-- (toLoad.unl has an empty third column; it is not an id)
update ncbi_gene_load set zdb_id = null where zdb_id = '';

-- db_link_trigger (BEFORE INSERT OR UPDATE) sets dblink_fdbcont_zdb_id and dblink_length from get_genbank_dblink_length_type,
-- which also does RAISE NOTICE 'fdbcontsecond: %' for every GenBank accession: that is one NOTICE per kept link here and
-- one more per updated row, tens of thousands of lines in loadLog2.txt, so the notices are off while it is called.
select current_setting('client_min_messages') as saved_min_messages \gset
set local client_min_messages = warning;

create temp table ncbi_gene_matched_all as
select g.delete_dblink_zdb_id as dblink_zdb_id, l.load_pub_zdb_id, l.sequence_length,
       d.dblink_fdbcont_zdb_id as stored_fdbcont_zdb_id,
       f.vdblinkfdbcontzdbidout as trigger_fdbcont_zdb_id,
       f.vdblinklengthout as trigger_length
  from ncbi_gene_delete g
  join db_link d on d.dblink_zdb_id = g.delete_dblink_zdb_id
  join ncbi_gene_load l on l.mapped_zdb_gene_id = d.dblink_linked_recid
                       and l.ncbi_accession = d.dblink_acc_num
                       and l.fdbcont_zdb_id = d.dblink_fdbcont_zdb_id
 cross join lateral get_genbank_dblink_length_type(d.dblink_acc_num, l.sequence_length, d.dblink_fdbcont_zdb_id) f;

set local client_min_messages = :'saved_min_messages';

-- A link whose foreign db the trigger would change (accession_bank knows the accession under another fdbcont, e.g. after
-- an accession_bank refresh) is not kept: updating it would move it onto the key of a link the gene may already have and
-- abort this transaction, which the old insert avoided with ON CONFLICT DO NOTHING. It stays on the delete list and its
-- load row is inserted as before; the trigger puts the new row on the accession_bank fdbcont, and ON CONFLICT DO NOTHING
-- skips it if the gene already has that link.
create temp table ncbi_gene_matched as
select dblink_zdb_id, load_pub_zdb_id, sequence_length, trigger_length
  from ncbi_gene_matched_all
 where trigger_fdbcont_zdb_id is not distinct from stored_fdbcont_zdb_id;
create unique index ncbi_gene_matched_id on ncbi_gene_matched (dblink_zdb_id);

update ncbi_gene_load l
   set zdb_id = m.dblink_zdb_id
  from ncbi_gene_matched m, db_link d
 where d.dblink_zdb_id = m.dblink_zdb_id
   and l.mapped_zdb_gene_id = d.dblink_linked_recid
   and l.ncbi_accession = d.dblink_acc_num
   and l.fdbcont_zdb_id = d.dblink_fdbcont_zdb_id;

delete from ncbi_gene_delete where delete_dblink_zdb_id in (select dblink_zdb_id from ncbi_gene_matched);

-- ▄▖▖ ▖▄   ▄▖▄▖▄▖▄▖▄▖▄▖▖▖▄▖
-- ▙▖▛▖▌▌▌  ▙▌▙▘▙▖▚ ▙▖▙▘▌▌▙▖
-- ▙▖▌▝▌▙▘  ▌ ▌▌▙▖▄▌▙▖▌▌▚▘▙▖


\echo 'Deleting from reference_protein';
-- (ZFIN-10368: only the links that are really deleted lose their reference_protein row. A kept link keeps its id and its
-- row; before, the row was lost with the link and Load-Reference-Proteome, the job that runs after this load, drops the
-- whole table and builds it again from the UniProt reference proteome for the db_links of that moment.)
\copy (select * from reference_protein where rp_dblink_zdb_id in (select * from ncbi_gene_delete)) to 'referenceProteinDeletes.unl' (delimiter '|');
delete from reference_protein where rp_dblink_zdb_id in (select * from ncbi_gene_delete);
--!echo 'Delete from zdb_active_data table and cause delete cascades on db_link records'
delete from zdb_active_data where zactvd_zdb_id in (select * from ncbi_gene_delete);

--!echo 'Delete from record_attribution table for those manually curated records but attributed to load publication'

delete from record_attribution
 where recattrib_source_zdb_id in ('ZDB-PUB-020723-3')
   and exists (select 'x' from db_link
                where recattrib_data_zdb_id = dblink_zdb_id 
                  and (dblink_linked_recid like 'ZDB-GENE%' or dblink_linked_recid like '%RNAG%')
                  and dblink_fdbcont_zdb_id in ('ZDB-FDBCONT-040412-37','ZDB-FDBCONT-040412-42','ZDB-FDBCONT-040412-36')
              )
   and not exists (select 'x' from ncbi_dblink_to_preserve where prsv_dblink_zdb_id = recattrib_data_zdb_id)
   -- ZFIN-10368: a kept link is not re-created, so it keeps its attribution (corrected below if the load publication changed)
   and not exists (select 'x' from ncbi_gene_matched where dblink_zdb_id = recattrib_data_zdb_id);

--
-- ▄▖▖ ▖▄   ▄▖▄▖▖ ▖▄▖▖ ▄▖▄▖▄▖▄▖
-- ▙▖▛▖▌▌▌  ▌ ▌▌▛▖▌▙▖▌ ▐ ▌ ▐ ▚
-- ▙▖▌▝▌▙▘  ▙▖▙▌▌▝▌▌ ▙▖▟▖▙▖▐ ▄▌
--


-- ZFIN-10368: kept links: bring length and attribution up to date (the old path got both from re-creating the row).
create temp table ncbi_gene_counts as
select (select count(*) from ncbi_gene_matched) as kept, (select count(*) from ncbi_gene_matched_all) - (select count(*) from ncbi_gene_matched) as fdbcont_changed, 0::bigint as length_updated, 0::bigint as attrib_removed, 0::bigint as attrib_added;

-- db_link's trigger derives the stored length from accession_bank when it knows the accession, whatever the load says,
-- so a kept link needs an update only when the length the trigger would store (worked out above) differs from the one it
-- has now. (Comparing the load's length instead would rewrite those rows on every run.)
set local client_min_messages = warning;
with up as (
  update db_link d
     set dblink_length = m.sequence_length
    from ncbi_gene_matched m
   where d.dblink_zdb_id = m.dblink_zdb_id
     and m.trigger_length is distinct from d.dblink_length
  returning 1)
update ncbi_gene_counts set length_updated = (select count(*) from up);
set local client_min_messages = :'saved_min_messages';

-- A kept link ends with the load publication that found it and no other attribution, as a link that is deleted and
-- created again does. That includes a curator publication on a link NCBI confirms (the Java adds the curated GenPept
-- links it found again to the delete list for exactly this) and the Vega and supplement publications of a link a
-- stronger strategy also found.
with del as (
  delete from record_attribution ra
   using ncbi_gene_matched m
   where ra.recattrib_data_zdb_id = m.dblink_zdb_id
     and ra.recattrib_source_zdb_id <> m.load_pub_zdb_id
  returning 1)
update ncbi_gene_counts set attrib_removed = (select count(*) from del);

with ins as (
  insert into record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id)
  select m.dblink_zdb_id, m.load_pub_zdb_id
    from ncbi_gene_matched m
   where not exists (select 1 from record_attribution ra
                      where ra.recattrib_data_zdb_id = m.dblink_zdb_id
                        and ra.recattrib_source_zdb_id = m.load_pub_zdb_id)
  returning 1)
update ncbi_gene_counts set attrib_added = (select count(*) from ins);

-- New links: only rows that match no existing link get an id (a row that matches a link that is not in the delete
-- list, e.g. a curated one, was skipped by "on conflict do nothing" before, but still got an id and an attribution
-- that pointed at nothing).
create temp table ncbi_gene_new as
select l.*
  from ncbi_gene_load l
 where l.zdb_id is null
   and not exists (select 1 from db_link d
                    where d.dblink_linked_recid = l.mapped_zdb_gene_id
                      and d.dblink_acc_num = l.ncbi_accession
                      and d.dblink_fdbcont_zdb_id = l.fdbcont_zdb_id);

update ncbi_gene_new set zdb_id = get_id_and_insert_active_data('DBLINK');

\echo 'Insert the new records into db_link table';
insert into db_link (dblink_linked_recid, dblink_acc_num, dblink_acc_num_display, dblink_info, dblink_zdb_id, dblink_length, dblink_fdbcont_zdb_id) 
select mapped_zdb_gene_id, ncbi_accession, ncbi_accession, 'uncurated: NCBI gene load ' || now(), zdb_id, sequence_length, fdbcont_zdb_id 
  from ncbi_gene_new
    ON CONFLICT (dblink_linked_recid, dblink_acc_num, dblink_fdbcont_zdb_id) DO NOTHING;

--! echo "Attribute the new db_link records to one of the 2 load publications, depending on what kind of mapping"

insert into record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id)
select zdb_id, load_pub_zdb_id 
  from ncbi_gene_new;

do $$
declare c record;
begin
  select * into c from ncbi_gene_counts;
  raise notice 'ZFIN-10368: NCBI gene load: db_link kept=%, deleted=%, inserted=%, length updated=%, attribution changed (removed=%, added=%), not kept because the trigger would change the foreign db=%',
     c.kept,
     (select count(*) from ncbi_gene_delete),
     (select count(*) from ncbi_gene_new),
     c.length_updated,
     c.attrib_removed, c.attrib_added, c.fdbcont_changed;
end $$;

--! echo "Dump all the GenPept accession associated with genes at ZFIN that are still attributed to a non-load pub"

--unload to "reportNonLoadPubGenPept"
create view reportNonLoadPubGenPept as
select recattrib_source_zdb_id, dblink_acc_num, dblink_linked_recid 
  from db_link, record_attribution 
 where dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-42' 
   and (dblink_linked_recid like 'ZDB-GENE%' or dblink_linked_recid like '%RNAG%')
   and dblink_zdb_id = recattrib_data_zdb_id 
   and recattrib_source_zdb_id not in ('ZDB-PUB-020723-3')
group by recattrib_source_zdb_id, dblink_acc_num, dblink_linked_recid 
order by recattrib_source_zdb_id, dblink_acc_num, dblink_linked_recid;
\copy (select * from reportNonLoadPubGenPept) to 'reportNonLoadPubGenPept' with delimiter as '	' null as '';
drop view reportNonLoadPubGenPept;

--!echo 'CHECK: how many RefSeq and GenBank accessions missing length after the load'

select count(dblink_zdb_id) as noLengthAfter
  from db_link
 where dblink_length is null
   and dblink_fdbcont_zdb_id in ('ZDB-FDBCONT-040412-38','ZDB-FDBCONT-040412-39','ZDB-FDBCONT-040527-1','ZDB-FDBCONT-040412-37','ZDB-FDBCONT-040412-42','ZDB-FDBCONT-040412-36')
   and (dblink_linked_recid like 'ZDB-GENE%' or dblink_linked_recid like '%RNAG%');

--!echo 'CHECK: how many loaded GenBank accessions missing length after the load'

select count(dblink_zdb_id) as noLenLoadedGenBank
  from db_link
 where dblink_length is null
   and dblink_fdbcont_zdb_id in ('ZDB-FDBCONT-040412-37','ZDB-FDBCONT-040412-42','ZDB-FDBCONT-040412-36')
   and (dblink_linked_recid like 'ZDB-GENE%' or dblink_linked_recid like '%RNAG%')
   and exists(select 'x' from record_attribution
               where recattrib_data_zdb_id = dblink_zdb_id
                 and recattrib_source_zdb_id in ('ZDB-PUB-020723-3','ZDB-PUB-020723-3'));


-- ▄ ▄▖▄▖▄▖▖ ▖  ▖  ▖▄▖▖ ▖▖▖  ▄▖▄▖  ▖  ▖▄▖▖ ▖▖▖
-- ▙▘▙▖▌ ▐ ▛▖▌  ▛▖▞▌▌▌▛▖▌▌▌▄▖▐ ▌▌▄▖▛▖▞▌▌▌▛▖▌▌▌
-- ▙▘▙▖▙▌▟▖▌▝▌  ▌▝ ▌▛▌▌▝▌▐   ▐ ▙▌  ▌▝ ▌▛▌▌▝▌▐

-- Many to Many report (combination of "many genes to one ncbi id" OR "one gene to many ncbi ids")
-- These are records that somehow made it through the load process and need to be cleaned up
-- We will delete these records from db_link and zdb_active_data, and dump them out for review
-- We should find out why these records were not caught before the load

-- First create a view to gather the many-to-many issues
CREATE OR REPLACE VIEW ncbi_many as
SELECT
    unnest(array_agg(dblink_linked_recid)) AS zdb_id,
    dblink_acc_num AS ncbi_id,
    dblink_acc_num AS group_id,
    'many genes to one ncbi id' as reason
FROM    db_link
WHERE    dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
GROUP BY    dblink_acc_num
HAVING    count(dblink_linked_recid) > 1
UNION
SELECT
    dblink_linked_recid AS zdb_id,
    unnest(array_agg(dblink_acc_num)) AS ncbi_id,
    dblink_linked_recid AS group_id,
    'one gene to many ncbi ids' as reason
FROM        db_link
WHERE        dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
GROUP BY        dblink_linked_recid
HAVING        count(dblink_acc_num) > 1;

-- Now delete the recent NCBI Gene IDs (from 8/29/25) for each ZDB gene record where there are issues
-- Get these by joining to db_link table
CREATE OR REPLACE VIEW ncbi_many_full as
SELECT marker.mrkr_abbrev as symbol, nid.zdb_id, nid.ncbi_id, nid.group_id, nid.reason, db_link.dblink_info, db_link.dblink_zdb_id, db_link.dblink_fdbcont_zdb_id, string_agg(record_attribution.recattrib_source_zdb_id, ',') AS source_pubs
FROM
    ncbi_many nid
    LEFT JOIN db_link ON zdb_id = dblink_linked_recid
        AND ncbi_id = dblink_acc_num
        AND dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1'
    LEFT JOIN marker ON mrkr_zdb_id = dblink_linked_recid
    LEFT JOIN record_attribution ON recattrib_data_zdb_id = dblink_zdb_id
GROUP BY marker.mrkr_abbrev, nid.zdb_id, nid.ncbi_id, nid.group_id, nid.reason, db_link.dblink_info, db_link.dblink_zdb_id, db_link.dblink_fdbcont_zdb_id;

\copy (select * from ncbi_many_full order by group_id, dblink_zdb_id) to 'existing_many_to_many_report.csv' with header csv;

INSERT INTO many_to_many_conflicts (
    SELECT
        string_agg(DISTINCT zdb_id, ' ') AS gene_id,
        string_agg(DISTINCT ncbi_id, ' ') AS ncbi_id,
        string_agg(DISTINCT dblink_zdb_id, ' ') AS dblink_zdb_id,
        string_agg(DISTINCT source_pubs, ' ') AS source_pubs,
        FALSE AS existing,
        'post load cleanup' AS source
    FROM
        ncbi_many_full
    GROUP BY
        group_id
    ORDER BY
        group_id);

delete from zdb_active_data where zactvd_zdb_id in (select dblink_zdb_id from ncbi_many_full);

-- Many to Many report should be empty, but if not, dump it out for review. Also, delete those records from db_link and zdb_active_data
\copy (SELECT DISTINCT * FROM many_to_many_conflicts ORDER BY gene_id, ncbi_id) TO 'post_run_n_to_1_zdb_to_ncbi.csv' WITH HEADER CSV;
-- ▄▖▖ ▖▄   ▖  ▖▄▖▖ ▖▖▖  ▄▖▄▖  ▖  ▖▄▖▖ ▖▖▖
-- ▙▖▛▖▌▌▌  ▛▖▞▌▌▌▛▖▌▌▌▄▖▐ ▌▌▄▖▛▖▞▌▌▌▛▖▌▌▌
-- ▙▖▌▝▌▙▘  ▌▝ ▌▛▌▌▝▌▐   ▐ ▙▌  ▌▝ ▌▛▌▌▝▌▐



-- ▄ ▄▖▄▖▄▖▖ ▖  ▄▖▖ ▖▖ ▖▄▖▄▖▄▖▄▖▄▖▄▖▖ ▖  ▄▖▄▖▄▖▄▖▖▖▄▖
-- ▙▘▙▖▌ ▐ ▛▖▌  ▌▌▛▖▌▛▖▌▌▌▐ ▌▌▐ ▐ ▌▌▛▖▌  ▚ ▐ ▌▌▐ ▌▌▚
-- ▙▘▙▖▙▌▟▖▌▝▌  ▛▌▌▝▌▌▝▌▙▌▐ ▛▌▐ ▟▖▙▌▌▝▌  ▄▌▐ ▛▌▐ ▙▌▄▌
--
-- The annotation status of a gene is no longer stored. The view marker_annotation_status_derived works it out
-- from the gene's NCBI Gene link, external_resource.ncbi_not_in_current_release, load_publication and the
-- gene's NCBILoader genome locations. Nothing in this file writes it.

-- A gene whose NCBI Gene link is deleted loses its GRCz12tu association.
DELETE FROM marker_assembly
WHERE ma_a_pk_id = (SELECT a_pk_id FROM assembly WHERE a_name = 'GRCz12tu')
AND ma_mrkr_zdb_id IN ( SELECT dblink_linked_recid FROM ncbi_gene_delete JOIN db_link
            ON delete_dblink_zdb_id = dblink_zdb_id AND dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-040412-1');

\echo 'Marker assembly update complete';
-- ▄▖▖ ▖▄   ▄▖▖ ▖▖ ▖▄▖▄▖▄▖▄▖▄▖▄▖▖ ▖  ▄▖▄▖▄▖▄▖▖▖▄▖
-- ▙▖▛▖▌▌▌  ▌▌▛▖▌▛▖▌▌▌▐ ▌▌▐ ▐ ▌▌▛▖▌  ▚ ▐ ▌▌▐ ▌▌▚
-- ▙▖▌▝▌▙▘  ▛▌▌▝▌▌▝▌▙▌▐ ▛▌▐ ▟▖▙▌▌▝▌  ▄▌▐ ▛▌▐ ▙▌▄▌
--


commit work;


