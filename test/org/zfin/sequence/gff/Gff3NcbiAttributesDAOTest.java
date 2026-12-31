package org.zfin.sequence.gff;

import org.junit.Test;
import org.zfin.AbstractDatabaseTest;
import org.zfin.framework.HibernateUtil;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Checks the queries behind the read-time gene resolution. Planted rows are rolled back by
 * {@link AbstractDatabaseTest}. Uses ZDB-GENE-000112-47 (NCBI Gene ID 30754) as a linked gene.
 */
public class Gff3NcbiAttributesDAOTest extends AbstractDatabaseTest {

    private static final String GENE = "ZDB-GENE-000112-47";
    private static final String ACCESSION = "30754";
    private static final String NCBI_GENE = "ZDB-FDBCONT-040412-1";

    private void execute(String sql) {
        HibernateUtil.currentSession().createNativeMutationQuery(sql).executeUpdate();
    }

    private void plantRecord(long id, String feature, String accession) {
        execute("insert into gff3_ncbi (gff_pk_id, gff_seqname, gff_feature, gff_attributes) values (" +
                id + ", '1', '" + feature + "', 'ID=test;Dbxref=GeneID:" + accession + "')");
    }

    private Map<Long, String> resolve() {
        return new Gff3NcbiAttributesDAO().getGeneZdbIdsByRecordId();
    }

    private String anotherGeneWithAnAccession() {
        return HibernateUtil.currentSession().createNativeQuery(
                "select min(dblink_linked_recid) from db_link where dblink_fdbcont_zdb_id = '" + NCBI_GENE +
                "' and dblink_linked_recid like 'ZDB-GENE-%' and dblink_linked_recid <> '" + GENE + "'", String.class)
            .getSingleResult();
    }

    @Test
    public void resolvesGeneAndPseudogeneRecordsOnly() {
        plantRecord(-1, "gene", ACCESSION);
        plantRecord(-2, "pseudogene", ACCESSION);
        plantRecord(-3, "exon", ACCESSION);
        plantRecord(-4, "gene", "999999999999");

        Map<Long, String> genes = resolve();

        assertEquals(GENE, genes.get(-1L));
        assertEquals(GENE, genes.get(-2L));
        assertFalse(genes.containsKey(-3L));
        assertFalse(genes.containsKey(-4L));
    }

    @Test
    public void followsTheLinkWhenItMoves() {
        plantRecord(-1, "gene", ACCESSION);
        String other = anotherGeneWithAnAccession();
        execute("update db_link set dblink_linked_recid = '" + other + "' where dblink_acc_num = '" + ACCESSION +
                "' and dblink_fdbcont_zdb_id = '" + NCBI_GENE + "'");

        assertEquals(other, resolve().get(-1L));
    }

    @Test
    public void leavesOutAnAccessionLinkedToTwoGenes() {
        plantRecord(-1, "gene", ACCESSION);
        execute("update db_link set dblink_acc_num = '" + ACCESSION + "' where dblink_linked_recid = '" +
                anotherGeneWithAnAccession() + "' and dblink_fdbcont_zdb_id = '" + NCBI_GENE + "'");

        assertFalse(resolve().containsKey(-1L));
    }
}
