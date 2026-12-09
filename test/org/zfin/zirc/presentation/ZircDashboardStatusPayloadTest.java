package org.zfin.zirc.presentation;

import org.junit.Test;
import org.zfin.marker.Marker;
import org.zfin.zirc.entity.Gene;
import org.zfin.zirc.entity.LineSubmission;
import org.zfin.zirc.entity.Mutation;
import org.zfin.zirc.service.ZircCommentService;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * An open comment on a field of a mutation's child row (gene, variant, assay,
 * phenotype) marks the field In Progress, and that has to reach the mutation's
 * section header and the left nav as well (ZFIN-10673). Before the fix the
 * field said IP while the Genes header kept C, because the child forms' Groups
 * have no label and the child's overall was taken from its (empty) sections.
 */
public class ZircDashboardStatusPayloadTest {

    private static final long MUTATION_ID = 11L;
    private static final long GENE_ID = 22L;

    /** A mutation whose General / Mutagenesis fields and single gene are all filled in. */
    private static LineSubmission submissionWithOneCompleteGene() {
        Gene gene = new Gene();
        gene.setId(GENE_ID);
        Marker marker = new Marker();
        marker.setZdbID("ZDB-GENE-TEST-1");
        gene.setMutatedGene(marker);
        gene.setGenbankGenomicDna("NC_999999");

        Mutation mutation = new Mutation();
        mutation.setId(MUTATION_ID);
        mutation.setAlleleDesignation("ab123");
        mutation.setMutagenesisStage("F0");
        mutation.setMutagenesisProtocol("CRISPR/Cas9");
        mutation.setMutationType("indel");
        mutation.getGenes().add(gene);

        LineSubmission submission = new LineSubmission();
        submission.setZdbID("ZDB-ZIRC-TEST-1");
        submission.getMutations().add(mutation);
        return submission;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> entityStatus(Map<String, Object> payload, String key, long id, String name) {
        Map<String, Map<String, Map<String, String>>> perEntity =
                (Map<String, Map<String, Map<String, String>>>) payload.get(key);
        return perEntity.get(String.valueOf(id)).get(name);
    }

    /** The badge of the mutationNav entry (mutation or group) with this href, or null. */
    @SuppressWarnings("unchecked")
    private static Map<String, String> nav(Map<String, Object> payload, String href) {
        for (Map<String, Object> mutation : (List<Map<String, Object>>) payload.get("mutationNav")) {
            if (href.equals(mutation.get("href"))) return (Map<String, String>) mutation.get("status");
            for (Map<String, Object> group : (List<Map<String, Object>>) mutation.get("groups")) {
                if (href.equals(group.get("href"))) return (Map<String, String>) group.get("status");
            }
        }
        return null;
    }

    @Test
    public void withoutCommentsTheGenesSectionAndItsNavEntryAreComplete() {
        Map<String, Object> payload = ZircDashboardController.buildStatusPayload(
                submissionWithOneCompleteGene(), recIds -> Set.of());

        assertEquals("C", entityStatus(payload, "mutationSectionStatus", MUTATION_ID, "Genes").get("abbreviation"));
        assertEquals("C", nav(payload, "#mutation-1-genes").get("abbreviation"));
    }

    @Test
    public void anOpenCommentOnAGeneFieldClimbsToTheGenesSectionAndTheNav() {
        String openKey = ZircCommentService.fieldKey("ZIRC-GENE-" + GENE_ID, "mutatedGeneZdbID");
        Map<String, Object> payload = ZircDashboardController.buildStatusPayload(
                submissionWithOneCompleteGene(), recIds -> {
                    assertTrue("the gene's recId should be looked up, got " + recIds,
                            recIds.contains("ZIRC-GENE-" + GENE_ID));
                    return Set.of(openKey);
                });

        assertEquals("the field itself", "IP",
                entityStatus(payload, "geneFieldStatus", GENE_ID, "mutatedGeneZdbID").get("abbreviation"));
        assertEquals("the mutation's Genes section header", "IP",
                entityStatus(payload, "mutationSectionStatus", MUTATION_ID, "Genes").get("abbreviation"));
        assertEquals("the nav entry Mutation 1 > Genes", "IP",
                nav(payload, "#mutation-1-genes").get("abbreviation"));

        Map<String, String> mutationNav = nav(payload, "#mutation-1");
        assertNotNull("the nav entry Mutation 1", mutationNav);
        assertTrue("Mutation 1 can be no better than In Progress, got " + mutationNav,
                Set.of("IP", "M").contains(mutationNav.get("abbreviation")));
    }

    /**
     * The nav entries must carry the titles and hrefs dataPage.tag renders, in
     * the card's order, or the rebuilt nav would differ from (and link
     * elsewhere than) the one the page loaded with.
     */
    @Test
    @SuppressWarnings("unchecked")
    public void mutationNavListsTheMutationAndEachGroupAsTheTagDoes() {
        Map<String, Object> payload = ZircDashboardController.buildStatusPayload(
                submissionWithOneCompleteGene(), recIds -> Set.of());

        List<Map<String, Object>> nav = (List<Map<String, Object>>) payload.get("mutationNav");
        assertEquals(1, nav.size());
        assertEquals("Mutation 1", nav.get(0).get("title"));
        assertEquals("#mutation-1", nav.get(0).get("href"));

        List<Map<String, Object>> groups = (List<Map<String, Object>>) nav.get(0).get("groups");
        assertEquals(List.of("General", "Mutagenesis", "Genes", "Variants", "Genotyping Assays",
                        "Phenotypes", "Lethality", "Publications"),
                groups.stream().map(g -> g.get("title")).toList());
        assertEquals(List.of("#mutation-1-general", "#mutation-1-mutagenesis", "#mutation-1-genes",
                        "#mutation-1-variants", "#mutation-1-genotyping-assays", "#mutation-1-phenotypes",
                        "#mutation-1-lethality", "#mutation-1-publications"),
                groups.stream().map(g -> g.get("href")).toList());
        for (Map<String, Object> g : groups) {
            assertNotNull("no badge for " + g.get("title"), g.get("status"));
        }
    }
}
