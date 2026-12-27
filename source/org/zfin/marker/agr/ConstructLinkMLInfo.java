package org.zfin.marker.agr;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import org.alliancegenome.curation_api.model.ingest.dto.CassetteDTO;
import org.alliancegenome.curation_api.model.ingest.dto.ConstructDTO;
import org.alliancegenome.curation_api.model.ingest.dto.CrossReferenceDTO;
import org.alliancegenome.curation_api.model.ingest.dto.DataProviderDTO;
import org.alliancegenome.curation_api.model.ingest.dto.IngestDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.AlleleConstructAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.CassetteGenomicEntityAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.CassetteStrAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.associations.ConstructCassetteAssociationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.slotAnnotions.CassetteComponentSlotAnnotationDTO;
import org.alliancegenome.curation_api.model.ingest.dto.slotAnnotions.NameSlotAnnotationDTO;
import lombok.extern.log4j.Log4j2;
import org.apache.commons.collections4.CollectionUtils;
import org.zfin.construct.ConstructComponent;
import org.zfin.infrastructure.ActiveData;
import org.zfin.infrastructure.PublicationAttribution;
import org.zfin.marker.Marker;
import org.zfin.marker.MarkerAlias;
import org.zfin.marker.SecondaryMarker;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.*;
import java.util.stream.Collectors;

import static org.zfin.repository.RepositoryFactory.getConstructRepository;
import static org.zfin.repository.RepositoryFactory.getInfrastructureRepository;

@Log4j2
public class ConstructLinkMLInfo extends LinkMLInfo {

    public ConstructLinkMLInfo(int number) {
        super(number);
    }


    public static void main(String[] args) throws IOException {
        int number = 0;
        mainParent(args);
        ConstructLinkMLInfo diseaseInfo = new ConstructLinkMLInfo(number);
        diseaseInfo.init();
        System.exit(0);
    }

    /*
     * ZFIN-10616: Alliance schema 2.19 (curation API v0.54) replaced construct components and construct - genomic
     * entity associations with cassettes. The construct file carries the constructs (without components) and their
     * cassettes; the association file carries the construct - cassette, cassette - genomic entity and
     * cassette - STR associations. See ConstructCassettes for how ZFIN's cassettes map.
     */
    private void init() throws IOException {
        initAll();
        IngestDTO constructs = getIngestDTO();
        constructs.setConstructIngestSet(getAllConstructInfo());
        constructs.setCassetteIngestSet(cassetteDTOList);
        write(constructs, "ZFIN_Construct_ml.json");

        IngestDTO associations = getIngestDTO();
        associations.setConstructCassetteAssociationIngestSet(constructCassetteAssociationDTOList);
        associations.setCassetteGenomicEntityAssociationIngestSet(cassetteGenomicEntityAssociationDTOList);
        associations.setCassetteStrAssociationIngestSet(cassetteStrAssociationDTOList);
        write(associations, "ZFIN_Construct_Association_ml.json");

        IngestDTO alleleConstructs = getIngestDTO();
        alleleConstructs.setAlleleConstructAssociationIngestSet(alleleConstructAssociationDTOList);
        write(alleleConstructs, "ZFIN_Allele_Construct_Association_ml.json");
    }

