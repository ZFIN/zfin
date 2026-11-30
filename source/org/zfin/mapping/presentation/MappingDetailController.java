package org.zfin.mapping.presentation;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.collections4.MapUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.zfin.feature.Feature;
import org.zfin.gwt.root.dto.FeatureTypeEnum;
import org.zfin.feature.repository.FeatureService;
import org.zfin.framework.HibernateUtil;
import org.zfin.framework.presentation.Area;
import org.zfin.framework.presentation.LookupStrings;
import org.zfin.gbrowse.GBrowseService;
import org.zfin.genomebrowser.GenomeBrowserBuild;
import org.zfin.genomebrowser.GenomeBrowserTrack;
import org.zfin.jbrowse.presentation.GenomeBrowserImage;
import org.zfin.jbrowse.presentation.GenomeBrowserImageBuilder;
import org.zfin.gwt.curation.dto.FeatureMarkerRelationshipTypeEnum;
import org.zfin.gwt.root.util.StringUtils;
import org.zfin.infrastructure.ActiveData;
import org.zfin.infrastructure.repository.InfrastructureRepository;
import org.zfin.infrastructure.seo.CanonicalLinkConfig;
import org.zfin.mapping.*;
import org.zfin.marker.Marker;
import org.zfin.marker.repository.MarkerRepository;
import org.zfin.repository.RepositoryFactory;

import java.util.*;

import static org.zfin.mapping.GenomeLocation.Source.ZFIN;
import static org.zfin.mapping.GenomeLocation.Source.ZFIN_NCBI;
import static org.zfin.repository.RepositoryFactory.*;

/**
 * Controller for the mapping module
 * Mapping Detail
 * Panel Detail
 */
@Controller
@RequestMapping(value = "/mapping")
public class MappingDetailController {


    @RequestMapping("/panel-detail/{panelID}")
    protected String showPanelDetail(@PathVariable String panelID,
                                     Model model) throws Exception {
        CanonicalLinkConfig.addCanonicalIfFound(model);

        Panel panel = getLinkageRepository().getPanel(panelID);
        model.addAttribute("panel", panel);
        model.addAttribute(LookupStrings.DYNAMIC_TITLE, "Mapping Panel: " + panel.getName());
        model.addAttribute("citationCount", getPublicationRepository().getNumberDirectPublications(panelID));
        return "mapping/panel-detail";
    }

    @RequestMapping("/all-panels")
    protected String showAllPanels(Model model) throws Exception {

        List<MeioticPanel> meioticPanels = getLinkageRepository().getMeioticPanels();
        List<RadiationPanel> radiationPanels = getLinkageRepository().getRadiationPanels();
        model.addAttribute(meioticPanels);
        model.addAttribute(radiationPanels);
        return "mapping/all-panels";
    }

    @RequestMapping("/show-scoring")
    protected String showScoring(@RequestParam(value = "markerID", required = false) String markerID,
                                 @RequestParam(value = "panelID", required = false) String panelID,
                                 @RequestParam(value = "lg", required = false) String lg,
                                 Model model) throws Exception {

        Marker marker = null;
        Feature feature = null;
        boolean isFeature = false;
        if (markerID != null) {
            marker = getMarkerRepository().getMarkerByID(markerID);
            if (marker == null) {
                feature = getFeatureRepository().getFeatureByID(markerID);
                if (feature != null) {
                    isFeature = true;
                }
            }
        }
        Panel panel = getLinkageRepository().getPanel(panelID);
        if (isFeature) {
            List<MappedMarker> mappedMarkerList = getLinkageRepository().getMappedMarkers(panel, feature, lg);
            Collections.sort(mappedMarkerList, new ScoringSort());
            model.addAttribute("mappedMarkerList", mappedMarkerList);
        } else {
            List<MappedMarker> mappedMarkerList = getLinkageRepository().getMappedMarkers(panel, marker, lg);
            Collections.sort(mappedMarkerList, new ScoringSort());
            model.addAttribute("mappedMarkerList", mappedMarkerList);
        }
        if (marker == null) {
            model.addAttribute(LookupStrings.DYNAMIC_TITLE, "Scoring: " + panel.getName());
        } else {
            model.addAttribute(LookupStrings.DYNAMIC_TITLE, "Scoring: " + marker.getAbbreviation() + " on " + panel.getName());
        }
        return "mapping/show-scoring";
    }

