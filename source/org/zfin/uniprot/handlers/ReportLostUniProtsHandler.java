package org.zfin.uniprot.handlers;

import lombok.extern.log4j.Log4j2;
import org.zfin.uniprot.UniProtLoadAction;
import org.zfin.uniprot.UniProtLoadContext;
import org.zfin.uniprot.UniProtLoadLink;
import org.zfin.uniprot.adapter.RichSequenceAdapter;
import org.zfin.uniprot.dto.DBLinkSlimDTO;

import java.util.*;
import java.util.stream.Collectors;

import static org.zfin.sequence.ForeignDB.AvailableName.*;
import static org.zfin.uniprot.UniProtLoadAction.SubType.LOST_UNIPROT_PREV_MATCH_BY_GB;

/**
 * This handler creates DELETE actions that let curators know about any genes that currently have uniprot associations,
 * but are not matched by RefSeq in the load file -- therefore will lose their uniprot associations.
 *
 * Exceptions:
 * 1.   If the uniprot association is attributed to a non-load publication, then it is not considered a lost uniprot--so don't delete it.
 * 2.   If the uniprot association is due to a previous match by GP or GB, then it is not considered a lost uniprot--so don't delete it.
 *      (Note: these are still recorded as INFO action items so curators can review them if they'd like)
 */
@Log4j2
public class ReportLostUniProtsHandler implements UniProtLoadHandler {

    @Override
    public void handle(Map<String, RichSequenceAdapter> uniProtRecords, Set<UniProtLoadAction> actions, UniProtLoadContext context) {
        //actions should contain all cases where we have a match based on RefSeq
        List<UniProtLoadAction> actionsMatchedOnRefSeq = actions.stream()
                .filter(action -> UniProtLoadAction.Type.LOAD.equals(action.getType()))
                .filter(
                    action -> action.getSubType().equals(UniProtLoadAction.SubType.MATCH_BY_REFSEQ)
                            || action.getSubType().equals(UniProtLoadAction.SubType.ADD_ATTRIBUTION)
        ).toList();

        List<UniProtLoadAction> actionsMatchedWithMultipleGenes = actions.stream().filter(
                action -> action.getSubType().equals(UniProtLoadAction.SubType.MULTIPLE_GENES_PER_ACCESSION) ||
                        action.getSubType().equals(UniProtLoadAction.SubType.MULTIPLE_GENES_PER_ACCESSION_BUT_APPROVED)
        ).toList();

        log.info("ReportLostUniProtsHandler - Count of actions: " + actions.size());
        log.info("ReportLostUniProtsHandler - Filtered count of actions: " + actionsMatchedOnRefSeq.size());

        //all genes with existing uniprot associations
        List<DBLinkSlimDTO> sequencesForGenesWithExistingUniprotAssociations = context.getUniprotDbLinks()
                .values()
                .stream()
                .flatMap(List::stream)
                .toList();


        //all genes that get matched based on RefSeqs in load file
        List<String> genesWithMatchesInLoad = new ArrayList<>(actionsMatchedOnRefSeq.stream().map(UniProtLoadAction::getGeneZdbID).toList());

        //include in the list of genes with matches in load: genes that get matched based on RefSeqs in load file, but have multiple genes per accession
        List<String> genesWithMultipleMatches = actionsMatchedWithMultipleGenes.stream().flatMap(
                action -> Arrays.stream(action.getGeneZdbID().split(";"))
        ).toList();
        genesWithMatchesInLoad.addAll(genesWithMultipleMatches);

        Set<String> geneIDsWithMatchesInLoad = new HashSet<>(genesWithMatchesInLoad);
        Set<String> alreadyEncounteredThisGeneID = new HashSet<>();

        //build up a list of genes that have existing uniprot associations but are not matched by RefSeq in load file
        List<DBLinkSlimDTO> genesThatLostUniProts = new ArrayList<>();
        for(DBLinkSlimDTO sequenceDTO : sequencesForGenesWithExistingUniprotAssociations) {
            if (!geneIDsWithMatchesInLoad.contains(sequenceDTO.getDataZdbID())) {

                /*
                //no duplicate genes
                if (alreadyEncounteredThisGeneID.contains(sequenceDTO.getDataZdbID())) {
                    continue;
                }
                alreadyEncounteredThisGeneID.add(sequenceDTO.getDataZdbID());
                */

                genesThatLostUniProts.add(sequenceDTO);
            }
        }

        //links whose gene still matches the load, but whose accession is no longer a current (primary) accession in the file
        List<DBLinkSlimDTO> nonCurrentAccessionLinks = new ArrayList<>();
        for (DBLinkSlimDTO link : sequencesForGenesWithExistingUniprotAssociations) {
            if (geneIDsWithMatchesInLoad.contains(link.getDataZdbID()) && !uniProtRecords.containsKey(link.getAccession())) {
                nonCurrentAccessionLinks.add(link);
            }
        }

        //do some filtering based on attributions for lost UniProts
        List<DBLinkSlimDTO> filteredLostUniProts = new ArrayList<>();
        List<DBLinkSlimDTO> removeAttributionOnly = new ArrayList<>();
        List<DBLinkSlimDTO> wouldBeLostUniProtsWithNonLoadPublication = new ArrayList<>();

        for(DBLinkSlimDTO lostUniProt: genesThatLostUniProts) {
            if (lostUniProt.containsNonLoadPublication()) {
                if (lostUniProt.containsLoadPublication()) {
                    removeAttributionOnly.add(lostUniProt);
                } else {
                    wouldBeLostUniProtsWithNonLoadPublication.add(lostUniProt);
                }
            } else {
                filteredLostUniProts.add(lostUniProt);
            }
        }

        //create actions for lost UniProts
        for(DBLinkSlimDTO lostUniProt: filteredLostUniProts) {
            UniProtLoadAction action = createDeleteAction(uniProtRecords, context, lostUniProt);
            actions.add(action);
        }

        //create actions for removing load attribution if associated with non-load publication
        for(DBLinkSlimDTO lostUniProt: removeAttributionOnly) {
            UniProtLoadAction action = createRemoveAttributionAction(uniProtRecords, context, lostUniProt);
            actions.add(action);
        }

        //create actions for uniprot accessions that would be lost if we removed manually curated accessions
        for(DBLinkSlimDTO lostUniProt: wouldBeLostUniProtsWithNonLoadPublication) {
            UniProtLoadAction action = createWouldBeLostUniProtInfoAction(uniProtRecords, context, lostUniProt);
            actions.add(action);
        }

        addNonCurrentAccessionActions(uniProtRecords, actions, context, nonCurrentAccessionLinks);
    }

