package org.zfin.datatransfer.ensembl;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What happens to a new ENSDART whose ENSDARG has no gene to load under: it is held, or only counted. */
public class EnsemblTranscriptLoaderTest {

    @Test
    public void newEnsdartOnARejectedGeneIsHeld() {
        EnsemblTranscriptLoader.Held h = EnsemblTranscriptLoader.heldOutcome("ENSDARG1", Set.of("ZDB-GENE-1"));
        assertEquals("GENE_NOT_LOADED", h.outcome());
        assertEquals("ZDB-GENE-1", h.gene());
        assertTrue(h.row());
    }

    @Test
    public void newEnsdartThatNoGeneWasConsideredForIsOnlyCounted() {
        EnsemblTranscriptLoader.Held h = EnsemblTranscriptLoader.heldOutcome("ENSDARG1", Set.of());
        assertEquals("NO_GENE", h.outcome());
        assertFalse(h.row());
    }

    @Test
    public void ensdartHeldBecauseOfAManualLinkNamesTheLink() {
        EnsemblTranscriptLoader.Held h = EnsemblTranscriptLoader.heldOutcome("ENSDARG1", Set.of("ZDB-GENE-1"), "ZDB-GENE-1 by ZDB-GENE-2");
        assertEquals("BLOCKED_BY_MANUAL_LINK", h.outcome());
        assertTrue(h.detail().contains("ZDB-GENE-1 by ZDB-GENE-2"));
        assertTrue(h.detail().contains("needs curator review"));
        assertTrue(h.row());
    }
}
