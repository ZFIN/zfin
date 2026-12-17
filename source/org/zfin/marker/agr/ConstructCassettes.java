package org.zfin.marker.agr;

import org.zfin.construct.ConstructComponent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * ZFIN-10616: how a ZFIN construct's components become Alliance cassettes (schema 2.19+, curation API v0.54+).
 * <p>
 * Alliance dropped construct components and construct - genomic entity associations; a construct now has
 * cassettes, and each cassette carries its own components and associations. ZFIN already records which
 * cassette every component belongs to ({@code cc_cassette_number}), so each ZFIN cassette becomes one
 * Alliance cassette.
 * <p>
 * Identifiers: Alliance's v0.54 data migration gave every ZFIN construct a single cassette,
 * {@code <construct id>_cas} (FlyBase's convention). A construct with one cassette keeps that identifier, so the
 * submission updates the migrated record. A construct with several gets {@code <construct id>_cas<n>} per cassette
 * number; the load replaces its migrated single cassette.
 * <p>
 * No database access here, so the mapping can be tested on its own.
 */
final class ConstructCassettes {

    /** Construct - cassette relation, as in Alliance's migration (construct_cassette_relation term set). */
    static final String CONSTRUCT_CASSETTE_RELATION = "has_component";

    private static final String WRAPPER = "construct wrapper component";
    private static final String PREFIX = "prefix component";
    /**
     * The construct's "(" and ")" and the "," between cassettes. Their category is not reliable (")" is filed as a
     * coding sequence or promoter component in 530 constructs, "," as a promoter component in many), but each
     * parenthesis occurs once per construct, at its ends, so they are recognised by their controlled vocabulary id.
     */
    private static final Set<String> CONSTRUCT_PUNCTUATION = Set.of("ZDB-CV-150506-7", "ZDB-CV-150506-8", "ZDB-CV-150506-11");

    private ConstructCassettes() {
    }

    /** Where a component goes in the cassette model. */
    enum Target {
        /** a gene or an RNA gene: cassette - genomic entity association */
        GENOMIC_ENTITY,
        /** a sequence targeting reagent (e.g. a CRISPR): cassette - STR association */
        STR,
        /** anything else with a relation (EFG, engineered region, enhancer, ...): a free-text cassette component */
        COMPONENT,
        /** no relation (wrappers, separators, plain text): only part of the symbol */
        NONE
    }

    /** One ZFIN cassette: its number and its components in order. */
    record Cassette(int number, List<ConstructComponent> components) {
    }

    /** The construct's cassettes, by cassette number, each with its components in construct order. */
    static List<Cassette> split(List<ConstructComponent> components) {
        Map<Integer, List<ConstructComponent>> byNumber = new TreeMap<>();
        components.stream()
            .sorted(Comparator.comparingInt(ConstructComponent::getComponentCassetteNum)
                .thenComparingInt(ConstructComponent::getComponentOrder))
            .forEach(c -> byNumber.computeIfAbsent(c.getComponentCassetteNum(), k -> new ArrayList<>()).add(c));
        List<Cassette> cassettes = new ArrayList<>();
        byNumber.forEach((number, parts) -> cassettes.add(new Cassette(number, parts)));
        return cassettes;
    }

    /**
     * @param constructCurie e.g. ZFIN:ZDB-TGCONSTRCT-250415-2
     * @param single         the construct has only this one cassette
     */
    static String cassetteId(String constructCurie, int number, boolean single) {
        return constructCurie + "_cas" + (single ? "" : number);
    }

    /**
     * The cassette's own part of the construct name: its components in order, without the construct's wrapper
     * ({@code Tg}, {@code (}, {@code )}, {@code BAC}, line numbers), its prefix pieces and the {@code ,} between
     * cassettes. Tg(hsp70l:EGFP) gives hsp70l:EGFP.
     * <p>
     * The punctuation is dropped whatever its category (see {@link #CONSTRUCT_PUNCTUATION}). So is a ":" with
     * nothing on one side of it: a construct without a promoter can still store the ":" (Tg4(EGFP) has one).
     */
    static String symbol(Cassette cassette) {
        StringBuilder symbol = new StringBuilder();
        for (ConstructComponent c : cassette.components()) {
            String category = trim(c.getComponentCategory());
            String value = c.getComponentValue();
            if (value == null || WRAPPER.equals(category) || PREFIX.equals(category)
                || (c.getComponentZdbID() != null && CONSTRUCT_PUNCTUATION.contains(c.getComponentZdbID()))
                || ",".equals(value.trim())) {
                continue;
            }
            symbol.append(value);
        }
        return symbol.toString().trim().replaceAll("^:+|:+$", "").trim();
    }

    /**
     * Alliance cassette_relation for a component, or null when it has none.
     * <p>
     * The relation comes from the component type ("promoter of", "coding sequence of"). Some components that point
     * at a marker were stored as "text component" or "unknown component" (E1B in Et1(E1B:GAL4FF,myl7:GFP)); for those
     * the category decides.
     */
    static String relation(ConstructComponent component) {
        if (component.getType() != null) {
            switch (component.getType()) {
                case CODING_SEQUENCE_OF, CODING_SEQUENCE_OF_:
                    return "expresses";
                case PROMOTER_OF, PROMOTER_OF_:
                    return "is_regulated_by";
                default:
                    break;
            }
        }
        String id = component.getComponentZdbID();
        if (id == null || id.startsWith("ZDB-CV")) {
            return null;
        }
        String category = trim(component.getComponentCategory());
        if ("promoter component".equals(category)) {
            return "is_regulated_by";
        }
        if ("coding component".equals(category) || "coding sequence component".equals(category)) {
            return "expresses";
        }
        return null;
    }

    static Target target(ConstructComponent component) {
        if (relation(component) == null) {
            return Target.NONE;
        }
        String id = component.getComponentZdbID();
        if (id == null) {
            return Target.COMPONENT;
        }
        if (id.startsWith("ZDB-GENE") || id.contains("RNAG")) {
            return Target.GENOMIC_ENTITY;
        }
        if (id.startsWith("ZDB-CRISPR") || id.startsWith("ZDB-TALEN") || id.startsWith("ZDB-MRPHLNO")) {
            // the cassette_str_relation term set has only "expresses"
            return "expresses".equals(relation(component)) ? Target.STR : Target.NONE;
        }
        if (id.startsWith("ZDB-CV")) {
            return Target.NONE;
        }
        return Target.COMPONENT;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }
}
