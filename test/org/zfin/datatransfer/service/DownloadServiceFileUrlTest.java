package org.zfin.datatransfer.service;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;

/** downloadFileIfChanged copies from a file: URL, which is how ENSEMBL_BASE_URL points at a mirror. */
public class DownloadServiceFileUrlTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void copiesFromAFileUrlEveryTime() throws Exception {
        File remote = folder.newFile("remote.bin");
        byte[] first = {1, 2, 3, 4, 5};
        Files.write(remote.toPath(), first);
        File local = new File(folder.getRoot(), "local.bin");
        DownloadService service = new DownloadService();

        service.downloadFileIfChanged(local, remote.toURI().toURL());
        assertArrayEquals(first, Files.readAllBytes(local.toPath()));

        // no HEAD to compare against, so a changed file is copied again
        byte[] second = {9, 8, 7};
        Files.write(remote.toPath(), second);
        service.downloadFileIfChanged(local, remote.toURI().toURL());
        assertArrayEquals(second, Files.readAllBytes(local.toPath()));
    }
}