    @RequestMapping("/summary/{markerID}")
    protected String showMappingSummary(@PathVariable String markerID,
                                        Model model) throws Exception {

        String resolvedMarkerID = getMarkerIDFromID(markerID);
        Feature feature = null;

        // if feature then find associated marker
        if (resolvedMarkerID == null) {
            if (ActiveData.validateID(markerID).equals(ActiveData.Type.ALT)) {
                feature = getFeatureRepository().getFeatureByID(markerID);
                model.addAttribute("marker", feature);
            }
            if (feature == null) {
                model.addAttribute(LookupStrings.ZDB_ID, "No marker found for " + markerID);
                return LookupStrings.RECORD_NOT_FOUND_PAGE;
            }
        } else {
            if (ActiveData.validateID(resolvedMarkerID).equals(ActiveData.Type.ALT)) {
                feature = getFeatureRepository().getFeatureByID(resolvedMarkerID);
                Optional<Marker> marker = getMarkerRepository().getMarkerByFeature(feature);

                if (marker.isPresent()) {
                    resolvedMarkerID = marker.get().getZdbID();
                } else {
                    model.addAttribute(LookupStrings.ZDB_ID, "No marker found for feature " + resolvedMarkerID);
                    return LookupStrings.RECORD_NOT_FOUND_PAGE;
                }
            }
            Marker marker = markerRepository.getMarkerByID(resolvedMarkerID);
            model.addAttribute("marker", marker);
        }

        return "mapping/mapping-summary";
    }

    @ModelAttribute("linkage")
    public Linkage getFormBean() {
        return new Linkage();
    }

    @RequestMapping("/linkage/{linkageID}")
    protected String showLinkageInfo(@PathVariable String linkageID,
                                     Model model) throws Exception {
        CanonicalLinkConfig.addCanonicalIfFound(model);

        if (linkageID == null) {
            model.addAttribute(LookupStrings.ZDB_ID, "No linkageID found");
            return LookupStrings.RECORD_NOT_FOUND_PAGE;
        }

        Linkage linkage = getLinkageRepository().getLinkage(linkageID);
        model.addAttribute("linkage", linkage);
        model.addAttribute(LookupStrings.DYNAMIC_TITLE, "Linkage: " + linkageID);
        return "mapping/linkage";
    }

    @RequestMapping(value = "/linkage/edit-comment", method = RequestMethod.POST)
    public String doSearch(Model model,
                           @ModelAttribute("linkage") Linkage formLinkage) throws Exception {

        if (formLinkage == null || StringUtils.isEmpty(formLinkage.getZdbID())) {
            model.addAttribute(LookupStrings.ZDB_ID, "No linkageID found");
            return LookupStrings.RECORD_NOT_FOUND_PAGE;
        }
        String linkageID = formLinkage.getZdbID();
        Linkage linkage = getLinkageRepository().getLinkage(linkageID);
        if (linkage == null) {
            model.addAttribute(LookupStrings.ZDB_ID, "No linkage found for " + linkageID);
            return LookupStrings.RECORD_NOT_FOUND_PAGE;
        }
        try {
            HibernateUtil.createTransaction();
            getLinkageRepository().saveLinkageComment(linkage, formLinkage.getComments());
            HibernateUtil.flushAndCommitCurrentSession();
        } catch (Exception e) {
            HibernateUtil.rollbackTransaction();
            String errorMessage = "Could not save comment";
            model.addAttribute("error", errorMessage);
            logger.error(errorMessage, e);
        }
        return "redirect:" + linkageID;

    }


