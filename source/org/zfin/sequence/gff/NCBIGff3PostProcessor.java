package org.zfin.sequence.gff;

import htsjdk.tribble.gff.Gff3Feature;
import lombok.extern.log4j.Log4j2;
import org.hibernate.SessionFactory;
import org.zfin.datatransfer.service.DownloadService;
import org.zfin.framework.HibernateSessionCreator;
import org.zfin.framework.HibernateUtil;
import org.zfin.framework.api.Pagination;
import org.zfin.framework.api.SearchResponse;
import org.zfin.marker.Marker;
import org.zfin.marker.SequenceFeature;
import org.zfin.marker.presentation.LinkDisplay;
import org.zfin.marker.service.MarkerService;
import org.zfin.ontology.datatransfer.AbstractScriptWrapper;
import org.zfin.properties.ZfinProperties;
import org.zfin.sequence.MarkerDBLink;
import org.zfin.util.FileUtil;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.*;
import java.util.stream.Collectors;

import static org.zfin.repository.RepositoryFactory.getMarkerRepository;

@Log4j2
public class NCBIGff3PostProcessor extends AbstractScriptWrapper {

    private ReportBuilder.SummaryTable summaryTableLoad;
    private ReportBuilder.SummaryTable summaryTableFeatureHisto;
    private ReportBuilder.SummaryTable summaryTableGeneLocation;
    private final Gff3NcbiDAO dao = new Gff3NcbiDAO();
    private final AssemblyDAO assemblyDAO = new AssemblyDAO();

    public static void main(String[] args) throws IOException {
        init();
        NCBIGff3PostProcessor processor = new NCBIGff3PostProcessor();
        processor.start();

    }

    private void start() {
        ReportBuilder builder = prepareReports();
        generateGRCz11OrOlderAssemblies();
    }

    private void generateGRCz11OrOlderAssemblies() {
        //Map<String, MarkerDBLink> map = getEnsemblMarkerOnly();
        MarkerService service = new MarkerService();
        Map<String, LinkDisplay> map = service.getVegaMarkerOnly();
        Map<String, Object> params = new HashMap<>();
        // z11 or older
        params.put("id", "4");
        Pagination pagination = new Pagination();
        pagination.setLimit(100000);
        SearchResponse<Assembly> response = assemblyDAO.findByParams(pagination, params);
        List<Marker> markerWithZ11 = new ArrayList<>();
        if (response.getSingleResult() != null) {
            markerWithZ11 = response.getSingleResult().getMarker();
        }
        List<String> markerWithZ11IDs = markerWithZ11.stream().map(SequenceFeature::getZdbID).toList();
        System.out.println("Total markers with GRCz11 or older: " + markerWithZ11.size());
        HibernateUtil.createTransaction();
        try {
            map.forEach((geneZdbID, linkDisplay) -> {
                // if it does not exist create a new assembly record
                if (!markerWithZ11IDs.contains(geneZdbID)) {
                    Assembly grcz11AndOlder = assemblyDAO.find("4");
                    Marker marker = getMarkerRepository().getMarker(geneZdbID);
                    marker.getAssemblies().add(grcz11AndOlder);
                }
            });
            HibernateUtil.flushAndCommitCurrentSession();
        } catch (Exception e) {
            log.error("Error processing GRCz11 or older assemblies: ", e);
            HibernateUtil.rollbackTransaction();
        }

    }