    /**
     * ZFIN-10580: an existing link to an accession that is not a primary accession in the load file is retired, even
     * when its gene still matches some other current entry. The curated-publication exceptions are the same as for a
     * lost gene: a link with a non-load publication is never deleted.
     */
    private void addNonCurrentAccessionActions(Map<String, RichSequenceAdapter> uniProtRecords, Set<UniProtLoadAction> actions,
                                               UniProtLoadContext context, List<DBLinkSlimDTO> nonCurrentLinks) {
        if (nonCurrentLinks.isEmpty()) {
            return;
        }
        Map<String, List<String>> secondaryToPrimaries = new HashMap<>();
        for (Map.Entry<String, RichSequenceAdapter> entry : uniProtRecords.entrySet()) {
            for (String secondary : entry.getValue().getSecondaryAccessions()) {
                secondaryToPrimaries.computeIfAbsent(secondary, k -> new ArrayList<>()).add(entry.getKey());
            }
        }
        //gene/accession pairs that this run loads (so a replacement counts as linked if it is being added now)
        Set<String> loadedPairs = actions.stream()
                .filter(a -> UniProtLoadAction.Type.LOAD.equals(a.getType()))
                .filter(a -> a.getGeneZdbID() != null)
                .map(a -> a.getGeneZdbID() + "|" + a.getAccession())
                .collect(Collectors.toSet());

        List<UniProtLoadAction> newActions = new ArrayList<>();
        for (DBLinkSlimDTO link : nonCurrentLinks) {
            if (link.containsNonLoadPublication()) {
                if (link.containsLoadPublication()) {
                    newActions.add(createRemoveAttributionAction(uniProtRecords, context, link));
                } else {
                    newActions.add(createWouldBeLostUniProtInfoAction(uniProtRecords, context, link));
                }
            } else {
                newActions.add(createNonCurrentDeleteAction(link, secondaryToPrimaries.get(link.getAccession()), context, loadedPairs));
            }
        }
        actions.addAll(newActions);
    }

