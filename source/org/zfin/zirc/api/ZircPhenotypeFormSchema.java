package org.zfin.zirc.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.zfin.zirc.api.jsonschema.BooleanSchema;
import org.zfin.zirc.api.jsonschema.JsonSchema;
import org.zfin.zirc.api.jsonschema.NumberSchema;
import org.zfin.zirc.api.jsonschema.ObjectSchema;
import org.zfin.zirc.api.jsonschema.StringSchema;
import org.zfin.zirc.api.jsonschema.YesNoUnknownSchema;
import org.zfin.zirc.api.uischema.Control;
import org.zfin.zirc.api.uischema.Group;
import org.zfin.zirc.api.uischema.Options;
import org.zfin.zirc.api.uischema.Rule;
import org.zfin.zirc.api.uischema.UiSchemaElement;
import org.zfin.zirc.api.uischema.VerticalLayout;
import org.zfin.zirc.entity.Phenotype;
import org.zfin.zirc.entity.YesNoUnknown;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Single source of truth for the per-phenotype edit form (M8.1). Same
 * shape as {@link ZircLesionFormSchema} but without a type matrix —
 * the field layout is the same for every phenotype.
 *
 * <p>{@code segregation} and {@code type} are single-valued scalar
 * {@code text} columns; both render with the {@code selectWithOther}
 * dropdown (segregation closed, type with an Other free-text option).
 *
 * <p>The timing values are always integer hpf on the wire, mirroring the
 * alt-branch (ZFIN-10265) decision. {@code timeUnit} records the unit the
 * submitter picked on the {@code phenotypeTiming} row (hpf, dpf or mpf), so
 * the form shows the window back the way it was entered (ZFIN-10671).
 */
public final class ZircPhenotypeFormSchema {

    private ZircPhenotypeFormSchema() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Read + write for one form-schema path on a Phenotype. */
    public record FieldDescriptor(
            Function<Phenotype, JsonNode> read,
            BiConsumer<Phenotype, JsonNode> write) {
    }

    /**
     * Canonical segregation patterns (ZFIN-10348). Rendered as a closed
     * selectWithOther dropdown (no Other) — one inheritance pattern per
     * phenotype. The {@link #NON_MENDELIAN} value gates the Non-Mendelian
     * %/comment reveal.
     */
    private static final List<String> SEGREGATION_OPTIONS = List.of(
            "Mendelian recessive",
            "Mendelian dominant",
            "Non-Mendelian");

    private static final String NON_MENDELIAN = "Non-Mendelian";

    /**
     * Canonical phenotype types (ZFIN-10349). Rendered as a selectWithOther
     * dropdown with an "Other" free-text entry for values outside the list.
     * One type per phenotype.
     */
    /**
     * Cap on uploaded images per phenotype (ZFIN-10449). Published to the
     * client as the attachments array's maxItems, so the widget's disabled
     * state and the server's rejection agree. Same value as the assay cap;
     * separate constant because it is a per-owner policy, not a shared one.
     */
    public static final int MAX_ATTACHMENTS_PER_PHENOTYPE = 10;

    /** Heading over the upload section, per ZFIN-10449's mockup. */
    private static final String IMAGES_LABEL = "Phenotype images";

    /**
     * Label for the timing row (ZFIN-10449). Curators asked for the question
     * spelled out rather than "Timing": the row asks when to look, not when
     * the phenotype exists.
     */
    private static final String TIMING_LABEL =
            "Optimal temporal window to detect/observe the phenotype";

    /** Typical lethality stages; moved here from ZircMutationFormSchema (ZFIN-10672). */
    private static final List<String> LETHALITY_STAGES = List.of(
            "embryonic", "larval", "juvenile", "adult", "unknown");

    private static final List<String> PHENOTYPE_TYPE_OPTIONS = List.of(
            "Zygotic (Z)",
            "Maternal (M)",
            "Maternal-Zygotic (M-Z)");

