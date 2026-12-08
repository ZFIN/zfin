--liquibase formatted sql
--changeset rtaylor:ZFIN-10503-fix-abregistry-ids

-- ZFIN-10503: repair Antibody Registry IDs in db_link, 99 fixes and 4 deletions of links that hold no ID.
--
--   normalize (6): IDs stored in a non-standard form whose normalized ID is in the registry's bulk export
--     (CC-0, downloaded 2026-11-23): RRID:AB_1603723 -> AB_1603723 (Ab1-tau5), Ab_2763643 -> AB_2763643 (Ab1-wbp11).
--     Plus 4 bare numbers whose AB_ record exists and matches the ZFIN antibody (checked 2026-12-02, approved by the
--       developer 2026-12-02): 2838892, 2838894 and 2838897 (Ab1-H3k4me1, Ab1-H3k4me3, Ab1-H3K9me3, Affinity
--       Biosciences DF6933, DF6935, DF6938) and 10650682 (Ab1-sbds, Santa Cruz sc-271600). Ab1-sbds already has
--       AB_10650682, so its bare-number link is removed ("duplicate" below). The antibody page hides bare numbers.
--   replace (90): IDs the registry retired when it consolidated records, in three groups:
--     48 from the registry's comments (2026-11-23): the replacement is the record whose comment names the old ID
--       ("Consolidation 6/2023: AB_572253", "consolidated with AB_528173"), found with the registry's search API, with a
--       single claimant, the replacement present in the export, and not already on a different ZFIN antibody.
--     23 from the registry's RRID resolver (2026-11-30), which redirects the retired ID to a current one. Same checks:
--       the replacement is in the export and not on a different ZFIN antibody, except ZDB-ATB-230519-4 Ab2-pycard
--       AB_2885200 -> AB_2490440: missing from the export, but the record is live (checked 2026-12-01: "anti-Asc pAb
--       (AL177)", AdipoGen) and matches the antibody's ZFIN aliases anti-Asc, AL177 and AG-25B-0006-C100. One other
--       redirect is left out: ZDB-ATB-081002-33 zns-1 AB_10013792 -> AB_10013790, which is znp-7's ID (on
--       ZDB-ATB-081002-31); raised with the registry.
--     19 from the registry's answer (2026-12-01) to the 41 retired IDs its resolver did not know: those for which it
--       gave a replacement we didn't have. Two of these antibodies, Ab1-glra and Ab1-mks1, already link to the
--       replacement, so their old link is removed ("duplicate" below). Left out: ZDB-ATB-120502-1 Ab1-pabpc
--       AB_2156887 -> AB_10693595, already on ZDB-ATB-200317-1 Ab1-pabp1 (possible duplicate antibodies; for curators).
-- Dead IDs with no such replacement are NOT changed here; they are on the curator review list.
--
-- Also, 2 catalog numbers stored as the registry ID, replaced by the registry record for that catalog number (kind
-- "catalog"; checked against the registry 2026-12-02, approved by the developer): ZDB-ATB-230822-9 Ab1-phlpp2
-- 25244-1-AP -> AB_2879985 (Proteintech 25244-1-AP, "PHLPPL antibody"; ZFIN supplier Proteintech) and ZDB-ATB-210715-2
-- AB4-eif2a #9722 -> AB_2230924 (Cell Signaling Technology 9722, "eIF2 alpha Antibody"; consolidates AB_10695409).
-- Neither new ID, nor AB_10695409, is on another ZFIN antibody.
--
-- Also 1 truncated ID (kind "truncated"; checked against the registry 2026-12-02, approved by the developer):
-- ZDB-ATB-220427-1 Ab12-cdh2 44317 -> AB_444317 (Abcam ab18203, "Rabbit Anti-N Cadherin Polyclonal Antibody"; ZFIN
-- supplier Abcam plc, aliases ab18203 and "Anti-N Cadherin"). The stored value is the RRID missing its leading 4.
--
-- Also deletes two ABRegistry db_links whose accession is an empty string (approved by the developer 2026-12-02):
-- ZDB-DBLINK-250708-3 on ZDB-ATB-250630-1 Ab1-zfhx4 and ZDB-DBLINK-250807-1 on ZDB-ATB-100810-4 Ab2-calb2, each with
-- a data_note: "Removed an empty Antibody registry ID. Automatically fixed as part of ZFIN-10503."
--
-- And deletes two ABRegistry db_links whose accession is a curator's note, "Catlog no. did not retrieve any record"
-- (approved by the developer): ZDB-DBLINK-190723-491 on ZDB-ATB-090327-3 Ab1-MLN and ZDB-DBLINK-190723-339 on
-- ZDB-ATB-090415-3 Ab1-slc2a1a, each with a data_note ('Removed an Antibody registry ID field that held a note ...').
--
-- Last, adds the check constraint dblink_abregistry_format_check: an ABRegistry accession must be AB_ and digits.
-- It is added validated, as the final statement: if any ABRegistry link still fails (say a curator edited one after
-- the production copy these fixes were checked against), the changeset fails and rolls back instead of leaving a bad row.
--
-- After the fixes, adds a validation rule for ABRegistry accessions (^AB_[0-9]+$) to
-- foreign_db_contains_validation_rule (ZFIN-8801), so the generic add-link and the sequence validation report cover
-- registry IDs too. Existing links that fail it are the curator-list leftovers.
--
-- Each fix updates dblink_acc_num in place (nothing references these db_links; the db_link trigger refreshes
-- dblink_acc_num_display) and adds a data_note on the antibody, authored by ZDB-PERS-210917-1 (see "note_author"
-- below), in the form the curator used for Ab1-npy, saying the fix was automatic:
--   truncated:  Changed Antibody registry ID from X to Y (the stored ID was missing a digit; matched by catalog number ab18203). Automatically fixed as part of ZFIN-10503.
--   catalog:    Changed Antibody registry ID from X (a catalog number) to Y. Automatically fixed as part of ZFIN-10503.
--   normalize:  Changed Antibody registry ID from X to Y. Automatically fixed as part of ZFIN-10503.
--   replace:    Changed Antibody registry ID from X to Y (consolidated by the Antibody Registry). Automatically fixed as part of ZFIN-10503.
--   duplicate:  Removed Antibody registry ID X; the antibody already has Y. Automatically fixed as part of ZFIN-10503.
-- If the antibody already has a link to the new ID (unique key: antibody, accession, foreign_db_contains), the old
-- db_link is deleted instead ("duplicate"). Every row is guarded on its old value, so a rerun, or a curator having
-- fixed the row already, changes nothing.