    private UniProtLoadAction createNonCurrentDeleteAction(DBLinkSlimDTO link, List<String> primaries,
                                                           UniProtLoadContext context, Set<String> loadedPairs) {
        String gene = link.getDataZdbID();
        String accession = link.getAccession();
        StringBuilder details = new StringBuilder();
        details.append(gene).append(" (").append(link.getMarkerAbbreviation()).append(") links to ").append(accession).append(", ");
        if (primaries == null || primaries.isEmpty()) {
            details.append("which is not in this UniProt release.");
        } else {
            List<String> sorted = primaries.stream().sorted().toList();
            details.append("which UniProt has merged into ").append(String.join(", ", sorted)).append(" (")
                    .append(accession).append(" is a secondary accession on that entry in this release).");
            for (String primary : sorted) {
                boolean linked = context.hasExistingUniprotForGene(primary, gene) || loadedPairs.contains(gene + "|" + primary);
                details.append("\nThe replacement ").append(primary).append(linked ? " is already linked to this gene." : " is not linked to this gene.");
            }
        }
        details.append("\n\nThis association will be removed.");

        UniProtLoadAction action = new UniProtLoadAction();
        action.setType(UniProtLoadAction.Type.DELETE);
        action.setSubType(UniProtLoadAction.SubType.NON_CURRENT_UNIPROT);
        action.setAccession(accession);
        action.setGeneZdbID(gene);
        action.setDetails(details.toString());
        action.addLink(UniProtLoadLink.create(ZFIN, gene, "#sequences"));
        action.addLink(UniProtLoadLink.create(UNIPROTKB, accession));
        if (primaries != null) {
            for (String primary : primaries) {
                action.addLink(UniProtLoadLink.create(UNIPROTKB, primary));
            }
        }
        return action;
    }

    private UniProtLoadAction createDeleteAction(Map<String, RichSequenceAdapter> uniProtRecords, UniProtLoadContext context, DBLinkSlimDTO lostUniProt) {
        UniProtLoadAction action = new UniProtLoadAction();

        String sequenceDetails = "";
        RichSequenceAdapter richSequence = uniProtRecords.get(lostUniProt.getAccession());

        if (richSequence != null) {
            Set<String> refSeqIDs = richSequence.getRefSeqs();
            refSeqIDs.forEach(refSeqID -> {
                action.addLink(UniProtLoadLink.create(REFSEQ, refSeqID));
            });

            //gene1
            Set<String> affectedGenes = new HashSet<>();
            affectedGenes.add(lostUniProt.getDataZdbID());

            //genes 2,3,etc.
            affectedGenes.addAll(context
                    .getUniprotDbLinks()
                    .get(lostUniProt.getAccession())
                    .stream()
                    .map(DBLinkSlimDTO::getDataZdbID)
                    .collect(Collectors.toSet()));

            for(String gene: affectedGenes) {
                action.addLink(UniProtLoadLink.create(ZFIN, gene, "#sequences"));
            }

            sequenceDetails = lostUniProt.getDataZdbID() + " (" + lostUniProt.getMarkerAbbreviation() + ") would lose its UniProt association with " + lostUniProt.getAccession() + ".\n";
            if (affectedGenes.size() > 1) {
                    sequenceDetails += "These genes currently have links to " + lostUniProt.getAccession() + " : " + String.join(", ", affectedGenes) + "\n";
            }

        } else {
            sequenceDetails += "No sequence details found for " + lostUniProt.getAccession();
        }

        action.setGeneZdbID(lostUniProt.getDataZdbID());
        action.setSubType(UniProtLoadAction.SubType.LOST_UNIPROT);
        action.setType(UniProtLoadAction.Type.DELETE);
        action.setAccession(lostUniProt.getAccession());
        action.setDetails("""
                This gene currently has a UniProt association, but when we run the latest
                UniProt release through our matching pipeline, we don't find a match.
                """);

        action.addLink(UniProtLoadLink.create(ZFIN, lostUniProt.getDataZdbID(), "#sequences"));
        action.addLink(UniProtLoadLink.create(UNIPROTKB, lostUniProt.getAccession()));


        setActionTitleAndDetailsForGenPeptGenBank(lostUniProt, action, context);
        if (action.getType().equals(UniProtLoadAction.Type.DELETE)) {
            action.setDetails(action.getDetails() + "\n" + "This association will be removed.");
        }
        action.setDetails(action.getDetails() + "\n\n" + sequenceDetails);
        return action;
    }

