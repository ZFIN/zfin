package org.zfin.antibody;

import org.junit.Test;
import org.zfin.AbstractDatabaseTest;
import org.zfin.ExternalNote;

import java.util.List;

import static org.junit.Assert.*;
import static org.zfin.repository.RepositoryFactory.getAntibodyRepository;

/**
 * Notes on the antibody page (ZFIN-10369). Changes to the antibody stay in the test transaction, which is rolled back.
 */
public class AntibodyPageNotesTest extends AbstractDatabaseTest {

    // Ab1-cetn
    private static final String ANTIBODY_ID = "ZDB-ATB-130117-1";

    @Test
    public void aPublicCommentOfOnlyWhitespaceIsNotShownAsANote() {
        Antibody antibody = getAntibodyRepository().getAntibodyByID(ANTIBODY_ID);
        antibody.setPublicComments("\n\n");

        List<ExternalNote> notes = AntibodyService.getNotesForPage(antibody);

        assertEquals(antibody.getExternalNotes().size(), notes.size());
        for (ExternalNote note : notes) {
            assertFalse("note without text: " + note.getZdbID(), note.getNote().isBlank());
        }
    }

    @Test
    public void aPublicCommentWithTextIsShownAsANote() {
        Antibody antibody = getAntibodyRepository().getAntibodyByID(ANTIBODY_ID);
        antibody.setPublicComments("Recognizes centrin in basal bodies.");

        List<ExternalNote> notes = AntibodyService.getNotesForPage(antibody);

        assertEquals(antibody.getExternalNotes().size() + 1, notes.size());
        ExternalNote comment = notes.get(notes.size() - 1);
        assertEquals("Recognizes centrin in basal bodies.", comment.getNote());
        assertEquals(AntibodyService.PUBLIC_COMMENT_PUBLICATION_ID, comment.getPublication().getZdbID());
    }
}