    public static JsonSchema schema() {
        Map<String, JsonSchema> properties = new LinkedHashMap<>();
        properties.put("description",             StringSchema.of("Description", 5000));
        // Timing — wire is always hpf integer; timeUnit is the unit entered.
        // The label belongs to hpfStart because the phenotypeTiming widget
        // draws the whole row (unit toggle, Start, End) from this one Control,
        // so this string is the row's label (ZFIN-10449).
        properties.put("hpfStart",                new NumberSchema(TIMING_LABEL, Boolean.TRUE));
        properties.put("hpfEnd",                  new NumberSchema("End (hpf)", Boolean.TRUE));
        properties.put("timeUnit",                StringSchema.of("Unit", 3));
        properties.put("stage",                   StringSchema.of("Stage", 255));
        // Image permissions
        properties.put("zfinImagePermission",     BooleanSchema.nullable("ZFIN image permission"));
        properties.put("zircImagePermission",     BooleanSchema.nullable("ZIRC image permission"));
        // Non-Mendelian segregation
        properties.put("nonMendelianPercentage",  new NumberSchema("Non-Mendelian %", Boolean.TRUE));
        properties.put("nonMendelianComment",    StringSchema.of("Non-Mendelian comment", 5000));
        // Single-valued scalar text columns.
        properties.put("segregation",            StringSchema.of("Segregation", 255));
        properties.put("type",                   StringSchema.of("Phenotype type", 255));
        // Background dependence (ZFIN-10449) — last row on the form.
        properties.put("backgroundDependent",    YesNoUnknownSchema.of(
                "Is phenotype background dependent"));
        properties.put("backgroundComment",      StringSchema.of("Background comment", 5000));
        // Lethality (ZFIN-10672) — right after background dependence, per phenotype.
        properties.put("homozygousLethal",           YesNoUnknownSchema.of("Homozygous Lethal"));
        properties.put("lethalityStageTypical",      StringSchema.of("Typical Lethality Stage", 255));
        properties.put("lethalitySpecificTimepoint", StringSchema.of("Specific Timepoint", 255));
        properties.put("lethalityWindowStart",       StringSchema.of("Lethality Window Start", 255));
        properties.put("lethalityWindowEnd",         StringSchema.of("Lethality Window End", 255));
        properties.put("lethalityAdditionalInfo",    StringSchema.of("Lethality Additional Info", 5000));
        // Phenotype images (ZFIN-10449) — summary rows only. Uploads go
        // through a dedicated multipart endpoint rather than the field-path
        // PATCH, which is what managesOwnPersistence on the Control declares.
        properties.put("attachments",            ZircAttachmentSchema.attachmentsArrayProp(
                IMAGES_LABEL, MAX_ATTACHMENTS_PER_PHENOTYPE));
        return ObjectSchema.of(null, properties, List.of("description"));
    }

