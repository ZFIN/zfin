package org.zfin.ontology.presentation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * ZFIN-10689: the lookup's wildcard option is "*heart*"; cutting at the first asterisk left nothing.
 */
public class OntologyTermDetailControllerTest {

    @Test
    public void asterisksAreDroppedWhereverTheyAre() {
        assertEquals("heart", OntologyTermDetailController.wildcardQuery("*heart*"));
        assertEquals("heart", OntologyTermDetailController.wildcardQuery("heart*"));
        assertEquals("heart tube", OntologyTermDetailController.wildcardQuery("*heart tube*"));
    }

    @Test
    public void aNameWithoutAsteriskIsNoWildcard() {
        assertNull(OntologyTermDetailController.wildcardQuery("heart"));
    }

    @Test
    public void onlyAsterisksIsAnEmptyQuery() {
        assertEquals("", OntologyTermDetailController.wildcardQuery("*"));
    }
}
