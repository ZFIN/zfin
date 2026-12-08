package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class EnsemblBaseUrlTest {

    private static final String SOURCE = LoadEnsemblTranscriptsTask.EBI_BASE + "GCA/052/040/795/2/ensembl/2026_09/geneset/cdna.fa.bgz";
    private static final String TAIL = "GCA/052/040/795/2/ensembl/2026_09/geneset/cdna.fa.bgz";

    @Test
    public void baseWithTrailingSlash() {
        assertEquals("file:///mirror/" + TAIL, LoadEnsemblTranscriptsTask.rewrite(SOURCE, "file:///mirror/"));
    }

    @Test
    public void baseWithoutTrailingSlash() {
        assertEquals("file:///mirror/" + TAIL, LoadEnsemblTranscriptsTask.rewrite(SOURCE, "file:///mirror"));
    }

    @Test
    public void httpBase() {
        assertEquals("http://ftp.ebi.ac.uk/pub/ensemblorganisms/" + TAIL,
                LoadEnsemblTranscriptsTask.rewrite(SOURCE, "http://ftp.ebi.ac.uk/pub/ensemblorganisms/"));
    }

    @Test
    public void blankBaseLeavesTheSourceAlone() {
        assertEquals(SOURCE, LoadEnsemblTranscriptsTask.rewrite(SOURCE, ""));
        assertEquals(SOURCE, LoadEnsemblTranscriptsTask.rewrite(SOURCE, null));
    }

    @Test
    public void sourceOutsideThePrefixFailsWhenABaseIsSet() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> LoadEnsemblTranscriptsTask.rewrite("https://example.org/x/cdna.fa.bgz", "file:///mirror/"));
        assertTrue(e.getMessage().contains("https://example.org/x/cdna.fa.bgz"));
    }

    @Test
    public void sourceOutsideThePrefixIsFineWithoutABase() {
        assertEquals("https://example.org/x/cdna.fa.bgz",
                LoadEnsemblTranscriptsTask.rewrite("https://example.org/x/cdna.fa.bgz", ""));
    }
}
