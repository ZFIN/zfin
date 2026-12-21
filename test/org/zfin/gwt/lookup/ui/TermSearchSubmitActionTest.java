package org.zfin.gwt.lookup.ui;

import org.junit.Test;
import org.zfin.gwt.root.dto.OntologyDTO;

import static org.junit.Assert.assertEquals;

/**
 * ZFIN-10689: the term page's Search Ontology box (AO, GO, DO and ChEBI).
 */
public class TermSearchSubmitActionTest {

    private static final String AOGODOCHEBI =
        "zebrafish_anatomy,cellular_component,molecular_function,biological_process,disease_ontology,chebi_ontology";

    @Test
    public void wildcardTextSearchesTheLookupsOntologies() {
        assertEquals("/action/ontology/term/term?name=apoptotic*&ontologyName=" + AOGODOCHEBI,
            TermSearchSubmitAction.termUrl("*apoptotic*", OntologyDTO.AOGODOCHEBI));
    }

    @Test
    public void wildcardTextWithSpacesIsEscaped() {
        assertEquals("/action/ontology/term/term?name=heart%20tube*&ontologyName=" + AOGODOCHEBI,
            TermSearchSubmitAction.termUrl("*heart tube*", OntologyDTO.AOGODOCHEBI));
    }

    @Test
    public void theSelectionHandlersQueryIsLeftAlone() {
        assertEquals("/action/ontology/term/term?name=apoptotic*&ontologyName=" + AOGODOCHEBI,
            TermSearchSubmitAction.termUrl("term?name=apoptotic*&ontologyName=" + AOGODOCHEBI, OntologyDTO.AOGODOCHEBI));
    }

    @Test
    public void aTermIdOpensTheTermPage() {
        assertEquals("/action/ontology/term/ZFA:0000114",
            TermSearchSubmitAction.termUrl("ZFA:0000114", OntologyDTO.AOGODOCHEBI));
    }
}
