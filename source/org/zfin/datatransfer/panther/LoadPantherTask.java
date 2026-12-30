package org.zfin.datatransfer.panther;

import lombok.extern.log4j.Log4j2;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.hibernate.Session;
import org.zfin.datatransfer.panther.LoadPantherReport.Skipped;
import org.zfin.datatransfer.panther.LoadPantherReport.Status;
import org.zfin.datatransfer.panther.PantherInputCheck.RefusedInputException;
import org.zfin.datatransfer.panther.PantherLinkDiff.Change;
import org.zfin.datatransfer.panther.PantherLinkDiff.ExistingLink;
import org.zfin.datatransfer.panther.PantherLinkDiff.Outcome;
import org.zfin.datatransfer.persistence.LoadFile;
import org.zfin.datatransfer.persistence.LoadFileLog;
import org.zfin.datatransfer.persistence.LoadFileRegistry;
import org.zfin.framework.HibernateUtil;
import org.zfin.ontology.datatransfer.AbstractScriptWrapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Panther load (Load-Panther_m job): the PANTHER family ID of each ZFIN gene, as a db_link under the PANTHER
 * foreign database, from PANTHER's zebrafish sequence classification file.
 *
 * <p>It works out the difference between the file and the links the load owns (those attributed to the load's
 * publication, from load_publication) and applies only that, in one transaction: new pairs get a link, owned links
 * whose pair left the file are deleted through zdb_active_data, links that are in both are not touched. A link with
 * any other attribution belongs to a curator: it is never deleted, and a curator link the file confirms gains the
 * load's attribution (see {@link PantherLinkDiff} for the rules).
 *
 * <p>Environment:
 * <ul>
 *   <li>{@code DRY_RUN}: anything but {@code false} makes the real writes and rolls them back (the default).</li>
 *   <li>{@code MAX_REMOVALS}: percent of the owned links a run may remove, default 10; more rolls back and fails.</li>
 *   <li>{@code PANTHER_RELEASE}: the PANTHER release to download, for example 12.0. Required unless {@code PANTHER_URL}
 *       or {@code PANTHER_FILE} says it.</li>
 *   <li>{@code PANTHER_URL}: the whole download URL, instead of the one built from the release.</li>
 *   <li>{@code PANTHER_FILE}: a file to read instead of downloading one.</li>
 * </ul>
 *
 * <p>Writes {@code panther_load_report.html} and {@code panther_load_changes.csv} to the working directory, also when
 * it fails. Exits 1 on a refused file, a removal cap hit, or any error. By hand:
 * {@code PANTHER_RELEASE=12.0 DRY_RUN=false gradle loadPanther}.
 */
@Log4j2
public class LoadPantherTask extends AbstractScriptWrapper {

    static final String LOAD_NAME = "Panther";
    static final String FOREIGN_DB_NAME = "PANTHER";
    static final String HTML_REPORT_FILE = "panther_load_report.html";
    static final String CSV_REPORT_FILE = "panther_load_changes.csv";
    static final double DEFAULT_MAX_REMOVALS = 10;

    private static final String URL_TEMPLATE =
            "https://data.pantherdb.org/ftp/sequence_classifications/%s/PANTHER_Sequence_Classification_files/PTHR%s_zebrafish";
    private static final Pattern RELEASE = Pattern.compile("(?:/|PTHR)(\\d+\\.\\d+)(?:/|_zebrafish)");

    private final boolean dryRun;
    private final double maxRemovals;
    private final String url;
    private final Path file;
    private final String release;
    private final Path outputDirectory;

    LoadPantherTask(boolean dryRun, double maxRemovals, String url, Path file, String release, Path outputDirectory) {
        this.dryRun = dryRun;
        this.maxRemovals = maxRemovals;
        this.url = url;
        this.file = file;
        this.release = release;
        this.outputDirectory = outputDirectory;
    }

