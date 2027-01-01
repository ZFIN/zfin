package org.zfin.gwt.lookup.ui;

import com.google.gwt.user.client.Window;
import org.zfin.gwt.root.dto.OntologyDTO;
import org.zfin.gwt.root.ui.SubmitAction;

/**
 */
public class TermSearchSubmitAction implements SubmitAction {

    private OntologyDTO ontology;

    public TermSearchSubmitAction(OntologyDTO ontology) {
        this.ontology = ontology;
    }

    public void doSubmit(String value) {
        if (value != null) {
            Window.open(termUrl(value, ontology), "_self", "");
        }
    }

    /**
     * Where a submitted value goes. A term ID or name opens the term page. Text with an asterisk is a
     * wildcard search: pressing Enter on the lookup's "*heart*" option submits that text, which
     * /term/{termID} would search in anatomy only, so it goes to the term search with this lookup's
     * ontologies, the way picking the option with the mouse does (ZFIN-10689). The selection handler
     * already sends its own "term?name=..." query, which is left alone.
     */
    static String termUrl(String value, OntologyDTO ontology) {
        String target = value;
        if (ontology != null && value.contains("*") && !value.startsWith("term?")) {
            target = "term?name=" + value.replace("*", "").trim() + "*&ontologyName=" + ontology.getDBName();
        }
        return "/action/ontology/term/" + target.replaceAll(" ", "%20");
    }
}
