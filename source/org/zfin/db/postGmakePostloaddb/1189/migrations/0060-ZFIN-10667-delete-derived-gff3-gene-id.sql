--liquibase formatted sql

-- gff3_ncbi_attribute's gene_id rows were a copy of what db_link says about the record's NCBI
-- GeneID, and went stale whenever db_link changed. Gff3NcbiDAO.getGeneZdbIdsByRecordId() now
-- resolves the gene from db_link when it is needed, and nothing writes these rows any more.
--changeset cmpich:ZFIN-10667-delete-derived-gff3-gene-id
DELETE FROM gff3_ncbi_attribute WHERE gna_key = 'gene_id';
