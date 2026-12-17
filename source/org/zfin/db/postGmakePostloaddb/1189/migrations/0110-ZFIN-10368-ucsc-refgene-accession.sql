--liquibase formatted sql
--changeset rtaylor:ZFIN-10368-ucsc-refgene-accession

-- The accessions UCSC carries in its refGene track (danRer11 today), kept by
-- pruneUcscLinks.sh (Regenerate-Chromosome-Mart_d) and read by
-- Ensembl/updateSequenceFeatureChromosomeLocation.sql (Refresh-GBrowse-Tracks_d), so that
-- the refresh stops re-adding UCSCStartEndLoader rows the prune deletes every day.
-- Empty until the first prune; the refresh leaves the UCSC rows alone while it is empty.
CREATE TABLE IF NOT EXISTS ucsc_refgene_accession (
    ura_accession text PRIMARY KEY
);
