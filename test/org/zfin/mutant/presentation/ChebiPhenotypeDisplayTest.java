package org.zfin.mutant.presentation;

import org.junit.Test;
import org.zfin.expression.Figure;
import org.zfin.expression.FigureFigure;
import org.zfin.mutant.PhenotypeStatementWarehouse;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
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

    /**
     * copyForDisplay copies field by field. A field added to the entity later would silently come out null/zero on
     * the page, so fill every non-static field with a non-default value by reflection and check that each one is
     * carried over (only the statement list is replaced on purpose).
     */
    @Test
    public void copyForDisplayCopiesEveryField() throws Exception {
        ChebiPhenotypeDisplay original = new ChebiPhenotypeDisplay();
        int n = 1;
        for (Field field : ChebiPhenotypeDisplay.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            field.setAccessible(true);
            field.set(original, sampleValue(field.getType(), n++));
        }

        List<PhenotypeStatementWarehouse> displayed = new ArrayList<>();
        ChebiPhenotypeDisplay copy = original.copyForDisplay(displayed);

        for (Field field : ChebiPhenotypeDisplay.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            field.setAccessible(true);
            Object expected = field.getName().equals("phenotypeStatements") ? displayed : field.get(original);
            Object actual = field.get(copy);
            if (expected instanceof Object[]) {
                assertArrayEquals("field " + field.getName() + " was not copied", (Object[]) expected, (Object[]) actual);
            } else if (field.getType().isPrimitive() || expected instanceof String || expected instanceof Boolean) {
                assertEquals("field " + field.getName() + " was not copied", expected, actual);
            } else {
                // entities override equals() with ZDB-ID logic that a blank instance can't answer: identity is what we mean
                assertSame("field " + field.getName() + " was not copied", expected, actual);
            }
        }
    }

    private static Object sampleValue(Class<?> type, int n) throws Exception {
        if (type == long.class) return 1000L + n;
        if (type == int.class) return 100 + n;
        if (type == boolean.class) return true;
        if (type == Boolean.class) return Boolean.TRUE;
        if (type == String.class) return "value" + n;
        if (type == String[].class) return new String[]{"a" + n, "b" + n};
        if (type == List.class) return new ArrayList<>(List.of(new PhenotypeStatementWarehouse()));
        // entities (Fish, Figure, Publication, Experiment, GenericTerm ...): real instances, compared by identity.
        // No class mocking: Mockito/Byte Buddy cannot mock concrete classes on Java 25.
        if (Figure.class.isAssignableFrom(type)) return new FigureFigure(); // Figure is abstract
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }
}
