package org.zfin.datatransfer.ensembl;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;

/** The readers behind the Ensembl load: xref.tsv, cDNA FASTA, gene2ensembl and the two frozen files. */
public class EnsemblInputFilesTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path write(String name, String content, boolean gzip) throws IOException {
        Path p = tmp.getRoot().toPath().resolve(name);
        if (gzip) {
            try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(p))) {
                o.write(content.getBytes(StandardCharsets.UTF_8));
            }
        } else {
            Files.writeString(p, content);
        }
        return p;
    }

    // ---------------------------------------------------------------- xref.tsv

    private static final String XREF = String.join("\n",
            "gene_stable_id\ttranscript_stable_id\tprotein_stable_id\txref_id\txref_label\tdescription\tdb_name\tinfo_type",
            "ENSDARG1\tENSDART1\t\tZDB-GENE-1\tgene1\t\tZFIN\tDIRECT",
            "ENSDARG1\tENSDART1\t\tZDB-GENE-2\tgene2\t\tZFIN\tDIRECT",
            "ENSDARG1\tENSDART1\t\tP12345\tP12345\t\tUniProtKB generic accession number (TrEMBL or SwissProt not differentiated)\tDEPENDENT",
            "ENSDARG1\tENSDART1\t\tGO:0001\tGO:0001\t\tGO\tDEPENDENT",
            "ENSDARG1\tENSDART1\t\tQ99999\tname\t\tUniProtKB Gene Name\tDEPENDENT",
            "ENSDARG2\tENSDART2\t\tNOTZDB\tx\t\tZFIN\tDIRECT",
            "ENSDARG2\tENSDART2\t\tA0A000\tA0A000\t\tUniProtKB generic accession number (TrEMBL or SwissProt not differentiated)\tDEPENDENT",
            "short\trow",
            "") + "\n";

    @Test
    public void xrefReadsZfinAndUniprotRowsByHeaderNamePlainOrGzipped() throws IOException {
        for (boolean gz : new boolean[]{false, true}) {
            EnsemblXrefFile x = EnsemblXrefFile.read(write("xref" + gz + ".tsv", XREF, gz));
            assertEquals(2, x.zfinGenes("ENSDARG1").size());
            assertEquals(Set.of("ZDB-GENE-1", "ZDB-GENE-2"), x.zfinIdsByEnsdarg().get("ENSDARG1"));
            assertEquals(Set.of("P12345"), x.uniprotAccessions("ENSDARG1"));        // not the gene-name row, not GO
            assertTrue(x.zfinGenes("ENSDARG2").isEmpty());                          // xref_id is not a ZDB ID
            assertEquals(Set.of("A0A000"), x.uniprotAccessions("ENSDARG2"));
            assertTrue(x.uniprotAccessions("ENSDARG9").isEmpty());
        }
    }

    // ---------------------------------------------------------------- cDNA FASTA

    @Test
    public void fastaGivesTheGeneSetWithGeneBiotypes() throws IOException {
        String fa = ">ENSDART00160001365.1 cdna GRCz12tu:7:1:2:-1 gene:ENSDARG00160000915.1 gene_biotype:protein_coding transcript_biotype:protein_coding gene_symbol:ARAP1\nACGT\nAC\n"
                + ">ENSDART00160001366.1 cdna GRCz12tu:7:1:2:-1 gene:ENSDARG00160000915.1 gene_biotype:protein_coding transcript_biotype:nonsense_mediated_decay\nACGT\n"
                + ">ENSDART00160001400.1 cdna GRCz12tu:7:1:2:1 gene:ENSDARG00160000920.1 gene_biotype:lncRNA transcript_biotype:lncRNA\nAC\n"
                + ">ENSDART00160001500.1 cdna GRCz12tu:7:1:2:1 gene:ENSDARG00160000930.1 transcript_biotype:lncRNA\nAC\n";
        EnsemblTranscriptFastaFile f = EnsemblTranscriptFastaFile.read(write("cdna.fa", fa, false));
        Map<String, String> genes = f.geneBiotypes();
        assertEquals(3, genes.size());
        assertEquals("protein_coding", genes.get("ENSDARG00160000915"));
        assertEquals("lncRNA", genes.get("ENSDARG00160000920"));
        assertEquals("", genes.get("ENSDARG00160000930"));       // in the gene set, biotype unknown
        assertEquals(4, f.entries().size());
        assertEquals(6, f.entries().get(0).length());
    }

    // ---------------------------------------------------------------- gene2ensembl

    @Test
    public void gene2ensemblKeepsOnlyZebrafishDropsVersionsAndDashes() throws IOException {
        String g = "#tax_id\tGeneID\tEnsembl_gene_identifier\tRNA_nucleotide_accession.version\n"
                + "7955\t100\tENSDARG00000000001.2\tNM_1.1\n"
                + "7955\t100\tENSDARG00000000002\tNM_2.1\n"
                + "7955\t101\t-\t-\n"
                + "9606\t200\tENSG00000000001\tNM_3.1\n"
                + "7955\t102\tENSDARG00000000003.1\t-\n";
        for (boolean gz : new boolean[]{false, true}) {
            NcbiEnsemblEvidence e = Gene2EnsemblFile.read(write("g2e" + gz, g, gz), Gene2EnsemblFile.ZEBRAFISH_TAXON);
            assertEquals(Set.of("ENSDARG00000000001", "ENSDARG00000000002"), e.ensdargs("100"));
            assertTrue(e.ensdargs("101").isEmpty());
            assertTrue(e.ensdargs("200").isEmpty());
            assertEquals(Set.of("ENSDARG00000000003"), e.ensdargs("102"));
            assertTrue(e.build55OnlyPairs().isEmpty());
        }
    }

    // ---------------------------------------------------------------- frozen NCBI history

    private static final String HISTORY = "snapshot\tncbi_gene_id\tsymbol\tzfin_ids\tensdarg\tassembly\n"
            + "build55_2026-08-21\t1\ta\tZDB-GENE-1\tENSDARG1\tz12tu\n"       // in both builds
            + "build56_2026-09-04\t1\ta\tZDB-GENE-1\tENSDARG1\tz12tu\n"
            + "build55_2026-08-21\t2\tb\tZDB-GENE-2\tENSDARG2\tz12tu\n"       // build 55 only: NCBI dropped it
            + "build56_2026-09-04\t3\tc\tZDB-GENE-3\tENSDARG3\tz12tu\n"       // build 56 only
            + "build54_2026-08-14\t4\td\tZDB-GENE-4\tENSDARG4\tz11\n"         // another assembly and snapshot
            + "2026-09-11\t5\te\tZDB-GENE-5\tENSDARG5\tz12ab\n"
            + "build56_2026-09-04\t6\tf\tZDB-GENE-6\tENSDARG6\tz11\n";

    @Test
    public void frozenHistoryUnionsBuilds55And56AndFlagsBuild55OnlyPairs() throws IOException {
        for (boolean gz : new boolean[]{false, true}) {
            NcbiEnsemblEvidence e = FrozenNcbiEnsemblHistory.read(write("hist" + gz, HISTORY, gz), "z12tu");
            assertEquals(Set.of("1", "2", "3"), e.ensdargsByGeneId().keySet());
            assertEquals(Set.of("1|ENSDARG1", "2|ENSDARG2", "3|ENSDARG3"), e.allPairs());
            assertEquals(Set.of("2|ENSDARG2"), e.build55OnlyPairs());
            assertTrue(e.isBuild55Only("2", "ENSDARG2"));
            assertFalse(e.isBuild55Only("1", "ENSDARG1"));
            assertTrue(e.description().contains("frozen"));
        }
    }

    @Test
    public void frozenHistoryNeedsItsColumns() throws IOException {
        Path p = write("bad.tsv", "snapshot\tgene\n", false);
        assertThrows(IllegalArgumentException.class, () -> FrozenNcbiEnsemblHistory.read(p, "z12tu"));
    }

    @Test
    public void frozenHistoryRowsForTheMappingCarryGeneZfinEnsdargAndAssembly() throws IOException {
        for (boolean gz : new boolean[]{false, true}) {
            var rows = FrozenNcbiEnsemblHistory.readRows(write("rows" + gz, HISTORY + "build56_2026-09-04\t7\tg\t\tENSDARG7.2\tz11\n", gz));
            assertEquals(8, rows.size());
            assertEquals(new Z11Z12Mapping.HistoryRow("4", "ZDB-GENE-4", "ENSDARG4", "z11"), rows.get(4));
            assertEquals(new Z11Z12Mapping.HistoryRow("7", "", "ENSDARG7", "z11"), rows.get(7));   // no ZFIN gene; version stripped
        }
    }
}
