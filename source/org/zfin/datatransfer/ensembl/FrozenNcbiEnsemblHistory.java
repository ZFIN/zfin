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
 * Reads the frozen {@code ncbi-ensembl-xref-history.tsv(.gz)}: every Ensembl xref row of the NCBI {@code zf_gene_info}
 * snapshots the GRCz11 to GRCz12 mapping was built from. Columns (by header name): {@code snapshot},
 * {@code ncbi_gene_id}, {@code zfin_ids}, {@code ensdarg}, {@code assembly}. It is also the input of the z11 to z12 mapping
 * ({@link Z11Z12Mapping}), which is built from it when the load starts.
 *
 * <p>GRCz12tu has no {@code gene2ensembl} rows, so its NCBI evidence is the union of two builds: the earlier build
 * (snapshot name starting {@code build55}) and the later one ({@code build56}). A pair listed by the earlier build
 * only, that NCBI dropped by the later one, is still used but is flagged ({@code NCBI_BUILD55_ONLY}).
 * The file never changes, so every report that uses it says the evidence is frozen.
 */
public class FrozenNcbiEnsemblHistory {

    public static final String EARLIER_SNAPSHOT_PREFIX = "build55";
    public static final String LATER_SNAPSHOT_PREFIX = "build56";

    private FrozenNcbiEnsemblHistory() {
    }

    public static NcbiEnsemblEvidence read(Path file, String assembly) throws IOException {
        Map<String, Set<String>> byGene = new TreeMap<>();
        Set<String> earlier = new TreeSet<>();
        Set<String> later = new TreeSet<>();
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file))) {
            raw.mark(2);
            boolean gzipped = raw.read() == 0x1f && raw.read() == 0x8b;
            raw.reset();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    gzipped ? new GZIPInputStream(raw) : raw, StandardCharsets.UTF_8))) {
                String header = reader.readLine();
                if (header == null) {
                    throw new IllegalArgumentException("frozen NCBI history file is empty: " + file);
                }
                String[] names = header.split("\t", -1);
                int snapshot = indexOf(names, "snapshot"), gene = indexOf(names, "ncbi_gene_id"),
                        ensdarg = indexOf(names, "ensdarg"), asm = indexOf(names, "assembly");
                int widest = Math.max(Math.max(snapshot, gene), Math.max(ensdarg, asm));
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] f = line.split("\t", -1);
                    if (f.length <= widest || !assembly.equals(f[asm]) || !f[ensdarg].startsWith("ENSDARG")) {
                        continue;
                    }
                    String key = NcbiEnsemblEvidence.pairKey(f[gene], Gene2EnsemblFile.stripVersion(f[ensdarg]));
                    if (f[snapshot].startsWith(EARLIER_SNAPSHOT_PREFIX)) {
                        earlier.add(key);
                    } else if (f[snapshot].startsWith(LATER_SNAPSHOT_PREFIX)) {
                        later.add(key);
                    } else {
                        continue;
                    }
                    byGene.computeIfAbsent(f[gene], k -> new TreeSet<>()).add(Gene2EnsemblFile.stripVersion(f[ensdarg]));
                }
            }
        }
        Set<String> earlierOnly = new TreeSet<>(earlier);
        earlierOnly.removeAll(later);
        return new NcbiEnsemblEvidence(byGene, earlierOnly,
                "frozen NCBI zf_gene_info builds 55 and 56 (" + file.getFileName() + "); evidence does not change");
    }

    /**
     * Every row of the file (all assemblies) for {@link Z11Z12Mapping#build}: one row per NCBI gene, ZFIN gene (empty when NCBI
     * lists none), ENSDARG and assembly.
     */
    public static java.util.List<Z11Z12Mapping.HistoryRow> readRows(Path file) throws IOException {
        java.util.List<Z11Z12Mapping.HistoryRow> rows = new java.util.ArrayList<>();
        try (InputStream raw = new BufferedInputStream(Files.newInputStream(file))) {
            raw.mark(2);
            boolean gzipped = raw.read() == 0x1f && raw.read() == 0x8b;
            raw.reset();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    gzipped ? new GZIPInputStream(raw) : raw, StandardCharsets.UTF_8))) {
                String header = reader.readLine();
                if (header == null) {
                    throw new IllegalArgumentException("frozen NCBI history file is empty: " + file);
                }
                String[] names = header.split("\t", -1);
                int gene = indexOf(names, "ncbi_gene_id"), zfin = indexOf(names, "zfin_ids"), ensdarg = indexOf(names, "ensdarg"),
                        asm = indexOf(names, "assembly");
                int widest = Math.max(Math.max(gene, zfin), Math.max(ensdarg, asm));
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] f = line.split("\t", -1);
                    if (f.length <= widest || !f[ensdarg].startsWith("ENSDARG")) {
                        continue;
                    }
                    String id = Gene2EnsemblFile.stripVersion(f[ensdarg]);
                    String[] zfinIds = f[zfin].isBlank() ? new String[]{""} : f[zfin].trim().split("[|,]");
                    for (String z : zfinIds) {
                        rows.add(new Z11Z12Mapping.HistoryRow(f[gene], z.trim(), id, f[asm]));
                    }
                }
            }
        }
        return rows;
    }

    private static int indexOf(String[] names, String name) {
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(name)) {
                return i;
            }
        }
        throw new IllegalArgumentException("frozen NCBI history file has no " + name + " column");
    }
}
