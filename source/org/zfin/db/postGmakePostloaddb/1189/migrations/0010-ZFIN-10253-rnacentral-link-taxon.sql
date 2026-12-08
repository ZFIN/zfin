--liquibase formatted sql

--changeset rtaylor:ZFIN-10253-rnacentral-link-taxon
--comment Link RNAcentral IDs to the zebrafish page (taxon 7955) instead of the page shared by every species; stored IDs stay bare URS roots

UPDATE foreign_db
   SET fdb_url_suffix = '/7955'
 WHERE fdb_db_pk_id = 93
   AND fdb_db_name = 'RNA Central';

--rollback UPDATE foreign_db SET fdb_url_suffix = NULL WHERE fdb_db_pk_id = 93 AND fdb_db_name = 'RNA Central';
