--liquibase formatted sql

--changeset cmpich:ZFIN-10369-antibody-duplicate-notes
--comment Some antibodies have the same note twice: same text, type and source publication. Keep the older note (the ZDB ID that sorts first) and delete the copies. Deleting from zdb_active_data cascades to external_note.

DELETE FROM zdb_active_data
 WHERE zactvd_zdb_id IN (
       SELECT extnote_zdb_id
         FROM (SELECT extnote_zdb_id,
                      row_number() OVER (PARTITION BY extnote_data_zdb_id,
                                                      extnote_note_type,
                                                      extnote_note,
                                                      extnote_source_zdb_id
                                             ORDER BY extnote_zdb_id) AS copy_number
                 FROM external_note
                WHERE extnote_data_zdb_id LIKE 'ZDB-ATB-%') notes
        WHERE copy_number > 1);

--changeset cmpich:ZFIN-10369-antibody-blank-public-comments
--comment An antibody public comment of only whitespace showed on the antibody page as a citation without a note. Clear those comments.

UPDATE marker
   SET mrkr_comments = NULL
 WHERE mrkr_type = 'ATB'
   AND mrkr_comments IS NOT NULL
   AND btrim(mrkr_comments, E' \t\r\n') = '';
