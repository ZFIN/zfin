package org.zfin.indexer;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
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

    @Test
    public void aFailedApplyIsRolledBackAndFailsTheRun() {
        int[] rolledBack = {0};
        IllegalStateException cause = new IllegalStateException("duplicate key value violates unique constraint");
        try {
            UiIndexer.applyOrRollBack("[TermPhenotype]", "ui.term_phenotype_display",
                () -> { throw cause; }, () -> rolledBack[0]++);
            fail("a failed apply must fail the run");
        } catch (UiIndexer.ApplyFailedException e) {
            assertTrue(e instanceof UiIndexer.RunFailedException);
            assertTrue(e.getMessage(), e.getMessage().contains("ui.term_phenotype_display"));
            assertTrue(e.getMessage(), e.getMessage().contains("rolled back"));
            assertTrue(e.getMessage(), e.getMessage().contains("duplicate key"));
            assertSame(cause, e.getCause());
        }
        assertEquals(1, rolledBack[0]);
    }

    @Test
    public void aSuccessfulApplyIsNotRolledBack() {
        int[] rolledBack = {0};
        UiIndexer.applyOrRollBack("[TermPhenotype]", "ui.term_phenotype_display", () -> { }, () -> rolledBack[0]++);
        assertEquals(0, rolledBack[0]);
    }

    @Test
    public void aFailingRollbackDoesNotHideTheApplyFailure() {
        try {
            UiIndexer.applyOrRollBack("[TermPhenotype]", "ui.term_phenotype_display",
                () -> { throw new IllegalStateException("apply"); },
                () -> { throw new IllegalStateException("rollback"); });
            fail();
        } catch (UiIndexer.ApplyFailedException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("apply"));
            assertEquals(1, e.getCause().getSuppressed().length);
        }
    }

    @Test
    public void chebiResultMustHaveRowsFromBothQueries() {
        ChebiPhenotypeIndexer.requireBothSources("[ChebiPhenotype]", "ui.chebi_phenotype_display", 10, 20);
        try {
            ChebiPhenotypeIndexer.requireBothSources("[ChebiPhenotype]", "ui.chebi_phenotype_display", 0, 20);
            fail("no has_chebi_in_phenotype = true rows");
        } catch (UiIndexer.EmptyResultException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("true"));
            assertTrue(e.getMessage(), e.getMessage().contains("unchanged"));
        }
        try {
            ChebiPhenotypeIndexer.requireBothSources("[ChebiPhenotype]", "ui.chebi_phenotype_display", 10, 0);
            fail("no has_chebi_in_phenotype = false rows");
        } catch (UiIndexer.EmptyResultException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("false"));
        }
    }
}
