package org.zfin.mutant.presentation;

import org.junit.Test;
import org.zfin.mutant.PhenotypeStatementWarehouse;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

/**
 * ZFIN-10368: the Chebi phenotype page shows one statement per display name. It must do that on a copy;
 * setting the shortened list on the managed entity made Hibernate rewrite
 * ui.chebi_phenotype_warehouse_association when the request committed.
 */
public class ChebiPhenotypeDisplayTest {

    @Test
    public void copyForDisplayLeavesTheOriginalStatementsAlone() {
        PhenotypeStatementWarehouse first = new PhenotypeStatementWarehouse();
        PhenotypeStatementWarehouse second = new PhenotypeStatementWarehouse();
        List<PhenotypeStatementWarehouse> managedList = new ArrayList<>(List.of(first, second));

        ChebiPhenotypeDisplay original = new ChebiPhenotypeDisplay();
        original.setId(42L);
        original.setPhenotypeStatements(managedList);
        original.setNumberOfFigs(3);
        original.setNumberOfPubs(2);
        original.setHasChebiInPhenotype(true);
        original.setPhenotypeStatementSearch("a|b");
        original.setConditionSearch("condition");

        List<PhenotypeStatementWarehouse> displayed = List.of(first);
        ChebiPhenotypeDisplay copy = original.copyForDisplay(displayed);

        // the page shows the shortened list ...
        assertSame(displayed, copy.getPhenotypeStatements());
        // ... the entity Hibernate manages still has all its statements, as the same list object
        assertSame(managedList, original.getPhenotypeStatements());
        assertEquals(2, original.getPhenotypeStatements().size());
        assertNotSame(original, copy);

        // everything else is shown as it is
        assertEquals(42L, copy.getId());
        assertEquals(3, copy.getNumberOfFigs());
        assertEquals(2, copy.getNumberOfPubs());
        assertEquals(Boolean.TRUE, copy.getHasChebiInPhenotype());
        assertEquals("a|b", copy.getPhenotypeStatementSearch());
        assertEquals("condition", copy.getConditionSearch());
    }
}
