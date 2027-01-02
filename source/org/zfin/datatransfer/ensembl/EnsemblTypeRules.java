package org.zfin.datatransfer.ensembl;

import org.zfin.marker.TranscriptType.Type;

import java.util.EnumSet;
import java.util.Set;

/**
 * The type rules of the Ensembl load, in one place. Pure: no database, no files.
 *
 * <p><b>Gene types.</b> A match is made only if the ZFIN gene's marker type is one the Ensembl gene biotype allows
 * ({@link #allowedGeneTypes}). A mismatch is not loaded and is reported. The types must match exactly: an Ensembl
 * {@code lncRNA} is a ZFIN {@code LNCRNAG} only (not {@code LINCRNAG}, not {@code NCRNAG}, not {@code GENE}), {@code lincRNA} a
 * {@code LINCRNAG} only. Where ZFIN has no exact gene type, the nearest is used and listed here: {@code antisense},
 * {@code sense_intronic} and {@code sense_overlapping} (lncRNA subclasses) are {@code LNCRNAG}; {@code snRNA}, {@code misc_RNA},
 * {@code sRNA} and {@code ribozyme} are the generic {@code NCRNAG}; {@code processed_transcript} and {@code TEC} have no honest ZFIN
 * gene type and are not mapped.
 *
 * <p><b>Transcript types.</b> A transcript whose ZFIN type belongs to the gene's own type family is silent. Any
 * other combination still loads and is a {@link Level#NOTICE}; the combinations that look wrong for biological reasons
 * are a {@link Level#WARNING}. The ZFIN transcript type comes from
 * {@code EnsemblTranscriptFastaReadProcess.BIOTYPE_TO_ZFIN_TYPE}.
 */
public final class EnsemblTypeRules {

    private EnsemblTypeRules() {
    }

    public enum GeneTypeCheck {MATCH, MISMATCH, UNMAPPED_BIOTYPE}

    public enum Level {NONE, NOTICE, WARNING}

    /** ZFIN gene marker types accepted for an Ensembl gene biotype; {@code null} when the biotype is not mapped. */
    public static Set<String> allowedGeneTypes(String ensemblGeneBiotype) {
        if (ensemblGeneBiotype == null) {
            return null;
        }
        String b = ensemblGeneBiotype;
        if (b.endsWith("pseudogene")) {
            return Set.of("GENEP");
        }
        if (b.equals("protein_coding") || (b.startsWith("IG_") && b.endsWith("_gene"))
                || (b.startsWith("TR_") && b.endsWith("_gene"))) {
            return Set.of("GENE");
        }
        return switch (b) {
            case "lncRNA", "antisense", "sense_intronic", "sense_overlapping" -> Set.of("LNCRNAG");
            case "lincRNA" -> Set.of("LINCRNAG");
            case "miRNA" -> Set.of("MIRNAG");
            case "snoRNA", "scaRNA" -> Set.of("SNORNAG");
            case "snRNA", "misc_RNA", "sRNA", "ribozyme" -> Set.of("NCRNAG");
            case "rRNA", "Mt_rRNA" -> Set.of("RRNAG");
            case "Mt_tRNA" -> Set.of("TRNAG");
            default -> null;
        };
    }

    public static GeneTypeCheck checkGeneType(String ensemblGeneBiotype, String zfinGeneType) {
        Set<String> allowed = allowedGeneTypes(ensemblGeneBiotype);
        if (allowed == null) {
            return GeneTypeCheck.UNMAPPED_BIOTYPE;
        }
        return allowed.contains(zfinGeneType) ? GeneTypeCheck.MATCH : GeneTypeCheck.MISMATCH;
    }

    private static final Set<Type> CODING = EnumSet.of(Type.MRNA, Type.V_GENE);
    private static final Set<Type> GENE_NOTICE = EnumSet.of(Type.NCRNA, Type.LINCRNA, Type.LNCRNA, Type.ANTISENSE,
            Type.ABERRANT_PROCESSED_TRANSCRIPT, Type.TRANSCRIPT, Type.POLYCISTRONIC_TRANSCRIPT);
    private static final Set<Type> LNC_TRANSCRIPTS = EnumSet.of(Type.LNCRNA, Type.LINCRNA, Type.NCRNA, Type.ANTISENSE);

    /**
     * How a transcript of ZFIN type {@code transcriptType} sits under a gene of marker type {@code zfinGeneType}.
     * The transcript always loads; this only says how loudly the report mentions it.
     */
    public static Level transcriptLevel(String zfinGeneType, Type transcriptType) {
        if (zfinGeneType == null || transcriptType == null) {
            return Level.NOTICE;
        }
        switch (zfinGeneType) {
            case "GENE":
                if (CODING.contains(transcriptType)) {
                    return Level.NONE;
                }
                return GENE_NOTICE.contains(transcriptType) ? Level.NOTICE : Level.WARNING;
            case "GENEP":
                return transcriptType == Type.PSEUDOGENIC_TRANSCRIPT ? Level.NONE : Level.WARNING;
            case "LNCRNAG":
            case "LINCRNAG":
            case "NCRNAG":
                if (LNC_TRANSCRIPTS.contains(transcriptType)) {
                    return Level.NONE;
                }
                return transcriptType == Type.MRNA ? Level.WARNING : Level.NOTICE;
            case "MIRNAG":
                return ownOrNcrna(transcriptType, Type.MIRNA, Type.PRE_MIRNA);
            case "SNORNAG":
                return ownOrNcrna(transcriptType, Type.SNORNA);
            case "RRNAG":
                return ownOrNcrna(transcriptType, Type.RRNA);
            case "TRNAG":
                return ownOrNcrna(transcriptType, Type.TRNA);
            default:
                return Level.NOTICE;
        }
    }

    private static Level ownOrNcrna(Type actual, Type... own) {
        for (Type t : own) {
            if (actual == t) {
                return Level.NONE;
            }
        }
        return actual == Type.NCRNA ? Level.NOTICE : Level.WARNING;
    }
}
