--liquibase formatted sql

-- regen_feature_term_fast_search() used to swap feature_stats with a copy, and every run left the
-- indexes on the copy, feature_stats_old, and none on the live table. The function now updates the
-- table in place, so the copy goes and the indexes come back under the same names.
--changeset cmpich:ZFIN-10686-feature-stats-indexes
DROP TABLE IF EXISTS feature_stats_old;
CREATE UNIQUE INDEX IF NOT EXISTS fstat_pk_id_index ON feature_stats (fstat_pk_id);
CREATE INDEX IF NOT EXISTS fstat_feat_fk_index ON feature_stats (fstat_feat_zdb_id);
CREATE INDEX IF NOT EXISTS fstat_superterm_fk_index ON feature_stats (fstat_superterm_zdb_id);
CREATE INDEX IF NOT EXISTS fstat_subterm_fk_index ON feature_stats (fstat_subterm_zdb_id);
CREATE INDEX IF NOT EXISTS fstat_gene_fk_index ON feature_stats (fstat_gene_zdb_id);
CREATE INDEX IF NOT EXISTS fstat_fig_fk_index ON feature_stats (fstat_fig_zdb_id);
CREATE INDEX IF NOT EXISTS fstat_pub_fk_index ON feature_stats (fstat_pub_zdb_id);
CREATE INDEX IF NOT EXISTS fstat_img_fk_index ON feature_stats (fstat_img_zdb_id);
