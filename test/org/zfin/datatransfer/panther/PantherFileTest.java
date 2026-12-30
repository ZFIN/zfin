package org.zfin.datatransfer.panther;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PantherFileTest {

    private static final String SYNGR1 =
            "DANRE|ZFIN=ZDB-GENE-090624-2|UniProtKB=A0A0R4IVM2\t\tPTHR10838:SF7\tSYNAPTOGYRIN\tSYNAPTOGYRIN-1\t\t\tcytoplasm#GO:0005737\t\n";
    private static final String PCSK2 =
            "DANRE|ZFIN=ZDB-GENE-090608-1|UniProtKB=F1QWV9\t\tPTHR42884:SF13\tFAMILY NOT NAMED\tNEUROENDOCRINE CONVERTASE 2\t\t\t\t\n";

    private static PantherFile.Parsed parse(String text) throws IOException {
        return PantherFile.parse(new StringReader(text));
    }

    /** The Groovy script took the first line for a header and dropped it; the first line is a gene like any other. */
    @Test
    public void firstLineIsALine() throws IOException {
        PantherFile.Parsed parsed = parse(SYNGR1 + PCSK2);
        assertEquals(2, parsed.entries().size());
        assertTrue(parsed.entries().contains(new PantherFile.Entry("ZDB-GENE-090624-2", "PTHR10838")));
        assertTrue(parsed.entries().contains(new PantherFile.Entry("ZDB-GENE-090608-1", "PTHR42884")));
        assertEquals(2, parsed.lines());
        assertTrue(parsed.rejected().isEmpty());
        assertTrue(parsed.endsWithNewline());
    }

    @Test
    public void familyIsTheIdBeforeTheSubfamilyColon() throws IOException {
        assertEquals("PTHR10838", parse(SYNGR1).entries().iterator().next().pantherId());
    }

    @Test
    public void linesKeyedOnOtherDatabasesAreCountedNotRejected() throws IOException {
        String ensembl = "DANRE|Ensembl=ENSDARG00000000001|UniProtKB=Q1\t\tPTHR12345:SF1\tNAME\n";
        String gene = "DANRE|Gene=ascc3|UniProtKB=Q2\t\tPTHR12346:SF1\tNAME\n";
        PantherFile.Parsed parsed = parse(SYNGR1 + ensembl + gene);
        assertEquals(1, parsed.entries().size());
        assertEquals(2, parsed.notZfin());
        assertTrue(parsed.rejected().isEmpty());
        assertEquals(3, parsed.lines());
    }

    /** The file also has pseudogenes (ZDB-GENEP-...); they are not rejected, the database says they are not genes. */
    @Test
    public void otherMarkerIdsAreReadAndLeftToTheDatabase() throws IOException {
        String pseudogene = "DANRE|ZFIN=ZDB-GENEP-060503-8|UniProtKB=A0A0R4IDC0\t\tPTHR24106:SF151\tX\n";
        PantherFile.Parsed parsed = parse(pseudogene);
        assertTrue(parsed.rejected().isEmpty());
        assertTrue(parsed.entries().contains(new PantherFile.Entry("ZDB-GENEP-060503-8", "PTHR24106")));
    }

    @Test
    public void repeatedPairIsCountedOnce() throws IOException {
        PantherFile.Parsed parsed = parse(SYNGR1 + SYNGR1);
        assertEquals(1, parsed.entries().size());
        assertEquals(1, parsed.duplicates());
    }

    @Test
    public void geneWithTwoFamiliesGivesTwoPairs() throws IOException {
        String other = SYNGR1.replace("PTHR10838:SF7", "PTHR99999:SF1");
        assertEquals(2, parse(SYNGR1 + other).entries().size());
    }

    @Test
    public void unreadableZfinLinesAreRejectedWithTheirLineNumber() throws IOException {
        String noFamily = "DANRE|ZFIN=ZDB-GENE-090608-9|UniProtKB=F1QWV9\n";
        String badFamily = "DANRE|ZFIN=ZDB-GENE-090608-8|UniProtKB=F1QWV9\t\tnot-a-family\tX\n";
        String badGene = "DANRE|ZFIN=ZDB-GENE-bad|UniProtKB=F1QWV9\t\tPTHR1:SF1\tX\n";
        String tooShort = "DANRE|ZFIN=ZDB-GENE-090608-6\n";
        PantherFile.Parsed parsed = parse(SYNGR1 + noFamily + badFamily + badGene + tooShort);
        assertEquals(1, parsed.entries().size());
        assertEquals(4, parsed.rejected().size());
        assertEquals(2, parsed.rejected().get(0).lineNumber());
        assertEquals(5, parsed.rejected().get(3).lineNumber());
    }

    @Test
    public void lastLineWithoutNewlineIsFlagged() throws IOException {
        PantherFile.Parsed parsed = parse(SYNGR1 + PCSK2.substring(0, 40));
        assertFalse(parsed.endsWithNewline());
    }

    @Test
    public void blankLinesAndCarriageReturnsAreIgnored() throws IOException {
        PantherFile.Parsed parsed = parse(SYNGR1.replace("\n", "\r\n") + "\n\n" + PCSK2.replace("\n", "\r\n"));
        assertEquals(2, parsed.entries().size());
        assertEquals(2, parsed.lines());
        assertTrue(parsed.rejected().isEmpty());
    }

    @Test
    public void emptyFileHasNoLines() throws IOException {
        PantherFile.Parsed parsed = parse("");
        assertEquals(0, parsed.lines());
        assertTrue(parsed.entries().isEmpty());
    }
}
