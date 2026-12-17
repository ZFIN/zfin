package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class EnsemblBaseUrlTest {

    private static final String SOURCE = EnsemblSpeciesManifest.BASE_URL + "GCA/052/040/795/2/ensembl/2026_09/geneset/cdna.fa.bgz";
    private static final String TAIL = "GCA/052/040/795/2/ensembl/2026_09/geneset/cdna.fa.bgz";

    @Test
    public void baseWithTrailingSlash() {
        assertEquals("file:///mirror/" + TAIL, EnsemblLoadTask.rewrite(SOURCE, "file:///mirror/"));
    }

    @Test
    public void baseWithoutTrailingSlash() {
        assertEquals("file:///mirror/" + TAIL, EnsemblLoadTask.rewrite(SOURCE, "file:///mirror"));
    }

    @Test
    public void httpBase() {
        assertEquals("http://ftp.ebi.ac.uk/pub/ensemblorganisms/" + TAIL,
                EnsemblLoadTask.rewrite(SOURCE, "http://ftp.ebi.ac.uk/pub/ensemblorganisms/"));
    }

    @Test
    public void blankBaseLeavesTheSourceAlone() {
        assertEquals(SOURCE, EnsemblLoadTask.rewrite(SOURCE, ""));
        assertEquals(SOURCE, EnsemblLoadTask.rewrite(SOURCE, null));
    }

    @Test
    public void sourceOutsideThePrefixFailsWhenABaseIsSet() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> EnsemblLoadTask.rewrite("https://example.org/x/cdna.fa.bgz", "file:///mirror/"));
        assertTrue(e.getMessage().contains("https://example.org/x/cdna.fa.bgz"));
    }

    @Test
    public void sourceOutsideThePrefixIsFineWithoutABase() {
        assertEquals("https://example.org/x/cdna.fa.bgz",
                EnsemblLoadTask.rewrite("https://example.org/x/cdna.fa.bgz", ""));
    }

    // the URLs the load itself resolves, for a release as species.json lists it

    private static EnsemblLoadTask task(String base) {
        return new EnsemblLoadTask(true, 10, EnsemblLoadTask.RunMode.EVERY_RUN, "", java.util.Map.of(), java.nio.file.Paths.get("."),
                java.nio.file.Paths.get("."), null, null, java.nio.file.Paths.get("."), base);
    }

    private static final EnsemblSpeciesManifest.Release RELEASE = new EnsemblSpeciesManifest.Release("2026_09",
            "GCA/052/040/795/2/ensembl/2026_09/geneset/cdna.fa.bgz", "GCA/052/040/795/2/ensembl/2026_09/geneset/xref.tsv.gz");

    @Test
    public void everyFileTheLoadFetchesComesFromTheBase() {
        EnsemblLoadTask task = task("file:///mirror");
        assertEquals("file:///mirror/species.json", task.fetchUrl("species.json"));
        assertEquals("file:///mirror/" + RELEASE.folder() + "md5sum.txt", task.fetchUrl(RELEASE.folder() + "md5sum.txt"));
        assertEquals("file:///mirror/" + RELEASE.cdnaPath(), task.fetchUrl(RELEASE.cdnaPath()));
        assertEquals("file:///mirror/" + RELEASE.xrefPath(), task.fetchUrl(RELEASE.xrefPath()));
    }

    @Test
    public void withoutABaseTheLoadFetchesFromEbi() {
        EnsemblLoadTask task = task("");
        assertEquals(EnsemblSpeciesManifest.SPECIES_URL, task.fetchUrl("species.json"));
        assertEquals(EnsemblSpeciesManifest.BASE_URL + RELEASE.cdnaPath(), task.fetchUrl(RELEASE.cdnaPath()));
    }
}