with fixes(atb, old_id, new_id, kind) as (
    values ('ZDB-ATB-260515-1', 'RRID:AB_1603723', 'AB_1603723', 'normalize'),
           ('ZDB-ATB-261006-1', 'Ab_2763643', 'AB_2763643', 'normalize'),
           ('ZDB-ATB-250210-1', '2838892', 'AB_2838892', 'normalize'),
           ('ZDB-ATB-250210-2', '2838894', 'AB_2838894', 'normalize'),
           ('ZDB-ATB-250210-3', '2838897', 'AB_2838897', 'normalize'),
           ('ZDB-ATB-220428-1', '10650682', 'AB_10650682', 'normalize'),
           ('ZDB-ATB-230822-9', '25244-1-AP', 'AB_2879985', 'catalog'),
           ('ZDB-ATB-210715-2', '#9722', 'AB_2230924', 'catalog'),
           ('ZDB-ATB-220427-1', '44317', 'AB_444317', 'truncated'),
           ('ZDB-ATB-081008-9', 'AB_10013664', 'AB_10013661', 'replace'),
           ('ZDB-ATB-081120-1', 'AB_2288840', 'AB_330337', 'replace'),
           ('ZDB-ATB-081120-3', 'AB_330329', 'AB_330330', 'replace'),
           ('ZDB-ATB-081124-3', 'AB_528173', 'AB_2314683', 'replace'),
           ('ZDB-ATB-081201-1', 'AB_528480', 'AB_2315387', 'replace'),
           ('ZDB-ATB-081229-12', 'AB_2118011', 'AB_2118010', 'replace'),
           ('ZDB-ATB-081229-6', 'AB_331492', 'AB_10831817', 'replace'),
           ('ZDB-ATB-090106-1', 'AB_331640', 'AB_331641', 'replace'),
           ('ZDB-ATB-090218-2', 'AB_2110073', 'AB_887722', 'replace'),
           ('ZDB-ATB-090615-1', 'AB_2200566', 'AB_887805', 'replace'),
           ('ZDB-ATB-090623-3', 'AB_331593', 'AB_2315225', 'replace'),
           ('ZDB-ATB-090922-1', 'AB_213537', 'AB_11210996', 'replace'),
           ('ZDB-ATB-100108-3', 'AB_331611', 'AB_2314204', 'replace'),
           ('ZDB-ATB-100413-1', 'AB_611759', 'AB_1079835', 'replace'),
           ('ZDB-ATB-100728-2', 'AB_331675', 'AB_10698742', 'replace'),
           ('ZDB-ATB-100809-3', 'AB_2040146', 'AB_2313792', 'replace'),
           ('ZDB-ATB-100812-1', 'AB_2261451', 'AB_11213946', 'replace'),
           ('ZDB-ATB-100903-3', 'AB_2109815', 'AB_11212597', 'replace'),
           ('ZDB-ATB-101013-1', 'AB_310100', 'AB_11212353', 'replace'),
           ('ZDB-ATB-101019-1', 'AB_1106753', 'AB_2281240', 'replace'),
           ('ZDB-ATB-101019-2', 'AB_1106756', 'AB_2084043', 'replace'),
           ('ZDB-ATB-101109-2', 'AB_2196872', 'AB_887802', 'replace'),
           ('ZDB-ATB-101216-1', 'AB_94865', 'AB_11213564', 'replace'),
           ('ZDB-ATB-110203-1', 'AB_331440', 'AB_2341188', 'replace'),
           ('ZDB-ATB-110422-1', 'AB_88410', 'AB_2533990', 'replace'),
           ('ZDB-ATB-110802-2', 'AB_560837', 'AB_560835', 'replace'),
           ('ZDB-ATB-110822-1', 'AB_331790', 'AB_2285392', 'replace'),
           ('ZDB-ATB-120207-3', 'AB_10013727', 'AB_2688022', 'replace'),
           ('ZDB-ATB-120504-1', 'AB_10013627', 'AB_10698179', 'replace'),
           ('ZDB-ATB-120720-4', 'AB_10013605', 'AB_10639593', 'replace'),
           ('ZDB-ATB-120726-4', 'AB_836882', 'AB_2616028', 'replace'),
           ('ZDB-ATB-120820-1', 'AB_10013822', 'AB_2341193', 'replace'),
           ('ZDB-ATB-121101-2', 'AB_94235', 'AB_2223041', 'replace'),
           ('ZDB-ATB-121127-4', 'AB_10013480', 'AB_2334934', 'replace'),
           ('ZDB-ATB-121128-1', 'AB_331534', 'AB_331535', 'replace'),
           ('ZDB-ATB-121128-3', 'AB_10013749', 'AB_10835213', 'replace'),
           ('ZDB-ATB-121128-9', 'AB_1669327', 'AB_2142654', 'replace'),
           ('ZDB-ATB-121130-1', 'AB_10013751', 'AB_10695642', 'replace'),
           ('ZDB-ATB-121207-4', 'AB_330955', 'AB_823488', 'replace'),
           ('ZDB-ATB-130128-3', 'AB_331169', 'AB_331168', 'replace'),
           ('ZDB-ATB-130619-2', 'AB_641106', 'AB_10167668', 'replace'),
           ('ZDB-ATB-130717-2', 'AB_2262427', 'AB_330232', 'replace'),
           ('ZDB-ATB-131120-5', 'AB_2269801', 'AB_2269803', 'replace'),
           ('ZDB-ATB-140115-2', 'AB_1031003', 'AB_561053', 'replace'),
           ('ZDB-ATB-140227-1', 'AB_2291692', 'AB_11213653', 'replace'),
           ('ZDB-ATB-140502-2', 'AB_2314825', 'AB_331783', 'replace'),
           ('ZDB-ATB-141022-1', 'AB_2188307', 'AB_528466', 'replace'),
           ('ZDB-ATB-141119-3', 'AB_330945', 'AB_330944', 'replace'),
           ('ZDB-ATB-150210-1', 'AB_10562409', 'AB_2532277', 'replace'),
           ('ZDB-ATB-150403-1', 'AB_94636', 'AB_11212350', 'replace'),
           ('ZDB-ATB-150407-5', 'AB_630834', 'AB_630836', 'replace'),
           ('ZDB-ATB-150417-2', 'AB_2112512', 'AB_887719', 'replace'),
           ('ZDB-ATB-150520-1', 'AB_10836764', 'AB_2533987', 'replace'),
           ('ZDB-ATB-150715-1', 'AB_10104790', 'AB_2533260', 'replace'),
           ('ZDB-ATB-150715-2', 'AB_10836495', 'AB_2533702', 'replace'),
           ('ZDB-ATB-150721-2', 'AB_915785', 'AB_915783', 'replace'),
           ('ZDB-ATB-150723-2', 'AB_2235073', 'AB_10695739', 'replace'),
           ('ZDB-ATB-150811-1', 'AB_2129572', 'AB_2129575', 'replace'),
           ('ZDB-ATB-150812-1', 'AB_2314371', 'AB_528219', 'replace'),
           ('ZDB-ATB-150929-1', 'AB_823530', 'AB_10205451', 'replace'),
           ('ZDB-ATB-151118-1', 'AB_310741', 'AB_11213931', 'replace'),
           ('ZDB-ATB-160107-3', 'AB_2216104', 'AB_11212377', 'replace'),
           ('ZDB-ATB-160224-1', 'AB_2085876', 'AB_2561044', 'replace'),
           ('ZDB-ATB-160314-2', 'AB_310619', 'AB_11212297', 'replace'),
           ('ZDB-ATB-160314-4', 'AB_10099880', 'AB_310342', 'replace'),
           ('ZDB-ATB-160422-1', 'AB_1234436', 'AB_1849466', 'replace'),
           ('ZDB-ATB-160428-2', 'AB_2198659', 'AB_887851', 'replace'),
           ('ZDB-ATB-160511-1', 'AB_10830895', 'AB_330947', 'replace'),
           ('ZDB-ATB-160516-1', 'AB_91192', 'AB_11212404', 'replace'),
           ('ZDB-ATB-161110-3', 'AB_11178381', 'AB_11179085', 'replace'),
           ('ZDB-ATB-161207-4', 'AB_211868', 'AB_10685458', 'replace'),
           ('ZDB-ATB-161219-1', 'AB_329836', 'AB_10694066', 'replace'),
           ('ZDB-ATB-161219-3', 'AB_2163703', 'AB_330855', 'replace'),
           ('ZDB-ATB-170109-3', 'AB_329920', 'AB_10694844', 'replace'),
           ('ZDB-ATB-170109-7', 'AB_1977343', 'AB_11215286', 'replace'),
           ('ZDB-ATB-170125-1', 'AB_11212369', 'AB_2109645', 'replace'),
           ('ZDB-ATB-170505-1', 'AB_1587425', 'AB_11211993', 'replace'),
           ('ZDB-ATB-170511-3', 'AB_2195752', 'AB_2195751', 'replace'),
           ('ZDB-ATB-170628-5', 'AB_2532240', 'AB_10374492', 'replace'),
           ('ZDB-ATB-170703-1', 'AB_1903925', 'AB_1903923', 'replace'),
           ('ZDB-ATB-170703-4', 'AB_1549596', 'AB_10695860', 'replace'),
           ('ZDB-ATB-171009-3', 'AB_659829', 'AB_10698601', 'replace'),
           ('ZDB-ATB-171010-2', 'AB_2315438', 'AB_2314773', 'replace'),
           ('ZDB-ATB-171218-1', 'AB_916182', 'AB_10235585', 'replace'),
           ('ZDB-ATB-180118-1', 'AB_331667', 'AB_10692100', 'replace'),
           ('ZDB-ATB-180327-4', 'AB_2074655', 'AB_331460', 'replace'),
           ('ZDB-ATB-180913-1', 'AB_2231885', 'AB_2262884', 'replace'),
           ('ZDB-ATB-190416-1', 'AB_1080574', 'AB_611880', 'replace'),
           ('ZDB-ATB-220815-1', 'AB_91720', 'AB_11212936', 'replace'),
           ('ZDB-ATB-230519-4', 'AB_2885200', 'AB_2490440', 'replace')
),
note_author(person_zdb_id) as (
    values ('ZDB-PERS-210917-1')
),
todo as (
    select d.dblink_zdb_id, d.dblink_linked_recid as atb, f.old_id, f.new_id, f.kind,
           exists (select 1
                     from db_link x
                    where x.dblink_linked_recid = d.dblink_linked_recid
                      and x.dblink_acc_num = f.new_id
                      and x.dblink_fdbcont_zdb_id = d.dblink_fdbcont_zdb_id) as already_has_new
      from fixes f
      join db_link d on d.dblink_linked_recid = f.atb and d.dblink_acc_num = f.old_id
      join foreign_db_contains c on c.fdbcont_zdb_id = d.dblink_fdbcont_zdb_id
      join foreign_db fdb on fdb.fdb_db_pk_id = c.fdbcont_fdb_db_id and fdb.fdb_db_name = 'ABRegistry'
),
add_note as (
    insert into data_note (dnote_zdb_id, dnote_data_zdb_id, dnote_curator_zdb_id, dnote_date, dnote_text)
    select get_id_and_insert_active_data('DNOTE'), t.atb, (select person_zdb_id from note_author), now(),
           case when t.already_has_new
                then 'Removed Antibody registry ID ' || t.old_id || '; the antibody already has ' || t.new_id
                     || '. Automatically fixed as part of ZFIN-10503.'
                when t.kind = 'truncated'
                then 'Changed Antibody registry ID from ' || t.old_id || ' to ' || t.new_id
                     || ' (the stored ID was missing a digit; matched by catalog number ab18203). Automatically fixed as part of ZFIN-10503.'
                when t.kind = 'catalog'
                then 'Changed Antibody registry ID from ' || t.old_id || ' (a catalog number) to ' || t.new_id
                     || '. Automatically fixed as part of ZFIN-10503.'
                when t.kind = 'replace'
                then 'Changed Antibody registry ID from ' || t.old_id || ' to ' || t.new_id
                     || ' (consolidated by the Antibody Registry). Automatically fixed as part of ZFIN-10503.'
                else 'Changed Antibody registry ID from ' || t.old_id || ' to ' || t.new_id
                     || '. Automatically fixed as part of ZFIN-10503.'
           end
      from todo t
    returning 1
),
remove_duplicate as (
    delete from zdb_active_data
     where zactvd_zdb_id in (select dblink_zdb_id from todo where already_has_new)
    returning 1
)
update db_link d
   set dblink_acc_num = t.new_id
  from todo t
 where d.dblink_zdb_id = t.dblink_zdb_id
   and not t.already_has_new;

