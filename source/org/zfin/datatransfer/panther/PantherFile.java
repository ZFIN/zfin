package org.zfin.datatransfer.panther;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The PANTHER sequence classification file for zebrafish (PTHR&lt;release&gt;_zebrafish), one line per protein:
 *
 * <pre>DANRE|ZFIN=ZDB-GENE-090624-2|UniProtKB=A0A0R4IVM2 TAB TAB PTHR10838:SF7 TAB family name TAB ...</pre>
 *
 * <p>The second field names the gene as the database the line was keyed on: {@code ZFIN=ZDB-GENE-...} for the lines
 * this load uses, {@code Ensembl=ENSDARG...} or {@code Gene=...} for genes PANTHER could not tie to ZFIN. The first
 * tab-separated column after the UniProt field holds family and subfamily ({@code PTHR10838:SF7}); the load keeps the
 * family ({@code PTHR10838}).
 *
 * <p>The ID may be any ZFIN marker ID (a pseudogene is ZDB-GENEP-...); whether it is a gene is for the database to say.
 *
 * <p>There is no header line. (The Groovy script this replaces read the file with a CSV parser that took the first
 * line for a header, so the first gene of every file was never loaded.)
 */
public final class PantherFile {

    private static final Pattern ZFIN_ID = Pattern.compile("ZDB-[A-Z]+-\\d{6}-\\d+");
    private static final Pattern FAMILY_ID = Pattern.compile("PTHR\\d+");

    /** One gene to PANTHER family pair, the natural key of a PANTHER db_link. */
    public record Entry(String geneZdbId, String pantherId) {
    }

    /** A line that names a ZFIN gene but cannot be used, or is not a PANTHER line at all. */
    public record Rejected(int lineNumber, String reason) {
    }

    /**
     * @param entries         the distinct gene and family pairs, in file order
     * @param rejected        lines that could not be read
     * @param lines           non-blank lines read
     * @param notZfin         lines keyed on something other than a ZFIN gene (Ensembl, gene name): not an error, PANTHER has no ZFIN gene for them
     * @param duplicates      lines that repeat a pair already read
     * @param endsWithNewline false when the last line is cut off, which is what a download that stopped early looks like
     */
    public record Parsed(Set<Entry> entries, List<Rejected> rejected, int lines, int notZfin, int duplicates,
                         boolean endsWithNewline) {
    }

    private PantherFile() {
    }

    /** What one line turned out to be: an entry, a rejection, or (both null) a line for something other than a ZFIN gene. */
    private record LineResult(Entry entry, Rejected rejected) {
    }

    public static Parsed parse(Reader reader) throws IOException {
        StringBuilder all = new StringBuilder();
        char[] buffer = new char[1 << 16];
        for (int n; (n = reader.read(buffer)) > 0; ) {
            all.append(buffer, 0, n);
        }
        String text = all.toString();
        boolean endsWithNewline = text.isEmpty() || text.endsWith("\n");

        Set<Entry> entries = new LinkedHashSet<>();
        List<Rejected> rejected = new ArrayList<>();
        int lines = 0;
        int notZfin = 0;
        int duplicates = 0;
        String[] rows = text.split("\n", -1);
        for (int i = 0; i < rows.length; i++) {
            String row = rows[i].endsWith("\r") ? rows[i].substring(0, rows[i].length() - 1) : rows[i];
            if (row.isBlank()) {
                continue;
            }
            lines++;
            LineResult result = parseLine(row, i + 1);
            if (result.entry() != null) {
                if (!entries.add(result.entry())) {
                    duplicates++;
                }
            } else if (result.rejected() != null) {
                rejected.add(result.rejected());
            } else {
                notZfin++;
            }
        }
        return new Parsed(entries, rejected, lines, notZfin, duplicates, endsWithNewline);
    }

    private static LineResult parseLine(String line, int lineNumber) {
        String[] fields = line.split("\\|", 3);
        if (fields.length < 3) {
            return reject(lineNumber, "fewer than 3 fields separated by |");
        }
        String key = fields[1];
        int equals = key.lastIndexOf('=');
        if (equals < 0) {
            return reject(lineNumber, "second field has no = : " + abbreviate(key));
        }
        if (!key.substring(0, equals).equals("ZFIN")) {
            return new LineResult(null, null);
        }
        String gene = key.substring(equals + 1);
        if (!ZFIN_ID.matcher(gene).matches()) {
            return reject(lineNumber, "not a ZFIN ID: " + abbreviate(gene));
        }
        String[] columns = fields[2].split("\t", -1);
        if (columns.length < 3) {
            return reject(lineNumber, "no PANTHER family column for " + gene);
        }
        String family = columns[2];
        int colon = family.indexOf(':');
        String pantherId = colon < 0 ? family : family.substring(0, colon);
        if (!FAMILY_ID.matcher(pantherId).matches()) {
            return reject(lineNumber, "not a PANTHER family ID: " + abbreviate(family));
        }
        return new LineResult(new Entry(gene, pantherId), null);
    }

    private static LineResult reject(int lineNumber, String reason) {
        return new LineResult(null, new Rejected(lineNumber, reason));
    }

    private static String abbreviate(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40) + "...";
    }
}
