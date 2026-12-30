package org.zfin.zirc.api;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.Test;
import org.zfin.zirc.api.jsonschema.ObjectSchema;
import org.zfin.zirc.api.uischema.Control;
import org.zfin.zirc.api.uischema.Group;
import org.zfin.zirc.api.uischema.Rule;
import org.zfin.zirc.api.uischema.UiSchemaElement;
import org.zfin.zirc.api.uischema.VerticalLayout;
import org.zfin.zirc.entity.Mutation;
import org.zfin.zirc.entity.Phenotype;
import org.zfin.zirc.entity.YesNoUnknown;
import org.zfin.zirc.service.LineSubmissionStatusComputer.FieldStatus;
import org.zfin.zirc.service.LineSubmissionStatusComputer.FieldStatusResult;
import org.zfin.zirc.service.MutationStatusComputer;
import org.zfin.zirc.service.PhenotypeStatusComputer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * ZFIN-10672: the lethality questions moved from the mutation's own Lethality
 * section into each phenotype, right after "Is phenotype background
 * dependent", and are recorded separately per phenotype.
 */
public class LethalityPerPhenotypeTest {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private static final String LETHAL = "#/properties/homozygousLethal";

    /** The detail questions, in the order the form asks them. */
    private static final List<String> DETAIL_PATHS = List.of(
            "lethalityStageTypical",
            "lethalitySpecificTimepoint",
            "lethalityWindowStart",
            "lethalityWindowEnd",
            "lethalityAdditionalInfo");