-- Empty ABRegistry links: guarded on the db_link id, the foreign_db_contains and the empty value.
with empties(dblink_zdb_id) as (
    values ('ZDB-DBLINK-250708-3'), ('ZDB-DBLINK-250807-1')
),
todo_empty as (
    select d.dblink_zdb_id, d.dblink_linked_recid as atb
      from empties e
      join db_link d on d.dblink_zdb_id = e.dblink_zdb_id
     where trim(d.dblink_acc_num) = ''
       and d.dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-190723-1'
),
add_note_empty as (
    insert into data_note (dnote_zdb_id, dnote_data_zdb_id, dnote_curator_zdb_id, dnote_date, dnote_text)
    select get_id_and_insert_active_data('DNOTE'), t.atb, 'ZDB-PERS-210917-1', now(),
           'Removed an empty Antibody registry ID. Automatically fixed as part of ZFIN-10503.'
      from todo_empty t
    returning 1
)
delete from zdb_active_data
 where zactvd_zdb_id in (select dblink_zdb_id from todo_empty);

-- ABRegistry links that hold a curator's note instead of an ID: guarded on id, fdbcont and the exact value.
with notes_as_ids(dblink_zdb_id) as (
    values ('ZDB-DBLINK-190723-491'), ('ZDB-DBLINK-190723-339')
),
todo_note as (
    select d.dblink_zdb_id, d.dblink_linked_recid as atb
      from notes_as_ids e
      join db_link d on d.dblink_zdb_id = e.dblink_zdb_id
     where d.dblink_acc_num = 'Catlog no. did not retrieve any record'
       and d.dblink_fdbcont_zdb_id = 'ZDB-FDBCONT-190723-1'
),
add_note_note as (
    insert into data_note (dnote_zdb_id, dnote_data_zdb_id, dnote_curator_zdb_id, dnote_date, dnote_text)
    select get_id_and_insert_active_data('DNOTE'), t.atb, 'ZDB-PERS-210917-1', now(),
           'Removed an Antibody registry ID field that held a note ("Catlog no. did not retrieve any record") instead of an ID. Automatically fixed as part of ZFIN-10503.'
      from todo_note t
    returning 1
)
delete from zdb_active_data
 where zactvd_zdb_id in (select dblink_zdb_id from todo_note);