    public static void main(String[] args) throws IOException {
        boolean dryRun = !"false".equalsIgnoreCase(env("DRY_RUN"));
        double maxRemovals = parseMaxRemovals(env("MAX_REMOVALS"));
        String release = env("PANTHER_RELEASE");
        String url = env("PANTHER_URL");
        String filePath = env("PANTHER_FILE");
        if (url.isEmpty() && filePath.isEmpty()) {
            if (release.isEmpty()) {
                fail("Set PANTHER_RELEASE (for example 12.0), PANTHER_URL or PANTHER_FILE.");
            }
            url = urlFor(release);
        }
        Path file = null;
        if (!filePath.isEmpty()) {
            file = Paths.get(filePath);
            if (!Files.isRegularFile(file)) {
                fail("PANTHER_FILE is not a file: " + filePath);
            }
        }
        // the release the URL or file name says wins over PANTHER_RELEASE, which the Jenkins job always sets
        String named = releaseOf(!url.isEmpty() ? url : file.getFileName().toString());
        if (named != null) {
            release = named;
        }
        LoadPantherTask task = new LoadPantherTask(dryRun, maxRemovals, url.isEmpty() ? null : url, file, release, Paths.get("."));
        task.initAll();
        System.exit(task.run().succeeded() ? 0 : 1);
    }

    static String urlFor(String release) {
        return String.format(URL_TEMPLATE, release, release);
    }

    /** The release in a PANTHER URL or file name ({@code .../12.0/...}, {@code PTHR12.0_zebrafish}), or null. */
    static String releaseOf(String urlOrName) {
        Matcher m = RELEASE.matcher(urlOrName);
        return m.find() ? m.group(1) : null;
    }

    static double parseMaxRemovals(String value) {
        if (value.isEmpty()) {
            return DEFAULT_MAX_REMOVALS;
        }
        try {
            double percent = Double.parseDouble(value);
            if (percent >= 0 && percent <= 100) {
                return percent;
            }
        } catch (NumberFormatException e) {
            // falls through
        }
        fail("MAX_REMOVALS must be a percentage from 0 to 100, got '" + value + "'");
        return 0;
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null ? "" : value.trim();
    }

    private static void fail(String message) {
        System.err.println(message);
        System.exit(1);
    }

    Status run() throws IOException {
        log.info("Panther load: dryRun=" + dryRun + " maxRemovals=" + maxRemovals + "% release=" + release
                + " source=" + (url != null ? url : file));
        Session session = HibernateUtil.currentSession();
        session.beginTransaction();

        Status status = Status.FAILED;
        String message = null;
        PantherFile.Parsed parsed = null;
        PantherLinkDiff diff = null;
        List<Skipped> skipped = new ArrayList<>();
        String pubId = null;
        Path input = file;
        try {
            if (input == null) {
                input = download(url, outputDirectory.resolve(Paths.get(url).getFileName().toString()));
            }
            try (var reader = Files.newBufferedReader(input, StandardCharsets.UTF_8)) {
                parsed = PantherFile.parse(reader);
            }
            log.info("Panther file " + input + ": " + parsed.lines() + " lines, " + parsed.entries().size() + " pairs, "
                    + parsed.notZfin() + " not for a ZFIN gene, " + parsed.rejected().size() + " unreadable");
            PantherInputCheck.check(parsed);

            Db db = new Db(session);
            pubId = db.loadPublication();
            String fdbcont = db.foreignDbContains();
            Set<String> genes = db.genes();
            List<PantherFile.Entry> loadable = new ArrayList<>();
            for (PantherFile.Entry entry : parsed.entries()) {
                if (genes.contains(entry.geneZdbId())) {
                    loadable.add(entry);
                } else {
                    skipped.add(new Skipped(entry.geneZdbId(), entry.pantherId()));
                }
            }
            diff = PantherLinkDiff.diff(loadable, db.existingLinks(fdbcont), pubId);
            logCounts(diff, skipped.size());

            if (diff.exceedsRemovalCap(maxRemovals)) {
                status = Status.REMOVAL_CAP_EXCEEDED;
                message = diff.removals() + " removals are " + String.format("%.1f", diff.removals() * 100.0 / diff.ownedBefore())
                        + "% of the " + diff.ownedBefore() + " links the load owns; the limit is " + maxRemovals
                        + "%. Check the file and the release; if the drop is right, raise MAX_REMOVALS and run again.";
                session.getTransaction().rollback();
            } else {
                db.apply(diff, fdbcont, pubId);
                db.verify(diff, fdbcont, pubId);
                if (dryRun) {
                    session.getTransaction().rollback();
                    status = Status.DRY_RUN_OK;
                } else {
                    recordRun(session, input, parsed, diff, pubId);
                    session.getTransaction().commit();
                    status = Status.LOADED;
                }
            }
        } catch (RefusedInputException e) {
            rollBack(session);
            status = Status.INPUT_REFUSED;
            message = e.getMessage();
        } catch (Exception e) {
            rollBack(session);
            status = Status.FAILED;
            message = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.error("Panther load failed", e);
        }
        log.info("Panther load finished: " + status + (message == null ? "" : " - " + message));
        writeReports(status, message, input, pubId, parsed, diff, skipped);
        return status;
    }