    @RequestMapping("/detail/{mutantID}")
    protected String showMappingDetail(@PathVariable String mutantID,
                                       Model model) throws Exception {
        String markerID = getMarkerIDFromID(mutantID);

        // if feature then find associated marker
        boolean isFeature = false;
        Feature feature = null;
        boolean isOtherMappingDetail = false;
        if (ActiveData.validateID(mutantID).equals(ActiveData.Type.ALT)) {
            feature = getFeatureRepository().getFeatureByID(mutantID);
            if (feature == null) {
                model.addAttribute(LookupStrings.ZDB_ID, "No feature found");
                return LookupStrings.RECORD_NOT_FOUND_PAGE;
            }
            isFeature = true;
            model.addAttribute("feature", feature);
            model.addAttribute("isFeature", true);
            model.addAttribute("singleton", getLinkageRepository().getSingletonLinkage(feature));
            List<SingletonLinkage> singletonLinkage = getLinkageRepository().getSingletonLinkage(feature);
            if (CollectionUtils.isNotEmpty(singletonLinkage)) {
                Map<Feature, List<SingletonLinkage>> map = new HashMap<>();
                map.put(feature, singletonLinkage);
                model.addAttribute("singletonFeatureMapList", map);
                isOtherMappingDetail = true;
            }

            isOtherMappingDetail = isOtherMappingDetail || setOtherMappingInfoForFeature(model, feature);
            Optional<Marker> marker = getMarkerRepository().getMarkerByFeature(feature);
            if (marker.isEmpty()) {
                model.addAttribute("pureFeature", true);
                model.addAttribute("otherMappingDetail", isOtherMappingDetail);
                model.addAttribute("gbrowseImage", FeatureService.getGbrowseImage(feature));
                model.addAttribute("locations", spanComplexFeatureLocations(MappingService.getGenomeBrowserLocations(feature)));
                return "mapping/mapping-detail-pure-feature";
            }
            markerID = marker.map(Marker::getZdbID).orElse(null);
        }

        if (markerID == null || markerID.isEmpty() || !markerRepository.markerExistsForZdbID(markerID)) {
            model.addAttribute(LookupStrings.ZDB_ID, markerID);
            return LookupStrings.RECORD_NOT_FOUND_PAGE;
        }

        Marker marker = markerRepository.getMarkerByID(markerID);

        // genetic mapping Panels
        // List<Feature> featureList = getFeatureRepository().getFeaturesByMarker(marker);


        List<FeatureGenomeLocation> featureLocationList = getLinkageRepository().getFeatureLocations(marker);
        sortFeatureLocations(featureLocationList);
        filterFeatureLocationsToRemoveOlderAssemblies(featureLocationList);
        deduplicateFeatureLocations(featureLocationList);
        removeOutlierChromosomeLocations(featureLocationList);
        model.addAttribute("allelicFeatures", spanComplexFeatureLocations(featureLocationList));


        List<MappedMarker> mappedMarkers = getLinkageRepository().getMappedMarkers(marker);

        List<LinkageMember> linkageList = getLinkageRepository().getLinkageMemberForMarker(marker);
        Collections.sort(linkageList);
        model.addAttribute("mappedMarkers", mappedMarkers);
        model.addAttribute("linkageMemberList", linkageList);
        List<Marker> markerList = getLinkageRepository().getMappedClonesContainingGene(marker);
        model.addAttribute("mappedClones", markerList);

        isOtherMappingDetail = isOtherMappingDetail || setOtherMappingInfo(model, marker, feature);

        model.addAttribute("marker", marker);
        model.addAttribute("locations", MappingService.getGenomeBrowserLocations(marker));
        if (marker.isInTypeGroup(Marker.TypeGroup.CLONE)) {
            List<MarkerGenomeLocation> genomeMarkerLocationList = getLinkageRepository().getGenomeLocation(marker);
            model.addAttribute("locations", genomeMarkerLocationList);
            model.addAttribute("isClone", true);
        }

        Marker trackingGene;
        if (isFeature) {
            trackingGene = GBrowseService.getGbrowseTrackingGene(feature);
        } else {
            trackingGene = GBrowseService.getGbrowseTrackingGene(marker);
        }
        List<MarkerGenomeLocation> genomeLocations = getLinkageRepository().getGenomeLocation(marker);
        chooseBrowserLocation(genomeLocations, AssemblyOrder.fromDatabase()).ifPresent(genomeLocation -> {
            GenomeBrowserImage gbrowseImage = new GenomeBrowserImageBuilder()
                .setLandmarkByGenomeLocation(genomeLocation)
                .withCenteredRange(500000)
                .highlight(trackingGene) //ignored if using jbrowse for now
                .highlightColor("pink")
                .withHeight(200)
                .tracks(GenomeBrowserTrack.getGenomeBrowserTracks(GenomeBrowserTrack.Page.MAPPING_DETAIL_GENES))
                .genomeBuild(GenomeBrowserBuild.forAssembly(genomeLocation.getAssembly()).orElseThrow())
                .build();
            model.addAttribute("gbrowseImage", gbrowseImage);
        });

        if (isFeature) {
            model.addAttribute(LookupStrings.DYNAMIC_TITLE, Area.MAPPING.getTitleString() + feature.getAbbreviation());
        } else {
            model.addAttribute(LookupStrings.DYNAMIC_TITLE, Area.MAPPING.getTitleString() + marker.getAbbreviation());
        }

        Collections.sort(genomeLocations);
        model.addAttribute("markerGenomeLocations", genomeLocations);
        if (isFeature) {
            model.addAttribute("featureGenomeLocations", getLinkageRepository().getGenomeLocation(feature));
        }

        model.addAttribute("otherMappingDetail", isOtherMappingDetail);
        filterLocationsToRemoveOlderAssemblies(model);

        return "mapping/mapping-detail";
    }

