package org.zfin.uniprot.secondary;

import org.junit.Test;
import org.zfin.uniprot.UniProtFilterTask;
import org.zfin.uniprot.adapter.RichSequenceAdapter;
import org.zfin.uniprot.datfiles.UniprotReleaseRecords;
import org.zfin.uniprot.dto.DBLinkSlimDTO;
import org.zfin.uniprot.dto.InterProProteinDTO;
import org.zfin.uniprot.dto.ProteinDTO;
import org.zfin.uniprot.secondary.handlers.InterproDomainActionCreator;
import org.zfin.uniprot.secondary.handlers.InterproProteinActionCreator;
import org.zfin.uniprot.task.UniProtLoadTask;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.*;

import static org.junit.Assert.*;
import static org.zfin.uniprot.secondary.SecondaryTermLoadAction.Type.DELETE;
import static org.zfin.uniprot.secondary.SecondaryTermLoadAction.Type.LOAD;

/**
 * ZFIN-10580: an entry that is renamed, retyped or resized must be updated in place (one LOAD, an upsert) and never
 * also deleted. A delete cascades to protein_to_interpro (interpro_protein) and to marker_to_protein,
 * protein_to_interpro and protein_to_pdb (protein). Pure unit tests: no database.
 */
public class InterproRenameActionCreatorTest {

    private static InterProProteinDTO ipr(String acc, String type, String name) {
        return new InterProProteinDTO(acc, type, name);
    }

    private List<SecondaryTermLoadAction> domainActions(List<InterProProteinDTO> existing, List<InterProProteinDTO> downloaded) {
        SecondaryLoadContext context = new SecondaryLoadContext();
        context.setExistingInterproDomainRecords(existing);
        return new InterproDomainActionCreator(downloaded).createActions(new UniprotReleaseRecords(), new ArrayList<>(), context);
    }

    private static Set<String> accessions(List<SecondaryTermLoadAction> actions, SecondaryTermLoadAction.Type type) {
        Set<String> result = new TreeSet<>();
        actions.stream().filter(a -> a.getType() == type).forEach(a -> result.add(a.getRelatedEntityID()));
        return result;
    }

    @Test
    public void nameChangeOnlyIsOneLoadAndNoDelete() {
        List<SecondaryTermLoadAction> actions = domainActions(
                List.of(ipr("IPR005148", "Domain", "Arginyl tRNA synthetase N-terminal domain")),
                List.of(ipr("IPR005148", "Domain", "Arginyl tRNA synthetase, N-terminal domain")));
        assertEquals(1, actions.size());
        assertEquals(Set.of("IPR005148"), accessions(actions, LOAD));
        assertTrue(accessions(actions, DELETE).isEmpty());
        assertEquals("Arginyl tRNA synthetase, N-terminal domain", actions.get(0).getRelatedEntityFields().get("name"));
    }

    @Test
    public void typeChangeOnlyIsOneLoadAndNoDelete() {
        List<SecondaryTermLoadAction> actions = domainActions(
                List.of(ipr("IPR048473", "Domain", "Integron cassette protein")),
                List.of(ipr("IPR048473", "Family", "Integron cassette protein")));
        assertEquals(Set.of("IPR048473"), accessions(actions, LOAD));
        assertTrue(accessions(actions, DELETE).isEmpty());
        assertEquals("Family", actions.get(0).getRelatedEntityFields().get("type"));
    }

    @Test
    public void nameAndTypeChangeIsOneLoadAndNoDelete() {
        List<SecondaryTermLoadAction> actions = domainActions(
                List.of(ipr("IPR010753", "Domain", "Domain of unknown function DUF1330")),
                List.of(ipr("IPR010753", "Family", "CmaL-like")));
        assertEquals(1, actions.size());
        assertEquals(Set.of("IPR010753"), accessions(actions, LOAD));
        assertTrue(accessions(actions, DELETE).isEmpty());
    }

