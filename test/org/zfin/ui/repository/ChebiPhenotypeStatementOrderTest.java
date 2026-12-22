package org.zfin.ui.repository;

import org.junit.Test;
import org.zfin.mutant.PhenotypeStatementWarehouse;

import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * ZFIN-10368: the statements of a Chebi phenotype row are listed in a fixed order, whatever order the rows of
 * ui.chebi_phenotype_warehouse_association come back in.
 */
public class ChebiPhenotypeStatementOrderTest {

    private static PhenotypeStatementWarehouse statement(long id, String shortName) {
        return new PhenotypeStatementWarehouse() {
            @Override
            public long getId() {
                return id;
            }

            @Override
            public String getShortName() {
                return shortName;
            }
        };
    }

    @Test
    public void sortedByShortNameIgnoringCaseThenId() {
        var b = statement(5, "b");
        var a2 = statement(9, "A");
        var a1 = statement(3, "a");
        var none = statement(1, null);
        assertEquals(List.of(none, a1, a2, b), HibernateDiseasePageRepository.sortedForDisplay(List.of(b, a2, none, a1)));
        assertEquals(List.of(none, a1, a2, b), HibernateDiseasePageRepository.sortedForDisplay(List.of(a1, a2, b, none)));
    }
}
