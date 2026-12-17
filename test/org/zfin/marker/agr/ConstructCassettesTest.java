package org.zfin.marker.agr;

import org.alliancegenome.curation_api.model.ingest.dto.CassetteDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.CassetteGenomicEntityAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.CassetteStrAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.ConstructCassetteAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.slotAnnotions.CassetteComponentSlotAnnotationDTO;
import org.junit.Test;
import org.zfin.construct.ConstructComponent;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * ZFIN-10616: ZFIN constructs as Alliance cassettes. The components are those of two constructs in the database
 * (construct_component rows, copied as they are, including their categories).
 */
public class ConstructCassettesTest {

    private static final String DATE = "2026-12-15T00:00:00Z";

    private static ConstructComponent component(String construct, int cassette, int order, String type, String category,
                                                String value, String zdbID) {
        ConstructComponent c = new ConstructComponent();
        c.setConstructZdbID(construct);
        c.setComponentCassetteNum(cassette);
        c.setComponentOrder(order);
        c.setType(ConstructComponent.Type.fromString(type));
        c.setComponentCategory(category);
        c.setComponentValue(value);
        c.setComponentZdbID(zdbID);
        return c;
    }

    /** Tg(hsp70l:GFP), ZDB-TGCONSTRCT-070117-157: one cassette. */
    private static List<ConstructComponent> hsp70lGfp() {
        String id = "ZDB-TGCONSTRCT-070117-157";
        return List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(id, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 3, "promoter of", "promoter component", "hsp70l", "ZDB-GENE-050321-1"),
            component(id, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 5, "coding sequence of", "coding sequence component", "GFP", "ZDB-EFG-070117-2"),
            component(id, 1, 6, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8"));
    }

    /**
     * Tg(rnu6-32:CRISPR1-dvl2,...,Xla.Eef1a1:EGFP), ZDB-TGCONSTRCT-250415-2: nine cassettes; 1, 2 and 9 here. The
     * "," that starts cassettes 2 and 9 is filed as a promoter component, not as a cassette delimiter.
     */
    private static List<ConstructComponent> nineCassettes() {
        String id = "ZDB-TGCONSTRCT-250415-2";
        List<ConstructComponent> components = new ArrayList<>(List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(id, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 3, "promoter of", "promoter component", "rnu6-32", "ZDB-NCRNAG-170717-6"),
            component(id, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 5, "coding sequence of", "coding component", "CRISPR1-dvl2", "ZDB-CRISPR-250403-4"),
            component(id, 2, 6, "controlled vocab component", "promoter component", ",", "ZDB-CV-150506-11"),
            component(id, 2, 7, "promoter of", "promoter component", "rnu6-32", "ZDB-NCRNAG-170717-6"),
            component(id, 2, 8, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 2, 9, "coding sequence of", "coding component", "CRISPR2-dvl2", "ZDB-CRISPR-250403-5"),
            component(id, 9, 34, "controlled vocab component", "promoter component", ",", "ZDB-CV-150506-11"),
            component(id, 9, 35, "controlled vocab component", "promoter component", "Xla.", "ZDB-CV-150506-14"),
            component(id, 9, 36, "text component", "promoter component", "Eef1a1", null),
            component(id, 9, 37, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 9, 38, "text component", "coding component", "EGFP", null),
            component(id, 9, 39, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8")));
        // stored order is not relied on
        java.util.Collections.reverse(components);
        return components;
    }

    @Test
    public void singleCassetteKeepsTheIdAllianceMigratedTo() {
        ConstructLinkMLInfo.CassetteSet set = ConstructLinkMLInfo.toCassettes("ZDB-TGCONSTRCT-070117-157", hsp70lGfp(), DATE,
            List.of("PMID:1"));

        assertEquals(1, set.cassettes().size());
        CassetteDTO cassette = set.cassettes().get(0);
        assertEquals("ZFIN:ZDB-TGCONSTRCT-070117-157_cas", cassette.getPrimaryExternalId());
        assertEquals("hsp70l:GFP", cassette.getCassetteSymbolDto().getDisplayText());
        assertEquals("nomenclature_symbol", cassette.getCassetteSymbolDto().getNameTypeName());
        assertEquals("ZFIN:ZDB-TGCONSTRCT-070117-157", cassette.getDataProviderDto().getCrossReferenceDto().getReferencedCurie());
        assertEquals(List.of("PMID:1"), cassette.getReferenceCuries());

        // the gene promoter is a genomic entity association; the EFG a free-text component
        CassetteGenomicEntityAssociationDTO gene = set.genomicEntities().get(0);
        assertEquals(1, set.genomicEntities().size());
        assertEquals("ZFIN:ZDB-TGCONSTRCT-070117-157_cas", gene.getCassetteIdentifier());
        assertEquals("ZFIN:ZDB-GENE-050321-1", gene.getGenomicEntityIdentifier());
        assertEquals("is_regulated_by", gene.getRelationName());

        List<CassetteComponentSlotAnnotationDTO> components = cassette.getCassetteComponentDtos();
        assertEquals(1, components.size());
        assertEquals("GFP", components.get(0).getComponentSymbol());
        assertEquals("expresses", components.get(0).getRelationName());

        assertEquals(0, set.strs().size());
        ConstructCassetteAssociationDTO link = set.constructCassettes().get(0);
        assertEquals("ZFIN:ZDB-TGCONSTRCT-070117-157", link.getConstructIdentifier());
        assertEquals("ZFIN:ZDB-TGCONSTRCT-070117-157_cas", link.getCassetteIdentifier());
        assertEquals("has_component", link.getRelationName());
    }

    @Test
    public void eachZfinCassetteBecomesItsOwnCassette() {
        ConstructLinkMLInfo.CassetteSet set = ConstructLinkMLInfo.toCassettes("ZDB-TGCONSTRCT-250415-2", nineCassettes(), DATE, List.of());

        assertEquals(List.of("ZFIN:ZDB-TGCONSTRCT-250415-2_cas1", "ZFIN:ZDB-TGCONSTRCT-250415-2_cas2",
                "ZFIN:ZDB-TGCONSTRCT-250415-2_cas9"),
            set.cassettes().stream().map(CassetteDTO::getPrimaryExternalId).toList());
        assertEquals(List.of("rnu6-32:CRISPR1-dvl2", "rnu6-32:CRISPR2-dvl2", "Xla.Eef1a1:EGFP"),
            set.cassettes().stream().map(c -> c.getCassetteSymbolDto().getDisplayText()).toList());
        assertEquals(set.cassettes().stream().map(CassetteDTO::getPrimaryExternalId).toList(),
            set.constructCassettes().stream().map(ConstructCassetteAssociationDTO::getCassetteIdentifier).toList());

        // the same promoter gene in two cassettes: one association per cassette
        assertEquals(List.of("ZFIN:ZDB-TGCONSTRCT-250415-2_cas1", "ZFIN:ZDB-TGCONSTRCT-250415-2_cas2"),
            set.genomicEntities().stream().map(CassetteGenomicEntityAssociationDTO::getCassetteIdentifier).toList());
        assertEquals(List.of("ZFIN:ZDB-NCRNAG-170717-6", "ZFIN:ZDB-NCRNAG-170717-6"),
            set.genomicEntities().stream().map(CassetteGenomicEntityAssociationDTO::getGenomicEntityIdentifier).toList());

        // CRISPRs listed as "coding sequence of" are cassette - STR associations
        assertEquals(List.of("ZFIN:ZDB-CRISPR-250403-4", "ZFIN:ZDB-CRISPR-250403-5"),
            set.strs().stream().map(CassetteStrAssociationDTO::getSequenceTargetingReagentIdentifier).toList());
        assertEquals(List.of("expresses", "expresses"),
            set.strs().stream().map(CassetteStrAssociationDTO::getRelationName).toList());

        // cassette 9 is all free text without relations: submitted, with only its symbol
        CassetteDTO ninth = set.cassettes().get(2);
        assertNull(ninth.getCassetteComponentDtos());
    }

    /**
     * Et1(E1B:GAL4FF,myl7:GFP), ZDB-ETCONSTRCT-130724-2: a prefix piece ("1"), a "," filed as a cassette delimiter,
     * and the closing ")" filed as a coding sequence component.
     */
    @Test
    public void wrapperPrefixAndSeparatorsAreNotPartOfTheSymbol() {
        String id = "ZDB-ETCONSTRCT-130724-2";
        List<ConstructComponent> components = List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Et", null),
            component(id, 1, 2, "text component", "prefix component", "1", null),
            component(id, 1, 3, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 4, "text component", "promoter component", "E1B", "ZDB-EREGION-181119-1"),
            component(id, 1, 5, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 6, "coding sequence of", "coding sequence component", "GAL4FF", "ZDB-EFG-080516-1"),
            component(id, 2, 7, "controlled vocab component", "cassette delimiter", ",", "ZDB-CV-150506-11"),
            component(id, 2, 8, "promoter of", "promoter component", "myl7", "ZDB-GENE-991019-3"),
            component(id, 2, 9, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 2, 10, "coding sequence of", "coding sequence component", "GFP", "ZDB-EFG-070117-2"),
            component(id, 2, 11, "controlled vocab component", "coding sequence component", ")", "ZDB-CV-150506-8"));
        assertEquals(List.of("E1B:GAL4FF", "myl7:GFP"),
            ConstructCassettes.split(components).stream().map(ConstructCassettes::symbol).toList());

        // E1B is stored as a text component, but points at an engineered region filed as the promoter: a free-text
        // cassette component regulating the cassette
        assertEquals("is_regulated_by", ConstructCassettes.relation(components.get(3)));
        assertEquals(ConstructCassettes.Target.COMPONENT, ConstructCassettes.target(components.get(3)));
        assertEquals(ConstructCassettes.Target.NONE, ConstructCassettes.target(components.get(4)));
        assertEquals(ConstructCassettes.Target.GENOMIC_ENTITY, ConstructCassettes.target(components.get(7)));
    }

    /** Tg4(EGFP), ZDB-TGCONSTRCT-210317-4: no promoter, but the ":" is stored. */
    @Test
    public void aColonWithNothingBeforeItIsDropped() {
        String id = "ZDB-TGCONSTRCT-210317-4";
        ConstructCassettes.Cassette cassette = new ConstructCassettes.Cassette(1, List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(id, 1, 2, "text component", "construct wrapper component", "4", null),
            component(id, 1, 3, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 5, "coding sequence of", "coding component", "EGFP", "ZDB-EFG-070117-1"),
            component(id, 1, 6, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8")));
        assertEquals("EGFP", ConstructCassettes.symbol(cassette));
    }

    @Test
    public void relationsAndTargets() {
        // ZDB-TGCONSTRCT-141113-2: the type with a trailing space maps like the others
        ConstructComponent oPre = component("ZDB-TGCONSTRCT-141113-2", 1, 21, "coding sequence of ", "coding sequence component",
            "oPRE", "ZDB-EFG-181218-3");
        assertEquals("expresses", ConstructCassettes.relation(oPre));
        assertEquals(ConstructCassettes.Target.COMPONENT, ConstructCassettes.target(oPre));

        // ZDB-ETCONSTRCT-110214-1: an engineered region as promoter is a free-text component
        ConstructComponent uas = component("ZDB-ETCONSTRCT-110214-1", 2, 7, "promoter of", "promoter component", "UAS",
            "ZDB-EREGION-070122-1");
        assertEquals("is_regulated_by", ConstructCassettes.relation(uas));
        assertEquals(ConstructCassettes.Target.COMPONENT, ConstructCassettes.target(uas));

        // a text component without an id stays out
        ConstructComponent et = component("ZDB-ETCONSTRCT-130724-2", 1, 1, "text component", "construct wrapper component", "Et", null);
        assertNull(ConstructCassettes.relation(et));
    }
}
