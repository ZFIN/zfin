package org.zfin.mapping;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * ZFIN-9812: the UCSC link goes to UCSC's GRCz12tu assembly hub by position. The values are ppardb's
 * (ZDB-GENE-000112-47) GRCz12tu NCBI location and its RefSeq / Ensembl accessions.
 */
public class GenomeLocationUrlTest {

    @Test
    public void ucscLinksToTheGrcz12tuHubByPosition() {
        GenomeLocation location = location(GenomeLocation.Source.UCSC, "8", 25598019, 25619695, "30754");
        assertEquals("https://genome.ucsc.edu/cgi-bin/hgTracks?db=GCF_049306965.1&position=chr8:25598019-25619695",
            location.getUrl());
    }

    @Test
    public void theMitochondrionIsChrMAtUcsc() {
        // TALEN1-mt-co3 (ZDB-TALEN-240822-1) on GRCz12tu MT; the hub names NC_002333.2 chrM, not chrMT
        GenomeLocation location = location(GenomeLocation.Source.UCSC, "MT", 10190, 10207, null);
        assertEquals("https://genome.ucsc.edu/cgi-bin/hgTracks?db=GCF_049306965.1&position=chrM:10190-10207",
            location.getUrl());
    }

    @Test
    public void ucscWithoutAPositionHasNoLink() {
        // the GRCz11 rows written before ZFIN-9812 carried only a RefSeq accession
        assertNull(location(GenomeLocation.Source.UCSC, "8", null, null, "NM_131468").getUrl());
    }

    @Test
    public void otherSourcesStillLinkByAccession() {
        GenomeLocation location = location(GenomeLocation.Source.ENSEMBL, "8", 23703464, 23724276, "ENSDARG00000009473");
        assertEquals("http://www.ensembl.org/Danio_rerio/Location/View?db=core;g=ENSDARG00000009473", location.getUrl());
    }

    private static GenomeLocation location(GenomeLocation.Source source, String chromosome, Integer start, Integer end, String accession) {
        GenomeLocation location = new GenomeLocation();
        location.setSource(source);
        location.setChromosome(chromosome);
        location.setStart(start);
        location.setEnd(end);
        location.setAccessionNumber(accession);
        return location;
    }
}
