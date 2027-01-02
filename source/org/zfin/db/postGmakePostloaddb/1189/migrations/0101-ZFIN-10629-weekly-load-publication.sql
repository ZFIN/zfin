--liquibase formatted sql
--changeset rtaylor:ZFIN-10629-weekly-load-publication

-- ZFIN-10629: attach the weekly Ensembl load's own publication to the load "Ensembl" (created by 0100).
-- ZDB-PUB-261208-14 ("Association of Ensembl transcripts from the GRCz12ab, GRCz13ab and GRCz12tu assemblies with ZFIN
-- genes", created by the curators) is managed, precedence 1: every link and transcript the load adds is attributed to it.
-- This replaces the manual deploy step the PR description used to have.
-- The row is only inserted when the publication exists, so a stack loaded from a dump older than 2026-12-08 skips it
-- (instead of failing the foreign key). Such a stack still needs a precedence-1 row before the load will run: a dev
-- stack runs the stand-in from .sidecar/deliverables/dev-setup.sh.

insert into load_publication (lp_ld_id, lp_pub_zdb_id, lp_precedence, lp_matching_logic, lp_load_managed)
select ld_id, 'ZDB-PUB-261208-14', 1, 'Where the weekly Ensembl load attributes every new link and transcript', true
  from load
 where ld_name = 'Ensembl'
   and exists (select 1 from publication where zdb_id = 'ZDB-PUB-261208-14')
   -- a DB that already has a precedence-1 row (the dev stand-in) skips this row instead of failing the unique key (lp_ld_id, lp_precedence)
   and not exists (select 1 from load_publication where lp_ld_id = ld_id and lp_precedence = 1)
   and not exists (select 1 from load_publication where lp_ld_id = ld_id and lp_pub_zdb_id = 'ZDB-PUB-261208-14');

--rollback delete from load_publication where lp_pub_zdb_id = 'ZDB-PUB-261208-14' and lp_ld_id in (select ld_id from load where ld_name = 'Ensembl');
