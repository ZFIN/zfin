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
    /** The modifiers written in front of a name: dn (dominant negative), ca (constitutively active), bs (bidirectional). */
    private static final Set<String> MODIFIERS = Set.of("ZDB-CV-150506-1", "ZDB-CV-150506-2", "ZDB-CV-160426-1");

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
        byNumber.forEach((number, parts) -> cassettes.add(new Cassette(number, cassettes.isEmpty() ? withoutWrapper(parts) : parts)));
        return cassettes;
    }

    /**
     * The first cassette without the construct's wrapper: everything up to its opening "(". Older constructs store
     * the wrapper as text in a promoter category and the "(" as text joined to what follows: Tg(-6dld:GFP) is
     * Tg, (-, 6, dld, ... all "promoter component". Only a "(" among the leading pieces without an id counts.
     */
    private static List<ConstructComponent> withoutWrapper(List<ConstructComponent> parts) {
        for (int i = 0; i < parts.size(); i++) {
            ConstructComponent c = parts.get(i);
            String value = c.getComponentValue() == null ? "" : c.getComponentValue();
            int open = value.indexOf('(');
            if (open >= 0) {
                List<ConstructComponent> rest = new ArrayList<>();
                String after = value.substring(open + 1);
                if (!after.isBlank()) {
                    rest.add(withValue(c, after));
                }
                rest.addAll(parts.subList(i + 1, parts.size()));
                return rest;
            }
            if (c.getComponentZdbID() != null && !c.getComponentZdbID().startsWith("ZDB-CV")) {
                // a marker before any "(": no wrapper to drop
                return parts;
            }
        }
        return parts;
    }

    private static ConstructComponent withValue(ConstructComponent c, String value) {
        ConstructComponent copy = new ConstructComponent();
        copy.setConstructZdbID(c.getConstructZdbID());
        copy.setComponentCassetteNum(c.getComponentCassetteNum());
        copy.setComponentOrder(c.getComponentOrder());
        copy.setType(c.getType());
        copy.setComponentCategory(c.getComponentCategory());
        copy.setComponentZdbID(c.getComponentZdbID());
        copy.setComponentValue(value);
        return copy;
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
     * The punctuation is dropped whatever its category (see {@link #CONSTRUCT_PUNCTUATION}). So is a ":" or ","
     * with nothing on one side of it: a construct without a promoter can still store the ":" (Tg4(EGFP) has one),
     * and older constructs store the "," between cassettes as text joined to what follows (",-5.1myl7").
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
        return withoutLooseEnds(symbol.toString());
    }

    /**
     * Without a ":" or "," at either end and without a "(" or ")" at either end that has no partner: a construct
     * name can carry a stray parenthesis (Tg(sox10:irf6_R84H,myl7:EGFP)) has two at the end), while a matched pair
     * belongs to the name (5x(U6:sgRNA) in Tg(hsp70l:zCas9-2A-EGFP,5x(U6:sgRNA))).
     */
    static String withoutLooseEnds(String text) {
        String s = text.trim();
        while (true) {
            String trimmed = s.replaceAll("^[:,]+|[:,]+$", "").trim();
            if (trimmed.endsWith(")") && count(trimmed, ')') > count(trimmed, '(')) {
                trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
            } else if (trimmed.startsWith("(") && count(trimmed, '(') > count(trimmed, ')')) {
                trimmed = trimmed.substring(1).trim();
            }
            if (trimmed.equals(s)) {
                return s;
            }
            s = trimmed;
        }
    }

    /**
     * A free-text component's name from its stored text. Older constructs store a parenthesis joined to the name
     * next to it: 5x(U6 and sgRNA) in Tg(hsp70l:zCas9-2A-EGFP,5x(U6:sgRNA)) are U6 and sgRNA. Text before an
     * unmatched "(" (a copy number) and after an unmatched ")" is not part of the name.
     */
    static String componentName(String text) {
        String s = text;
        if (count(s, '(') > count(s, ')')) {
            s = s.substring(s.lastIndexOf('(') + 1);
        }
        if (count(s, ')') > count(s, '(')) {
            s = s.substring(0, s.indexOf(')'));
        }
        return withoutLooseEnds(s);
    }

    private static long count(String s, char c) {
        return s.chars().filter(ch -> ch == c).count();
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
        return categoryRelation(component);
    }

    private static String categoryRelation(ConstructComponent component) {
        String category = trim(component.getComponentCategory());
        if ("promoter component".equals(category)) {
            return "is_regulated_by";
        }
        if ("coding component".equals(category) || "coding sequence component".equals(category)) {
            return "expresses";
        }
        return null;
    }

    /** A component of a cassette as it is submitted: its symbol, relation and where it goes. */
    record Part(ConstructComponent component, String symbol, String relation, Target target) {
    }

    /**
     * The cassette's components that are submitted, in order.
     * <p>
     * A piece of text without an id is a free-text component when it is a whole name by itself (with its prefixes
     * in front of it, if any): between separators or the ends of the cassette, as B4GALT1 in
     * Tg(fabp2:Hsa.B4GALT1-TagRFPT). Its relation comes from its category. Text that is only part of a name, like
     * 10x in 10xUAS or td in tdTomato, stays out.
     * <p>
     * A free-text component's symbol carries the prefixes in front of it, modifiers and species: Hsa.B4GALT1,
     * dnHsa.YAP1_S87A.
     */
    static List<Part> parts(Cassette cassette) {
        List<ConstructComponent> components = cassette.components();
        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < components.size(); i++) {
            ConstructComponent c = components.get(i);
            String relation = relation(c);
            Target target = target(c);
            if (target == Target.NONE && isWholeName(components, i)) {
                relation = categoryRelation(c);
                target = relation == null ? Target.NONE : Target.COMPONENT;
            }
            if (target == Target.NONE) {
                continue;
            }
            String symbol = c.getComponentValue();
            if (c.getComponentZdbID() == null) {
                symbol = componentName(symbol);
                if (symbol.isEmpty()) {
                    continue;
                }
            }
            if (target == Target.COMPONENT) {
                StringBuilder prefixes = new StringBuilder();
                for (int p = prefixStart(components, i); p < i; p++) {
                    prefixes.append(components.get(p).getComponentValue().trim());
                }
                symbol = prefixes + symbol;
            }
            parts.add(new Part(c, symbol, relation, target));
        }
        return parts;
    }

    private static boolean isWholeName(List<ConstructComponent> components, int i) {
        ConstructComponent c = components.get(i);
        if (c.getComponentZdbID() != null || c.getComponentValue() == null || !c.getComponentValue().matches(".*[A-Za-z].*")) {
            return false;
        }
        int before = prefixStart(components, i) - 1;
        int after = i + 1;
        return (before < 0 || isSeparator(components.get(before)))
            && (after >= components.size() || isSeparator(components.get(after)));
    }

    /** Where the run of prefixes in front of component i starts (i itself when it has none). */
    private static int prefixStart(List<ConstructComponent> components, int i) {
        int start = i;
        while (start > 0 && isPrefix(components.get(start - 1))) {
            start--;
        }
        return start;
    }

    /** A species prefix (Hsa., Xla., HSV., ...) or a modifier (dn, ca, bs), both controlled vocabulary. */
    private static boolean isPrefix(ConstructComponent c) {
        String id = c.getComponentZdbID();
        String value = c.getComponentValue();
        return id != null && id.startsWith("ZDB-CV") && value != null
            && (MODIFIERS.contains(id) || value.trim().matches("[A-Za-z]+\\."));
    }

    /** -, :, ",", ( and ), the construct wrapper and its prefix pieces. */
    private static boolean isSeparator(ConstructComponent c) {
        String category = trim(c.getComponentCategory());
        String value = c.getComponentValue();
        return WRAPPER.equals(category) || PREFIX.equals(category)
            || (c.getComponentZdbID() != null && CONSTRUCT_PUNCTUATION.contains(c.getComponentZdbID()))
            || value == null || !value.matches(".*[A-Za-z0-9].*");
    }

    static Target target(ConstructComponent component) {
        if (relation(component) == null) {
            return Target.NONE;
        }
        String id = component.getComponentZdbID();
        if (id == null) {
            // text without an id: parts() decides whether it is a whole name ("-" or the 6S of GCaMP6S is not)
            return Target.NONE;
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

    /**
     * The species of a free-text component: zebrafish for a zebrafish region with an id (enhancer, NCCR, ...);
     * none for an engineered foreign gene (EFG, e.g. GAL4, GFP), an engineered region (e.g. 2A, UAS) or text
     * without an id, whose species ZFIN does not record.
     */
    static String taxon(ConstructComponent component) {
        String id = component.getComponentZdbID();
        if (id == null || id.startsWith("ZDB-EFG") || id.startsWith("ZDB-EREGION")) {
            return null;
        }
        return ZfinDTO.taxonId;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }
}