    private static void rollBack(Session session) {
        if (session.getTransaction().isActive()) {
            session.getTransaction().rollback();
        }
    }

    private static void logCounts(PantherLinkDiff diff, int skipped) {
        log.info("ZFIN-10368: panther owned=" + diff.ownedBefore() + " added=" + diff.count(Outcome.ADDED)
                + " removed=" + diff.count(Outcome.REMOVED) + " kept=" + diff.count(Outcome.KEPT)
                + " loadAttributionAdded=" + diff.count(Outcome.LOAD_ATTRIBUTION_ADDED)
                + " loadAttributionRemoved=" + diff.count(Outcome.LOAD_ATTRIBUTION_REMOVED)
                + " manualNotInFile=" + diff.count(Outcome.MANUAL_LINK_NOT_IN_FILE) + " skippedNotAGene=" + skipped);
    }

    /**
     * Downloads {@code source} (an http(s) or file: URL) to {@code target}. A file shorter than the server said it would be is an error: reading
     * a cut-off file as the whole set would remove every link after the cut.
     */
    static Path download(String source, Path target) throws IOException {
        URLConnection connection = new URL(source).openConnection();
        connection.setConnectTimeout(30_000);
        connection.setReadTimeout(120_000);
        long expected = connection.getContentLengthLong();
        try (InputStream in = connection.getInputStream()) {
            Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IOException("PANTHER download failed: " + source + " -- " + e.getMessage(), e);
        }
        long size = Files.size(target);
        if (expected >= 0 && size != expected) {
            throw new IOException("PANTHER download is incomplete: " + source + " should be " + expected + " bytes, got " + size);
        }
        return target;
    }

    /** Logs the run against the file's load_file, so the load's history shows what was read and when. */
    private void recordRun(Session session, Path input, PantherFile.Parsed parsed, PantherLinkDiff diff, String pubId) throws IOException {
        String source = url != null ? url : org.zfin.datatransfer.persistence.LoadFileRegistry.MANUAL_UPLOAD_SOURCE;
        LoadFile loadFile = LoadFileRegistry.getOrCreate(session, LOAD_NAME, source, null);
        LoadFileLog fileLog = new LoadFileLog();
        fileLog.setLoadFile(loadFile);
        fileLog.setLoadName(loadFile.getLoad().getName());
        fileLog.setSource(source);
        fileLog.setFilename(input.getFileName().toString());
        fileLog.setPath(input.toAbsolutePath().toString());
        fileLog.setDate(new Date());
        fileLog.setDownloadDate(url != null ? new Date() : null);
        fileLog.setSize(Files.size(input));
        fileLog.setMd5(md5(input));
        fileLog.setReleaseNumber(release);
        fileLog.setNotes(parsed.entries().size() + " pairs; added " + diff.count(Outcome.ADDED) + ", removed " + diff.count(Outcome.REMOVED)
                + ", kept " + diff.count(Outcome.KEPT) + ", load attribution added " + diff.count(Outcome.LOAD_ATTRIBUTION_ADDED)
                + ", removed " + diff.count(Outcome.LOAD_ATTRIBUTION_REMOVED) + "; attributed to " + pubId);
        fileLog.setProcessedDate(new Date());
        session.persist(fileLog);
    }

