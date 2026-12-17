package org.zfin.indexer;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * ZFIN-10368: an in-place indexer refuses an empty result before it touches its tables, and says which tables.
 */
public class UiIndexerEmptyResultTest {

    @Test
    public void emptyResultIsRefusedAndNamesTheTable() {
        try {
            UiIndexer.requireNotEmpty("[TermPhenotype]", "ui.term_phenotype_display", List.of());
            fail("an empty result must be refused");
        } catch (UiIndexer.EmptyResultException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ui.term_phenotype_display"));
            assertTrue(e.getMessage(), e.getMessage().contains("[TermPhenotype]"));
            assertTrue(e.getMessage(), e.getMessage().contains("unchanged"));
        }
    }

    @Test
    public void nonEmptyResultIsAccepted() {
        UiIndexer.requireNotEmpty("[TermPhenotype]", "ui.term_phenotype_display", List.of("one row"));
    }
}