insert into foreign_db_contains_validation_rule
    (fdbcvr_rule_name, fdbcvr_rule_description, fdbcvr_rule_reference_url, fdbcvr_rule_pattern, fdbcvr_fdbcont_zdb_id)
select 'ABRegistry',
       'Antibody Registry IDs are AB_ followed by digits, e.g. AB_2838892 (the RRID without its RRID: prefix).',
       'https://zfin.atlassian.net/wiki/spaces/doc/pages/5266079747/Validation+Rules+for+Foreign+DB+Accessions',
       '^AB_[0-9]+$',
       'ZDB-FDBCONT-190723-1'
 where not exists (select 1 from foreign_db_contains_validation_rule where fdbcvr_fdbcont_zdb_id = 'ZDB-FDBCONT-190723-1');
--rollback delete from foreign_db_contains_validation_rule where fdbcvr_fdbcont_zdb_id = 'ZDB-FDBCONT-190723-1' and fdbcvr_rule_name = 'ABRegistry';

alter table db_link
  add constraint dblink_abregistry_format_check
  check (dblink_fdbcont_zdb_id <> 'ZDB-FDBCONT-190723-1' or dblink_acc_num ~ '^AB_[0-9]+$');
--rollback alter table db_link drop constraint if exists dblink_abregistry_format_check;