    static String md5(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    digest.update(buffer, 0, n);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void writeReports(Status status, String message, Path input, String pubId, PantherFile.Parsed parsed,
                              PantherLinkDiff diff, List<Skipped> skipped) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(outputDirectory.resolve(CSV_REPORT_FILE), StandardCharsets.UTF_8);
             CSVPrinter csv = new CSVPrinter(out, CSVFormat.DEFAULT)) {
            csv.printRecord("outcome", "gene", "panther_id", "db_link", "other_attributions");
            if (diff != null) {
                for (Change c : diff.changes()) {
                    if (c.outcome() != Outcome.KEPT) {
                        csv.printRecord(c.outcome(), c.geneZdbId(), c.pantherId(), c.linkZdbId() == null ? "" : c.linkZdbId(),
                                String.join(" ", c.otherPubs()));
                    }
                }
            }
            for (Skipped s : skipped) {
                csv.printRecord("SKIPPED_NOT_A_GENE", s.geneZdbId(), s.pantherId(), "", "");
            }
            if (parsed != null) {
                for (PantherFile.Rejected r : parsed.rejected()) {
                    csv.printRecord("REJECTED", "line " + r.lineNumber(), r.reason(), "", "");
                }
            }
        }
        new LoadPantherReport().write(outputDirectory.resolve(HTML_REPORT_FILE).toFile(), status, message, dryRun,
                input == null ? "(none)" : input.toString() + (release == null ? "" : ", release " + release), pubId, maxRemovals,
                parsed, diff, skipped);
    }

    // ---- the database ---------------------------------------------------------------------------------------------

    /** All the SQL, on the session's connection so that it shares the run's one transaction. */
    private static final class Db {
        private final Session session;

        Db(Session session) {
            this.session = session;
        }

        private <T> T work(SqlWork<T> work) {
            Object[] result = new Object[1];
            session.doWork(connection -> {
                try {
                    result[0] = work.run(connection);
                } catch (SQLException e) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
            });
            @SuppressWarnings("unchecked") T t = (T) result[0];
            return t;
        }

        /** The one load-managed publication the Panther load has in load_publication. */
        String loadPublication() {
            List<String> pubs = work(c -> strings(c, "select lp.lp_pub_zdb_id from load_publication lp "
                    + "join load l on l.ld_id = lp.lp_ld_id where l.ld_name = '" + LOAD_NAME + "' and lp.lp_load_managed order by 1"));
            if (pubs.size() != 1) {
                throw new IllegalStateException("load_publication must list exactly one load-managed publication for the "
                        + LOAD_NAME + " load, found " + pubs);
            }
            return pubs.get(0);
        }

        String foreignDbContains() {
            List<String> ids = work(c -> strings(c, "select fc.fdbcont_zdb_id from foreign_db_contains fc "
                    + "join foreign_db f on f.fdb_db_pk_id = fc.fdbcont_fdb_db_id where f.fdb_db_name = '" + FOREIGN_DB_NAME + "'"));
            if (ids.size() != 1) {
                throw new IllegalStateException("Expected exactly one foreign_db_contains for " + FOREIGN_DB_NAME + ", found " + ids);
            }
            return ids.get(0);
        }

        Set<String> genes() {
            return new HashSet<>(work(c -> strings(c, "select mrkr_zdb_id from marker where mrkr_type = 'GENE'")));
        }

        List<ExistingLink> existingLinks(String fdbcont) {
            return work(c -> {
                Map<String, Set<String>> attributions = new HashMap<>();
                try (PreparedStatement ps = c.prepareStatement("select r.recattrib_data_zdb_id, r.recattrib_source_zdb_id "
                        + "from record_attribution r join db_link d on d.dblink_zdb_id = r.recattrib_data_zdb_id "
                        + "where d.dblink_fdbcont_zdb_id = ?")) {
                    ps.setString(1, fdbcont);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            attributions.computeIfAbsent(rs.getString(1), k -> new TreeSet<>()).add(rs.getString(2));
                        }
                    }
                }
                List<ExistingLink> links = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("select dblink_zdb_id, dblink_linked_recid, dblink_acc_num "
                        + "from db_link where dblink_fdbcont_zdb_id = ? order by dblink_zdb_id")) {
                    ps.setString(1, fdbcont);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            links.add(new ExistingLink(rs.getString(1), rs.getString(2), rs.getString(3),
                                    attributions.getOrDefault(rs.getString(1), Set.of())));
                        }
                    }
                }
                return links;
            });
        }

        void apply(PantherLinkDiff diff, String fdbcont, String pubId) {
            work(c -> {
                // deleting from zdb_active_data takes the db_link and its attributions with it (ON DELETE CASCADE)
                try (PreparedStatement ps = c.prepareStatement("delete from zdb_active_data where zactvd_zdb_id = ?")) {
                    for (Change change : diff.changes(Outcome.REMOVED)) {
                        ps.setString(1, change.linkZdbId());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                try (PreparedStatement ps = c.prepareStatement("delete from record_attribution "
                        + "where recattrib_data_zdb_id = ? and recattrib_source_zdb_id = ?")) {
                    for (Change change : diff.changes(Outcome.LOAD_ATTRIBUTION_REMOVED)) {
                        ps.setString(1, change.linkZdbId());
                        ps.setString(2, pubId);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                try (PreparedStatement ps = c.prepareStatement("insert into record_attribution "
                        + "(recattrib_data_zdb_id, recattrib_source_zdb_id) values (?, ?)")) {
                    for (Change change : diff.changes(Outcome.LOAD_ATTRIBUTION_ADDED)) {
                        ps.setString(1, change.linkZdbId());
                        ps.setString(2, pubId);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                try (PreparedStatement id = c.prepareStatement("select get_id('DBLINK')");
                     PreparedStatement active = c.prepareStatement("insert into zdb_active_data (zactvd_zdb_id) values (?)");
                     PreparedStatement link = c.prepareStatement("insert into db_link (dblink_linked_recid, dblink_acc_num, dblink_zdb_id, "
                             + "dblink_acc_num_display, dblink_fdbcont_zdb_id) values (?, ?, ?, ?, ?)");
                     PreparedStatement attribution = c.prepareStatement("insert into record_attribution "
                             + "(recattrib_data_zdb_id, recattrib_source_zdb_id) values (?, ?)")) {
                    for (Change change : diff.changes(Outcome.ADDED)) {
                        String newId;
                        try (ResultSet rs = id.executeQuery()) {
                            rs.next();
                            newId = rs.getString(1);
                        }
                        active.setString(1, newId);
                        active.addBatch();
                        link.setString(1, change.geneZdbId());
                        link.setString(2, change.pantherId());
                        link.setString(3, newId);
                        link.setString(4, change.pantherId());
                        link.setString(5, fdbcont);
                        link.addBatch();
                        attribution.setString(1, newId);
                        attribution.setString(2, pubId);
                        attribution.addBatch();
                    }
                    active.executeBatch();
                    link.executeBatch();
                    attribution.executeBatch();
                }
                return null;
            });
        }

        /**
         * Counts the links the load owns after the writes and checks them against what the diff says they should be.
         * A difference means something other than the diff changed the data (a trigger, say), so the run must not commit.
         */
        void verify(PantherLinkDiff diff, String fdbcont, String pubId) {
            int expected = diff.ownedBefore() - diff.count(Outcome.REMOVED) - diff.count(Outcome.LOAD_ATTRIBUTION_REMOVED)
                    + diff.count(Outcome.LOAD_ATTRIBUTION_ADDED) + diff.count(Outcome.ADDED);
            int actual = work(c -> {
                try (PreparedStatement ps = c.prepareStatement("select count(*) from db_link d where d.dblink_fdbcont_zdb_id = ? "
                        + "and exists (select 1 from record_attribution r where r.recattrib_data_zdb_id = d.dblink_zdb_id "
                        + "and r.recattrib_source_zdb_id = ?)")) {
                    ps.setString(1, fdbcont);
                    ps.setString(2, pubId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        return rs.getInt(1);
                    }
                }
            });
            if (expected != actual) {
                throw new IllegalStateException("After the writes the load owns " + actual + " links, expected " + expected);
            }
        }

        private static List<String> strings(Connection c, String sql) throws SQLException {
            List<String> values = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    values.add(rs.getString(1));
                }
            }
            return values;
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }
}