    public static UiSchemaElement uiSchema() {
        // All groups are headless — the inline phenotype editor card
        // already carries the "Phenotype #N — <description-snippet>"
        // header. Group structure is retained as a layout container.
        // Non-Mendelian %/comment only render once segregation is set to
        // "Non-Mendelian" (ZFIN-10348).
        Rule showWhenNonMendelian =
                Rule.showWhenIn("#/properties/segregation", NON_MENDELIAN);
        // showWhenTrue, not an enum test: "no" and "unanswered" must both
        // keep the comment box hidden, and const:true fails closed on null.
        Rule showWhenBackgroundDependent =
                Rule.showWhenTrue("#/properties/backgroundDependent");
        // Same reasoning: the lethality details only render on an explicit "yes".
        Rule showWhenLethal = Rule.showWhenTrue("#/properties/homozygousLethal");

        return new VerticalLayout(List.of(
                Group.of(null, List.of(
                        // The parent phenotype card shows the description snippet —
                        // refresh it on change.
                        new Control("#/properties/description",
                                Options.of().withMulti(true).withRefreshesParent(true), null)
                )),
                // Custom timing widget — hpf/dpf unit toggle + read-only
                // stage echo.
                Group.of(null, List.of(
                        new Control("#/properties/hpfStart",
                                Options.of().withWidget("phenotypeTiming"), null)
                )),
                // Phenotype images (ZFIN-10449) — above the two permission
                // questions, per the mockup: upload the images, then answer
                // who may use them.
                //
                // managesOwnPersistence keeps this Control out of the autosave
                // diff (the array is not PATCHable) and instead mirror-syncs it
                // from the entity after every upload or delete. layout "plain"
                // drops the table wrapper so the uploader is not squeezed into
                // a label/value row.
                new Group(null, List.of(
                        new Control("#/properties/attachments",
                                Options.of()
                                        .withWidget("attachmentsList")
                                        .withManagesOwnPersistence(true)
                                        .withLabel(IMAGES_LABEL)
                                        .withOwner("phenotype"),
                                null)),
                        Options.of().withLayout("plain"), null),
                Group.of(null, List.of(
                        new Control("#/properties/zfinImagePermission",
                                Options.of().withWidget("yesNoRadio"), null),
                        new Control("#/properties/zircImagePermission",
                                Options.of().withWidget("yesNoRadio"), null)
                )),
                // Segregation sits directly below image permissions
                // (ZFIN-10348). The %/comment fields follow it and only
                // reveal when Non-Mendelian is selected.
                Group.of(null, List.of(
                        new Control("#/properties/segregation",
                                Options.of()
                                        .withWidget("selectWithOther")
                                        .withStandardValues(SEGREGATION_OPTIONS)
                                        .withNoOther(true),
                                null),
                        new Control("#/properties/nonMendelianPercentage",
                                Options.of().withSuffix("%"), showWhenNonMendelian),
                        new Control("#/properties/nonMendelianComment",
                                Options.of().withMulti(true), showWhenNonMendelian)
                )),
                Group.of(null, List.of(
                        new Control("#/properties/type",
                                Options.of()
                                        .withWidget("selectWithOther")
                                        .withStandardValues(PHENOTYPE_TYPE_OPTIONS),
                                null)
                )),
                // Background dependence (ZFIN-10449), with the comment box
                // revealed only on "yes". Same shape as the Non-Mendelian
                // reveal above, but keyed on a boolean.
                Group.of(null, List.of(
                        new Control("#/properties/backgroundDependent",
                                Options.of().withWidget("yesNoRadio"), null),
                        new Control("#/properties/backgroundComment",
                                Options.of().withMulti(true), showWhenBackgroundDependent)
                )),
                // Lethality (ZFIN-10672) — directly after background
                // dependence, per the ticket's mockup. It used to be the
                // mutation's own Lethality section; it is asked per phenotype
                // because the answer can differ between phenotypes.
                Group.of(null, List.of(
                        new Control("#/properties/homozygousLethal",
                                Options.of().withWidget("yesNoRadio"), null),
                        new Control("#/properties/lethalityStageTypical",
                                Options.of().withWidget("selectWithOther").withStandardValues(LETHALITY_STAGES),
                                showWhenLethal),
                        new Control("#/properties/lethalitySpecificTimepoint",
                                Options.of()
                                        .withPlaceholder("e.g. 48 hpf")
                                        .withHelpText("Single timepoint when most homozygotes die. Use the window fields below for a range."),
                                showWhenLethal),
                        new Control("#/properties/lethalityWindowStart",
                                Options.of().withPlaceholder("e.g. 24 hpf"), showWhenLethal),
                        new Control("#/properties/lethalityWindowEnd",
                                Options.of().withPlaceholder("e.g. 72 hpf"), showWhenLethal),
                        new Control("#/properties/lethalityAdditionalInfo",
                                Options.of().withMulti(true), showWhenLethal)
                ))
        ));
    }

