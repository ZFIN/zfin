package org.zfin.datatransfer.ncbi;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The NCBI gene load's delete list, {@code toDelete.unl}: one {@code dblink_zdb_id|accession} line per db_link that
 * loadNCBIgeneAccs.sql may delete. The SQL no longer deletes what the load list still contains (ZFIN-10368), so
 * adding a link to this list means "replace it by what the run found", not "delete it".
 */
final class NcbiDeleteList {

    private NcbiDeleteList() {
    }

    /**
     * Append the given links to the delete list, skipping ids it already has.
     *
     * @param accessionByDblinkId db_link zdb id -> accession
     * @return the links actually appended, in the order given
     */
    static Map<String, String> append(File toDeleteFile, Map<String, String> accessionByDblinkId) throws IOException {
        Map<String, String> already = new LinkedHashMap<>();
        boolean endsWithNewline = true;
        if (toDeleteFile.exists()) {
            String content = Files.readString(toDeleteFile.toPath(), StandardCharsets.UTF_8);
            endsWithNewline = content.isEmpty() || content.endsWith("\n");
            for (String line : content.split("\n")) {
                if (!line.isBlank()) {
                    already.put(line.trim().split("\\|", -1)[0], line);
                }
            }
        }
        Map<String, String> appended = accessionByDblinkId.entrySet().stream()
                .filter(e -> !already.containsKey(e.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
        if (appended.isEmpty()) {
            return appended;
        }
        StringBuilder text = new StringBuilder(endsWithNewline ? "" : "\n");
        appended.forEach((id, accession) -> text.append(id).append('|').append(accession).append('\n'));
        Files.writeString(toDeleteFile.toPath(), text.toString(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return appended;
    }
}
