package org.zfin.datatransfer.ncbi;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * ZFIN-10368: the legacy Vega links go on the delete list of the NCBI gene load instead of being deleted before the SQL.
 */
public class NcbiDeleteListTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static Map<String, String> links(String... idAndAccession) {
        Map<String, String> links = new LinkedHashMap<>();
        for (int i = 0; i < idAndAccession.length; i += 2) {
            links.put(idAndAccession[i], idAndAccession[i + 1]);
        }
        return links;
    }

    private List<String> lines(File file) throws Exception {
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
    }

    @Test
    public void appendsIdAndAccessionLinesAfterTheExistingOnes() throws Exception {
        File file = folder.newFile("toDelete.unl");
        Files.writeString(file.toPath(), "ZDB-DBLINK-1|NM_1\nZDB-DBLINK-2|NP_2\n");

        Map<String, String> appended = NcbiDeleteList.append(file, links("ZDB-DBLINK-3", "12345", "ZDB-DBLINK-4", "678"));

        assertEquals(2, appended.size());
        assertEquals(List.of("ZDB-DBLINK-1|NM_1", "ZDB-DBLINK-2|NP_2", "ZDB-DBLINK-3|12345", "ZDB-DBLINK-4|678"), lines(file));
    }

    @Test
    public void skipsIdsThatAreAlreadyOnTheList() throws Exception {
        File file = folder.newFile("toDelete.unl");
        Files.writeString(file.toPath(), "ZDB-DBLINK-1|NM_1\nZDB-DBLINK-3|12345\n");

        Map<String, String> appended = NcbiDeleteList.append(file, links("ZDB-DBLINK-3", "12345", "ZDB-DBLINK-4", "678"));

        assertEquals(links("ZDB-DBLINK-4", "678"), appended);
        assertEquals(List.of("ZDB-DBLINK-1|NM_1", "ZDB-DBLINK-3|12345", "ZDB-DBLINK-4|678"), lines(file));
    }

    @Test
    public void addsTheMissingNewlineBeforeAppending() throws Exception {
        File file = folder.newFile("toDelete.unl");
        Files.writeString(file.toPath(), "ZDB-DBLINK-1|NM_1");

        NcbiDeleteList.append(file, links("ZDB-DBLINK-2", "99"));

        assertEquals(List.of("ZDB-DBLINK-1|NM_1", "ZDB-DBLINK-2|99"), lines(file));
    }

    @Test
    public void createsTheFileWhenThereIsNone() throws Exception {
        File file = new File(folder.getRoot(), "toDelete.unl");
        assertTrue(!file.exists());

        NcbiDeleteList.append(file, links("ZDB-DBLINK-2", "99"));

        assertEquals(List.of("ZDB-DBLINK-2|99"), lines(file));
    }

    @Test
    public void leavesTheFileAloneWhenThereIsNothingNew() throws Exception {
        File file = folder.newFile("toDelete.unl");
        Files.writeString(file.toPath(), "ZDB-DBLINK-1|NM_1\n");

        assertTrue(NcbiDeleteList.append(file, links("ZDB-DBLINK-1", "NM_1")).isEmpty());
        assertTrue(NcbiDeleteList.append(file, links()).isEmpty());

        assertEquals("ZDB-DBLINK-1|NM_1\n", Files.readString(file.toPath()));
    }
}
