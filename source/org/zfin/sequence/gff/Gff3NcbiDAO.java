package org.zfin.sequence.gff;

import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import lombok.extern.log4j.Log4j2;
import org.hibernate.Session;
import org.zfin.framework.dao.BaseSQLDAO;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.zfin.datatransfer.ncbi.NCBIDirectPort.FDCONT_NCBI_GENE_ID;

@Log4j2
public class Gff3NcbiDAO extends BaseSQLDAO<Gff3Ncbi> {

//    protected Session entityManager;

    public Gff3NcbiDAO(Session entityManager) {
        super(Gff3Ncbi.class);
        this.entityManager = entityManager;
    }

    public Gff3NcbiDAO() {
        super(Gff3Ncbi.class);
    }

    /**
     * Clear the GFF3 staging tables. The load only ever inserts, so without this each run left
     * another full copy of the file behind (~3.2M gff3_ncbi and ~25M gff3_ncbi_attribute rows per
     * run) and every consumer -- the feature histogram, the genome-location upsert, Gff3Writer --
     * silently read duplicated records.
     * <p>
     * Truncate rather than delete: at these row counts a DML delete and its foreign-key checks are
     * far slower, and both tables are pure staging for the file that is about to be re-read. Both
     * are named in one statement because gff3_ncbi_attribute has an FK to gff3_ncbi.
     */
    public void truncateStagingTables() {
        entityManager.createNativeQuery("truncate table gff3_ncbi, gff3_ncbi_attribute")
            .executeUpdate();
    }

    public List<Gff3Ncbi> findRecordsBySource(String chromosome, List<String> sourceName) {
        TypedQuery<Gff3Ncbi> query = entityManager.createQuery("""
            from Gff3Ncbi gff3
                        where gff3.source in :sourceName
                        AND gff3.chromosome = :chromosome
                        order by chromosome, start, end, gff3.id
            """, Gff3Ncbi.class);
        query.setParameter("sourceName", sourceName);
        query.setParameter("chromosome", chromosome);
        return query.getResultList();
    }

    public List<Gff3Ncbi> findRecordsByFeature(String featureName) {
        TypedQuery<Gff3Ncbi> query = entityManager.createQuery("""
            from Gff3Ncbi gff3
            join fetch gff3.attributePairs
                        where gff3.feature = :feature
            """, Gff3Ncbi.class);
        query.setParameter("feature", featureName);
        return query.getResultList();
    }

    /**
     * The ZFIN gene each NCBI gene or pseudogene record belongs to, keyed by gff_pk_id: the record's
     * GeneID resolved through db_link as it stands now. Records whose GeneID no gene holds are absent.
     * <p>
     * An accession held by more than one gene does not identify either of them, so its records are left
     * out and logged rather than given an arbitrary gene.
     * <p>
     * The GeneID is parsed from gff_attributes rather than read from the Dbxref row in
     * gff3_ncbi_attribute. The two agree, but that table has Dbxref rows for every mRNA, exon and CDS,
     * and joining through it is about ten times slower.
     * <p>
     * Call this once per run and look records up in the result; it scans gff3_ncbi.
     */
    public Map<Long, String> getGeneZdbIdsByRecordId() {
        List<Tuple> rows = entityManager.createNativeQuery("""
                select g.gff_pk_id      as record_id,
                       link.accession   as accession,
                       link.gene_zdb_id as gene_zdb_id,
                       link.gene_count  as gene_count
                from gff3_ncbi g
                join (select dblink_acc_num                      as accession,
                             min(dblink_linked_recid)            as gene_zdb_id,
                             count(distinct dblink_linked_recid) as gene_count
                      from db_link
                      where dblink_fdbcont_zdb_id = :fdbcont
                      group by dblink_acc_num) link
                  on link.accession = substring(g.gff_attributes from 'GeneID:([0-9]+)')
                where g.gff_feature in ('gene', 'pseudogene')
                """, Tuple.class)
            .setParameter("fdbcont", FDCONT_NCBI_GENE_ID)
            .getResultList();
        Map<Long, String> geneZdbIds = new HashMap<>();
        for (Tuple row : rows) {
            long recordId = ((Number) row.get("record_id")).longValue();
            if (((Number) row.get("gene_count")).longValue() > 1) {
                log.warn("NCBI GeneID {} is linked to more than one ZFIN gene; no gene assigned to GFF3 record {}",
                    row.get("accession"), recordId);
                continue;
            }
            geneZdbIds.put(recordId, (String) row.get("gene_zdb_id"));
        }
        return geneZdbIds;
    }

    public Map<String, Integer> getFeatureTypeHistogram() {
        TypedQuery<Tuple> query = entityManager.createQuery("""
            select gff3.feature, count(gff3)  from Gff3Ncbi gff3
            group by gff3.feature
            """, Tuple.class);
        List<Tuple> tuples = query.getResultList();
        return tuples.stream()
            .collect(Collectors.toMap(
                tuple -> tuple.get(0, String.class),
                tuple -> tuple.get(1, Long.class).intValue()));
    }
}