    @Test
    public void entryMissingFromTheDownloadIsStillDeleted() {
        List<SecondaryTermLoadAction> actions = domainActions(
                List.of(ipr("IPR000001", "Domain", "Kept"), ipr("IPR000002", "Domain", "Gone")),
                List.of(ipr("IPR000001", "Domain", "Kept")));
        assertEquals(1, actions.size());
        assertEquals(Set.of("IPR000002"), accessions(actions, DELETE));
        assertTrue(accessions(actions, LOAD).isEmpty());
    }

    @Test
    public void newEntryIsLoadedAndUnchangedEntryIsLeftAlone() {
        List<SecondaryTermLoadAction> actions = domainActions(
                List.of(ipr("IPR000001", "Domain", "Kept")),
                List.of(ipr("IPR000001", "Domain", "Kept"), ipr("IPR083854", "Family", "Brand new")));
        assertEquals(1, actions.size());
        assertEquals(Set.of("IPR083854"), accessions(actions, LOAD));
        assertTrue(accessions(actions, DELETE).isEmpty());
    }

    @Test
    public void allCasesTogether() {
        List<SecondaryTermLoadAction> actions = domainActions(
                List.of(ipr("IPR1", "Domain", "a"), ipr("IPR2", "Domain", "b"), ipr("IPR3", "Domain", "c"), ipr("IPR4", "Domain", "d")),
                List.of(ipr("IPR1", "Domain", "a"), ipr("IPR2", "Domain", "b2"), ipr("IPR3", "Family", "c"), ipr("IPR5", "Domain", "e")));
        assertEquals(Set.of("IPR2", "IPR3", "IPR5"), accessions(actions, LOAD));
        assertEquals(Set.of("IPR4"), accessions(actions, DELETE));
    }

    private static final String DAT = """
            ID   P1_DANRE                Unreviewed;       100 AA.
            AC   P1;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            //
            ID   P2_DANRE                Unreviewed;       250 AA.
            AC   P2;
            OS   Danio rerio (Zebrafish) (Brachydanio rerio).
            OX   NCBI_TaxID=7955;
            //
            """;

    private List<SecondaryTermLoadAction> proteinActions(List<ProteinDTO> existing) throws Exception {
        Map<String, RichSequenceAdapter> entries;
        try (BufferedReader reader = new BufferedReader(new StringReader(DAT))) {
            entries = UniProtFilterTask.readAllZebrafishEntriesFromSourceIntoMapWithoutDatabase(reader);
        }
        SecondaryLoadContext context = new SecondaryLoadContext();
        context.setExistingProteinRecords(existing);
        Map<String, List<DBLinkSlimDTO>> links = new HashMap<>();
        for (String acc : List.of("P1", "P2")) {
            links.put(acc, List.of(DBLinkSlimDTO.builder().accession(acc).dataZdbID("ZDB-GENE-" + acc).markerAbbreviation(acc)
                    .dbName("UNIPROTKB").publicationIDs(List.of("ZDB-PUB-230615-71")).build()));
        }
        context.setUniprotDbLinks(links);
        return new InterproProteinActionCreator().createActions(new UniprotReleaseRecords(entries), new ArrayList<>(), context);
    }

    @Test
    public void proteinWhoseLengthChangedIsUpdatedInPlaceNotDeleted() throws Exception {
        // P1 is 100 AA in the file but 90 in the database; P2 is unchanged
        List<SecondaryTermLoadAction> actions = proteinActions(List.of(new ProteinDTO("P1", 90), new ProteinDTO("P2", 250)));
        assertEquals(1, actions.size());
        assertEquals(LOAD, actions.get(0).getType());
        assertEquals("P1", actions.get(0).getAccession());
        assertEquals(100, actions.get(0).getLength());
    }

    @Test
    public void proteinNoLongerInTheFileOrNotLinkedIsStillDeleted() throws Exception {
        List<SecondaryTermLoadAction> actions = proteinActions(List.of(new ProteinDTO("P1", 100), new ProteinDTO("P2", 250), new ProteinDTO("OLD", 10)));
        assertEquals(1, actions.size());
        assertEquals(DELETE, actions.get(0).getType());
        assertEquals("OLD", actions.get(0).getAccession());
    }
}
