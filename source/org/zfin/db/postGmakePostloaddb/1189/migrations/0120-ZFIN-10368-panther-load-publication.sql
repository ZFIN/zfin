--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-panther-load-publication

-- ZFIN-10368: the Panther load (Load-Panther_m) owns the PANTHER db_links attributed to ZDB-PUB-170810-14
-- ("Curation of PANTHER Gene IDs") and nothing else. Like the NCBI Gene load, it reads that publication from
-- load_publication instead of writing it into the script, and it leaves a PANTHER link with any other
-- attribution to the curators.

insert into load (ld_name, ld_description)
select 'Panther',
       'PANTHER family IDs (PTHRnnnnn) for ZFIN genes, from the PANTHER sequence classification file for zebrafish (Load-Panther_m job). Each becomes a db_link on the gene under the PANTHER foreign database.'
 where not exists (select 1 from load where ld_name = 'Panther');

-- Skipped where the publication is missing from a database (a test database, say).
insert into load_publication (lp_ld_id, lp_pub_zdb_id, lp_precedence, lp_matching_logic, lp_load_managed)
select (select ld_id from load where ld_name = 'Panther'),
       p.zdb_id,
       1,
       'PANTHER ID listed for the gene in the PANTHER zebrafish sequence classification file',
       true
  from publication p
 where p.zdb_id = 'ZDB-PUB-170810-14'
   and not exists (select 1
                     from load_publication lp
                     join load l on l.ld_id = lp.lp_ld_id
                    where l.ld_name = 'Panther' and lp.lp_pub_zdb_id = p.zdb_id);

--rollback delete from load_publication where lp_ld_id = (select ld_id from load where ld_name = 'Panther');
--rollback delete from load where ld_name = 'Panther';
