package org.zfin.sequence.gff;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NcbiGeneIdResolverTest {

    private static SortedSet<String> genes(String... ids) {
        return new TreeSet<>(List.of(ids));
    }

    @Test
    public void parsesGeneIdWhereverDbxrefSits() {
        assertEquals("192301", NcbiGeneIdResolver.parseGeneId("Dbxref=GeneID:192301,ZFIN:ZDB-GENE-020419-25;Name=rpl24"));
        assertEquals("386640", NcbiGeneIdResolver.parseGeneId("Name=cep97;Dbxref=GeneID:386640;gbkey=Gene"));
        assertEquals("30754", NcbiGeneIdResolver.parseGeneId("ID=gene-a;Dbxref=ZFIN:ZDB-GENE-000112-47,GeneID:30754"));
    }

    @Test
    public void ignoresGeneIdOutsideDbxref() {
        assertNull(NcbiGeneIdResolver.parseGeneId("description=similar to GeneID:1;Name=a"));
        assertNull(NcbiGeneIdResolver.parseGeneId("Dbxref=ZFIN:ZDB-GENE-000112-47;Note=GeneID:1"));
        assertNull(NcbiGeneIdResolver.parseGeneId(""));
        assertNull(NcbiGeneIdResolver.parseGeneId(null));
    }

    @Test
    public void resolvesEachRecordThroughItsAccession() {
        NcbiGeneIdResolver.Resolution resolution = NcbiGeneIdResolver.resolve(
            Map.of(1L, "Dbxref=GeneID:11", 2L, "Dbxref=GeneID:22", 3L, "Name=no-dbxref", 4L, "Dbxref=GeneID:11"),
            Map.of("11", genes("ZDB-GENE-1")));
        assertEquals(Map.of(1L, "ZDB-GENE-1", 4L, "ZDB-GENE-1"), resolution.geneByRecordId());
        assertTrue(resolution.ambiguous().isEmpty());
    }

    @Test
    public void accessionLinkedToTwoGenesResolvesToNeitherAndIsReported() {
        NcbiGeneIdResolver.Resolution resolution = NcbiGeneIdResolver.resolve(
            Map.of(1L, "Dbxref=GeneID:11", 2L, "Dbxref=GeneID:22"),
            Map.of("11", genes("ZDB-GENE-2", "ZDB-GENE-1"), "22", genes("ZDB-GENE-3"),
                "33", genes("ZDB-GENE-4", "ZDB-GENE-5")));
        assertEquals(Map.of(2L, "ZDB-GENE-3"), resolution.geneByRecordId());
        // only accessions that are on a record are reported
        assertEquals(Map.of("11", genes("ZDB-GENE-1", "ZDB-GENE-2")), resolution.ambiguous());
    }
}
