package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;

/** An empty or truncated xref file is refused; the conflict check it feeds would otherwise silently be off. */
public class EnsemblXrefGuardTest {

    @Test
    public void anXrefWithNoZfinRowsIsRefusedWhateverTheHistory() {
        assertThrows(IllegalStateException.class, () -> EnsemblXrefGuard.check("GRCz13ab", 0, null));
        assertThrows(IllegalStateException.class, () -> EnsemblXrefGuard.check("GRCz13ab", 0, 20000));
    }

    @Test
    public void anXrefUnderHalfThePreviousCountIsRefused() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> EnsemblXrefGuard.check("GRCz13ab", 9999, 20000));
        assertTrue(e.getMessage(), e.getMessage().contains("truncated"));
    }

    @Test
    public void halfAndAboveAndNoHistoryPass() {
        EnsemblXrefGuard.check("GRCz13ab", 10000, 20000);
        EnsemblXrefGuard.check("GRCz13ab", 25000, 20000);
        EnsemblXrefGuard.check("GRCz13ab", 1, null);   // rows from before the count was kept
    }

    @Test
    public void theCountSurvivesTheNotesRoundTrip() {
        assertEquals(Integer.valueOf(20312), EnsemblXrefGuard.parseCount(EnsemblXrefGuard.notes("z13ab", 20312) + ", processed"));
        assertNull(EnsemblXrefGuard.parseCount("z13ab xref, processed"));
        assertNull(EnsemblXrefGuard.parseCount(null));
    }

    @Test
    public void anEmptyGzippedXrefReadsAsNoZfinGenes() throws IOException {
        Path f = Files.createTempFile("xref", ".tsv.gz");
        try {
            try (GZIPOutputStream out = new GZIPOutputStream(Files.newOutputStream(f))) {
                out.write(new byte[0]);
            }
            assertEquals(0, EnsemblXrefFile.read(f).ensdargCount());
        } finally {
            Files.delete(f);
        }
    }
}
