package org.zfin.marker;

import org.apache.commons.collections4.CollectionUtils;
import org.zfin.ontology.datatransfer.AbstractScriptWrapper;
import org.zfin.properties.ZfinPropertiesEnum;
import org.zfin.sequence.DBLink;
import org.zfin.sequence.ForeignDB;
import org.zfin.sequence.service.TranscriptService;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

import static org.zfin.repository.RepositoryFactory.getMarkerRepository;

public class GPIFileVer2 extends AbstractScriptWrapper {
    private int numfOfRecords = 0;

    public GPIFileVer2(int number) {
        numfOfRecords = number;
    }

    public static void main(String[] args) throws IOException {
        int number = 0;
        if (args.length > 0) {
            number = Integer.valueOf(args[0]);
        }
        GPIFileVer2 gpiFile = new GPIFileVer2(number);
        gpiFile.init();
        System.exit(0);
    }

    private void init() throws IOException {
        initAll();
        File gpiFile = new File(ZfinPropertiesEnum.TARGETROOT + "/server_apps/data_transfer/GO/zfin.gpi.gz");

        try (OutputStream os = new GZIPOutputStream(new FileOutputStream(gpiFile));
             OutputStreamWriter osw = new OutputStreamWriter(os, StandardCharsets.UTF_8);
             BufferedWriter bw = new BufferedWriter(osw)) {

            List<Marker> genes = getMarkerRepository().getMarkerByGroup(Marker.TypeGroup.GENEDOM, numfOfRecords);
            System.out.println("Total genes to return: " + genes.size());

            bw.write("!gpi-version: 2.0\n");
            bw.write("!namespace: ZFIN\n");
            bw.write("!generated-by: ZFIN\n");
            bw.write("!date-generated: " + new SimpleDateFormat("yyyy-MM-dd").format(new Date()) + "\n");

            for (Marker gene : genes) {
                List<String> csvRow = new ArrayList<>();
                csvRow.add("ZFIN:" + gene.getZdbID());
                csvRow.add(gene.getAbbreviation());
                csvRow.add(gene.getName());

                if (CollectionUtils.isNotEmpty(gene.getAliases())) {
                    csvRow.add(gene.getAliases().stream().map(MarkerAlias::getAlias).collect(Collectors.joining("|")));
                } else {
                    //Is there a reason we use a space instead of empty string?
                    csvRow.add(" ");
                }

                csvRow.add(gene.getSoTerm().getOboID());
                csvRow.add("NCBITaxon:7955");
                //purposeful tab here, to represent parent id that we don't have
                csvRow.add("");
                csvRow.add("ZFIN:" + gene.getZdbID());
                csvRow.add("");
                List<String> geneDbLinks = new ArrayList<>(dbXrefs(gene.getDbLinks()));
                List<DBLink> relatedRNACentralIdDbLinks = TranscriptService.getRelatedRNACentralIDs(gene);
                geneDbLinks.addAll(relatedRNACentralIdDbLinks.stream().map(id -> "RNAcentral:" + id.getAccessionNumber() + "_7955").toList()); //TODO: add taxon ID to GPI file version 1 also?

                csvRow.add(String.join("|", geneDbLinks));

                //purposeful tab here, to represent the field 'Properties' that we don't have
                csvRow.add("");
                bw.write(String.join("\t", csvRow) + "\n");
            }
            System.out.println("Wrote GPI2 file to " + gpiFile.getAbsolutePath() + " with " + genes.size() + " genes");
        }
    }

    /**
     * Ensembl reference databases per assembly. Their names carry the assembly in parentheses, which a
     * CURIE prefix cannot (ZFIN-10682). Each assembly has its own ENSDARG range (GRCz12tu 00160...,
     * GRCz12ab 00180...), so the stable ID already says which assembly it belongs to and all of them
     * are written as ENSEMBL.
     */
    private static final Set<ForeignDB.AvailableName> ENSEMBL_ASSEMBLIES = EnumSet.of(
        ForeignDB.AvailableName.ENSEMBL_GRCZ11_,
        ForeignDB.AvailableName.ENSEMBL_GRCZ12TU_,
        ForeignDB.AvailableName.ENSEMBL_GRCZ12AB_,
        ForeignDB.AvailableName.ENSEMBL_GRCZ13AB_);

    /**
     * The gene's DB xrefs as CURIEs, each once: a gene can carry the same accession under two
     * reference databases that map to one prefix.
     *
     * <p>An accession can hold several IDs separated by commas: FishMiRNA-Expression stores both
     * mature miRNAs of a precursor (FMDANRERM0001,FMDANRERM0240) so its web link shows them
     * together. A GPI xref is a single ID, so each becomes its own CURIE (ZFIN-10681).
     */
    static Set<String> dbXrefs(Collection<? extends DBLink> dbLinks) {
        Set<String> xrefs = new LinkedHashSet<>();
        if (CollectionUtils.isEmpty(dbLinks)) {
            return xrefs;
        }
        for (DBLink dblink : dbLinks) {
            ForeignDB.AvailableName dbName = dblink.getReferenceDatabase().getForeignDB().getDbName();
            if (dbName == null) {
                continue;
            }
            String prefix = curiePrefix(dbName);
            for (String accession : dblink.getAccessionNumber().split(",")) {
                if (!accession.isBlank()) {
                    xrefs.add(prefix + ":" + accession.trim());
                }
            }
        }
        return xrefs;
    }

    static String curiePrefix(ForeignDB.AvailableName dbName) {
        if (ENSEMBL_ASSEMBLIES.contains(dbName)) {
            return "ENSEMBL";
        }
        String name = dbName.toString();
        if (Objects.equals(name, "UniProtKB-KW")) {
            return "UniProtKB";
        }
        if (Objects.equals(name, "Gene")) {
            return "NCBIGene";
        }
        if (Objects.equals(name, "Alliance") || name.contains("miR")) {
            return "ZFIN";
        }
        return name;
    }
}