    private void createFeatureTypeHistogram() {
        Map<String, Integer> histogram = dao.getFeatureTypeHistogram();
        LinkedHashMap<String, Integer> sortedMap = histogram.entrySet().
            stream().
            sorted(Map.Entry.comparingByValue()).
            collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (e1, e2) -> e1, LinkedHashMap::new));
        sortedMap.forEach((feature, count) -> summaryTableFeatureHisto.addSummaryRow(List.of(feature, getFormattedNumber(count))));
    }

    public static void init() {
        ZfinProperties.init();
        SessionFactory sessionFactory = HibernateUtil.getSessionFactory();
        if (sessionFactory == null) {
            new HibernateSessionCreator(false);
        }
    }

    public void processEnsemblGff3(String gff3FilePath) throws IOException {
        Gff3Reader reader = new Gff3Reader(gff3FilePath);

        // Get all gene features
        List<Gff3Feature> allRecords = reader.readAllFeatures();
        System.out.println("Total records: " + allRecords.size());
        summaryTableLoad.addSummaryRow(List.of("All records in File", String.valueOf(allRecords.size())));

        List<Gff3Ncbi> records = allRecords.stream()
            .map(feature -> {
                Gff3Ncbi ncbi = new Gff3Ncbi();
                ncbi.setChromosome(chromoMap.get(feature.getContig()));
                ncbi.setStart(feature.getStart());
                ncbi.setEnd(feature.getEnd());
                //ncbi.setAttributes(feature.);
                ncbi.setSource(feature.getSource() != null ? feature.getSource() : "unknown");
                ncbi.setFeature(feature.getType() != null ? feature.getType() : "unknown");
                ncbi.setScore(String.valueOf(feature.getScore()));
                ncbi.setFrame(String.valueOf(feature.getPhase()));
                ncbi.setStrand(feature.getStrand() != null ? feature.getStrand().name() : "unknown");
                ncbi.setAttributes(generateAttributes(feature.getAttributes()));
                ncbi.setAttributePairs(generateAttributePairs(feature.getAttributes()));
                return ncbi;
            })
            .toList();

        Gff3NcbiService service = new Gff3NcbiService();
        service.saveAll(records);
        reader.close();
    }

    private String generateAttributes(Map<String, List<String>> attributes) {
        return attributes.entrySet().stream()
            .map((entry) -> {
                Gff3NcbiAttributePair pair = new Gff3NcbiAttributePair();
                pair.setKey(entry.getKey());
                pair.setValue(entry.getValue().stream().map(String::trim).collect(Collectors.joining(",")));
                return pair;
            }).collect(Collectors.toSet()).stream().map(pair -> pair.getKey() + "=" + pair.getValue()).collect(Collectors.joining(";"));
    }

    private static final Set<String> persistKeySet = new HashSet<>();

    static {
        persistKeySet.add("gene_id");
        persistKeySet.add("gene_name");
        //persistKeySet.add("transcript");
        persistKeySet.add("Parent");
        persistKeySet.add("ID");
        persistKeySet.add("Dbxref");
    }

    private Set<Gff3NcbiAttributePair> generateAttributePairs(Map<String, List<String>> attributes) {

        return attributes.entrySet().stream()
            .filter(entry -> persistKeySet.contains(entry.getKey()))
            .map((entry) -> {
                Gff3NcbiAttributePair pair = new Gff3NcbiAttributePair();
                pair.setKey(entry.getKey());
                pair.setValue(entry.getValue().stream()
                    .map(String::trim).collect(Collectors.joining(",")));
                return pair;
            }).collect(Collectors.toSet());
    }

    static Map<String, String> chromoMap = new HashMap<>();

    static {
        chromoMap.put("NC_133176.1", "1");
        chromoMap.put("NC_133177.1", "2");
        chromoMap.put("NC_133178.1", "3");
        chromoMap.put("NC_133179.1", "4");
        chromoMap.put("NC_133180.1", "5");
        chromoMap.put("NC_133181.1", "6");
        chromoMap.put("NC_133182.1", "7");
        chromoMap.put("NC_133183.1", "8");
        chromoMap.put("NC_133184.1", "9");
        chromoMap.put("NC_133185.1", "10");
        chromoMap.put("NC_133186.1", "11");
        chromoMap.put("NC_133187.1", "12");
        chromoMap.put("NC_133188.1", "13");
        chromoMap.put("NC_133189.1", "14");
        chromoMap.put("NC_133190.1", "15");
        chromoMap.put("NC_133191.1", "16");
        chromoMap.put("NC_133192.1", "17");
        chromoMap.put("NC_133193.1", "18");
        chromoMap.put("NC_133194.1", "19");
        chromoMap.put("NC_133195.1", "20");
        chromoMap.put("NC_133196.1", "21");
        chromoMap.put("NC_133197.1", "22");
        chromoMap.put("NC_133198.1", "23");
        chromoMap.put("NC_133199.1", "24");
        chromoMap.put("NC_133200.1", "25");
        chromoMap.put("NC_002333.2", "MT");

    }

    private void downloadNcbiGff3File() {
        String zippedFileName = "GCF_049306965.1_GRCz12tu_genomic.gff.gz";
        File zippedFile = new File(zippedFileName);

        String fileURL = "https://ftp.ncbi.nlm.nih.gov/genomes/refseq/vertebrate_other/Danio_rerio/all_assembly_versions/GCF_049306965.1_GRCz12tu/" + zippedFileName;

        try {
            // reuse the local archive only while it still matches the server's copy; skipping the
            // download whenever the file merely existed meant a re-released assembly was never
            // picked up, since the name stays the same
            new DownloadService().downloadFileIfChanged(zippedFile, new URL(fileURL));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        // the archive carries the server's Last-Modified and we copy it onto the decompressed
        // file, so equal timestamps mean the gff3 on disk came out of this archive
        //
        // TODO: htsjdk reads a gzipped gff3 through the same
        // AbstractFeatureReader.getFeatureReader call Gff3Reader already makes (verified against
        // htsjdk 4.3.0), so this block can go away entirely -- hand Gff3Reader the .gz path and
        // skip decompressing ~170 MB. See workbench/stream-compressed-downloads-ticket.md
        File decompressedFile = new File(zippedFileName.substring(0, zippedFileName.indexOf(".gz")));
        if (!decompressedFile.exists() || decompressedFile.lastModified() != zippedFile.lastModified()) {
            FileUtil.gunzipFile(zippedFileName);
            decompressedFile.setLastModified(zippedFile.lastModified());
        }
    }

    private static String getFormattedNumber(int number) {
        return String.format("%,d", number);
    }


    private ReportBuilder prepareReports() {
        ReportBuilder builder = new ReportBuilder();
        builder.setTitle("NCBI GFF3 Import Report");
        summaryTableLoad = builder.addSummaryTable("GFF Records");
        summaryTableLoad.setHeaders(List.of("Record Type", "Count"));
        summaryTableFeatureHisto = builder.addSummaryTable("Feature Histogram");
        summaryTableFeatureHisto.setHeaders(List.of("Feature Type", "Count"));
        summaryTableGeneLocation = builder.addSummaryTable("Genome Location Load (sequence_feature_chromosome_location_generated table)");
        summaryTableGeneLocation.setHeaders(List.of("New Records", "Updated Records"));
        return builder;
    }

    private void createReport(ReportBuilder builder) {
        try {
            builder.writeHtmlReport(new File(".", "gff3_ncbi_report.html"));
        } catch (IOException e) {
            log.error("HTML report write failed: " + e.getMessage(), e);
        }
    }

}
