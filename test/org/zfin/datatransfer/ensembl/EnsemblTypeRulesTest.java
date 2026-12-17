package org.zfin.datatransfer.ensembl;

import org.junit.Test;
import org.zfin.datatransfer.ensembl.EnsemblTypeRules.GeneTypeCheck;
import org.zfin.datatransfer.ensembl.EnsemblTypeRules.Level;
import org.zfin.marker.TranscriptType.Type;

import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class EnsemblTypeRulesTest {

    @Test
    public void proteinCodingAndImmuneGenesAreGene() {
        for (String b : new String[]{"protein_coding", "IG_C_gene", "IG_V_gene", "TR_J_gene", "TR_V_gene"}) {
            assertEquals(b, Set.of("GENE"), EnsemblTypeRules.allowedGeneTypes(b));
        }
    }

    @Test
    public void pseudogenesAreGenep() {
        for (String b : new String[]{"pseudogene", "processed_pseudogene", "IG_V_pseudogene", "TR_V_pseudogene"}) {
            assertEquals(b, Set.of("GENEP"), EnsemblTypeRules.allowedGeneTypes(b));
        }
    }

    @Test
    public void longNonCodingTypesMustMatchExactly() {
        assertEquals(Set.of("LNCRNAG"), EnsemblTypeRules.allowedGeneTypes("lncRNA"));
        assertEquals(Set.of("LINCRNAG"), EnsemblTypeRules.allowedGeneTypes("lincRNA"));
        for (String b : new String[]{"antisense", "sense_intronic", "sense_overlapping"}) {
            assertEquals(b, Set.of("LNCRNAG"), EnsemblTypeRules.allowedGeneTypes(b));
        }
        assertEquals(GeneTypeCheck.MATCH, EnsemblTypeRules.checkGeneType("lncRNA", "LNCRNAG"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("lncRNA", "LINCRNAG"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("lncRNA", "NCRNAG"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("lncRNA", "GENE"));
        assertEquals(GeneTypeCheck.MATCH, EnsemblTypeRules.checkGeneType("lincRNA", "LINCRNAG"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("lincRNA", "LNCRNAG"));
    }

    @Test
    public void processedTranscriptAndTecHaveNoZfinGeneType() {
        assertNull(EnsemblTypeRules.allowedGeneTypes("processed_transcript"));
        assertNull(EnsemblTypeRules.allowedGeneTypes("TEC"));
        assertEquals(GeneTypeCheck.UNMAPPED_BIOTYPE, EnsemblTypeRules.checkGeneType("TEC", "LNCRNAG"));
    }

    @Test
    public void smallRnaBiotypes() {
        assertEquals(Set.of("MIRNAG"), EnsemblTypeRules.allowedGeneTypes("miRNA"));
        assertEquals(Set.of("SNORNAG"), EnsemblTypeRules.allowedGeneTypes("snoRNA"));
        assertEquals(Set.of("SNORNAG"), EnsemblTypeRules.allowedGeneTypes("scaRNA"));
        for (String b : new String[]{"snRNA", "misc_RNA", "sRNA", "ribozyme"}) {
            assertEquals(b, Set.of("NCRNAG"), EnsemblTypeRules.allowedGeneTypes(b));
        }
        assertEquals(Set.of("RRNAG"), EnsemblTypeRules.allowedGeneTypes("rRNA"));
        assertEquals(Set.of("RRNAG"), EnsemblTypeRules.allowedGeneTypes("Mt_rRNA"));
        assertEquals(Set.of("TRNAG"), EnsemblTypeRules.allowedGeneTypes("Mt_tRNA"));
    }

    @Test
    public void unmappedBiotypes() {
        assertNull(EnsemblTypeRules.allowedGeneTypes("something_new"));
        assertNull(EnsemblTypeRules.allowedGeneTypes(""));
        assertNull(EnsemblTypeRules.allowedGeneTypes(null));
        assertEquals(GeneTypeCheck.UNMAPPED_BIOTYPE, EnsemblTypeRules.checkGeneType("something_new", "GENE"));
        assertEquals(GeneTypeCheck.UNMAPPED_BIOTYPE, EnsemblTypeRules.checkGeneType("", "GENE"));
    }

    @Test
    public void checkGeneTypeMismatches() {
        assertEquals(GeneTypeCheck.MATCH, EnsemblTypeRules.checkGeneType("protein_coding", "GENE"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("protein_coding", "GENEP"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("pseudogene", "GENE"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("miRNA", "GENE"));
        assertEquals(GeneTypeCheck.MISMATCH, EnsemblTypeRules.checkGeneType("protein_coding", "GENEFAMILY"));
    }

    @Test
    public void geneGenesAcceptCodingSilentlyAndNoticeTheUsualNoncoding() {
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("GENE", Type.MRNA));
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("GENE", Type.V_GENE));
        for (Type t : new Type[]{Type.NCRNA, Type.LINCRNA, Type.LNCRNA, Type.ANTISENSE,
                Type.ABERRANT_PROCESSED_TRANSCRIPT}) {
            assertEquals(t.toString(), Level.NOTICE, EnsemblTypeRules.transcriptLevel("GENE", t));
        }
        for (Type t : new Type[]{Type.PSEUDOGENIC_TRANSCRIPT, Type.RRNA, Type.TRNA, Type.SNRNA, Type.SNORNA, Type.MIRNA}) {
            assertEquals(t.toString(), Level.WARNING, EnsemblTypeRules.transcriptLevel("GENE", t));
        }
    }

    @Test
    public void pseudogeneGenesWarnForAnythingButPseudogenicTranscripts() {
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("GENEP", Type.PSEUDOGENIC_TRANSCRIPT));
        assertEquals(Level.WARNING, EnsemblTypeRules.transcriptLevel("GENEP", Type.MRNA));
        assertEquals(Level.WARNING, EnsemblTypeRules.transcriptLevel("GENEP", Type.NCRNA));
    }

    @Test
    public void noncodingGenesWarnForMrna() {
        for (String g : new String[]{"LNCRNAG", "LINCRNAG", "NCRNAG"}) {
            assertEquals(g, Level.WARNING, EnsemblTypeRules.transcriptLevel(g, Type.MRNA));
            assertEquals(g, Level.NONE, EnsemblTypeRules.transcriptLevel(g, Type.LNCRNA));
            assertEquals(g, Level.NONE, EnsemblTypeRules.transcriptLevel(g, Type.LINCRNA));
            assertEquals(g, Level.NONE, EnsemblTypeRules.transcriptLevel(g, Type.NCRNA));
            assertEquals(g, Level.NONE, EnsemblTypeRules.transcriptLevel(g, Type.ANTISENSE));
            assertEquals(g, Level.NOTICE, EnsemblTypeRules.transcriptLevel(g, Type.ABERRANT_PROCESSED_TRANSCRIPT));
        }
    }

    @Test
    public void smallRnaGenesWarnForAnythingButTheirOwnTypeOrNcrna() {
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("MIRNAG", Type.MIRNA));
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("MIRNAG", Type.PRE_MIRNA));
        assertEquals(Level.NOTICE, EnsemblTypeRules.transcriptLevel("MIRNAG", Type.NCRNA));
        assertEquals(Level.WARNING, EnsemblTypeRules.transcriptLevel("MIRNAG", Type.MRNA));
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("SNORNAG", Type.SNORNA));
        assertEquals(Level.WARNING, EnsemblTypeRules.transcriptLevel("SNORNAG", Type.MRNA));
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("RRNAG", Type.RRNA));
        assertEquals(Level.WARNING, EnsemblTypeRules.transcriptLevel("RRNAG", Type.LNCRNA));
        assertEquals(Level.NONE, EnsemblTypeRules.transcriptLevel("TRNAG", Type.TRNA));
        assertEquals(Level.WARNING, EnsemblTypeRules.transcriptLevel("TRNAG", Type.MRNA));
    }

    @Test
    public void anyOtherGeneTypeOnlyNotices() {
        assertEquals(Level.NOTICE, EnsemblTypeRules.transcriptLevel("GENEFAMILY", Type.MRNA));
        assertEquals(Level.NOTICE, EnsemblTypeRules.transcriptLevel(null, Type.MRNA));
    }
}
