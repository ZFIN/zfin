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
        // GFP is an engineered foreign gene: no species
        assertNull(components.get(0).getTaxonCurie());
        assertNull(components.get(0).getTaxonText());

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

        // cassette 9 is text without ids; each piece that is a whole name is a free-text component, with the
        // species prefix in front of it and no species
        CassetteDTO ninth = set.cassettes().get(2);
        List<CassetteComponentSlotAnnotationDTO> free = ninth.getCassetteComponentDtos();
        assertEquals(List.of("Xla.Eef1a1", "EGFP"), free.stream().map(CassetteComponentSlotAnnotationDTO::getComponentSymbol).toList());
        assertEquals(List.of("is_regulated_by", "expresses"), free.stream().map(CassetteComponentSlotAnnotationDTO::getRelationName).toList());
        assertNull(free.get(0).getTaxonCurie());
        assertNull(free.get(1).getTaxonCurie());
    }

    /** Tg(fabp2:Hsa.B4GALT1-TagRFPT), ZDB-TGCONSTRCT-201211-7: B4GALT1 is text without an id (ZFIN-10616, Holly). */
    @Test
    public void textWithoutIdThatIsAWholeNameIsAComponent() {
        String id = "ZDB-TGCONSTRCT-201211-7";
        List<ConstructComponent> components = List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(id, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 3, "promoter of", "promoter component", "fabp2", "ZDB-GENE-991019-5"),
            component(id, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 5, "controlled vocab component", "coding component", "Hsa.", "ZDB-CV-150506-13"),
            component(id, 1, 6, "text component", "coding component", "B4GALT1", null),
            component(id, 1, 7, "text component", "coding component", "-", null),
            component(id, 1, 8, "coding sequence of", "coding component", "TagRFPT", "ZDB-EFG-160519-3"),
            component(id, 1, 9, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8"));
        ConstructLinkMLInfo.CassetteSet set = ConstructLinkMLInfo.toCassettes(id, components, DATE, List.of());

        CassetteDTO cassette = set.cassettes().get(0);
        assertEquals("ZFIN:ZDB-TGCONSTRCT-201211-7_cas", cassette.getPrimaryExternalId());
        assertEquals("fabp2:Hsa.B4GALT1-TagRFPT", cassette.getCassetteSymbolDto().getDisplayText());
        List<CassetteComponentSlotAnnotationDTO> free = cassette.getCassetteComponentDtos();
        assertEquals(List.of("Hsa.B4GALT1", "TagRFPT"), free.stream().map(CassetteComponentSlotAnnotationDTO::getComponentSymbol).toList());
        assertEquals(List.of("expresses", "expresses"), free.stream().map(CassetteComponentSlotAnnotationDTO::getRelationName).toList());
        assertEquals(List.of("ZFIN:ZDB-GENE-991019-5"),
            set.genomicEntities().stream().map(CassetteGenomicEntityAssociationDTO::getGenomicEntityIdentifier).toList());
    }

    /** Tg(-6dld:GFP), ZDB-TGCONSTRCT-070117-32: wrapper and "(-" stored as text in the promoter category. */
    @Test
    public void wrapperStoredAsPromoterTextIsNotPartOfTheCassette() {
        String id = "ZDB-TGCONSTRCT-070117-32";
        List<ConstructComponent> components = List.of(
            component(id, 1, 1, "text component", "promoter component", "Tg", null),
            component(id, 1, 2, "text component", "promoter component", "(-", null),
            component(id, 1, 3, "text component", "promoter component", "6", null),
            component(id, 1, 4, "promoter of", "promoter component", "dld", "ZDB-GENE-990415-47"),
            component(id, 1, 5, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 6, "coding sequence of", "coding sequence component", "GFP", "ZDB-EFG-070117-2"),
            component(id, 1, 7, "controlled vocab component", "coding sequence component", ")", "ZDB-CV-150506-8"));
        ConstructCassettes.Cassette cassette = ConstructCassettes.split(components).get(0);
        assertEquals("-6dld:GFP", ConstructCassettes.symbol(cassette));
        assertEquals(List.of("dld", "GFP"), ConstructCassettes.parts(cassette).stream().map(ConstructCassettes.Part::symbol).toList());
    }

    /** Tg(hsp70l:mCherry-2A-dnHsa.YAP1_S87A), ZDB-TGCONSTRCT-200212-16: a modifier and a species prefix (ZFIN-10616, Holly). */
    @Test
    public void textWithoutIdAfterAModifierAndASpeciesPrefixIsAComponent() {
        String id = "ZDB-TGCONSTRCT-200212-16";
        List<ConstructComponent> components = List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(id, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 3, "promoter of", "promoter component", "hsp70l", "ZDB-GENE-050321-1"),
            component(id, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(id, 1, 5, "coding sequence of", "coding component", "mCherry", "ZDB-EFG-080214-1"),
            component(id, 1, 6, "text component", "coding component", "-", null),
            component(id, 1, 7, "coding sequence of", "coding component", "2A", "ZDB-EREGION-130520-1"),
            component(id, 1, 8, "text component", "coding component", "-", null),
            component(id, 1, 9, "controlled vocab component", "coding component", "dn", "ZDB-CV-150506-1"),
            component(id, 1, 10, "controlled vocab component", "coding component", "Hsa.", "ZDB-CV-150506-13"),
            component(id, 1, 11, "text component", "coding component", "YAP1_S87A", null),
            component(id, 1, 12, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8"));
        ConstructLinkMLInfo.CassetteSet set = ConstructLinkMLInfo.toCassettes(id, components, DATE, List.of());

        CassetteDTO cassette = set.cassettes().get(0);
        assertEquals("hsp70l:mCherry-2A-dnHsa.YAP1_S87A", cassette.getCassetteSymbolDto().getDisplayText());
        List<CassetteComponentSlotAnnotationDTO> free = cassette.getCassetteComponentDtos();
        assertEquals(List.of("mCherry", "2A", "dnHsa.YAP1_S87A"), free.stream().map(CassetteComponentSlotAnnotationDTO::getComponentSymbol).toList());
        assertEquals(List.of("expresses", "expresses", "expresses"), free.stream().map(CassetteComponentSlotAnnotationDTO::getRelationName).toList());
        assertNull(free.get(2).getTaxonCurie());
    }

    /** 10x in 10xUAS and td in tdTomato are only part of a name. */
    @Test
    public void textWithoutIdThatIsPartOfANameIsNotAComponent() {
        String id = "ZDB-TGCONSTRCT-120413-1";
        List<ConstructComponent> components = List.of(
            component(id, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(id, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(id, 1, 3, "text component", "promoter component", "10x", null),
            component(id, 1, 4, "promoter of", "promoter component", "UAS", "ZDB-EREGION-070122-1"));
        List<ConstructCassettes.Part> parts = ConstructCassettes.parts(ConstructCassettes.split(components).get(0));
        assertEquals(List.of("UAS"), parts.stream().map(ConstructCassettes.Part::symbol).toList());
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

    /**
     * Text without an id typed "coding sequence of" is checked like other text: the "-" in Tg(-0.8myl7:NLS-DsRedx)
     * (ZDB-TGCONSTRCT-110222-3) and the 6S of GCaMP6S in Tg(en.sill,hsp70l:GCaMP6S) (ZDB-TGCONSTRCT-191120-3) are
     * not components (ZFIN-10616 review).
     */
    @Test
    public void textWithoutIdTypedAsCodingSequenceIsOnlyAComponentWhenItIsAWholeName() {
        String dsRed = "ZDB-TGCONSTRCT-110222-3";
        List<ConstructComponent> dsRedComponents = List.of(
            component(dsRed, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(dsRed, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(dsRed, 1, 3, "text component", "promoter component", "-", null),
            component(dsRed, 1, 4, "text component", "promoter component", "0", null),
            component(dsRed, 1, 5, "controlled vocab component", "promoter component", ".", "ZDB-CV-150506-4"),
            component(dsRed, 1, 6, "text component", "promoter component", "8", null),
            component(dsRed, 1, 7, "promoter of", "promoter component", "myl7", "ZDB-GENE-991019-3"),
            component(dsRed, 1, 8, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(dsRed, 1, 9, "coding sequence of", "coding component", "NLS", "ZDB-EREGION-110816-1"),
            component(dsRed, 1, 10, "coding sequence of", "coding component", "-", null),
            component(dsRed, 1, 11, "coding sequence of", "coding component", "DsRedx", "ZDB-EFG-081029-1"),
            component(dsRed, 1, 12, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8"));
        assertEquals(List.of("myl7", "NLS", "DsRedx"),
            ConstructCassettes.parts(ConstructCassettes.split(dsRedComponents).get(0)).stream().map(ConstructCassettes.Part::symbol).toList());

        String gcamp = "ZDB-TGCONSTRCT-191120-3";
        List<ConstructComponent> gcampComponents = List.of(
            component(gcamp, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(gcamp, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(gcamp, 1, 3, "promoter of", "promoter component", "en.sill", "ZDB-ENHANCER-191120-1"),
            component(gcamp, 1, 4, "controlled vocab component", "promoter component", ",", "ZDB-CV-150506-11"),
            component(gcamp, 1, 5, "coding sequence of", "promoter component", "hsp70l", "ZDB-GENE-050321-1"),
            component(gcamp, 1, 6, "text component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(gcamp, 1, 7, "text component", "coding sequence component", "GCaMP", "ZDB-EFG-120320-3"),
            component(gcamp, 1, 8, "coding sequence of", "promoter component", "6S", null),
            component(gcamp, 1, 9, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8"));
        ConstructCassettes.Cassette cassette = ConstructCassettes.split(gcampComponents).get(0);
        assertEquals(List.of("en.sill", "hsp70l", "GCaMP"),
            ConstructCassettes.parts(cassette).stream().map(ConstructCassettes.Part::symbol).toList());
        assertEquals(ConstructCassettes.Target.NONE, ConstructCassettes.target(gcampComponents.get(7)));
    }

    /**
     * A parenthesis without a partner is dropped, a matched pair kept: Tg(sox10:irf6_R84H,myl7:EGFP))
     * (ZDB-TGCONSTRCT-130911-4) stores a stray "))"; Tg(hsp70l:zCas9-2A-EGFP,5x(U6:sgRNA)) (ZDB-TGCONSTRCT-180926-2)
     * has a nested pair, stored joined to U6 and sgRNA (ZFIN-10616 review).
     */
    @Test
    public void unmatchedParenthesesAreNotPartOfSymbols() {
        String stray = "ZDB-TGCONSTRCT-130911-4";
        List<ConstructComponent> strayComponents = List.of(
            component(stray, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(stray, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(stray, 1, 3, "promoter of", "promoter component", "sox10", "ZDB-GENE-011207-1"),
            component(stray, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(stray, 1, 5, "text component", "coding sequence component", "irf6_R84H", null),
            component(stray, 2, 6, "controlled vocab component", "cassette delimiter", ",", "ZDB-CV-150506-11"),
            component(stray, 2, 7, "promoter of", "promoter component", "myl7", "ZDB-GENE-991019-3"),
            component(stray, 2, 8, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(stray, 2, 9, "coding sequence of", "coding sequence component", "EGFP", "ZDB-EFG-070117-1"),
            component(stray, 2, 10, "text component", "coding sequence component", "))", null));
        assertEquals(List.of("sox10:irf6_R84H", "myl7:EGFP"),
            ConstructCassettes.split(strayComponents).stream().map(ConstructCassettes::symbol).toList());

        String nested = "ZDB-TGCONSTRCT-180926-2";
        List<ConstructComponent> nestedComponents = List.of(
            component(nested, 1, 1, "text component", "construct wrapper component", "Tg", null),
            component(nested, 1, 2, "controlled vocab component", "construct wrapper component", "(", "ZDB-CV-150506-7"),
            component(nested, 1, 3, "promoter of", "promoter component", "hsp70l", "ZDB-GENE-050321-1"),
            component(nested, 1, 4, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(nested, 1, 5, "coding sequence of", "coding component", "zCas9", "ZDB-EFG-141121-1"),
            component(nested, 1, 6, "text component", "coding component", "-", null),
            component(nested, 1, 7, "coding sequence of", "coding component", "2A", "ZDB-EREGION-130520-1"),
            component(nested, 1, 8, "text component", "coding component", "-", null),
            component(nested, 1, 9, "coding sequence of", "coding component", "EGFP", "ZDB-EFG-070117-1"),
            component(nested, 2, 10, "controlled vocab component", "promoter component", ",", "ZDB-CV-150506-11"),
            component(nested, 2, 11, "text component", "promoter component", "5x(U6", null),
            component(nested, 2, 12, "controlled vocab component", "promoter component", ":", "ZDB-CV-150506-10"),
            component(nested, 2, 13, "text component", "coding component", "sgRNA)", null),
            component(nested, 2, 14, "controlled vocab component", "construct wrapper component", ")", "ZDB-CV-150506-8"));
        List<ConstructCassettes.Cassette> cassettes = ConstructCassettes.split(nestedComponents);
        assertEquals(List.of("hsp70l:zCas9-2A-EGFP", "5x(U6:sgRNA)"), cassettes.stream().map(ConstructCassettes::symbol).toList());
        List<ConstructCassettes.Part> parts = ConstructCassettes.parts(cassettes.get(1));
        assertEquals(List.of("U6", "sgRNA"), parts.stream().map(ConstructCassettes.Part::symbol).toList());
        assertEquals(List.of("is_regulated_by", "expresses"), parts.stream().map(ConstructCassettes.Part::relation).toList());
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

        // no species for engineered foreign genes, engineered regions and text without an id; zebrafish regions
        // keep theirs. Eef1a1 / EGFP from Tg(...,Xla.Eef1a1:EGFP) are text without an id.
        ConstructComponent gal4 = component("ZDB-GTCONSTRCT-201012-1", 1, 8, "coding sequence of", "coding component", "GAL4",
            "ZDB-EFG-080319-1");
        ConstructComponent twoA = component("ZDB-GTCONSTRCT-201012-1", 1, 6, "coding sequence of", "coding component", "2A",
            "ZDB-EREGION-130520-1");
        ConstructComponent enhancer = component("ZDB-TGCONSTRCT-110201-1", 1, 3, "promoter of", "promoter component",
            "en.crest1", "ZDB-ENHANCER-190923-1");
        assertNull(ConstructCassettes.taxon(gal4));
        assertNull(ConstructCassettes.taxon(twoA));
        assertNull(ConstructCassettes.taxon(uas));
        assertEquals("NCBITaxon:7955", ConstructCassettes.taxon(enhancer));
        for (ConstructComponent c : nineCassettes()) {
            if (c.getComponentZdbID() == null) {
                assertNull(c.getComponentValue(), ConstructCassettes.taxon(c));
            }
        }

        // a text component without an id stays out
        ConstructComponent et = component("ZDB-ETCONSTRCT-130724-2", 1, 1, "text component", "construct wrapper component", "Et", null);
        assertNull(ConstructCassettes.relation(et));
    }
}
