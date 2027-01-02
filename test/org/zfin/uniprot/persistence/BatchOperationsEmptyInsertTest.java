package org.zfin.uniprot.persistence;

import org.junit.Test;

import java.util.List;

/**
 * ZFIN-10580: a bulk insert with nothing to insert must be a no-op. It used to throw
 * ArrayIndexOutOfBoundsException (the constructor reads the column names from the first row), which failed the whole
 * secondary load on a rerun when every planned protein_to_interpro row was filtered out.
 * No database is open in these tests, so any attempt to run SQL would fail them.
 */
public class BatchOperationsEmptyInsertTest {

    @Test
    public void bulkInsertOfNoRowsDoesNothing() {
        BatchOperations.bulkInsert("protein_to_interpro", List.of());
    }

    @Test
    public void bulkInsertOfNullDoesNothing() {
        BatchOperations.bulkInsert("protein_to_interpro", null);
    }

    @Test
    public void loadRowsIntoTableOfNoRowsDoesNothing() {
        BatchOperations.loadRowsIntoTable("temp_bulk_delete_protein", List.of());
    }

    @Test
    public void bulkDeleteOfNoRowsStillDoesNothing() {
        BatchOperations.bulkDelete("protein_to_interpro", List.of("pti_uniprot_id", "pti_interpro_id"), List.of());
    }
}
