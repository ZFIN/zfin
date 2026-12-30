--liquibase formatted sql

--changeset cmpich:ZFIN-10691-antibody-previous-names
--comment Since ZFIN-8380 an antibody rename stored the new name as the previous name, and the old name was lost. Each such alias matches a name change in the updates table: same antibody, alias = the new name, created on or after the rename. Turn it into the old name, keeping its ZDB ID and attribution. Where the old name differs from the new one only in case, or is already an alias of the antibody, the wrong alias is deleted instead.

CREATE TEMPORARY TABLE tmp_wrong_previous_name AS
SELECT DISTINCT ON (d.dalias_zdb_id)
       d.dalias_zdb_id,
       d.dalias_data_zdb_id,
       u.old_value AS old_name,
       u.new_value AS new_name
  FROM updates u
  JOIN marker m ON m.mrkr_zdb_id = u.rec_id
               AND m.mrkr_type = 'ATB'
  JOIN data_alias d ON d.dalias_data_zdb_id = u.rec_id
                   AND d.dalias_alias = u.new_value
 WHERE u.field_name = 'name'
   AND u.upd_when >= '2022-12-23'
   AND trim(coalesce(u.old_value, '')) <> ''
   -- the alias was written by the rename, not there before it
   AND substring(d.dalias_zdb_id FROM '^ZDB-DALIAS-(\d{6})-') >= to_char(u.upd_when - INTERVAL '1 day', 'YYMMDD')
 ORDER BY d.dalias_zdb_id, u.upd_when DESC;

DELETE FROM zdb_active_data
 USING tmp_wrong_previous_name t
 WHERE zactvd_zdb_id = t.dalias_zdb_id
   AND (lower(t.old_name) = lower(t.new_name)
        OR EXISTS (SELECT 1
                     FROM data_alias other
                    WHERE other.dalias_data_zdb_id = t.dalias_data_zdb_id
                      AND other.dalias_zdb_id <> t.dalias_zdb_id
                      AND other.dalias_alias_lower = lower(t.old_name))
        OR EXISTS (SELECT 1
                     FROM marker m
                    WHERE m.mrkr_zdb_id = t.dalias_data_zdb_id
                      AND lower(m.mrkr_name) = lower(t.old_name)));

UPDATE data_alias d
   SET dalias_alias = t.old_name
  FROM tmp_wrong_previous_name t
 WHERE d.dalias_zdb_id = t.dalias_zdb_id;

DROP TABLE tmp_wrong_previous_name;
