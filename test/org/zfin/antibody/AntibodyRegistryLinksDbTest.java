package org.zfin.antibody;

import org.hibernate.Session;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.zfin.AbstractDatabaseTest;
import org.zfin.framework.HibernateUtil;
import org.zfin.framework.presentation.InvalidWebRequestException;
import org.zfin.sequence.MarkerDBLink;
import org.zfin.marker.presentation.LinkDisplay;
import org.zfin.marker.presentation.MarkerLinkController;
import org.zfin.marker.repository.MarkerRepository;
import org.zfin.repository.RepositoryFactory;
import org.zfin.sequence.DBLink;
import org.zfin.sequence.ForeignDB;
import org.zfin.sequence.ForeignDBDataType;
import org.zfin.sequence.ReferenceDatabase;
import org.zfin.Species;

import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.*;

/**
 * ZFIN-10503: database-backed tests for Antibody Registry links. They need the database, so they run in
 * DbUnitTests (not the CI unit suite). Every test changes data inside the transaction that AbstractDatabaseTest
 * rolls back.
 */
public class AntibodyRegistryLinksDbTest extends AbstractDatabaseTest {

    private static final String SHARED_ID = "AB_999999991";

    private final MarkerRepository markerRepository = RepositoryFactory.getMarkerRepository();

    private ReferenceDatabase abRegistryDb() {
        return RepositoryFactory.getSequenceRepository().getReferenceDatabase(ForeignDB.AvailableName.ABREGISTRY,
                ForeignDBDataType.DataType.OTHER, ForeignDBDataType.SuperType.SUMMARY_PAGE, Species.Type.ZEBRAFISH);
    }

    private MarkerDBLink addLink(Antibody antibody, ReferenceDatabase refDb, String accession) {
        MarkerDBLink link = new MarkerDBLink();
        link.setMarker(antibody);
        link.setAccessionNumber(accession);
        link.setAccessionNumberDisplay(accession);
        link.setReferenceDatabase(refDb);
        HibernateUtil.currentSession().save(link);
        HibernateUtil.currentSession().flush();
        return link;
    }

    private Antibody antibody(String zdbID) {
        Antibody antibody = HibernateUtil.currentSession().get(Antibody.class, zdbID);
        assertNotNull(zdbID, antibody);
        return antibody;
    }

    @Test
    public void removingAnIdKeepsTheSameIdOnAnotherAntibody() {
        Antibody first = antibody("ZDB-ATB-081002-32");
        Antibody second = antibody("ZDB-ATB-081002-31");
        addLink(first, abRegistryDb(), SHARED_ID);
        addLink(second, abRegistryDb(), SHARED_ID);

        AntibodyService.setABRegistryIDs(first, "");
        HibernateUtil.currentSession().flush();
        HibernateUtil.currentSession().clear();

        assertFalse(markerRepository.getABRegIDs("ZDB-ATB-081002-32").contains(SHARED_ID));
        assertTrue("the other antibody keeps its link", markerRepository.getABRegIDs("ZDB-ATB-081002-31").contains(SHARED_ID));
    }

    @Test
    public void deleteByIdListOnlyTouchesTheGivenMarker() {
        addLink(antibody("ZDB-ATB-081002-32"), abRegistryDb(), SHARED_ID);
        addLink(antibody("ZDB-ATB-081002-31"), abRegistryDb(), SHARED_ID);

        int deleted = markerRepository.deleteMarkerDBLinksByIDList("ZDB-ATB-081002-32", abRegistryDb(), List.of(SHARED_ID));
        assertEquals(1, deleted);
        assertEquals(0, markerRepository.deleteMarkerDBLinksByIDList("ZDB-ATB-081002-32", abRegistryDb(), List.of()));
    }

    @Test
    public void getABRegIDsIgnoresALinkFromAnotherForeignDb() {
        Session session = HibernateUtil.currentSession();
        ReferenceDatabase other = session.createQuery(
                        "from ReferenceDatabase where foreignDB.dbName <> :ab", ReferenceDatabase.class)
                .setParameter("ab", ForeignDB.AvailableName.ABREGISTRY)
                .setMaxResults(1).uniqueResult();
        Antibody antibody = antibody("ZDB-ATB-081002-32");
        addLink(antibody, other, "ABX_NOT_A_REGISTRY_ID");

        assertFalse(markerRepository.getABRegIDs("ZDB-ATB-081002-32").contains("ABX_NOT_A_REGISTRY_ID"));
    }

    @Test
    public void updatingALinkToAMalformedRegistryIdGivesTheRuleMessage() {
        DBLink link = HibernateUtil.currentSession().createQuery(
                        "from DBLink where referenceDatabase.foreignDB.dbName = :ab", DBLink.class)
                .setParameter("ab", ForeignDB.AvailableName.ABREGISTRY)
                .setMaxResults(1).uniqueResult();
        assertNotNull("needs an ABRegistry link in the database", link);

        LinkDisplay update = new LinkDisplay();
        update.setReferenceDatabaseZdbID(link.getReferenceDatabase().getZdbID());
        update.setAccession("not an id");
        update.setReferences(new HashSet<>());
        BindingResult errors = new BeanPropertyBindingResult(update, "linkDisplay");

        MarkerLinkController controller = new MarkerLinkController();
        ReflectionTestUtils.setField(controller, "sequenceRepository", RepositoryFactory.getSequenceRepository());
        try {
            controller.updateMarkerLink(link.getZdbID(), update, errors);
            fail("expected the accession to be rejected");
        } catch (InvalidWebRequestException e) {
            assertNotNull(errors.getFieldError("accession"));
            assertTrue(errors.getFieldError("accession").getDefaultMessage().contains("AB_"));
        }
    }
}
