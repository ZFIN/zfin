package org.zfin.sequence.gff;

import org.junit.Before;
import org.junit.Test;
import org.zfin.AbstractDatabaseTest;
import org.zfin.framework.HibernateUtil;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.zfin.datatransfer.ncbi.NCBIDirectPort.FDCONT_NCBI_GENE_ID;

/**
 * Runs inside the transaction {@link AbstractDatabaseTest} rolls back, so the tables are left as they were.
 */
public class Gff3NcbiDAOTest extends AbstractDatabaseTest {

    // no real accession or gff_pk_id looks like these
    private static final String ACCESSION = "999999999901";
    private static final String UNLINKED_ACCESSION = "999999999902";
    private static final long GENE = -1;
    private static final long PSEUDOGENE = -2;
    private static final long MRNA = -3;
    private static final long UNLINKED_GENE = -4;

    private Object[] firstLink;
    private Object[] secondLink;

    @Before
    public void createRecords() {
        List<Object[]> links = HibernateUtil.currentSession().createNativeQuery("""
                select dblink_zdb_id, dblink_linked_recid from db_link
                where dblink_fdbcont_zdb_id = :fdbcont
                order by dblink_zdb_id limit 2
                """, Object[].class)
            .setParameter("fdbcont", FDCONT_NCBI_GENE_ID)
            .list();
        firstLink = links.get(0);
        secondLink = links.get(1);
        insertRecord(GENE, "gene", ACCESSION);
        insertRecord(PSEUDOGENE, "pseudogene", ACCESSION);
        insertRecord(MRNA, "mRNA", ACCESSION);
        insertRecord(UNLINKED_GENE, "gene", UNLINKED_ACCESSION);
        setAccession(firstLink, ACCESSION);
    }

    @Test
    public void resolvesGenesAndPseudogenesOnly() {
        Map<Long, String> genes = new Gff3NcbiDAO().getGeneZdbIdsByRecordId();
        assertEquals(firstLink[1], genes.get(GENE));
        assertEquals(firstLink[1], genes.get(PSEUDOGENE));
        assertFalse(genes.containsKey(MRNA));
        assertFalse(genes.containsKey(UNLINKED_GENE));
    }

    @Test
    public void followsAnAccessionThatMovesToAnotherGene() {
        setAccession(firstLink, UNLINKED_ACCESSION);
        setAccession(secondLink, ACCESSION);
        Map<Long, String> genes = new Gff3NcbiDAO().getGeneZdbIdsByRecordId();
        assertEquals(secondLink[1], genes.get(GENE));
        assertEquals(firstLink[1], genes.get(UNLINKED_GENE));
    }

    @Test
    public void omitsAnAccessionHeldByTwoGenes() {
        setAccession(secondLink, ACCESSION);
        Map<Long, String> genes = new Gff3NcbiDAO().getGeneZdbIdsByRecordId();
        assertFalse(genes.containsKey(GENE));
    }

    private void insertRecord(long id, String feature, String accession) {
        HibernateUtil.currentSession().createNativeMutationQuery("""
                insert into gff3_ncbi (gff_pk_id, gff_seqname, gff_source, gff_feature, gff_start, gff_end, gff_attributes)
                values (:id, '1', 'test', :feature, 1, 2, :attributes)
                """)
            .setParameter("id", id)
            .setParameter("feature", feature)
            .setParameter("attributes", "ID=test" + id + ";Dbxref=GeneID:" + accession + ",ZFIN:test")
            .executeUpdate();
    }

    private void setAccession(Object[] link, String accession) {
        HibernateUtil.currentSession().createNativeMutationQuery(
                "update db_link set dblink_acc_num = :accession where dblink_zdb_id = :id")
            .setParameter("accession", accession)
            .setParameter("id", link[0])
            .executeUpdate();
    }
}
