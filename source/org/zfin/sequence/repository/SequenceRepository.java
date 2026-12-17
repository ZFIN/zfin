/**
 *  Class SequenceRepository.
 */
package org.zfin.sequence.repository;

import org.apache.commons.lang3.tuple.Pair;
import org.zfin.Species;
import org.zfin.feature.FeatureDeletionSizeRow;
import org.zfin.gwt.root.dto.FeatureTypeEnum;
import org.zfin.mapping.GenomeLocation;
import org.zfin.mapping.MarkerGenomeLocation;
import org.zfin.marker.Marker;
import org.zfin.marker.MarkerRelationship;
import org.zfin.marker.Transcript;
import org.zfin.marker.presentation.RelatedMarkerDBLinkDisplay;
import org.zfin.publication.Publication;
import org.zfin.sequence.*;
import org.zfin.sequence.presentation.AccessionPresentation;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

public interface SequenceRepository {

    ForeignDB getForeignDBByName(ForeignDB.AvailableName dbName);

    ReferenceDatabase getReferenceDatabaseByID(String referenceDatabaseID);

    ReferenceDatabase getReferenceDatabase(ForeignDB.AvailableName foreignDBName,
                                           ForeignDBDataType.DataType type,
                                           ForeignDBDataType.SuperType superType,
                                           Species.Type organism);

    ReferenceDatabase getZebrafishSequenceReferenceDatabase(ForeignDB.AvailableName foreignDBName,
                                                            ForeignDBDataType.DataType type);

    List<ReferenceDatabase> getReferenceDatabasesByForeignDBName(ForeignDB.AvailableName dbName);

    Accession getAccessionByAlternateKey(String number, ReferenceDatabase... referenceDatabase);

    List<Accession> getAccessionsByNumber(String number);

    Map<String, MarkerDBLink> getUniqueMarkerDBLinks(ReferenceDatabase... referenceDatabases);

    Map<String, Collection<MarkerDBLink>> getMarkerDBLinks(ReferenceDatabase... referenceDatabases);

    Set<String> getAccessions(ReferenceDatabase... referenceDatabases);

    List<DBLink> getDBLinksForAccession(String accessionString);

    List<DBLink> getDBLinksForAccession(String accessionString, boolean include, ReferenceDatabase... referenceDatabases);

    List<MarkerDBLink> getMarkerDBLinksForAccession(String accessionString, ReferenceDatabase... referenceDatabases);

    List<TranscriptDBLink> getTranscriptDBLinksForAccession(String accessionString, ReferenceDatabase... referenceDatabases);

    List<TranscriptDBLink> getTranscriptDBLinksForAccession(String accessionString, Transcript transcript);

    List<TranscriptDBLink> getTranscriptDBLinksForTranscript(Transcript transcript, ReferenceDatabase... referenceDatabases);

    DBLink getDBLinkByID(String zdbID);

    DBLink getDBLinkByAlternateKey(String accessionString, String dataZdbID, ReferenceDatabase referenceDatabases);
    List<MarkerDBLink> getDBLinksForMarker(Marker marker, ReferenceDatabase... referenceDatabases);

    void addDBLinks(Collection<MarkerDBLink> dbLinksToAdd, Publication attributionPub, int commitChunk);

    int removeDBLinks(Collection<DBLink> dbLinksToRemove);

    int removeAccessionByNumber(String accessionNumber);

    MarkerDBLinkList getAllSequencesForMarkerAndType(Marker marker, ForeignDBDataType.DataType referenceDatabaseType);

    List<DBLink> getDBLinks(String accession, ReferenceDatabase... referenceDatabase);

    List<String> getGenbankSequenceDBLinks();

    MarkerDBLinkList getNonSequenceMarkerDBLinksForMarker(Marker marker);

    DBLink getDBLinkByReferenceDatabaseID(String markerZdbID, String accession, String referenceDatabaseID);

    List<DBLink> getAtlasDBLink(String markerZdbID, ForeignDB.AvailableName referenceDBName);
    DBLink getDBLink(String markerZdbID, String accession, String referenceDBName);
    DBLink getDBLink(String featureZDbID,String accession);

    List<ReferenceDatabase> getReferenceDatabasesWithInternalBlast();

    Map<String, List<DBLink>> getDBLinksForAccessions(Collection<String> accessionNumbers);

    List<String> getGenbankCdnaDBLinks();

    Set<String> getGenbankXpatCdnaDBLinks();

    List<ReferenceDatabase> getSequenceReferenceDatabases(ForeignDB.AvailableName genbank, ForeignDBDataType.DataType genomic);

    /**
     * Retrieves all marker ids with sequence information (accession numbers)
     * @param firstNIds number of sequences to be returned
     * @return list of markers
     */
    List<String> getAllNSequences(int firstNIds);

    List<DBLink> getDBLinksForMarker(String zdbID, ForeignDBDataType.SuperType protein);

    List<Pair<String, String>> getAllRNADBLinksForAllMarkersInGenedom();

    int getNumberDBLinks(Marker marker);

    List<DBLink> getDBLinksForMarkerAndDisplayGroup(Marker marker, DisplayGroup.GroupName groupName);