    public static final Map<String, FieldDescriptor> FIELDS = Map.ofEntries(
            field("/description",             Phenotype::getDescription,             (p, v) -> p.setDescription(text(v))),
            field("/hpfStart",                Phenotype::getHpfStart,                (p, v) -> p.setHpfStart(intNullable(v))),
            field("/hpfEnd",                  Phenotype::getHpfEnd,                  (p, v) -> p.setHpfEnd(intNullable(v))),
            field("/timeUnit",                Phenotype::getTimeUnit,                (p, v) -> p.setTimeUnit(timeUnit(v))),
            field("/stage",                   Phenotype::getStage,                   (p, v) -> p.setStage(text(v))),
            field("/zfinImagePermission",     Phenotype::getZfinImagePermission,     (p, v) -> p.setZfinImagePermission(boolNullable(v))),
            field("/zircImagePermission",     Phenotype::getZircImagePermission,     (p, v) -> p.setZircImagePermission(boolNullable(v))),
            field("/nonMendelianPercentage",  Phenotype::getNonMendelianPercentage,  (p, v) -> p.setNonMendelianPercentage(doubleNullable(v))),
            field("/nonMendelianComment",     Phenotype::getNonMendelianComment,     (p, v) -> p.setNonMendelianComment(text(v))),
            field("/segregation",             Phenotype::getSegregation,             (p, v) -> p.setSegregation(text(v))),
            field("/type",                    Phenotype::getType,                    (p, v) -> p.setType(text(v))),
            field("/backgroundDependent",
                    Phenotype::getBackgroundDependent,
                    (p, v) -> p.setBackgroundDependent(YesNoUnknown.fromJson(v))),
            field("/backgroundComment",       Phenotype::getBackgroundComment,       (p, v) -> p.setBackgroundComment(text(v))),
            // Lethality (ZFIN-10672)
            field("/homozygousLethal",
                    Phenotype::getHomozygousLethal,
                    (p, v) -> p.setHomozygousLethal(YesNoUnknown.fromJson(v))),
            field("/lethalityStageTypical",      Phenotype::getLethalityStageTypical,      (p, v) -> p.setLethalityStageTypical(text(v))),
            field("/lethalitySpecificTimepoint", Phenotype::getLethalitySpecificTimepoint, (p, v) -> p.setLethalitySpecificTimepoint(text(v))),
            field("/lethalityWindowStart",       Phenotype::getLethalityWindowStart,       (p, v) -> p.setLethalityWindowStart(text(v))),
            field("/lethalityWindowEnd",         Phenotype::getLethalityWindowEnd,         (p, v) -> p.setLethalityWindowEnd(text(v))),
            field("/lethalityAdditionalInfo",    Phenotype::getLethalityAdditionalInfo,    (p, v) -> p.setLethalityAdditionalInfo(text(v)))
    );

    private static Map.Entry<String, FieldDescriptor> field(
            String path,
            Function<Phenotype, ?> getter,
            BiConsumer<Phenotype, JsonNode> setter) {
        return Map.entry(path, new FieldDescriptor(
                p -> MAPPER.valueToTree(getter.apply(p)),
                setter));
    }

    /** The units the timing row offers (ZFIN-10671); anything else is a 400. */
    static final List<String> TIME_UNITS = List.of("hpf", "dpf", "mpf");

    private static String timeUnit(JsonNode v) {
        String unit = text(v);
        if (unit != null && !TIME_UNITS.contains(unit)) {
            throw new IllegalArgumentException("Expected one of " + TIME_UNITS + " or null, got: " + v);
        }
        return unit;
    }

    private static String text(JsonNode v) {
        if (v == null || v.isNull()) {return null;}
        String s = v.asText();
        return s.isBlank() ? null : s.trim();
    }

    private static Boolean boolNullable(JsonNode v) {
        if (v == null || v.isNull()) {return null;}
        return v.asBoolean();
    }

    private static Integer intNullable(JsonNode v) {
        if (v == null || v.isNull()) {return null;}
        return v.isNumber() ? v.asInt() : null;
    }

    private static Double doubleNullable(JsonNode v) {
        if (v == null || v.isNull()) {return null;}
        return v.isNumber() ? v.asDouble() : null;
    }
}
