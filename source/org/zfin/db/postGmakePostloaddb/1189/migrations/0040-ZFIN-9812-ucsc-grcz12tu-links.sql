--liquibase formatted sql

--changeset cmpich:ZFIN-9812-ucsc-grcz12tu-links
--comment UCSC links go to UCSC's GRCz12tu assembly hub by position: replace the accession-only GRCz11 UCSCStartEndLoader rows with one row per gene at its GRCz12tu NCBI location. Same rows as Refresh-GBrowse-Tracks_d §C writes, so the Mapping Details page has working links before that job next runs.

DELETE FROM sequence_feature_chromosome_location_generated
 WHERE sfclg_location_source = 'UCSCStartEndLoader';

INSERT INTO sequence_feature_chromosome_location_generated (sfclg_data_zdb_id,
                                                            sfclg_chromosome,
                                                            sfclg_start,
                                                            sfclg_end,
                                                            sfclg_acc_num,
                                                            sfclg_location_source,
                                                            sfclg_location_subsource,
                                                            sfclg_assembly)
SELECT DISTINCT sfclg_data_zdb_id,
       sfclg_chromosome,
       sfclg_start,
       sfclg_end,
       sfclg_acc_num,
       'UCSCStartEndLoader',
       'UCSCStartEndLoader',
       sfclg_assembly
  FROM sequence_feature_chromosome_location_generated
 WHERE sfclg_location_source = 'NCBILoader'
   AND sfclg_assembly = 'GRCz12tu'
   AND sfclg_start IS NOT NULL
   AND sfclg_end IS NOT NULL
ON CONFLICT DO NOTHING;