    private static void write(IngestDTO ingestDTO, String fileName) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
        ObjectWriter writer = mapper.writer(new DefaultPrettyPrinter());
        try (PrintStream out = new PrintStream(new FileOutputStream(fileName))) {
            out.print(writer.writeValueAsString(ingestDTO));
        }
    }

    private final List<CassetteDTO> cassetteDTOList = new ArrayList<>();
    private final List<ConstructCassetteAssociationDTO> constructCassetteAssociationDTOList = new ArrayList<>();
    private final List<CassetteGenomicEntityAssociationDTO> cassetteGenomicEntityAssociationDTOList = new ArrayList<>();
    private final List<CassetteStrAssociationDTO> cassetteStrAssociationDTOList = new ArrayList<>();
    private final List<AlleleConstructAssociationDTO> alleleConstructAssociationDTOList = new ArrayList<>();

    public List<org.alliancegenome.curation_api.model.ingest.dto.ConstructDTO> getAllConstructInfo() {
        List<Marker> allConstructs = getConstructRepository().getAllConstructs();
        System.out.println(allConstructs.size());

        List<org.alliancegenome.curation_api.model.ingest.dto.ConstructDTO> allConstructDTOList = allConstructs.stream()
            .map(
                construct -> {

                    String primaryExternalId = "ZFIN:" + construct.getZdbID();

                    ConstructDTO dto = new ConstructDTO();
                    NameSlotAnnotationDTO name = new NameSlotAnnotationDTO();
                    name.setDisplayText(construct.getName());
                    name.setFormatText(construct.getName());
                    name.setNameTypeName("full_name");
                    dto.setConstructFullNameDto(name);

                    NameSlotAnnotationDTO symbol = new NameSlotAnnotationDTO();
                    symbol.setDisplayText(construct.getAbbreviation());
                    symbol.setFormatText(construct.getAbbreviation());
                    symbol.setNameTypeName("nomenclature_symbol");
                    dto.setConstructSymbolDto(symbol);

                    dto.setDataProviderDto(constructDataProvider(construct.getZdbID()));
                    dto.setCreatedByCurie("ZFIN:CURATOR");
                    //dto.setTaxonCurie(ZfinDTO.taxonId);
                    dto.setPrimaryExternalId(primaryExternalId);
                    GregorianCalendar date = ActiveData.getDateFromId(construct.getZdbID());
                    dto.setDateCreated(format(date));
                    List<PublicationAttribution> attributions = getInfrastructureRepository().getPublicationAttributions(construct.zdbID);
                    List<String> referenceCuries = attributions.stream().map(publicationAttribution -> this.getSingleReference(publicationAttribution.getPublication())).toList();
                    dto.setReferenceCuries(referenceCuries);

                    List<ConstructComponent> components = getConstructRepository().getConstructComponentsByConstructZdbId(construct.getZdbID());
                    if (CollectionUtils.isNotEmpty(components)) {
                        CassetteSet set = toCassettes(construct.getZdbID(), components, format(date), referenceCuries);
                        cassetteDTOList.addAll(set.cassettes());
                        constructCassetteAssociationDTOList.addAll(set.constructCassettes());
                        cassetteGenomicEntityAssociationDTOList.addAll(set.genomicEntities());
                        cassetteStrAssociationDTOList.addAll(set.strs());
                    }

                    construct.getFeatureMarkerRelationships().forEach(featureMarkerRelationship -> {
                        AlleleConstructAssociationDTO alleleConstructAssociationDTO = new AlleleConstructAssociationDTO();
                        alleleConstructAssociationDTO.setConstructIdentifier("ZFIN:" + construct.zdbID);
                        alleleConstructAssociationDTO.setAlleleIdentifier("ZFIN:" + featureMarkerRelationship.getFeature().getZdbID());
                        alleleConstructAssociationDTO.setRelationName("contains");
                        alleleConstructAssociationDTOList.add(alleleConstructAssociationDTO);
                    });

                    if (CollectionUtils.isNotEmpty(construct.getAliases())) {
                        List<String> aliasList = new ArrayList<>(construct.getAliases().size());
                        for (MarkerAlias alias : construct.getAliases()) {
                            aliasList.add(alias.getAlias());
                        }
                    }
                    if (CollectionUtils.isNotEmpty(construct.getSecondaryMarkerSet())) {
                        Set<String> secondaryDTOs = new HashSet<>();
                        for (SecondaryMarker secMarker : construct.getSecondaryMarkerSet()) {
                            secondaryDTOs.add(secMarker.getOldID());
                        }
                    }
                    return dto;
                })
            .collect(Collectors.toList());

        return allConstructDTOList;
    }

    /** ZFIN as data provider, with a cross reference to the construct's page (a cassette has no page of its own). */
    private static DataProviderDTO constructDataProvider(String constructZdbID) {
        DataProviderDTO dataProvider = new DataProviderDTO();
        dataProvider.setSourceOrganizationAbbreviation("ZFIN");
        CrossReferenceDTO crossReferenceDTO = new CrossReferenceDTO();
        crossReferenceDTO.setDisplayName(constructZdbID);
        crossReferenceDTO.setReferencedCurie("ZFIN:" + constructZdbID);
        crossReferenceDTO.setPageArea("construct");
        crossReferenceDTO.setPrefix("ZFIN");
        dataProvider.setCrossReferenceDto(crossReferenceDTO);
        return dataProvider;
    }

    /** What one construct contributes to the cassette files. */
    record CassetteSet(List<CassetteDTO> cassettes,
                       List<ConstructCassetteAssociationDTO> constructCassettes,
                       List<CassetteGenomicEntityAssociationDTO> genomicEntities,
                       List<CassetteStrAssociationDTO> strs) {
    }

    /**
     * The cassettes of one construct and their associations. Every ZFIN cassette with a symbol is submitted, also one
     * with nothing to link (only free text): Alliance requires a cassette symbol, not components. A cassette without
     * one (only wrapper or punctuation pieces) is left out, with its construct - cassette association.
     */
    static CassetteSet toCassettes(String constructZdbID, List<ConstructComponent> components, String dateCreated,
                                   List<String> referenceCuries) {
        String constructCurie = "ZFIN:" + constructZdbID;
        List<ConstructCassettes.Cassette> split = ConstructCassettes.split(components);
        boolean single = split.size() == 1;
        CassetteSet set = new CassetteSet(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (ConstructCassettes.Cassette cassette : split) {
            String cassetteId = ConstructCassettes.cassetteId(constructCurie, cassette.number(), single);
            String symbolText = ConstructCassettes.symbol(cassette);
            if (symbolText.isEmpty()) {
                // Alliance requires a cassette symbol; only wrapper or punctuation pieces under this number
                log.warn("Skipping cassette {} of {}: no symbol", cassette.number(), constructZdbID);
                continue;
            }

            CassetteDTO dto = new CassetteDTO();
            dto.setPrimaryExternalId(cassetteId);
            dto.setDataProviderDto(constructDataProvider(constructZdbID));
            dto.setCreatedByCurie("ZFIN:CURATOR");
            dto.setDateCreated(dateCreated);
            dto.setReferenceCuries(referenceCuries);
            NameSlotAnnotationDTO symbol = new NameSlotAnnotationDTO();
            symbol.setDisplayText(symbolText);
            symbol.setFormatText(symbolText);
            symbol.setNameTypeName("nomenclature_symbol");
            dto.setCassetteSymbolDto(symbol);

            List<CassetteComponentSlotAnnotationDTO> componentDTOs = new ArrayList<>();
            for (ConstructCassettes.Part part : ConstructCassettes.parts(cassette)) {
                ConstructComponent component = part.component();
                String relation = part.relation();
                switch (part.target()) {
                    case GENOMIC_ENTITY -> {
                        CassetteGenomicEntityAssociationDTO association = new CassetteGenomicEntityAssociationDTO();
                        association.setCassetteIdentifier(cassetteId);
                        association.setGenomicEntityIdentifier("ZFIN:" + component.getComponentZdbID());
                        association.setRelationName(relation);
                        set.genomicEntities().add(association);
                    }
                    case STR -> {
                        CassetteStrAssociationDTO association = new CassetteStrAssociationDTO();
                        association.setCassetteIdentifier(cassetteId);
                        association.setSequenceTargetingReagentIdentifier("ZFIN:" + component.getComponentZdbID());
                        association.setRelationName(relation);
                        set.strs().add(association);
                    }
                    case COMPONENT -> {
                        CassetteComponentSlotAnnotationDTO componentDTO = new CassetteComponentSlotAnnotationDTO();
                        componentDTO.setComponentSymbol(part.symbol());
                        componentDTO.setRelationName(relation);
                        String taxon = ConstructCassettes.taxon(component);
                        componentDTO.setTaxonCurie(taxon);
                        componentDTO.setTaxonText(taxon);
                        componentDTOs.add(componentDTO);
                    }
                    case NONE -> {
                    }
                }
            }
            if (!componentDTOs.isEmpty()) {
                dto.setCassetteComponentDtos(componentDTOs);
            }
            set.cassettes().add(dto);

            ConstructCassetteAssociationDTO association = new ConstructCassetteAssociationDTO();
            association.setConstructIdentifier(constructCurie);
            association.setCassetteIdentifier(cassetteId);
            association.setRelationName(ConstructCassettes.CONSTRUCT_CASSETTE_RELATION);
            set.constructCassettes().add(association);
        }
        return set;
    }

}
