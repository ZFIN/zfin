package org.zfin.sequence.gff;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import lombok.extern.log4j.Log4j2;
import org.hibernate.Session;
import org.zfin.datatransfer.ncbi.NCBIDirectPort;
import org.zfin.framework.HibernateUtil;
import org.zfin.framework.dao.BaseSQLDAO;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;

@Log4j2
public class Gff3NcbiAttributesDAO extends BaseSQLDAO<Gff3NcbiAttributePair> {

    public EntityManager entityManager = HibernateUtil.currentSession();

    public Gff3NcbiAttributesDAO(Session entityManager) {
        super(Gff3NcbiAttributePair.class);
        this.entityManager = entityManager;
    }

    public Gff3NcbiAttributesDAO() {
        super(Gff3NcbiAttributePair.class);
    }

    /**
     * The ZFIN gene of each gene and pseudogene record, resolved from db_link as it is now.
     * Child features (mRNA, exon, CDS, ...) carry the same GeneID and are deliberately left out.
     * Records whose accession is linked to no gene, or to several, are absent from the map.
     *
     * @return gff3_ncbi primary key to gene ZDB ID
     */
    public Map<Long, String> getGeneZdbIdsByRecordId() {
        List<Tuple> records = HibernateUtil.currentSession().createNativeQuery("""
            select gff_pk_id, gff_attributes
              from gff3_ncbi
             where gff_feature in ('gene', 'pseudogene')
            """, Tuple.class).list();
        Map<Long, String> attributesByRecordId = new HashMap<>();
        records.forEach(tuple -> attributesByRecordId.put(
            ((Number) tuple.get(0)).longValue(), (String) tuple.get(1)));

        List<Tuple> links = HibernateUtil.currentSession().createNativeQuery("""
                select d.dblink_acc_num, d.dblink_linked_recid
                  from db_link d
                  join marker m on m.mrkr_zdb_id = d.dblink_linked_recid
                 where d.dblink_fdbcont_zdb_id = :fdbcont
                """, Tuple.class)
            .setParameter("fdbcont", NCBIDirectPort.FDCONT_NCBI_GENE_ID)
            .list();
        Map<String, SortedSet<String>> genesByAccession = new HashMap<>();
        links.forEach(tuple -> genesByAccession
            .computeIfAbsent((String) tuple.get(0), accession -> new TreeSet<>())
            .add((String) tuple.get(1)));

        NcbiGeneIdResolver.Resolution resolution = NcbiGeneIdResolver.resolve(attributesByRecordId, genesByAccession);
        resolution.ambiguous().forEach((accession, genes) ->
            log.warn("NCBI Gene ID {} is linked to more than one gene ({}); leaving its GFF3 records without a gene",
                accession, String.join(", ", genes)));
        return resolution.geneByRecordId();
    }
}
