package org.zfin.datatransfer.ensembl;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanity check of an assembly's xref file before it is used. The xref is a conflict check (a pair is held back when
 * Ensembl gives the ENSDARG a different ZFIN gene), so an empty or truncated file does not fail anywhere else: the
 * conflicts vanish and links and transcripts are added that Ensembl's own file would have blocked. Additions have no cap.
 *
 * <p>The previous count is the number of ENSDARGs with a ZFIN gene in the assembly's xref the last time the load
 * processed it, kept in the notes of that file's {@code load_file_log} row ({@code "z13ab xref, 20312 ZFIN genes,
 * processed"}). Rows written before this check have no count; for those only the "no ZFIN rows" test applies, and the next
 * real run writes one.
 */
public final class EnsemblXrefGuard {

    /** The new count must be at least this fraction of the previous one. */
    public static final double MIN_FRACTION_OF_PREVIOUS = 0.5;

    private static final Pattern COUNT = Pattern.compile("(\\d+) ZFIN genes");

    private EnsemblXrefGuard() {
    }

    /** The text recorded in load_file_log.lfl_notes for the xref file of an assembly. */
    public static String notes(String assemblyCode, int zfinGenes) {
        return assemblyCode + " xref, " + zfinGenes + " ZFIN genes";
    }

    /** The count in a note written by {@link #notes}, or null. */
    public static Integer parseCount(String notes) {
        if (notes == null) {
            return null;
        }
        Matcher m = COUNT.matcher(notes);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    /**
     * @param zfinGenes ENSDARGs with a ZFIN gene in this xref
     * @param previous  the count at the last real run of this assembly, or null if unknown
     * @throws IllegalStateException if the file has no ZFIN rows or fewer than half the previous count
     */
    public static void check(String assembly, int zfinGenes, Integer previous) {
        if (zfinGenes == 0) {
            throw new IllegalStateException("The xref file for " + assembly + " has no ZFIN gene rows (empty, or not Ensembl's xref); "
                    + "refusing it, because the conflict check would silently be off");
        }
        if (previous != null && previous > 0 && zfinGenes < previous * MIN_FRACTION_OF_PREVIOUS) {
            throw new IllegalStateException("The xref file for " + assembly + " has " + zfinGenes + " ZFIN genes, under "
                    + (int) (MIN_FRACTION_OF_PREVIOUS * 100) + "% of the " + previous + " at the last real run; refusing it as truncated");
        }
    }
}
