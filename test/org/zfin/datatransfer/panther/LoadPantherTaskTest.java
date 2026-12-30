package org.zfin.datatransfer.panther;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class LoadPantherTaskTest {

    @Test
    public void urlIsBuiltFromTheRelease() {
        assertEquals("https://data.pantherdb.org/ftp/sequence_classifications/12.0/PANTHER_Sequence_Classification_files/PTHR12.0_zebrafish",
                LoadPantherTask.urlFor("12.0"));
        assertEquals("https://data.pantherdb.org/ftp/sequence_classifications/19.0/PANTHER_Sequence_Classification_files/PTHR19.0_zebrafish",
                LoadPantherTask.urlFor("19.0"));
    }

    @Test
    public void releaseIsReadFromAUrlOrAFileName() {
        assertEquals("12.0", LoadPantherTask.releaseOf(LoadPantherTask.urlFor("12.0")));
        assertEquals("14.1", LoadPantherTask.releaseOf("PTHR14.1_zebrafish"));
        assertNull(LoadPantherTask.releaseOf("my-file.txt"));
    }

    @Test
    public void maxRemovalsDefaultsToTenPercent() {
        assertEquals(10.0, LoadPantherTask.parseMaxRemovals(""), 0);
        assertEquals(2.5, LoadPantherTask.parseMaxRemovals("2.5"), 0);
        assertEquals(0.0, LoadPantherTask.parseMaxRemovals("0"), 0);
        assertEquals(100.0, LoadPantherTask.parseMaxRemovals("100"), 0);
    }

    @Test
    public void md5IsOfTheFileBytes() throws IOException {
        Path file = Files.createTempFile("panther", ".txt");
        try {
            Files.writeString(file, "abc");
            assertEquals("900150983cd24fb0d6963f7d28e17f72", LoadPantherTask.md5(file));
        } finally {
            Files.delete(file);
        }
    }
}
