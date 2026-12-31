--liquibase formatted sql

-- ZFIN-10667: the gene of a GFF3 record is now resolved from db_link when it is read
-- (Gff3NcbiAttributesDAO.getGeneZdbIdsByRecordId), so the stored copies go. They were all
-- written by ZFIN; NCBI's file carries no gene_id attribute.

--changeset rtaylor:ZFIN-10667-delete-gff3-gene-id
DELETE FROM gff3_ncbi_attribute WHERE gna_key = 'gene_id';
