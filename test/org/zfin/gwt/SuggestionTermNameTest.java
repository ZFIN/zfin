package org.zfin.gwt;

import org.junit.Test;
import org.zfin.gwt.root.util.StringUtils;

import static org.junit.Assert.assertEquals;

/**
 * ZFIN-10689: the term name a lookup suggestion stands for. The strings are the lookup's own, from
 * the term page's Search Ontology box for "apoptotic".
 */
public class SuggestionTermNameTest {

    @Test
    public void aTermSuggestionGivesItsName() {
        assertEquals("apoptotic body ",
            StringUtils.termNameOfSuggestion("<!--apoptotic body --><strong>apoptotic</strong> body"));
    }

    @Test
    public void theWildcardOptionIsReturnedAsItIs() {
        assertEquals("*apopt*", StringUtils.termNameOfSuggestion("*apopt*"));
    }

    @Test
    public void noSuggestionIsEmpty() {
        assertEquals("", StringUtils.termNameOfSuggestion(null));
    }
}
