package org.zfin.marker;

import org.junit.Test;
import org.zfin.sequence.ForeignDB;
import org.zfin.sequence.MarkerDBLink;
import org.zfin.sequence.ReferenceDatabase;

import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * ZFIN-10682: GPI DB xrefs must be valid CURIEs. Accessions are real gene links from the database.
 */
public class GPIFileVer2Test {

    @Test
    public void everyEnsemblAssemblyIsWrittenAsEnsembl() {
        assertEquals("ENSEMBL", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.ENSEMBL_GRCZ11_));
        assertEquals("ENSEMBL", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.ENSEMBL_GRCZ12TU_));
        assertEquals("ENSEMBL", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.ENSEMBL_GRCZ12AB_));
        assertEquals("ENSEMBL", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.ENSEMBL_GRCZ13AB_));
    }

    @Test
    public void eachAssemblysEnsdargIsKeptUnderEnsembl() {
        // aldh1l1 (ZDB-GENE-100519-4): one ENSDARG per assembly
        List<MarkerDBLink> links = List.of(
            link(ForeignDB.AvailableName.ENSEMBL_GRCZ11_, "ENSDARG00000077004"),
            link(ForeignDB.AvailableName.ENSEMBL_GRCZ12TU_, "ENSDARG00160000354"),
            link(ForeignDB.AvailableName.ENSEMBL_GRCZ12AB_, "ENSDARG00180004697"));
        assertEquals(List.of("ENSEMBL:ENSDARG00000077004", "ENSEMBL:ENSDARG00160000354", "ENSEMBL:ENSDARG00180004697"),
            List.copyOf(GPIFileVer2.dbXrefs(links)));
    }

    @Test
    public void anAccessionUnderTwoDatabasesIsListedOnce() {
        // tnfrsf14 (ZDB-GENE-081105-144) carries GenBank MK112056 twice
        List<MarkerDBLink> links = List.of(
            link(ForeignDB.AvailableName.GENBANK, "MK112056"),
            link(ForeignDB.AvailableName.GENE, "100535903"),
            link(ForeignDB.AvailableName.GENBANK, "MK112056"));
        assertEquals(List.of("GenBank:MK112056", "NCBIGene:100535903"), List.copyOf(GPIFileVer2.dbXrefs(links)));
    }

    @Test
    public void commaSeparatedAccessionsBecomeSeparateXrefs() {
        // mir210 (ZDB-MIRNAG-041228-8): both mature miRNAs in one FishMiRNA-Expression accession
        List<MarkerDBLink> links = List.of(
            link(ForeignDB.AvailableName.FISHMIRNA_EXPRESSION, "FMDANRERM0121,FMDANRERM0371"),
            link(ForeignDB.AvailableName.FISHMIRNA, "FMDANRERG0167"));
        assertEquals(List.of("FishMiRNA-Expression:FMDANRERM0121", "FishMiRNA-Expression:FMDANRERM0371", "FishMiRNA:FMDANRERG0167"),
            List.copyOf(GPIFileVer2.dbXrefs(links)));
    }

    @Test
    public void otherPrefixesAreUnchanged() {
        assertEquals("NCBIGene", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.GENE));
        assertEquals("RefSeq", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.REFSEQ));
        assertEquals("UniProtKB", GPIFileVer2.curiePrefix(ForeignDB.AvailableName.UNIPROTKB));
    }

    private static MarkerDBLink link(ForeignDB.AvailableName dbName, String accession) {
        ForeignDB foreignDB = new ForeignDB();
        foreignDB.setDbName(dbName);
        ReferenceDatabase referenceDatabase = new ReferenceDatabase();
        referenceDatabase.setForeignDB(foreignDB);
        MarkerDBLink link = new MarkerDBLink();
        link.setReferenceDatabase(referenceDatabase);
        link.setAccessionNumber(accession);
        return link;
    }
}
