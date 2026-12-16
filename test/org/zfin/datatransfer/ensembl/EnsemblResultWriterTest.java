package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** The parts of the result writer that need no database (the diff itself is SQL, checked against the database by hand). */
public class EnsemblResultWriterTest {

    @Test
    public void theSummaryLineNamesTheThreeCounts() {
        assertEquals("gene results desired=20 deleted=2 inserted=3", new EnsemblResultWriter.Counts(20, 2, 3).toString());
    }

    @Test
    public void theComparedColumnsLeaveOutTheKeyAndTheDate() {
        assertFalse(EnsemblResultWriter.COLUMNS.contains("elgr_pk_id"));
        assertFalse(EnsemblResultWriter.COLUMNS.contains("elgr_run_date"));
        assertEquals(17, EnsemblResultWriter.COLUMNS.split(",").length);
    }
}