    private static List<Control> controls(UiSchemaElement root) {
        List<Control> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private static void collect(UiSchemaElement element, List<Control> out) {
        if (element instanceof Control c) {
            out.add(c);
        } else if (element instanceof Group g) {
            g.elements().forEach(e -> collect(e, out));
        } else if (element instanceof VerticalLayout v) {
            v.elements().forEach(e -> collect(e, out));
        }
    }

    private static List<String> scopes(UiSchemaElement root) {
        return controls(root).stream().map(Control::scope).toList();
    }

    private static List<String> groupLabels(UiSchemaElement root) {
        List<String> out = new ArrayList<>();
        if (root instanceof VerticalLayout v) {
            for (UiSchemaElement e : v.elements()) {
                if (e instanceof Group g && g.label() != null) {out.add(g.label());}
            }
        }
        return out;
    }

    @Test
    public void phenotypeFormAsksLethalityRightAfterBackgroundDependence() {
        List<String> scopes = scopes(ZircPhenotypeFormSchema.uiSchema());
        int background = scopes.indexOf("#/properties/backgroundDependent");
        int lethal = scopes.indexOf(LETHAL);
        assertTrue("phenotype form has no backgroundDependent control", background >= 0);
        assertTrue("phenotype form has no homozygousLethal control", lethal >= 0);
        // Only the background comment (revealed on "yes") sits between them.
        assertEquals(List.of("#/properties/backgroundDependent",
                        "#/properties/backgroundComment",
                        LETHAL),
                scopes.subList(background, lethal + 1));

        List<String> details = DETAIL_PATHS.stream().map(p -> "#/properties/" + p).toList();
        assertEquals(details, scopes.subList(lethal + 1, lethal + 1 + details.size()));
    }

    @Test
    public void lethalityDetailsOnlyShowOnAnExplicitYes() {
        Map<String, Control> byScope = new java.util.HashMap<>();
        controls(ZircPhenotypeFormSchema.uiSchema()).forEach(c -> byScope.put(c.scope(), c));

        assertNull("the question itself is always shown", byScope.get(LETHAL).rule());
        for (String path : DETAIL_PATHS) {
            Rule rule = byScope.get("#/properties/" + path).rule();
            assertNotNull(path + " has no reveal rule", rule);
            assertEquals(Rule.Effect.SHOW, rule.effect());
            Rule.RuleCondition condition = (Rule.RuleCondition) rule.condition();
            assertEquals(LETHAL, condition.scope());
            assertEquals(Map.of("const", true), condition.schema());
        }
    }

    @Test
    public void mutationFormNoLongerHasLethality() {
        assertFalse(groupLabels(ZircMutationFormSchema.uiSchema()).contains("Lethality"));
        assertTrue(scopes(ZircMutationFormSchema.uiSchema()).stream()
                .noneMatch(s -> s.toLowerCase().contains("lethal")));

        ObjectSchema schema = (ObjectSchema) ZircMutationFormSchema.schema();
        assertTrue(schema.properties().keySet().stream()
                .noneMatch(k -> k.toLowerCase().contains("lethal")));
        // A PATCH to the old path is rejected as an unknown field.
        assertNull(ZircMutationFormSchema.FIELDS.get("/homozygousLethal"));
    }

    @Test
    public void everyLethalityQuestionIsAPatchablePhenotypeField() {
        ObjectSchema schema = (ObjectSchema) ZircPhenotypeFormSchema.schema();
        assertTrue(schema.properties().containsKey("homozygousLethal"));
        for (String path : DETAIL_PATHS) {
            assertTrue(path + " missing from the phenotype schema", schema.properties().containsKey(path));
        }

        Phenotype p = new Phenotype();
        ZircPhenotypeFormSchema.FIELDS.get("/homozygousLethal").write().accept(p, NODES.booleanNode(true));
        int i = 0;
        for (String path : DETAIL_PATHS) {
            ZircPhenotypeFormSchema.FieldDescriptor d = ZircPhenotypeFormSchema.FIELDS.get("/" + path);
            assertNotNull("no FIELDS entry for /" + path, d);
            d.write().accept(p, NODES.textNode("  value " + i + "  "));
            assertEquals("trimmed on the way in", NODES.textNode("value " + i), d.read().apply(p));
            d.write().accept(p, NODES.textNode(" "));
            assertEquals("blank clears it", NODES.nullNode(), d.read().apply(p));
            i++;
        }
        assertEquals(YesNoUnknown.YES, p.getHomozygousLethal());
    }

    @Test
    public void phenotypesOfOneMutationAnswerIndependently() {
        Phenotype zygotic = new Phenotype();
        Phenotype maternalZygotic = new Phenotype();
        ZircPhenotypeFormSchema.FIELDS.get("/homozygousLethal").write().accept(zygotic, NODES.booleanNode(true));
        ZircPhenotypeFormSchema.FIELDS.get("/lethalityStageTypical").write().accept(zygotic, NODES.textNode("larval"));
        ZircPhenotypeFormSchema.FIELDS.get("/homozygousLethal").write().accept(maternalZygotic, NODES.booleanNode(false));

        assertEquals(YesNoUnknown.YES, zygotic.getHomozygousLethal());
        assertEquals("larval", zygotic.getLethalityStageTypical());
        assertEquals(YesNoUnknown.NO, maternalZygotic.getHomozygousLethal());
        assertNull(maternalZygotic.getLethalityStageTypical());
    }

    @Test
    public void lethalityIsOptionalOnThePhenotype() {
        Phenotype p = new Phenotype();
        p.setDescription("small eyes");

        FieldStatusResult r = PhenotypeStatusComputer.compute(p);

        assertEquals(FieldStatus.COMPLETE, r.byField().get("homozygousLethal"));
        for (String path : DETAIL_PATHS) {
            assertEquals(path, FieldStatus.COMPLETE, r.byField().get(path));
        }
        assertEquals(FieldStatus.COMPLETE, r.overall());
    }

    @Test
    public void mutationStatusHasNoLethalitySection() {
        FieldStatusResult r = MutationStatusComputer.compute(new Mutation());
        assertFalse(r.bySection().containsKey("Lethality"));
        assertEquals(List.of("General", "Mutagenesis", "Genes", "Variants",
                        "Genotyping Assays", "Phenotypes", "Publications"),
                List.copyOf(r.bySection().keySet()));
    }
}
