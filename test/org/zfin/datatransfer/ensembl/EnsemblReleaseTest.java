package org.zfin.datatransfer.ensembl;

import org.junit.Test;
import org.zfin.datatransfer.ensembl.EnsemblReleaseCheck.Status;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.Assert.*;

/** species.json reading, the release check (step 0) and the UniProt conflict definitions. No database, no network. */
public class EnsemblReleaseTest {

    private static String release(String gca, String release) {
        String folder = gca.replace("GCA_", "GCA/").replaceAll("(\\d{3})(\\d{3})(\\d{3})\\.(\\d+)", "$1/$2/$3/$4") + "/ensembl/" + release + "/geneset/";
        return "\"" + release + "\": {\"release\": \"" + release + "\", \"paths\": {\"genebuild\": {\"files\": {\"annotations\": {"
                + "\"cdna.fa.bgz\": \"" + folder + "cdna.fa.bgz\", \"xref.tsv.gz\": \"" + folder + "xref.tsv.gz\"}}}}}";
    }

    private static String assembly(String gca, String name, String... releases) {
        return "\"" + gca + "\": {\"name\": \"" + name + "\", \"genebuild_providers\": {\"ensembl\": {" + String.join(",", releases) + "}}}";
    }

    /** Danio_rerio first (as in the real file), then a species that must never be read. */
    private static EnsemblSpeciesManifest manifest() throws IOException {
        String json = "{\"species\": {\"Danio_rerio\": {\"taxid\": 7955, \"assemblies\": {"
                + assembly("GCA_000002035.4", "GRCz11", release("GCA_000002035.4", "2018_04")) + ","
                + assembly("GCA_049306965.1", "GRCz12tu", release("GCA_049306965.1", "2025_12")) + ","
                + assembly("GCA_052040795.1", "GRCz12ab", release("GCA_052040795.1", "2025_12"), release("GCA_052040795.1", "2026_09")) + ","
                + assembly("GCA_052040795.2", "GRCz13ab", release("GCA_052040795.2", "2026_09")) + ","
                + assembly("GCA_099999999.1", "GRCz14", release("GCA_099999999.1", "2026_09"))
                + "}}, \"Gadus_morhua\": {\"assemblies\": {THIS IS NOT JSON}}}}";
        return EnsemblSpeciesManifest.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void manifestListsAssembliesAndNewestReleaseAndStopsAfterDanioRerio() throws IOException {
        EnsemblSpeciesManifest m = manifest();
        assertEquals(5, m.assemblies().size());
        EnsemblSpeciesManifest.Release newest = m.assemblies().get("GCA_052040795.1").newest();
        assertEquals("2026_09", newest.release());
        assertEquals("GCA/052/040/795/1/ensembl/2026_09/geneset/", newest.folder());
        assertTrue(newest.xrefPath().endsWith("xref.tsv.gz"));
    }

    @Test
    public void genbankAccessionFromGcfIdentifier() {
        assertEquals("GCA_049306965.1", EnsemblReleaseCheck.genbankAccession("GCF_049306965.1_GRCz12tu"));
        assertNull(EnsemblReleaseCheck.genbankAccession(null));
        assertNull(EnsemblReleaseCheck.genbankAccession("something else"));
    }

    @Test
    public void releaseCheckFindsNewUnchangedMissingAndUntracked() throws IOException {
        Map<String, String> tracked = new TreeMap<>();
        tracked.put("GRCz12tu", "GCF_049306965.1_GRCz12tu");
        tracked.put("GRCz12ab", "GCF_052040795.1_GRCz12ab");
        tracked.put("GRCz13ab", "GCF_052040795.2_GRCz13ab");
        tracked.put("GRCz99", "GCF_011111111.1_GRCz99");
        Map<String, String> last = Map.of("GRCz12tu", "2025_12", "GRCz12ab", "2025_12");
        EnsemblReleaseCheck.Result r = EnsemblReleaseCheck.check(manifest(), tracked, last);
        Map<String, Status> status = new TreeMap<>();
        r.checks().forEach(c -> status.put(c.assembly(), c.status()));
        assertEquals(Status.UNCHANGED, status.get("GRCz12tu"));
        assertEquals("a newer release than the last processed", Status.NEW_RELEASE, status.get("GRCz12ab"));
        assertEquals("never processed", Status.NEW_RELEASE, status.get("GRCz13ab"));
        assertEquals(Status.NOT_IN_MANIFEST, status.get("GRCz99"));
        assertTrue(r.anyNewRelease());
        assertEquals("GRCz11 is ignored, GRCz14 is reported as untracked", List.of("GRCz14 (GCA_099999999.1)"), r.untracked());
    }

    @Test
    public void aNewestReleaseOlderThanTheLastProcessedIsRefusedNotUnchanged() throws IOException {
        Map<String, String> tracked = Map.of("GRCz12ab", "GCF_052040795.1_GRCz12ab");
        EnsemblReleaseCheck.Result r = EnsemblReleaseCheck.check(manifest(), tracked, Map.of("GRCz12ab", "2099_01"));
        assertEquals(Status.OLDER_THAN_PROCESSED, r.checks().get(0).status());
        assertFalse(r.anyNewRelease());
    }

    // ------------------------------------------------------- UniProt definitions

    @Test
    public void aReleaseWithoutGenebuildIsSkippedNotFatal() throws IOException {
        // review 4928524532: a release whose paths have no genebuild section used to throw IndexOutOfBoundsException
        String bare = "\"2026_12\": {\"release\": \"2026_12\", \"paths\": {\"other\": {\"x\": 1}}}";
        String json = "{\"species\": {\"Danio_rerio\": {\"taxid\": 7955, \"assemblies\": {"
                + assembly("GCA_052040795.1", "GRCz12ab", release("GCA_052040795.1", "2025_12"), bare) + ","
                + assembly("GCA_052040795.2", "GRCz13ab", bare)
                + "}}}}";
        EnsemblSpeciesManifest m = EnsemblSpeciesManifest.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        assertEquals("2025_12", m.assemblies().get("GCA_052040795.1").newest().release());   // falls back to the older complete release
        assertNull(m.assemblies().get("GCA_052040795.2").newest());                           // none: the load reports it as not in the manifest
    }
}