    private UniProtLoadAction createWouldBeLostUniProtInfoAction(Map<String, RichSequenceAdapter> uniProtRecords, UniProtLoadContext context, DBLinkSlimDTO lostUniProt) {
        UniProtLoadAction action = new UniProtLoadAction();
        action.setGeneZdbID(lostUniProt.getDataZdbID());
        action.setAccession(lostUniProt.getAccession());
        action.setType(UniProtLoadAction.Type.INFO);
        action.setSubType(UniProtLoadAction.SubType.MANUALLY_CURATED_ACCESSION_WOULD_BE_LOST);

        action.addLink(UniProtLoadLink.create(ZFIN, lostUniProt.getDataZdbID(), "#sequences"));
        action.addLink(UniProtLoadLink.create(UNIPROTKB, lostUniProt.getAccession()));

        action.setDetails("This association is manually curated so no action is taken, otherwise, it would be lost.");

        return action;
    }

    private UniProtLoadAction createRemoveAttributionAction(Map<String, RichSequenceAdapter> uniProtRecords, UniProtLoadContext context, DBLinkSlimDTO lostUniProt) {
        UniProtLoadAction action = new UniProtLoadAction();

        String sequenceDetails = "";
        RichSequenceAdapter richSequence = uniProtRecords.get(lostUniProt.getAccession());

        if (richSequence != null) {
            //Add refseqs
            Set<String> refSeqIDs = richSequence.getRefSeqs();
            refSeqIDs.forEach(refSeqID -> {
                action.addLink(UniProtLoadLink.create(REFSEQ, refSeqID));
            });
        } else {
            sequenceDetails += "No sequence details found for " + lostUniProt.getAccession();
        }

        action.setGeneZdbID(lostUniProt.getDataZdbID());
        action.setSubType(UniProtLoadAction.SubType.REMOVE_ATTRIBUTION);
        action.setType(UniProtLoadAction.Type.DELETE);
        action.setAccession(lostUniProt.getAccession());
        action.setDetails("This gene currently has a UniProt association, but when we run the latest\n" +
                "UniProt release through our matching pipeline, we don't find a match.\n\n\n" + sequenceDetails);

        action.addLink(UniProtLoadLink.create(ZFIN, lostUniProt.getDataZdbID(), "#sequences"));
        action.addLink(UniProtLoadLink.create(UNIPROTKB, lostUniProt.getAccession()));

        return action;
    }

    /**
     * This is a special case where we have a UniProt association that is based on a GenPept or GenBank sequence (based on old load logic).
     * In the future, we may want to remove this because over time they should get manually attributed.
     *
     * @param lostUniProt
     * @param action
     * @param context
     */
    private void setActionTitleAndDetailsForGenPeptGenBank(DBLinkSlimDTO lostUniProt, UniProtLoadAction action, UniProtLoadContext context) {
        Map<String, String> genBankMap = new HashMap<>();

        genBankMap.put("A8E587","ZDB-GENE-980526-285");
        genBankMap.put("A8KBH9","ZDB-GENE-041008-120");

        String accession = lostUniProt.getAccession();
        String gene = lostUniProt.getDataZdbID();

        if (genBankMap.containsKey(accession) && genBankMap.get(accession).equals(gene)) {
            action.setSubType(LOST_UNIPROT_PREV_MATCH_BY_GB);
            if(context.hasExistingUniprotWithNonLoadAttributions(accession, gene)) {
                action.setType(UniProtLoadAction.Type.INFO);
                action.setDetails("UniProt accession " + accession + " previously matched gene " + gene + " by GenBank. \nThis also has a non-load attribution.\n" + action.getDetails());
            } else {
                action.setType(UniProtLoadAction.Type.WARNING);
                action.setDetails("UniProt accession " + accession + " previously matched gene " + gene + " by GenBank.\n" + action.getDetails());
            }
        }

    }

}
