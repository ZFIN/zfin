package org.zfin.datatransfer.panther;

import org.junit.Test;
import org.zfin.datatransfer.panther.PantherInputCheck.RefusedInputException;

import java.io.IOException;
import java.io.StringReader;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PantherInputCheckTest {

    private static String line(int n) {
        return "DANRE|ZFIN=ZDB-GENE-090624-" + n + "|UniProtKB=A\t\tPTHR1" + n + ":SF1\tNAME\n";
    }

    private static void refused(String text, String expectedPart) throws IOException {
        try {
            PantherInputCheck.check(PantherFile.parse(new StringReader(text)));
            fail("expected the file to be refused");
        } catch (RefusedInputException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(expectedPart));
        }
    }

    @Test
    public void emptyFileIsRefused() throws IOException {
        refused("", "empty");
        refused("\n\n", "empty");
    }

    @Test
    public void fileWithNoZfinGeneIsRefused() throws IOException {
        refused("DANRE|Ensembl=ENSDARG1|UniProtKB=Q\t\tPTHR1:SF1\tX\n", "none for a ZFIN gene");
    }

    @Test
    public void fileCutOffInTheMiddleOfALineIsRefused() throws IOException {
        refused(line(1) + line(2) + "DANRE|ZFIN=ZDB-GENE-0906", "middle of a line");
    }

    @Test
    public void fileWithManyUnreadableLinesIsRefused() throws IOException {
        StringBuilder text = new StringBuilder(line(1));
        for (int i = 0; i < 5; i++) {
            text.append("DANRE|ZFIN=ZDB-GENE-090608-").append(i).append("|U\n");
        }
        refused(text.toString(), "cannot be read");
    }

    @Test
    public void aFewUnreadableLinesAmongManyAreTolerated() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= 200; i++) {
            text.append(line(i));
        }
        text.append("DANRE|ZFIN=ZDB-GENE-090608-1|U\n");
        PantherInputCheck.check(PantherFile.parse(new StringReader(text.toString())));
    }

    @Test
    public void goodFilePasses() throws IOException {
        PantherInputCheck.check(PantherFile.parse(new StringReader(line(1) + line(2))));
    }
}
