package org.zfin.datatransfer.ensembl;

import lombok.extern.log4j.Log4j2;
import org.hibernate.Session;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;
import org.zfin.datatransfer.ensembl.EnsemblLoadReport.AssemblyRun;
import org.zfin.datatransfer.ensembl.EnsemblReleaseCheck.AssemblyCheck;
import org.zfin.datatransfer.ensembl.EnsemblReleaseCheck.Status;
import org.zfin.datatransfer.persistence.Load;
import org.zfin.datatransfer.persistence.LoadFile;
import org.zfin.datatransfer.persistence.LoadFileLog;
import org.zfin.datatransfer.service.DownloadService;
import org.zfin.framework.HibernateUtil;
import org.zfin.ontology.datatransfer.AbstractScriptWrapper;
import org.zfin.properties.ZfinPropertiesEnum;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;

import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * The weekly Ensembl load ({@code Load-Ensembl_w}): ENSDARGs and ENSDARTs of the current assemblies, in one run.
 * It replaces {@code Load-Ensembl-Mapping} and {@code Load-Ensembl-Transcripts-z12ab-z12tu-z13ab}.
 *
 * <p>Steps, per run: (0) the release check ({@link EnsemblReleaseCheck}) against Ensembl's {@code species.json};
 * (1) download of {@code xref.tsv.gz} and {@code cdna.fa.bgz} of each assembly, checked against the folder's
 * {@code md5sum.txt}; (2) reading; (3, 4) the ZFIN side and the matcher ({@link EnsemblGeneMatcher}); (5) gene links
 * ({@link EnsemblGeneLoader}), stopped by the removal cap; (6) transcripts ({@link EnsemblTranscriptLoader}): the ones left on a gene that lost the ENSDARG are deleted first, stopped by the transcript deletion cap;
 * (7) the reports ({@link EnsemblLoadReport}, with the per-gene section {@link EnsemblByGene}); (8) the record in
 * {@code load_file_log}. Each assembly is one transaction; {@code DRY_RUN} rolls it back.
 *
 * <p>Environment (the Jenkins job's parameters):
 * <ul>
 *   <li>{@code DRY_RUN}: anything but {@code false} reports and writes nothing (default).</li>
 *   <li>{@code MAX_REMOVALS}: percent of the load's own links per assembly; removals at or above it abort and roll
 *   back that assembly. Default 10. The same percentage caps the transcripts the load deletes (deleted load-owned
 *   transcripts of the assembly over all of its load-owned transcripts), counted separately.</li>
 *   <li>{@code RUN_MODE}: {@code EVERY_RUN} (default) matches every run and downloads only when needed;
 *   {@code ON_NEW_RELEASE} does nothing unless an assembly has a release not yet processed.</li>
 *   <li>{@code ASSEMBLY}: optional, one assembly (GRCz12ab or z12ab).</li>
 *   <li>{@code BIOTYPE_OVERRIDES}: optional, {@code biotype=ZFIN type,...} for transcript biotypes without a type.</li>
 *   <li>The frozen NCBI history is read from the property {@code ENSEMBL_FROZEN_INPUT_DIR} (like
 *   {@code NCBI_RELEASE_ARCHIVE_DIR}; the environment variable of the same name overrides it). A developer copies the file
 *   there by hand; the job fails at startup unless it exists with the expected md5 ({@link #HISTORY_MD5}). The z11 to z12
 *   mapping is built from it and ZFIN's own links when the run starts ({@link Z11Z12Mapping}).</li>
 *   <li>{@code DOWNLOAD_DIR}: where Ensembl's files are kept between runs.</li>
 *   <li>{@code ENSEMBL_BASE_URL}: optional; fetch Ensembl's files (species.json, md5sum.txt, the cDNA FASTA and the xref
 *   file) from here instead of {@value EnsemblSpeciesManifest#BASE_URL}, keeping the rest of the path, e.g.
 *   {@code file:///path/to/mirror/} or {@code http://ftp.ebi.ac.uk/pub/ensemblorganisms/}. The run is still recorded
 *   against the https load_file. NCBI's gene2ensembl is not affected.</li>
 *   <li>{@code GENE2ENSEMBL_FILE}: optional, an already extracted gene2ensembl (else NCBI's is downloaded).</li>
 *   <li>{@code ENSEMBL_SPECIES_JSON}: optional, a local species.json for the release check (else the live one).</li>
 * </ul>
 * Writes {@code ensembl_load_report.html}, {@code ensembl_load_report.csv} and {@code ensembl_load_summary.txt}.
 */
@Log4j2
public class EnsemblLoadTask extends AbstractScriptWrapper {

    public static final String GENE2ENSEMBL_URL = "https://ftp.ncbi.nlm.nih.gov/gene/DATA/gene2ensembl.gz";
    static final String HISTORY_FILE = "ncbi-ensembl-xref-history.tsv.gz";
    static final String HISTORY_MD5 = "a8080a8f53a0ea3e9cde26b53b116a2d";

    enum RunMode {EVERY_RUN, ON_NEW_RELEASE}

    private final boolean dryRun;
    private final int maxRemovals;
    private final RunMode runMode;
    private final String assemblyFilter;
    private final Map<String, String> biotypeOverrides;
    private final Path frozenDir;
    private final Path downloadDir;
    private final Path gene2ensemblFile;
    private final Path speciesJson;
    private final Path outputDirectory;
    private final String fetchBase;

    EnsemblLoadTask(boolean dryRun, int maxRemovals, RunMode runMode, String assemblyFilter, Map<String, String> biotypeOverrides,
                    Path frozenDir, Path downloadDir, Path gene2ensemblFile, Path speciesJson, Path outputDirectory, String ensemblBaseUrl) {
        this.dryRun = dryRun;
        this.maxRemovals = maxRemovals;
        this.runMode = runMode;
        this.assemblyFilter = assemblyFilter;
        this.biotypeOverrides = biotypeOverrides;
        this.frozenDir = frozenDir;
        this.downloadDir = downloadDir;
        this.gene2ensemblFile = gene2ensemblFile;
        this.speciesJson = speciesJson;
        this.outputDirectory = outputDirectory;
        this.fetchBase = ensemblBaseUrl;
    }

    public static void main(String[] args) throws IOException {
        int max;
        try {
            String v = env("MAX_REMOVALS");
            max = v.isEmpty() ? 10 : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            max = -1;
        }
        if (max < 0 || max > 100) {
            fail("MAX_REMOVALS must be a whole percentage from 0 to 100");
        }
        RunMode mode;
        try {
            mode = env("RUN_MODE").isEmpty() ? RunMode.EVERY_RUN : RunMode.valueOf(env("RUN_MODE"));
        } catch (IllegalArgumentException e) {
            mode = null;
            fail("RUN_MODE must be EVERY_RUN or ON_NEW_RELEASE");
        }
        new EnsemblLoadTask(true, 10, RunMode.EVERY_RUN, "", Map.of(), Paths.get("."), Paths.get("."), null, null, Paths.get("."), "").initAll();
        Path out = Paths.get(".").toAbsolutePath().normalize();
        EnsemblLoadTask task = new EnsemblLoadTask(!"false".equalsIgnoreCase(env("DRY_RUN")), max, mode, env("ASSEMBLY"),
                parseOverrides(env("BIOTYPE_OVERRIDES")),
                Paths.get(env("ENSEMBL_FROZEN_INPUT_DIR").isEmpty() ? ZfinPropertiesEnum.ENSEMBL_FROZEN_INPUT_DIR.value() : env("ENSEMBL_FROZEN_INPUT_DIR")),
                env("DOWNLOAD_DIR").isEmpty() ? out.resolve("ensembl_downloads") : Paths.get(env("DOWNLOAD_DIR")),
                env("GENE2ENSEMBL_FILE").isEmpty() ? null : Paths.get(env("GENE2ENSEMBL_FILE")),
                env("ENSEMBL_SPECIES_JSON").isEmpty() ? null : Paths.get(env("ENSEMBL_SPECIES_JSON")), out, env("ENSEMBL_BASE_URL"));
        boolean ok = task.run();
        System.exit(ok ? 0 : 1);
    }

    static Map<String, String> parseOverrides(String text) {
        Map<String, String> overrides = new LinkedHashMap<>();
        for (String pair : text.split(",")) {
            if (pair.isBlank()) {
                continue;
            }
            String[] parts = pair.split("=", 2);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                fail("BIOTYPE_OVERRIDES entries must look like biotype=ZFIN type, got '" + pair + "'");
            }
            overrides.put(parts[0].trim(), parts[1].trim());
        }
        return overrides;
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null ? "" : value.trim();
    }

    private static void fail(String message) {
        System.err.println(message);
        System.exit(1);
    }

    /** @return false when the run did not complete cleanly (an assembly aborted at the cap, or one was missing) */
    boolean run() throws IOException {
        log.info("Ensembl load: dryRun=" + dryRun + " maxRemovals=" + maxRemovals + "% mode=" + runMode
                + " assembly=" + (assemblyFilter.isEmpty() ? "(all)" : assemblyFilter));
        checkFrozenInputs();
        Files.createDirectories(downloadDir);
        Session session = HibernateUtil.currentSession();
        session.beginTransaction();
        List<EnsemblDatabase.AssemblyInfo> tracked = new ArrayList<>();
        EnsemblDatabase.Publications[] pubs = new EnsemblDatabase.Publications[1];
        Map<String, String> lastLoaded = new TreeMap<>();
        Map<String, Integer> previousXrefGenes = new TreeMap<>();
        Map<String, EnsemblOverview.Slice> overviewBefore = new TreeMap<>(), overviewProjected = new TreeMap<>();
        Z11Z12Mapping[] mappingHolder = new Z11Z12Mapping[1];
        try {
            for (EnsemblDatabase.AssemblyInfo a : EnsemblDatabase.trackedAssemblies()) {
                if (assemblyFilter.isEmpty() || assemblyFilter.equals(a.name()) || assemblyFilter.equals(a.code())) {
                    tracked.add(a);
                }
            }
            pubs[0] = EnsemblDatabase.publications();
            // the z11 bridge, from the frozen history and ZFIN's links as they are before this run changes anything
            List<Map<String, Set<String>>> zfinLinks = EnsemblDatabase.zfinLinksForMapping();
            mappingHolder[0] = Z11Z12Mapping.build(FrozenNcbiEnsemblHistory.readRows(frozenFile(HISTORY_FILE)), zfinLinks.get(0), zfinLinks.get(1));
            log.info("z11 to z12 mapping built: " + mappingHolder[0].rows().size() + " rows");
            for (EnsemblDatabase.AssemblyInfo a : tracked) {
                overviewBefore.put(a.code(), EnsemblOverview.snapshot(session, a));
            }
            for (EnsemblDatabase.AssemblyInfo a : tracked) {
                String accession = EnsemblReleaseCheck.genbankAccession(a.gcfIdentifier());
                String last = accession == null ? null : EnsemblDatabase.lastRelease(accession);
                if (last != null) {
                    lastLoaded.put(a.name(), last);
                }
                Integer xrefGenes = accession == null ? null : EnsemblDatabase.lastXrefZfinGenes(accession, a.code());
                if (xrefGenes != null) {
                    previousXrefGenes.put(a.name(), xrefGenes);
                }
            }
        } finally {
            session.getTransaction().rollback();
        }
        if (tracked.isEmpty()) {
            throw new IllegalStateException("No tracked assembly" + (assemblyFilter.isEmpty() ? "" : " named " + assemblyFilter));
        }

        // step 0: the release check
        EnsemblSpeciesManifest manifest = readManifest();
        Map<String, String> trackedIds = new TreeMap<>();
        tracked.forEach(a -> trackedIds.put(a.name(), a.gcfIdentifier()));
        EnsemblReleaseCheck.Result check = EnsemblReleaseCheck.check(manifest, trackedIds, lastLoaded);
        List<String> releaseLines = new ArrayList<>();
        for (AssemblyCheck c : check.checks()) {
            releaseLines.add(c.assembly() + ": " + c.status() + ", Ensembl's newest release " + c.latest() + ", last processed " + c.lastLoaded());
        }
        List<AssemblyRun> runs = new ArrayList<>();
        EnsemblLoadReport.RunInfo[] info = new EnsemblLoadReport.RunInfo[1];
        Map<String, Integer> unmappedBiotypes = new TreeMap<>();
        Map<String, Integer> unmappedBefore = null;
        boolean complete = true;

        if (runMode == RunMode.ON_NEW_RELEASE && !check.anyNewRelease()) {
            releaseLines.add("RUN_MODE ON_NEW_RELEASE and no new Ensembl release: nothing to do.");
            info[0] = info(pubs[0], releaseLines, check.untracked(), "(not read)", unmappedBiotypes);
            EnsemblLoadReport.write(outputDirectory, info[0], runs, new EnsemblOverview(codes(tracked), overviewBefore, overviewBefore, dryRun));
            return true;
        }

        NcbiEnsemblEvidence g2e = null;
        Path g2ePath = null;
        NcbiEnsemblEvidence frozen = null;
        Z11Z12Mapping mapping = mappingHolder[0];
        List<String> frozenLines = new ArrayList<>();
        for (AssemblyCheck c : check.checks()) {
            AssemblyRun run = new AssemblyRun();
            unmappedBefore = new TreeMap<>(unmappedBiotypes);
            run.assembly = EnsemblDatabase.code(c.assembly());
            run.release = c.latest();
            run.maxRemovals = maxRemovals;
            runs.add(run);
            if (c.status() == Status.NOT_IN_MANIFEST) {
                run.status = "SKIPPED";
                run.note = "Ensembl's species.json has no release for " + c.assembly() + " (" + c.accession() + ")";
                complete = false;
                continue;
            }
            if (c.status() == Status.OLDER_THAN_PROCESSED) {
                run.status = "SKIPPED";
                run.note = "Refused: Ensembl's newest release for " + c.assembly() + " is " + c.latest() + ", older than " + c.lastLoaded()
                        + ", the release already processed. The load does not move to an older release.";
                complete = false;
                continue;
            }
            EnsemblDatabase.AssemblyInfo assembly = tracked.stream().filter(a -> a.name().equals(c.assembly())).findFirst().orElseThrow();
            try {
                // steps 1 and 2: files
                Path xrefFile = fetch(c, assembly, "xref.tsv.gz", c.release().xrefPath());
                Path cdnaFile = fetch(c, assembly, "cdna.fa.bgz", c.release().cdnaPath());
                EnsemblXrefFile xref = EnsemblXrefFile.read(xrefFile);
                EnsemblXrefGuard.check(assembly.name(), xref.ensdargCount(), previousXrefGenes.get(assembly.name()));
                EnsemblTranscriptFastaFile fasta = EnsemblTranscriptFastaFile.read(cdnaFile);
                if (fasta.entries().isEmpty()) {
                    throw new IllegalStateException(cdnaFile + " has no usable transcripts");
                }
                if (!fasta.assembly().equals(assembly.name())) {
                    throw new IllegalStateException(cdnaFile + " is for " + fasta.assembly() + ", expected " + assembly.name());
                }
                run.ensemblTranscripts = fasta.entries().size();
                NcbiEnsemblEvidence evidence;
                if (assembly.code().equals("z12tu")) {
                    if (frozen == null) {
                        frozen = FrozenNcbiEnsemblHistory.read(frozenFile(HISTORY_FILE), "z12tu");
                    }
                    evidence = frozen;
                } else {
                    if (g2e == null) {
                        g2ePath = gene2ensembl();
                        g2e = Gene2EnsemblFile.read(g2ePath, Gene2EnsemblFile.ZEBRAFISH_TAXON);
                    }
                    evidence = g2e;
                }
                if (frozenLines.isEmpty()) {
                    frozenLines.addAll(frozenInputLines());
                }
                final Z11Z12Mapping theMapping = mapping;
                final NcbiEnsemblEvidence theEvidence = evidence;
                session.beginTransaction();
                try {
                    process(assembly, pubs[0], run, c, xref, fasta, theEvidence, theMapping, xrefFile, cdnaFile, unmappedBiotypes);
                    if (dryRun && run.status.equals("DRY_RUN")) {
                        // each assembly is rolled back on its own: count what it would leave, before the rollback
                        overviewProjected.put(assembly.code(), EnsemblOverview.snapshot(session, assembly));
                    }
                    if (dryRun || run.status.equals("ABORTED_CAP")) {
                        session.getTransaction().rollback();
                        // entities persisted in the rolled-back transaction must not be flushed into the next assembly's
                        session.clear();
                    } else {
                        session.getTransaction().commit();
                    }
                } catch (RuntimeException e) {
                    session.getTransaction().rollback();
                    session.clear();
                    throw e;
                }
                if (run.status.equals("ABORTED_CAP")) {
                    complete = false;
                }
            } catch (IOException | RuntimeException e) {
                log.error("Ensembl load failed for " + c.assembly(), e);
                run.status = "FAILED";
                run.note = e.toString() + " (nothing was written for this assembly; its rows are left out of the report)";
                // the transaction was rolled back, so what this assembly had worked out was not applied: drop it from the report
                run.rows.clear();
                run.result = null;
                run.input = null;
                run.byGene.clear();
                run.counts = null;
                run.transcriptCounts.clear();
                if (unmappedBefore != null) {
                    unmappedBiotypes.clear();
                    unmappedBiotypes.putAll(unmappedBefore);
                }
                complete = false;
            }
        }
        info[0] = info(pubs[0], releaseLines, check.untracked(), g2e == null ? "gene2ensembl not read" : g2e.description(), unmappedBiotypes);
        EnsemblLoadReport.RunInfo full = new EnsemblLoadReport.RunInfo(info[0].dryRun(), info[0].runMode(), info[0].maxRemovals(),
                info[0].publication(), info[0].managed(), info[0].releaseLines(), info[0].untracked(), frozenLines, info[0].ncbiEvidence(),
                unmappedBiotypes);
        if (!dryRun && g2e != null && runs.stream().anyMatch(r -> r.status.equals("LOADED"))) {
            session.beginTransaction();
            try {
                recordGene2Ensembl(g2ePath);
                session.getTransaction().commit();
            } catch (RuntimeException e) {
                session.getTransaction().rollback();
                throw e;
            }
        }
        Map<String, EnsemblOverview.Slice> after = new TreeMap<>(overviewBefore);   // aborted, skipped and failed assemblies: unchanged
        if (dryRun) {
            after.putAll(overviewProjected);
        } else {
            session.beginTransaction();
            try {
                for (EnsemblDatabase.AssemblyInfo a : tracked) {
                    after.put(a.code(), EnsemblOverview.snapshot(session, a));
                }
            } finally {
                session.getTransaction().rollback();
            }
        }
        EnsemblLoadReport.write(outputDirectory, full, runs, new EnsemblOverview(codes(tracked), overviewBefore, after, dryRun));
        log.info("Ensembl load finished: complete=" + complete);
        return complete;
    }

    private static List<String> codes(List<EnsemblDatabase.AssemblyInfo> tracked) {
        return tracked.stream().map(EnsemblDatabase.AssemblyInfo::code).sorted().toList();
    }

    private EnsemblLoadReport.RunInfo info(EnsemblDatabase.Publications pubs, List<String> releaseLines, List<String> untracked,
                                           String ncbiEvidence, Map<String, Integer> unmapped) {
        return new EnsemblLoadReport.RunInfo(dryRun, runMode.name(), maxRemovals, pubs.attribution(), pubs.managed(), releaseLines,
                untracked, List.of(), ncbiEvidence, unmapped);
    }

    /** Steps 3 to 8 for one assembly, inside the caller's transaction. */
    private void process(EnsemblDatabase.AssemblyInfo assembly, EnsemblDatabase.Publications pubs, AssemblyRun run,
                         AssemblyCheck check, EnsemblXrefFile xref, EnsemblTranscriptFastaFile fasta, NcbiEnsemblEvidence evidence,
                         Z11Z12Mapping mapping, Path xrefFile, Path cdnaFile, Map<String, Integer> unmappedBiotypes) {
        EnsemblGeneMatcher.Input input = EnsemblDatabase.matcherInput(assembly, pubs, fasta.geneBiotypes(), xref, evidence, mapping);
        Result result = EnsemblGeneMatcher.match(input);
        run.input = input;
        run.result = result;
        EnsemblLoadReport.addGeneRows(run);
        if (dryRun) {
            run.status = "DRY_RUN";
        }
        if (result.exceedsRemovalCap(maxRemovals)) {
            run.status = "ABORTED_CAP";
            run.note = String.format("%d removals = %.2f%% of %d owned links, at or above MAX_REMOVALS %d%%. Rolled back; nothing was written for this assembly.",
                    result.removals().size(), result.removalPercent(), result.ownedLinks(), maxRemovals);
            return;
        }
        // the transcripts of the genes that carry an ENSDARG (the matcher's result; the gene load does not change it)
        Map<String, Set<String>> loaded = new TreeMap<>();
        for (String pair : result.transcriptPairs()) {
            String[] p = pair.split("\\|");
            loaded.computeIfAbsent(p[0], k -> new TreeSet<>()).add(p[1]);
        }
        // the deletions of transcripts left on a gene that lost the ENSDARG are planned before anything is written, so that
        // the transcript cap can stop the assembly like the link cap
        EnsemblTranscriptDeletion.Plan plan = EnsemblTranscriptLoader.plan(assembly, pubs.managed(), fasta, loaded, biotypeOverrides);
        run.transcriptDeletions = plan.deletions();
        run.ownedTranscripts = plan.ownedTranscripts();
        if (plan.exceedsCap(maxRemovals)) {
            run.status = "ABORTED_CAP";
            run.note = String.format("%d transcript deletions = %.2f%% of %d load-owned transcripts, at or above MAX_REMOVALS %d%%. Rolled back; nothing was written for this assembly.",
                    plan.deletions(), plan.percent(), plan.ownedTranscripts(), maxRemovals);
            return;
        }
        run.counts = EnsemblGeneLoader.apply(assembly, pubs, result);

        // step 6: transcripts of the genes that carry an ENSDARG, held where the matcher rejected the gene
        Map<String, Set<String>> held = new TreeMap<>();
        Map<String, String> blockedByManual = new TreeMap<>();
        for (PairResult p : result.pairs()) {
            if (!loaded.containsKey(p.ensdarg())) {
                held.computeIfAbsent(p.ensdarg(), k -> new TreeSet<>()).add(p.zdbId());
                if (p.outcome() == EnsemblGeneMatcher.PairOutcome.BLOCKED_BY_MANUAL_LINK) {
                    blockedByManual.merge(p.ensdarg(), p.zdbId() + " by " + p.blockedBy(), (x, y) -> x + ", " + y);
                }
            }
        }
        Map<String, String> removedNotes = new TreeMap<>();
        for (EnsemblGeneMatcher.LinkResult l : result.links()) {
            if (l.action() == EnsemblGeneMatcher.Action.REMOVE_LINK) {
                removedNotes.merge(l.ensdarg(), l.zdbId() + " (" + l.reason() + ")", (a, b) -> a + ", " + b);
            }
        }
        Map<String, String> types = new HashMap<>(), symbols = new HashMap<>();
        input.zfinGenes().forEach((k, g) -> {
            types.put(k, g.type());
            symbols.put(k, g.symbol());
        });
        EnsemblTranscriptLoader.load(assembly, pubs.attribution(), fasta, loaded, held, blockedByManual, removedNotes, types, symbols, biotypeOverrides,
                run.rows, run.transcriptCounts, unmappedBiotypes, plan);
        run.byGene = EnsemblByGene.rows(run.assembly, input, result, xref);
        if (!dryRun) {
            record(assembly, check, xrefFile, EnsemblXrefGuard.notes(run.assembly, xref.ensdargCount()), check.release().xrefPath());
            record(assembly, check, cdnaFile, run.assembly + ", " + fasta.entries().size() + " transcripts", check.release().cdnaPath());
        }
    }

    // ---------------------------------------------------------------- files

    private EnsemblSpeciesManifest readManifest() throws IOException {
        if (speciesJson != null) {
            try (InputStream in = Files.newInputStream(speciesJson)) {
                return EnsemblSpeciesManifest.read(in);
            }
        }
        String speciesUrl = fetchUrl("species.json");
        log.info("Reading " + speciesUrl);
        try (InputStream in = new ResumingHttpStream(speciesUrl)) {
            return EnsemblSpeciesManifest.read(in);   // stops after the Danio_rerio entry; the rest is never read
        }
    }

    /**
     * A GET that survives the server (or a proxy) closing a long, slow connection early: when the body ends before the
     * announced Content-Length, or the read fails, it reconnects with a Range header from where it stopped.
     */
    static class ResumingHttpStream extends InputStream {
        private final String url;
        private HttpURLConnection conn;
        private InputStream in;
        private long position = 0;
        private long length = -1;
        private int failures = 0;

        ResumingHttpStream(String url) {
            this.url = url;
        }

        private void open() throws IOException {
            java.net.URLConnection opened = URI.create(url).toURL().openConnection();
            if (!(opened instanceof HttpURLConnection)) {   // a file: mirror (ENSEMBL_BASE_URL) has nothing to resume
                in = opened.getInputStream();
                length = -2;
                return;
            }
            conn = (HttpURLConnection) opened;
            conn.setConnectTimeout(60000);
            conn.setReadTimeout(120000);
            if (position > 0) {
                conn.setRequestProperty("Range", "bytes=" + position + "-");
            }
            in = conn.getInputStream();
            if (position > 0 && conn.getResponseCode() != 206) {
                // the server or a proxy ignored the Range header and sent the whole body: skip what the reader already has
                // (appending it from byte 0 would splice the document)
                long toSkip = position;
                while (toSkip > 0) {
                    long n = in.skip(toSkip);
                    if (n <= 0) {
                        if (in.read() < 0) {
                            throw new IOException("The answer to the resume of " + url + " ended before byte " + position);
                        }
                        n = 1;
                    }
                    toSkip -= n;
                }
            }
            if (length < 0) {
                length = conn.getContentLengthLong();
            }
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            while (true) {
                try {
                    if (in == null) {
                        open();
                    }
                    int n = in.read(b, off, len);
                    if (n > 0) {
                        position += n;
                        return n;
                    }
                    if (length < 0 || position >= length) {
                        return -1;
                    }
                } catch (IOException e) {
                    if (length == -2) {
                        throw e;   // a file: stream cannot be resumed
                    }
                    // fall through to reconnect
                }
                if (++failures > 20) {
                    throw new IOException("Giving up reading " + url + " at byte " + position + " of " + length);
                }
                close0();
            }
        }

        private void close0() {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (IOException ignored) {
            }
            if (conn != null) {
                conn.disconnect();
            }
            in = null;
            conn = null;
        }

        @Override
        public void close() {
            close0();
        }
    }

    /** The Ensembl URL of a file: what the run is recorded against, whatever {@code ENSEMBL_BASE_URL} says. */
    private static String base(String relativePath) {
        return EnsemblSpeciesManifest.BASE_URL + relativePath;
    }

    /** Where a file is fetched from: {@link #base} with the EBI base replaced by {@code ENSEMBL_BASE_URL}, if one is set. */
    String fetchUrl(String relativePath) {
        return rewrite(base(relativePath), fetchBase);
    }

    /**
     * {@code url} (an address under {@link EnsemblSpeciesManifest#BASE_URL}) with that base replaced by {@code base}
     * (a trailing slash is optional); {@code url} itself when {@code base} is blank. With a base set, a url that is
     * not under the EBI base is an error.
     */
    static String rewrite(String url, String base) {
        if (base == null || base.isBlank()) {
            return url;
        }
        if (!url.startsWith(EnsemblSpeciesManifest.BASE_URL)) {
            throw new IllegalStateException("ENSEMBL_BASE_URL is set, but " + url + " does not start with "
                    + EnsemblSpeciesManifest.BASE_URL + ", so it cannot be rewritten");
        }
        String trimmed = base.trim();
        return (trimmed.endsWith("/") ? trimmed : trimmed + "/") + url.substring(EnsemblSpeciesManifest.BASE_URL.length());
    }

    /** The file in the download directory, fetched and md5-checked against the release folder's md5sum.txt if it is not already there. */
    private Path fetch(AssemblyCheck c, EnsemblDatabase.AssemblyInfo assembly, String name, String relativePath) throws IOException {
        Path local = downloadDir.resolve(assembly.code() + "." + name);
        String expected = expectedMd5(c.release(), name);
        if (Files.isRegularFile(local) && md5(local).equals(expected)) {
            return local;
        }
        String url = fetchUrl(relativePath);
        log.info(url.equals(base(relativePath)) ? "Downloading " + url : "Downloading " + url + " (for " + base(relativePath) + ")");
        new DownloadService().downloadFileIfChanged(local.toFile(), new URL(url));
        String got = md5(local);
        if (!got.equals(expected)) {
            throw new IOException(local + ": md5 " + got + " is not the " + expected + " in " + base(c.release().folder()) + "md5sum.txt");
        }
        return local;
    }

    private String expectedMd5(EnsemblSpeciesManifest.Release release, String name) throws IOException {
        URL url = new URL(fetchUrl(release.folder() + "md5sum.txt"));
        log.info("Reading " + url);
        try (var in = url.openStream()) {
            for (String line : new String(in.readAllBytes()).split("\n")) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length == 2 && parts[1].equals(name)) {
                    return parts[0];
                }
            }
        }
        throw new IOException(url + " has no " + name);
    }

    private Path gene2ensembl() throws IOException {
        if (gene2ensemblFile != null) {
            return gene2ensemblFile;
        }
        Path local = downloadDir.resolve("gene2ensembl.gz");
        log.info("Downloading " + GENE2ENSEMBL_URL);
        new DownloadService().downloadFileIfChanged(local.toFile(), new URL(GENE2ENSEMBL_URL));
        return local;
    }

    private Path frozenFile(String name) {
        return frozenDir.resolve(name);
    }

    /** The frozen file must be in place with the expected md5; no skipping and no fallback. */
    void checkFrozenInputs() throws IOException {
        for (String[] f : new String[][]{{HISTORY_FILE, HISTORY_MD5}}) {
            Path p = frozenFile(f[0]);
            if (!Files.isRegularFile(p)) {
                throw new IllegalStateException("Frozen input missing: expected " + p + " (uncompressed md5 " + f[1]
                        + "). Copy it there from ZFIN-10629's attachments; the directory is the property ENSEMBL_FROZEN_INPUT_DIR.");
            }
            String got = contentMd5(p);
            if (!got.equals(f[1])) {
                throw new IllegalStateException("Frozen input " + p + " has uncompressed md5 " + got + ", expected " + f[1]);
            }
        }
    }

    /** The frozen input's md5 and size, for the report. */
    private List<String> frozenInputLines() throws IOException {
        Path p = frozenFile(HISTORY_FILE);
        return List.of(p.getFileName() + " uncompressed md5 " + contentMd5(p) + " (" + Files.size(p) + " bytes)");
    }

    /** md5 of the decompressed content (the gzip header's timestamp and name do not matter): like {@code zcat f | md5sum}. */
    static String contentMd5(Path file) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
            return md5(in);
        }
    }

    static String md5(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return md5(in);
        }
    }

    private static String md5(InputStream in) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) > 0; ) {
                digest.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Step 8: logs the file against the load's load_file, so the release counts as processed once this transaction commits. */
    private void record(EnsemblDatabase.AssemblyInfo assembly, AssemblyCheck check, Path file, String notes, String relativePath) {
        recordFile(file, base(relativePath), check.release().release(), notes, new java.util.Date());
    }

    /**
     * gene2ensembl is logged like the Ensembl files: its source URL, md5, size and the date NCBI gave it (the download
     * stamps the local copy with the server's Last-Modified). It has no release; the log row's date is the NCBI file date.
     */
    private void recordGene2Ensembl(Path file) {
        String source = gene2ensemblFile != null ? file.toUri().toString() : GENE2ENSEMBL_URL;
        recordFile(file, source, null, "gene2ensembl, NCBI file date " + new java.util.Date(file.toFile().lastModified()).toInstant()
                + ", taxon " + Gene2EnsemblFile.ZEBRAFISH_TAXON, new java.util.Date(file.toFile().lastModified()));
    }

    private void recordFile(Path file, String source, String release, String notes, java.util.Date fileDate) {
        Session session = HibernateUtil.currentSession();
        Load load = session.createQuery("from Load where name = :name", Load.class).setParameter("name", EnsemblDatabase.LOAD_NAME).uniqueResult();
        LoadFile loadFile = session.createQuery("from LoadFile where load = :load and source = :source", LoadFile.class)
                .setParameter("load", load).setParameter("source", source).uniqueResult();
        if (loadFile == null) {
            loadFile = new LoadFile();
            loadFile.setLoad(load);
            loadFile.setSource(source);
            session.persist(loadFile);
        }
        LoadFileLog log = new LoadFileLog();
        log.setLoadName(EnsemblDatabase.LOAD_NAME);
        log.setFilename(file.getFileName().toString());
        log.setSource(source);
        log.setDate(fileDate);
        log.setSize(file.toFile().length());
        log.setMd5(md5Quiet(file));
        log.setPath(file.toAbsolutePath().toString());
        log.setDownloadDate(new java.util.Date());
        log.setReleaseNumber(release);
        log.setNotes(notes + (dryRun ? "" : ", processed"));
        log.setProcessedDate(new java.util.Date());
        log.setLoadFile(loadFile);
        session.persist(log);
    }

    private static String md5Quiet(Path f) {
        try {
            return md5(f);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