    List<TranscriptDBLink> getTranscriptDBLinksForMarkerAndDisplayGroup(Transcript transcript, DisplayGroup.GroupName groupName);

    List<RelatedMarkerDBLinkDisplay> getDBLinksForFirstRelatedMarker(Marker marker, DisplayGroup.GroupName groupName, MarkerRelationship.Type... markerRelationshipTypes);

    List<RelatedMarkerDBLinkDisplay> getDBLinksForSecondRelatedMarker(Marker marker,  DisplayGroup.GroupName groupName, MarkerRelationship.Type...  markerRelationshipTypes);

    Collection<String> getDBLinkAccessionsForMarker(Marker marker, ForeignDBDataType.DataType dataType);

    Collection<String> getDBLinkAccessionsForEncodedMarkers(Marker marker, ForeignDBDataType.DataType dataType);

    Map<String,String> getGeoAccessionCandidates();

    List<MarkerDBLink> getWeakReferenceDBLinks(Marker m,MarkerRelationship.Type type1, MarkerRelationship.Type type2);

    /**
     * Retrieve a list of all accessions for a given database.
     * @param name foreign database
     * @return list of DBLink records.
     */
    List<DBLink> getDBLinks(ForeignDB.AvailableName name);

    /**
     * Retrieve the first numberOfRecords of all accessions for a given database.
     * @param name foreign database
     * @param numberOfRecords numberOfRecords
     * @return list of DBLink records.
     */
    List<DBLink> getDBLinks(ForeignDB.AvailableName name, int numberOfRecords);

    List<AccessionPresentation> getAccessionPresentation(ForeignDB.AvailableName name, Marker marker);

    List<DBLink> getDBLinksForAccession(Accession accesion);
    List<MarkerDBLink> getBlastableDBlinksForAccession(Accession accession);

    List<ReferenceDatabase> getReferenceDatabases(List<ForeignDB.AvailableName> availableNames, List<ForeignDBDataType.DataType> dataTypes, ForeignDBDataType.SuperType superType, Species.Type species);

    List<MarkerDBLink> getAllEnsemblGenes(ForeignDB.AvailableName foreignDB);
    public List<MarkerDBLink> getAllForeignDbGenes(ForeignDB.AvailableName foreignDB) ;
    List<MarkerDBLink> getAllGenbankGenes();
    List<MarkerDBLink> getAllVegaGenes();

    List<DBLink> getAllEnsemblTranscripts();

    Map<Marker, List<TranscriptDBLink>> getAllRelevantEnsemblTranscripts();

        Integer deleteUnitProtProteome();

    Integer deleteReferenceProteinByDBLinkID(String dbLinkID);

    DisplayGroup getDisplayGroup(DisplayGroup.GroupName displayGroupName);

    List<MarkerGenomeLocation> getAllGenomeLocations(GenomeLocation.Source source);

    void saveOrUpdateGenomeLocation(GenomeLocation genomeLocation);

    void deleteGenomeLocation(GenomeLocation genomeLocation);

    /**
     * Returns one projection row per (FeatureDnaMutationDetail, FeatureLocation)
     * pair for features in the given types whose stored
     * fdmd_number_removed_dna_base_pairs is not null. Features without a
     * FeatureLocation still appear (start/end/chromosome/assembly null).
     * Used by CheckDeletionSizeDriftTask to flag rows where the stored deletion
     * size disagrees with end-start+1. Read-only.
     */
    List<FeatureDeletionSizeRow> getDeletionSizeDriftCandidates(Collection<FeatureTypeEnum> featureTypes);

    /**
     * Returns one row per foreign_db entry that has a dbUrlPrefix (fdb_db_query)
     * set, paired with a single example accession drawn from
     * foreign_db_contains/db_link (null if nothing ever used that foreign_db).
     * Used by CheckForeignDbUrlsTask to build a live example URL per foreign_db
     * and curl it. Read-only.
     */
    List<ForeignDbUrlCheckRow> getForeignDbUrlCheckCandidates();

    /**
     * Accession to the ZDB IDs of the records that have it in {@code referenceDatabase}, each set sorted. One row per
     * link, no entities loaded.
     */
    Map<String, Set<String>> getLinkedRecordIdsByAccession(ReferenceDatabase referenceDatabase);

    /** ZDB ID of the linked record to the ZDB ID of one of its links to {@code referenceDatabase}. No entities loaded. */
    Map<String, String> getDBLinkIdsByLinkedRecordId(ReferenceDatabase referenceDatabase);

    /** The ZDB IDs of the db_links tied to the assembly (db_link_assembly). No entities loaded. */
    Set<String> getDBLinkIdsOnAssembly(long assemblyId);

    /** ZDB ID of the linked record to the accessions it has in {@code referenceDatabase}, each set sorted. One row per link, no entities loaded. */
    Map<String, Set<String>> getAccessionsByLinkedRecordId(ReferenceDatabase referenceDatabase);

    /**
     * One {accession, linked record ZDB ID, db_link ZDB ID} per link to {@code referenceDatabase}, ordered by linked record
     * and accession. No entities loaded.
     */
    List<String[]> getDBLinkRows(ReferenceDatabase referenceDatabase);
}
