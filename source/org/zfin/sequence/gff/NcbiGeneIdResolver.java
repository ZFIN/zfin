package org.zfin.sequence.gff;

import java.util.HashMap;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves GFF3 records to ZFIN genes through the NCBI Gene ID in their Dbxref attribute.
 * No database access: the caller supplies the records and the current links.
 */
public final class NcbiGeneIdResolver {

    private static final Pattern DBXREF = Pattern.compile("(?:^|;)Dbxref=([^;]*)");
    private static final Pattern GENE_ID = Pattern.compile("(?:^|,)GeneID:([0-9]+)");

    private NcbiGeneIdResolver() {
    }

    /**
     * @param geneByRecordId  record id to the ZDB ID of the one gene holding its accession
     * @param ambiguous       accessions found on a record but linked to several genes, with those genes
     */
    public record Resolution(Map<Long, String> geneByRecordId, Map<String, SortedSet<String>> ambiguous) {
    }

    /**
     * @param gffAttributes the attribute column of a GFF3 record
     * @return the NCBI Gene ID in its Dbxref attribute, or null if there is none
     */
    public static String parseGeneId(String gffAttributes) {
        if (gffAttributes == null) {
            return null;
        }
        Matcher dbxref = DBXREF.matcher(gffAttributes);
        if (!dbxref.find()) {
            return null;
        }
        Matcher geneId = GENE_ID.matcher(dbxref.group(1));
        return geneId.find() ? geneId.group(1) : null;
    }

    /**
     * An accession linked to more than one gene resolves to none of them: picking one would be arbitrary.
     *
     * @param attributesByRecordId record id to its GFF3 attribute column
     * @param genesByAccession     NCBI Gene ID to the ZDB IDs of the genes linked to it
     */
    public static Resolution resolve(Map<Long, String> attributesByRecordId,
                                     Map<String, SortedSet<String>> genesByAccession) {
        Map<Long, String> geneByRecordId = new HashMap<>();
        Map<String, SortedSet<String>> ambiguous = new TreeMap<>();
        attributesByRecordId.forEach((recordId, attributes) -> {
            String accession = parseGeneId(attributes);
            SortedSet<String> genes = accession == null ? null : genesByAccession.get(accession);
            if (genes == null || genes.isEmpty()) {
                return;
            }
            if (genes.size() > 1) {
                ambiguous.put(accession, genes);
            } else {
                geneByRecordId.put(recordId, genes.first());
            }
        });
        return new Resolution(geneByRecordId, ambiguous);
    }
}
