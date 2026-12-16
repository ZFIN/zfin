package org.zfin.uniprot.secondary.handlers;

import lombok.extern.log4j.Log4j2;
import org.zfin.uniprot.datfiles.UniprotReleaseRecords;
import org.zfin.uniprot.dto.InterProProteinDTO;
import org.zfin.uniprot.secondary.SecondaryLoadContext;
import org.zfin.uniprot.secondary.SecondaryTermLoadAction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Creates actions for adding and deleting protein domain information
 * interpro_protein table for load/delete
 * domain.txt was the legacy load file
 * Uses InterProProteinDTO
 */
@Log4j2
public class InterproDomainActionCreator implements ActionCreator {
    @Override
    public SecondaryTermLoadAction.SubType isSubTypeHandlerFor() {
        return SecondaryTermLoadAction.SubType.PROTEIN_DOMAIN;
    }

    private final List<InterProProteinDTO> downloadedInterproDomainRecords;

    public InterproDomainActionCreator(List<InterProProteinDTO> downloadedInterproDomainRecords) {
        this.downloadedInterproDomainRecords = downloadedInterproDomainRecords;
    }

    @Override
    public List<SecondaryTermLoadAction> createActions(UniprotReleaseRecords uniProtRecords, List<SecondaryTermLoadAction> actions, SecondaryLoadContext context) {
        return addAndRemoveFromInterproProteinTable(context);
    }

    private List<SecondaryTermLoadAction> addAndRemoveFromInterproProteinTable(SecondaryLoadContext context) {
        List<SecondaryTermLoadAction> newActions = new ArrayList<>();

        //existing records
        List<InterProProteinDTO> existingProteinDomains = (context.getExistingInterproDomainRecords() != null) ? context.getExistingInterproDomainRecords() : new ArrayList<>();

        //new records from download file
        List<InterProProteinDTO> newProteinDomains = (downloadedInterproDomainRecords != null) ? downloadedInterproDomainRecords : new ArrayList<>();

        //ZFIN-10580: diff on accession, not on the whole record. An entry that InterPro renamed or retyped is in both
        //lists with different fields; it must become a single LOAD (an upsert that updates it in place) and no DELETE.
        //Deleting it would also cascade away its protein_to_interpro rows (ON DELETE CASCADE).
        Set<String> newAccessions = newProteinDomains.stream().map(InterProProteinDTO::accession).collect(Collectors.toSet());

        //only the entries that are no longer in the download at all are deleted
        List<InterProProteinDTO> toDeleteProteinDomains = existingProteinDomains.stream()
                .filter(existing -> !newAccessions.contains(existing.accession()))
                .toList();

        //new entries, and entries whose name or type changed (the record differs from the existing one)
        Set<InterProProteinDTO> existingSet = new HashSet<>(existingProteinDomains);
        List<InterProProteinDTO> toAddProteinDomains = newProteinDomains.stream()
                .filter(newDomain -> !existingSet.contains(newDomain))
                .toList();

        //create new actions for each of the above result sets
        for (InterProProteinDTO toDeleteProteinDomain : toDeleteProteinDomains) {
            newActions.add(createDeleteAction(toDeleteProteinDomain));
        }
        for (InterProProteinDTO toAddProteinDomain : toAddProteinDomains) {
            newActions.add(createAddAction(toAddProteinDomain));
        }
        return newActions;
    }

    private SecondaryTermLoadAction createAddAction(InterProProteinDTO toAddProteinDomain) {
        return SecondaryTermLoadAction.builder()
                .type(SecondaryTermLoadAction.Type.LOAD)
                .subType(SecondaryTermLoadAction.SubType.PROTEIN_DOMAIN)
                .relatedEntityID(toAddProteinDomain.accession())
                .relatedEntityFields(toAddProteinDomain.toMap())
                .build();
    }

    private SecondaryTermLoadAction createDeleteAction(InterProProteinDTO toDeleteProteinDomain) {
        return SecondaryTermLoadAction.builder()
                .type(SecondaryTermLoadAction.Type.DELETE)
                .subType(SecondaryTermLoadAction.SubType.PROTEIN_DOMAIN)
                .relatedEntityID(toDeleteProteinDomain.accession())
                .relatedEntityFields(toDeleteProteinDomain.toMap())
                .build();
    }

}
