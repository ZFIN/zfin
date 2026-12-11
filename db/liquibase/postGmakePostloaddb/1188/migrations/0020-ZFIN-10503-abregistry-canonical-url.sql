--liquibase formatted sql
--changeset rtaylor:ZFIN-10503-abregistry-canonical-url

-- Link Antibody Registry IDs through the RRID resolver, https://scicrunch.org/resolver/RRID:AB_n.
-- The registry's own guidance (2026-11-30) is that antibodyregistry.org/... was never the archival link format and
-- that the RRID resolver is. (The old prefix was http://antibodyregistry.org/, and the antibody page used to ignore
-- it and hardcode a search.php?q= URL.) The antibody page builds its link as this prefix plus the ID.
update foreign_db
   set fdb_db_query = 'https://scicrunch.org/resolver/RRID:'
 where fdb_db_name = 'ABRegistry'
   and fdb_db_query <> 'https://scicrunch.org/resolver/RRID:';

--rollback update foreign_db set fdb_db_query = 'https://antibodyregistry.org/' where fdb_db_name = 'ABRegistry';