    private void filterLocationsToRemoveOlderAssemblies(Model model) {
        List<MarkerGenomeLocation> locations = (List<MarkerGenomeLocation>) model.getAttribute("locations");
        if (locations == null || locations.isEmpty()) {
            return;
        }

        removeSupersededZfinLocations(locations, AssemblyOrder.fromDatabase());
    }

    /** The sources of the locations that mark where a marker is for the genome browser. */
    private static final List<GenomeLocation.Source> LANDMARK_SOURCES = List.of(ZFIN_NCBI, ZFIN);

    /**
     * The location the genome browser is centered on: among the landmark locations that are on an assembly with
     * a browser, the one on the newest assembly, and on that assembly a ZFIN_NCBI one before a ZFIN one. A
     * landmark on an assembly with no browser is passed over, so it is never drawn on another assembly's genome.
     */
    static Optional<MarkerGenomeLocation> chooseBrowserLocation(List<MarkerGenomeLocation> locations,
                                                                AssemblyOrder assemblyOrder) {
        return locations.stream()
            .filter(location -> LANDMARK_SOURCES.contains(location.getSource()))
            .filter(location -> GenomeBrowserBuild.forAssembly(location.getAssembly()).isPresent())
            .min(Comparator.comparingInt((MarkerGenomeLocation location) -> assemblyOrder.rank(location.getAssembly()))
                .thenComparingInt(location -> location.getSource() == ZFIN_NCBI ? 0 : 1));
    }

    /**
     * A ZFIN (GBrowse) location is dropped when the marker has a ZFIN_NCBI location on the same or a newer
     * assembly, since that one says where the marker is now. Other sources are left as they are.
     */
    static void removeSupersededZfinLocations(List<? extends GenomeLocation> locations, AssemblyOrder assemblyOrder) {
        OptionalInt newestZfinNcbi = locations.stream()
            .filter(location -> location.getSource() == ZFIN_NCBI)
            .mapToInt(location -> assemblyOrder.rank(location.getAssembly()))
            .min();
        if (newestZfinNcbi.isEmpty()) {
            return;
        }
        locations.removeIf(location -> location.getSource() == ZFIN
            && assemblyOrder.rank(location.getAssembly()) >= newestZfinNcbi.getAsInt());
    }