-- Rollback works from the notes, which carry the old and new IDs: recreate links that were deleted as duplicates,
-- put updated links back, then remove the notes.
--rollback insert into db_link (dblink_zdb_id, dblink_linked_recid, dblink_acc_num, dblink_fdbcont_zdb_id)
--rollback select get_id_and_insert_active_data('DBLINK'), n.dnote_data_zdb_id, substring(n.dnote_text from 'ID ([^; ]+);'), nl.dblink_fdbcont_zdb_id
--rollback   from data_note n
--rollback   join db_link nl on nl.dblink_linked_recid = n.dnote_data_zdb_id and nl.dblink_acc_num = substring(n.dnote_text from 'already has (AB_[0-9]+)')
--rollback  where n.dnote_text like 'Removed Antibody registry ID %Automatically fixed as part of ZFIN-10503.';
--rollback insert into db_link (dblink_zdb_id, dblink_linked_recid, dblink_acc_num, dblink_fdbcont_zdb_id)
--rollback select get_id_and_insert_active_data('DBLINK'), n.dnote_data_zdb_id, '', 'ZDB-FDBCONT-190723-1'
--rollback   from data_note n
--rollback  where n.dnote_text = 'Removed an empty Antibody registry ID. Automatically fixed as part of ZFIN-10503.';
--rollback insert into db_link (dblink_zdb_id, dblink_linked_recid, dblink_acc_num, dblink_fdbcont_zdb_id)
--rollback select get_id_and_insert_active_data('DBLINK'), n.dnote_data_zdb_id, 'Catlog no. did not retrieve any record', 'ZDB-FDBCONT-190723-1'
--rollback   from data_note n
--rollback  where n.dnote_text like 'Removed an Antibody registry ID field that held a note (%Automatically fixed as part of ZFIN-10503.';
--rollback update db_link d set dblink_acc_num = substring(n.dnote_text from 'from ([^ ]+) (?:\(a catalog number\) )?to ')
--rollback   from data_note n
--rollback  where n.dnote_text like 'Changed Antibody registry ID from %Automatically fixed as part of ZFIN-10503.'
--rollback    and d.dblink_linked_recid = n.dnote_data_zdb_id and d.dblink_acc_num = substring(n.dnote_text from ' to (AB_[0-9]+)');
--rollback delete from zdb_active_data where zactvd_zdb_id in (select dnote_zdb_id from data_note where dnote_text like '%Automatically fixed as part of ZFIN-10503.');
