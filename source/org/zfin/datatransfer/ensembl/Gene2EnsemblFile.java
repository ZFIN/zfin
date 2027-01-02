package org.zfin.datatransfer.ensembl;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

/**
 * Reads NCBI's {@code gene2ensembl} (plain or gzipped): tab separated, header line starting with {@code #tax_id},
 * columns {@code tax_id}, {@code GeneID}, {@code Ensembl_gene_identifier}. Only the given taxon is kept, a
 * {@code -} identifier is skipped, and the version suffix is dropped ({@code ENSDARG00000000001.2} to
 * {@code ENSDARG00000000001}).
 */
public class Gene2EnsemblFile {

    public static final String ZEBRAFISH_TAXON = "7955";

    private Gene2EnsemblFile() {
    }

    public static NcbiEnsemblEvidence read(Path file, String taxon) throws IOException {
        Map<String, Set<String>> byGene = new TreeMap<>();
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file))) {
            raw.mark(2);
            boolean gzipped = raw.read() == 0x1f && raw.read() == 0x8b;
            raw.reset();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    gzipped ? new GZIPInputStream(raw) : raw, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("#") || line.isBlank()) {
                        continue;
                    }
                    String[] f = line.split("\t", -1);
                    if (f.length < 3 || !taxon.equals(f[0])) {
                        continue;
                    }
                    String ensdarg = stripVersion(f[2]);
                    if (!ensdarg.startsWith("ENSDARG")) {
                        continue;
                    }
                    byGene.computeIfAbsent(f[1], k -> new TreeSet<>()).add(ensdarg);
                }
            }
        }
        return new NcbiEnsemblEvidence(byGene, Set.of(), "NCBI gene2ensembl (" + file.getFileName() + ")");
    }

    static String stripVersion(String accession) {
        int dot = accession.indexOf('.');
        return dot < 0 ? accession : accession.substring(0, dot);
    }
}