    /**
     * Order the Physical Mapping table by feature, then assembly (newest first), then source.
     * The table only prints the feature name when it differs from the previous row, so all of a
     * feature's rows must be adjacent. Sorting on source alone (GenomeLocation's natural order)
     * split them apart once lifted GRCz12tu rows were sourced 'ZFIN' instead of 'DirectSubmission'
     * (ZFIN-10501): every DIRECT row sorted ahead of every ZFIN row, grouping the table by assembly.
     */
    private void sortFeatureLocations(List<FeatureGenomeLocation> featureLocations) {
        AssemblyOrder assemblyOrder = AssemblyOrder.fromDatabase();
        featureLocations.sort(Comparator
            .comparing((FeatureGenomeLocation loc) -> loc.getFeature().getAbbreviationOrder(),
                Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(loc -> loc.getFeature().getZdbID())
            .thenComparingInt(loc -> assemblyOrder.rank(loc.getAssembly()))
            .thenComparing(Comparator.naturalOrder()));
    }

    private void filterFeatureLocationsToRemoveOlderAssemblies(List<FeatureGenomeLocation> featureLocations) {
        removeSupersededOtherMappingLocations(featureLocations, AssemblyOrder.fromDatabase());
    }

    /**
     * A Complex feature is shown as one location per assembly and chromosome, from the lowest start of its
     * variants to the highest end, rather than one row per variant (ZFIN-10621).
     *
     * <p>The span replaces the feature's first row on that assembly and chromosome and takes its source,
     * attribution and the rest from it; the other variant rows are dropped. Rows without a position (genetic-map
     * locations) and the rows of every other feature type are passed through unchanged, in their order.
     *
     * <p>The span is a new, unsaved location: the loaded rows are Hibernate entities, and moving their
     * coordinates would be flushed back to the generated table.
     */
    static List<GenomeLocation> spanComplexFeatureLocations(List<? extends GenomeLocation> locations) {
        Map<String, List<FeatureGenomeLocation>> variantRows = new LinkedHashMap<>();
        for (GenomeLocation location : locations) {
            String key = complexSpanKey(location);
            if (key != null) {
                variantRows.computeIfAbsent(key, k -> new ArrayList<>()).add((FeatureGenomeLocation) location);
            }
        }

        List<GenomeLocation> result = new ArrayList<>(locations.size());
        for (GenomeLocation location : locations) {
            String key = complexSpanKey(location);
            List<FeatureGenomeLocation> rows = key == null ? null : variantRows.get(key);
            if (rows == null || rows.size() == 1) {
                result.add(location);
            } else if (rows.get(0) == location) {
                result.add(span(rows));
            }
        }
        return result;
    }

    /** Groups the positioned rows of a Complex feature by feature, assembly and chromosome; null for any other row. */
    private static String complexSpanKey(GenomeLocation location) {
        if (!(location instanceof FeatureGenomeLocation featureLocation)
            || featureLocation.getFeature() == null
            || featureLocation.getFeature().getType() != FeatureTypeEnum.COMPLEX_SUBSTITUTION
            || location.getStart() == null) {
            return null;
        }
        return featureLocation.getFeature().getZdbID() + "|" + location.getAssembly() + "|" + location.getChromosome();
    }

    private static FeatureGenomeLocation span(List<FeatureGenomeLocation> rows) {
        FeatureGenomeLocation first = rows.get(0);
        FeatureGenomeLocation span = new FeatureGenomeLocation();
        span.setFeature(first.getFeature());
        span.setAssembly(first.getAssembly());
        span.setChromosome(first.getChromosome());
        span.setSource(first.getSource());
        span.setDetailedSource(first.getDetailedSource());
        span.setAttribution(first.getAttribution());
        span.setAccessionNumber(first.getAccessionNumber());
        span.setStrand(first.getStrand());
        span.setGbrowseTrack(first.getGbrowseTrack());
        span.setEvidence(first.getEvidence());
        span.setStart(rows.stream().mapToInt(GenomeLocation::getStart).min().orElseThrow());
        span.setEnd(rows.stream()
            .mapToInt(row -> row.getEnd() != null ? row.getEnd() : row.getStart())
            .max().orElseThrow());
        return span;
    }

    /**
     * A genetic-map (OTHER_MAPPING) location of a feature is dropped when the feature has a location on a newer
     * assembly. Locations from other sources are kept even on an older assembly, because they show the
     * historical location the data was submitted with.
     */
    static void removeSupersededOtherMappingLocations(List<FeatureGenomeLocation> featureLocations,
                                                      AssemblyOrder assemblyOrder) {
        if (featureLocations == null || featureLocations.isEmpty()) {
            return;
        }

        Map<String, Integer> newestRankByFeature = new HashMap<>();
        for (FeatureGenomeLocation location : featureLocations) {
            newestRankByFeature.merge(location.getFeature().getZdbID(),
                assemblyOrder.rank(location.getAssembly()), Math::min);
        }

        featureLocations.removeIf(location ->
            location.getSource() == GenomeLocation.Source.OTHER_MAPPING
            && assemblyOrder.rank(location.getAssembly()) > newestRankByFeature.get(location.getFeature().getZdbID()));
    }

    /**
     * Deduplicate feature locations that share the same (feature, chromosome, start, end, assembly).
     * Keeps the row with the most complete data (prefers non-null citation, then non-null source).
     */
    private void deduplicateFeatureLocations(List<FeatureGenomeLocation> featureLocations) {
        if (featureLocations == null || featureLocations.isEmpty()) {
            return;
        }

        Map<String, FeatureGenomeLocation> bestByKey = new LinkedHashMap<>();
        for (FeatureGenomeLocation loc : featureLocations) {
            String key = loc.getFeature().getZdbID()
                + "|" + loc.getChromosome()
                + "|" + loc.getStart()
                + "|" + loc.getEnd()
                + "|" + loc.getAssembly();
            bestByKey.merge(key, loc, (existing, candidate) -> {
                // Prefer the row with a citation
                boolean existingHasPub = existing.getAttribution() != null;
                boolean candidateHasPub = candidate.getAttribution() != null;
                if (candidateHasPub && !existingHasPub) {
                    return candidate;
                }
                if (existingHasPub && !candidateHasPub) {
                    return existing;
                }
                // Prefer the row with a source
                boolean existingHasSource = existing.getSource() != null;
                boolean candidateHasSource = candidate.getSource() != null;
                if (candidateHasSource && !existingHasSource) {
                    return candidate;
                }
                return existing;
            });
        }

        featureLocations.retainAll(bestByKey.values());
    }

    /**
     * Remove imprecise feature location rows on chromosomes that conflict with more authoritative data.
     * For each feature, if it has precise locations (with coordinates) on a chromosome, remove
     * OTHER_MAPPING rows on different chromosomes.
     */
    private void removeOutlierChromosomeLocations(List<FeatureGenomeLocation> featureLocations) {
        if (featureLocations == null || featureLocations.isEmpty()) {
            return;
        }

        // Collect chromosomes that have precise coordinates across all features for this gene
        Set<String> preciseChromosomes = new HashSet<>();
        for (FeatureGenomeLocation loc : featureLocations) {
            if (loc.getStart() != null) {
                preciseChromosomes.add(loc.getChromosome());
            }
        }

        if (preciseChromosomes.isEmpty()) {
            return;
        }

        // Remove OTHER_MAPPING rows on chromosomes that have no precise data from any feature
        featureLocations.removeIf(loc ->
            loc.getSource() == GenomeLocation.Source.OTHER_MAPPING
            && !preciseChromosomes.contains(loc.getChromosome())
        );
    }

    private boolean setOtherMappingInfo(Model model, Marker marker, Feature feature) {
        List<Marker> markersEncodedByMarker = getLinkageRepository().getMarkersEncodedByMarker(marker);
        List<Marker> markersContainedIn = getLinkageRepository().getMarkersContainedIn(marker);
        List<Marker> estContainingSNP = getLinkageRepository().getESTContainingSnp(marker);
        List<Marker> geneContainingSNP = getLinkageRepository().getGeneContainingSnp(marker);
        Set<Boolean> hasOtherMappingInfo = new HashSet<>(2);
        hasOtherMappingInfo.add(putInfoOnModel(model, "markersEncodedByMarkers", markersEncodedByMarker));
        hasOtherMappingInfo.add(putInfoOnModel(model, "markersContainedIn", markersContainedIn));
        hasOtherMappingInfo.add(putInfoOnModel(model, "estContainingSNP", estContainingSNP));
        hasOtherMappingInfo.add(putInfoOnModel(model, "geneContainingSNP", geneContainingSNP));
        List<PrimerSet> primerSetList = getLinkageRepository().getPrimerSetList(marker);
        hasOtherMappingInfo.add(putInfoOnModel(model, "primerSetList", primerSetList));
        boolean isOtherMapInfo = setOtherMappingInfoForFeature(model, feature);
        hasOtherMappingInfo.add(retrieveAssociatedFeatureMappingData(model, marker));
        hasOtherMappingInfo.add(putInfoOnModel(model, "singletonList", getLinkageRepository().getSingletonLinkage(marker)));

        isOtherMapInfo = isOtherMapInfo || hasOtherMappingInfo.contains(true);
        return isOtherMapInfo;
    }

    private boolean setOtherMappingInfoForFeature(Model model, Feature feature) {
        if (feature != null) {
            List<MappedMarker> mappedMarkers = getLinkageRepository().getMappedMarkers(feature);
            model.addAttribute("mappedFeatures", mappedMarkers);
            List<Marker> presentMarkerList = FeatureService.getPresentMarkerList(feature, FeatureMarkerRelationshipTypeEnum.MARKERS_PRESENT);
            model.addAttribute("markerPresentList", presentMarkerList);
            List<Marker> missingMarkerList = FeatureService.getPresentMarkerList(feature, FeatureMarkerRelationshipTypeEnum.MARKERS_MISSING);
            model.addAttribute("markerMissingList", missingMarkerList);
            boolean attributeValue = CollectionUtils.isNotEmpty(presentMarkerList) || CollectionUtils.isNotEmpty(missingMarkerList);
            model.addAttribute("deletionMarkersPresent", attributeValue);
            return CollectionUtils.isNotEmpty(mappedMarkers) || attributeValue;
        }
        return false;
    }

    private boolean putInfoOnModel(Model model, String name, Collection collection) {
        if (CollectionUtils.isNotEmpty(collection)) {
            model.addAttribute(name, collection);
            return true;
        }
        return false;
    }

    private boolean retrieveAssociatedFeatureMappingData(Model model, Marker marker) {
        List<Feature> featureList = getFeatureRepository().getFeaturesByMarker(marker);
        List<List<MappedMarker>> mappedFeatureMarkers = null;
        List<List<LinkageMember>> linkageFeatureList = null;
        Map<Feature, List<SingletonLinkage>> singletonLinkageMap = new HashMap<>();
        if (CollectionUtils.isNotEmpty(featureList)) {
            mappedFeatureMarkers = new ArrayList<>(featureList.size());
            linkageFeatureList = new ArrayList<>(featureList.size());
            for (Feature feat : featureList) {
                List<MappedMarker> mappedMarkers1 = getLinkageRepository().getMappedMarkers(feat);
                if (CollectionUtils.isNotEmpty(mappedMarkers1)) {
                    mappedFeatureMarkers.add(mappedMarkers1);
                }
                List<LinkageMember> linkageFeatures = getLinkageRepository().getLinkagesForFeature(feat);
                if (CollectionUtils.isNotEmpty(linkageFeatures)) {
                    linkageFeatureList.add(linkageFeatures);
                }

                List<SingletonLinkage> singletonLinkage = getLinkageRepository().getSingletonLinkage(feat);
                if (CollectionUtils.isNotEmpty(singletonLinkage))
                    singletonLinkageMap.put(feat, singletonLinkage);
            }
        }
        model.addAttribute("allelicFeatureList", featureList);
        model.addAttribute("mappedFeatureMarkers", mappedFeatureMarkers);
        model.addAttribute("linkageFeatureList", linkageFeatureList);
        if (MapUtils.isNotEmpty(singletonLinkageMap)) {
            model.addAttribute("singletonFeatureMapList", singletonLinkageMap);
            return true;
        }
        if (CollectionUtils.isNotEmpty(mappedFeatureMarkers)) {
            return true;
        }
        if (CollectionUtils.isNotEmpty(linkageFeatureList)) {
            return true;
        }
        return false;
    }

    private String getMarkerIDFromID(String markerID) {
        if (markerID.startsWith("ZDB-")) {
            if (markerRepository.markerExistsForZdbID(markerID)) {
                return markerID;
            } else {
                String replacedZdbID = infrastructureRepository.getReplacedZdbID(markerID);
                logger.debug("trying to find a replaced zdbID for: " + markerID);
                if (replacedZdbID != null) {
                    if (markerRepository.markerExistsForZdbID(replacedZdbID)) {
                        logger.debug("found a replaced zdbID for: " + markerID + "->" + replacedZdbID);
                        return replacedZdbID;
                    }
                }
                return null;
            }
        }
        return null;
    }

    @Autowired
    private MarkerRepository markerRepository;

    private InfrastructureRepository infrastructureRepository = RepositoryFactory.getInfrastructureRepository();

    private Logger logger = LogManager.getLogger(MappingDetailController.class);

    class ScoringSort implements Comparator<MappedMarker> {

        @Override
        public int compare(MappedMarker o1, MappedMarker o2) {
            if (!o1.getLgLocation().equals(o2.getLgLocation()))
                return o1.getLgLocation().compareTo(o2.getLgLocation());
            return o1.getEntityAbbreviation().compareTo(o2.getEntityAbbreviation());
        }
    }


}
