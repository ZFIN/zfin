package org.zfin.datatransfer.ensembl;

import org.hibernate.Session;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.zfin.repository.RepositoryFactory.getInfrastructureRepository;

/**
 * Deleting the transcript of an ENSDARG that no longer has its gene (the link was removed, or the ENSDARG moved to another
 * gene). The load deletes only what it owns, the same principle as for manual ENSDARG links.
 *
 * <p><b>What the load owns.</b> A transcript the load created carries exactly: the marker and transcript rows (owner
 * {@link EnsemblTranscriptLoader#OWNER_ZDB_ID}), one "gene produces transcript" relationship with the transcript as its second
 * marker, one {@code Ensembl_Trans} link (the ENSDART), attributions to the load's publications only, and audit rows from creation.
 *
 * <p><b>"Curation hanging off a transcript"</b> is anything else: another owner, another attribution (on the transcript, its
 * relationship or its link), another relationship on either side, another link, or <em>any</em> row in <em>any</em> table that
 * has a foreign key to {@code marker} or {@code zdb_active_data} and points at the transcript (aliases, notes, constructs, SNP
 * rows, expression, sequence, annotations, ...). The tables are read from {@code pg_constraint} at run time, so a table added
 * later is covered. This matters because almost all of those foreign keys are {@code ON DELETE CASCADE}: deleting the
 * transcript's {@code zdb_active_data} row would silently destroy them, and the others would fail the delete halfway through.
 * Not covered: a transcript ID stored in a column that has no foreign key (nothing can enumerate those; the code was searched,
 * see the PR notes).
 */
final class EnsemblTranscriptDeletion {

    private EnsemblTranscriptDeletion() {
    }

    enum Kind {MOVED, UNLINKED}

    /** An existing transcript whose ENSDARG no longer has its gene: {@code newGene} is the gene it is on now (MOVED), or null. */
    record Candidate(String ensdarg, String ensdart, String transcript, Kind kind, Set<String> producedBy, String newGene) {
    }

    /** What the guard found on one transcript. {@code otherAttributions} are publications not in the load's set. */
    record Facts(String owner, String type, Set<String> attributions, List<String> otherRelationships,
                 List<String> otherLinks, Set<String> referencingTables) {
    }

    /** The decision for one candidate: no holds means the load deletes it. */
    record Decision(Candidate candidate, List<String> holds, List<String> alsoDelete) {
        boolean deletable() {
            return holds.isEmpty();
        }
    }

    /** All decisions of an assembly and the number of load-owned transcripts the cap is measured against. */
    record Plan(List<Decision> decisions, long ownedTranscripts, int keptForOtherAssembly) {
        static final Plan EMPTY = new Plan(List.of(), 0, 0);

        Plan(List<Decision> decisions, long ownedTranscripts) {
            this(decisions, ownedTranscripts, 0);
        }

        int deletions() {
            return (int) decisions.stream().filter(Decision::deletable).count();
        }

        int blocked() {
            return decisions.size() - deletions();
        }

        boolean exceedsCap(int maxPercent) {
            return EnsemblTranscriptDeletion.exceedsCap(deletions(), ownedTranscripts, maxPercent);
        }

        double percent() {
            return ownedTranscripts == 0 ? 0 : 100.0 * deletions() / ownedTranscripts;
        }
    }

    /** At or above {@code maxPercent} of the load-owned transcripts aborts (the same rule as the link cap). */
    static boolean exceedsCap(int deletions, long ownedTranscripts, int maxPercent) {
        return deletions > 0 && (long) deletions * 100 >= (long) maxPercent * ownedTranscripts;
    }

    /** The guard as a pure function: why this transcript must not be deleted (empty: it may be). */
    static List<String> holds(Facts f, Set<String> loadPubs) {
        List<String> holds = new ArrayList<>();
        if (!"TSCRIPT".equals(f.type())) {
            holds.add("it is not a transcript marker (" + f.type() + ")");
        }
        if (!EnsemblTranscriptLoader.OWNER_ZDB_ID.equals(f.owner())) {
            holds.add("owner is " + f.owner() + ", not the load's " + EnsemblTranscriptLoader.OWNER_ZDB_ID);
        }
        for (String pub : new TreeSet<>(f.attributions())) {
            if (!loadPubs.contains(pub)) {
                holds.add("attributed to " + pub + ", not a load publication");
            }
        }
        f.otherRelationships().forEach(r -> holds.add("relationship " + r));
        f.otherLinks().forEach(l -> holds.add("db_link " + l));
        for (String t : f.referencingTables()) {
            holds.add("referenced from " + t);
        }
        return holds;
    }

    // tables whose rows on a load-created transcript are expected and are checked individually (or deleted with it);
    // zdb_replaced_data: the load writes (old -> new) when an ENSDARG moves, and its new-ID foreign key cascades
    static final Set<String> EXPECTED_TABLES = Set.of("transcript", "marker", "marker_relationship", "db_link",
            "record_attribution", "marker_history_audit", "zdb_replaced_data");

    /** Every column with a foreign key to marker or zdb_active_data, from the catalog: "table.column". */
    static List<String> referencingColumns(Session session) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = session.createNativeQuery("""
                select distinct cast(cast(c.conrelid as regclass) as text), a.attname
                  from pg_constraint c join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any (c.conkey)
                 where c.contype = 'f' and c.confrelid in (to_regclass('marker'), to_regclass('zdb_active_data'))
                 order by 1, 2""").getResultList();
        List<String> columns = new ArrayList<>();
        for (Object[] r : rows) {
            if (!EXPECTED_TABLES.contains((String) r[0])) {
                columns.add(r[0] + "." + r[1]);
            }
        }
        columns.addAll(NON_FK_COLUMNS);
        return columns;
    }

    /**
     * Columns that hold a transcript's ID without a foreign key (found by looking for ZDB-TSCRIPT values in every text column that is
     * not a foreign key). Nothing cascades from these, so a delete would leave orphans: they count as curation. The other columns of
     * that kind are scratch or backup tables of old loads (ensembl_transcript_add/delete, tscriptens, updates, *_bkup, *_temp) and
     * generated tables (xpat_exp_details_generated).
     */
    static final List<String> NON_FK_COLUMNS = List.of("transcript_sequence.ts_transcript_zdb_id", "unique_location.ul_data_zdb_id",
            "ensdart_name_mapping.enm_tscript_zdb_id");

    private static final int CHUNK = 500;

    /** Number of transcripts the load owns on the assembly: its owner, an ENSDART link tied to the assembly. */
    static long ownedTranscripts(Session session, long assemblyId) {
        Number n = (Number) session.createNativeQuery("""
                select count(distinct m.mrkr_zdb_id) from marker m
                  join db_link d on d.dblink_linked_recid = m.mrkr_zdb_id
                  join db_link_assembly a on a.dbla_dblink_zdb_id = d.dblink_zdb_id
                 where m.mrkr_owner = :owner and m.mrkr_type = 'TSCRIPT' and d.dblink_acc_num like 'ENSDART%' and a.dbla_a_pk_id = :a""")
                .setParameter("owner", EnsemblTranscriptLoader.OWNER_ZDB_ID).setParameter("a", assemblyId).getSingleResult();
        return n.longValue();
    }

    /**
     * The candidates whose transcript is still wanted by another assembly: an ENSDART can be in the cDNA files of two assemblies
     * (GRCz12ab and GRCz13ab share about 65,000), so it is one transcript, tied to both. It is then deleted only when no assembly
     * gives it a gene. Judged from the database: the transcript is tied to another tracked assembly and one of the genes that
     * produce it has an Ensembl link on that assembly. Without this, each assembly would delete what the other assembly keeps and
     * the other would recreate it, every run.
     */
    static Set<String> wantedByAnotherAssembly(Session session, long assemblyId, List<Candidate> candidates) {
        Set<String> wanted = new HashSet<>();
        if (candidates.isEmpty()) {
            return wanted;
        }
        Map<Long, String> fdbcontByAssembly = new HashMap<>();
        for (EnsemblDatabase.AssemblyInfo a : EnsemblDatabase.trackedAssemblies()) {
            if (a.id() != assemblyId) {
                fdbcontByAssembly.put(a.id(), a.geneFdbcont());
            }
        }
        Map<String, Candidate> byTranscript = new HashMap<>();
        candidates.forEach(c -> byTranscript.put(c.transcript(), c));
        List<String> ids = new ArrayList<>(byTranscript.keySet());
        Map<String, Set<Long>> tiedTo = new HashMap<>();
        for (int i = 0; i < ids.size(); i += CHUNK) {
            for (Object[] r : rows(session, """
                    select d.dblink_linked_recid, a.dbla_a_pk_id from db_link d join db_link_assembly a on a.dbla_dblink_zdb_id = d.dblink_zdb_id
                     where d.dblink_linked_recid in (:ids)""", ids.subList(i, Math.min(ids.size(), i + CHUNK)))) {
                long asm = ((Number) r[1]).longValue();
                if (fdbcontByAssembly.containsKey(asm)) {
                    tiedTo.computeIfAbsent((String) r[0], k -> new HashSet<>()).add(asm);
                }
            }
        }
        Set<String> genes = new HashSet<>();
        candidates.stream().filter(c -> tiedTo.containsKey(c.transcript())).forEach(c -> genes.addAll(c.producedBy()));
        Map<String, Set<String>> linkedOn = new HashMap<>();   // gene -> Ensembl gene reference databases it has a link in
        List<String> geneList = new ArrayList<>(genes);
        for (int i = 0; i < geneList.size(); i += CHUNK) {
            for (Object[] r : rows(session, """
                    select dblink_linked_recid, dblink_fdbcont_zdb_id from db_link where dblink_linked_recid in (:ids)
                       and dblink_fdbcont_zdb_id in (:fdbconts)""".replace(":fdbconts", "'" + String.join("','", fdbcontByAssembly.values()) + "'"),
                    geneList.subList(i, Math.min(geneList.size(), i + CHUNK)))) {
                linkedOn.computeIfAbsent((String) r[0], k -> new HashSet<>()).add((String) r[1]);
            }
        }
        for (Candidate c : candidates) {
            for (long asm : tiedTo.getOrDefault(c.transcript(), Set.of())) {
                if (c.producedBy().stream().anyMatch(g -> linkedOn.getOrDefault(g, Set.of()).contains(fdbcontByAssembly.get(asm)))) {
                    wanted.add(c.transcript());
                }
            }
        }
        return wanted;
    }

    /** Looks at the database and decides for every candidate. Reads only. */
    static Plan plan(Session session, long assemblyId, Set<String> loadPubs, List<Candidate> allCandidates, Map<String, String> extraHolds) {
        Set<String> wanted = wantedByAnotherAssembly(session, assemblyId, allCandidates);
        List<Candidate> candidates = allCandidates.stream().filter(c -> !wanted.contains(c.transcript())).toList();
        if (candidates.isEmpty()) {
            return new Plan(List.of(), ownedTranscripts(session, assemblyId), wanted.size());
        }
        Map<String, Candidate> byTranscript = new HashMap<>();
        candidates.forEach(c -> byTranscript.put(c.transcript(), c));
        List<String> ids = new ArrayList<>(byTranscript.keySet());

        Map<String, String[]> markers = new HashMap<>();
        Map<String, Set<String>> attributions = new HashMap<>();
        Map<String, List<String>> otherRelationships = new HashMap<>();
        Map<String, List<String>> otherLinks = new HashMap<>();
        Map<String, Set<String>> referencing = new HashMap<>();
        Map<String, List<String>> alsoDelete = new HashMap<>();
        // relationship and link IDs, to look at their attributions too
        Map<String, String> partOwner = new HashMap<>();
        List<String> columns = referencingColumns(session);

        for (int i = 0; i < ids.size(); i += CHUNK) {
            List<String> chunk = ids.subList(i, Math.min(ids.size(), i + CHUNK));
            for (Object[] r : rows(session, "select mrkr_zdb_id, mrkr_owner, mrkr_type from marker where mrkr_zdb_id in (:ids)", chunk)) {
                markers.put((String) r[0], new String[]{(String) r[1], (String) r[2]});
            }
            for (Object[] r : rows(session, "select recattrib_data_zdb_id, recattrib_source_zdb_id from record_attribution where recattrib_data_zdb_id in (:ids)", chunk)) {
                attributions.computeIfAbsent((String) r[0], k -> new TreeSet<>()).add((String) r[1]);
            }
            for (Object[] r : rows(session, """
                    select mrel_zdb_id, mrel_type, mrel_mrkr_1_zdb_id, mrel_mrkr_2_zdb_id from marker_relationship
                     where mrel_mrkr_1_zdb_id in (:ids) or mrel_mrkr_2_zdb_id in (:ids)""", chunk)) {
                String rel = (String) r[0], type = (String) r[1], first = (String) r[2], second = (String) r[3];
                String transcript = byTranscript.containsKey(second) ? second : first;
                if (type.equals("gene produces transcript") && transcript.equals(second)) {
                    alsoDelete.computeIfAbsent(transcript, k -> new ArrayList<>()).add(rel);
                    partOwner.put(rel, transcript);
                } else {
                    otherRelationships.computeIfAbsent(transcript, k -> new ArrayList<>())
                            .add("'" + type + "' " + first + " -> " + second);
                }
            }
            for (Object[] r : rows(session, "select dblink_zdb_id, dblink_linked_recid, dblink_acc_num from db_link where dblink_linked_recid in (:ids)", chunk)) {
                String transcript = (String) r[1];
                if (((String) r[2]).equals(byTranscript.get(transcript).ensdart())) {
                    alsoDelete.computeIfAbsent(transcript, k -> new ArrayList<>()).add((String) r[0]);
                    partOwner.put((String) r[0], transcript);
                } else {
                    otherLinks.computeIfAbsent(transcript, k -> new ArrayList<>()).add((String) r[2]);
                }
            }
            for (String column : columns) {
                String table = column.substring(0, column.lastIndexOf('.')), col = column.substring(column.lastIndexOf('.') + 1);
                for (Object[] r : rows(session, "select distinct " + "cast(" + col + " as text), 1 from " + table + " where " + col + " in (:ids)", chunk)) {
                    referencing.computeIfAbsent((String) r[0], k -> new TreeSet<>()).add(column);
                }
            }
        }
        // attributions on the relationships and links that are deleted with the transcript
        List<String> parts = new ArrayList<>(partOwner.keySet());
        for (int i = 0; i < parts.size(); i += CHUNK) {
            for (Object[] r : rows(session, "select recattrib_data_zdb_id, recattrib_source_zdb_id from record_attribution where recattrib_data_zdb_id in (:ids)",
                    parts.subList(i, Math.min(parts.size(), i + CHUNK)))) {
                attributions.computeIfAbsent(partOwner.get((String) r[0]), k -> new TreeSet<>()).add((String) r[1]);
            }
        }

        List<Decision> decisions = new ArrayList<>();
        for (Candidate c : candidates) {
            String[] m = markers.getOrDefault(c.transcript(), new String[]{null, null});
            List<String> holds = holds(new Facts(m[0], m[1], attributions.getOrDefault(c.transcript(), Set.of()),
                    otherRelationships.getOrDefault(c.transcript(), List.of()), otherLinks.getOrDefault(c.transcript(), List.of()),
                    referencing.getOrDefault(c.transcript(), Set.of())), loadPubs);
            List<String> delete = new ArrayList<>(alsoDelete.getOrDefault(c.transcript(), List.of()));
            delete.add(c.transcript());
            if (extraHolds.containsKey(c.transcript())) {
                holds.add(extraHolds.get(c.transcript()));
            }
            decisions.add(new Decision(c, holds, delete));
        }
        return new Plan(decisions, ownedTranscripts(session, assemblyId), wanted.size());
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> rows(Session session, String sql, Collection<String> ids) {
        List<?> result = session.createNativeQuery(sql).setParameterList("ids", ids).getResultList();
        List<Object[]> rows = new ArrayList<>();
        for (Object o : result) {
            rows.add(o instanceof Object[] a ? a : new Object[]{o});
        }
        return rows;
    }

    /**
     * Deletes the transcripts the plan allows: the zdb_active_data rows of the transcript, its relationship and its link; the
     * database cascades to everything the guard accepted (marker, transcript, link and assembly tie, attributions, audit).
     * @return the number of transcripts deleted
     */
    static int delete(Session session, Plan plan) {
        List<String> all = new ArrayList<>();
        int n = 0;
        for (Decision d : plan.decisions()) {
            if (d.deletable()) {
                all.addAll(d.alsoDelete());
                n++;
            }
        }
        if (n == 0) {
            return 0;
        }
        session.flush();
        for (int i = 0; i < all.size(); i += CHUNK) {
            getInfrastructureRepository().deleteActiveDataByZdbID(new ArrayList<>(all.subList(i, Math.min(all.size(), i + CHUNK))));
        }
        session.clear();
        return n;
    }

    /** zdb_replaced_data: the old transcript ID and its replacement (for a moved ENSDARG). */
    static void recordReplaced(Session session, Map<String, String[]> replaced) {
        if (replaced.isEmpty()) {
            return;
        }
        session.flush();
        session.doWork(c -> {
            try (var ins = c.prepareStatement("insert into zdb_replaced_data (zrepld_old_zdb_id, zrepld_new_zdb_id, zrepld_old_name) values (?, ?, ?)")) {
                for (Map.Entry<String, String[]> e : replaced.entrySet()) {
                    ins.setString(1, e.getKey());
                    ins.setString(2, e.getValue()[0]);
                    ins.setString(3, e.getValue()[1]);
                    ins.addBatch();
                }
                ins.executeBatch();
            }
        });
    }

    /**
     * Moved candidates whose new transcript could not be created because another marker already has the name (the ENSDART in
     * lower case): transcript ID to the reason. Deleting the old transcript then would leave the ENSDART with no transcript at all
     * and nothing in the report, so it is held instead. Pure.
     * @param idByName marker ID by marker name, for the names of the moved candidates
     */
    static Map<String, String> nameHolds(List<Candidate> candidates, Map<String, String> idByName) {
        Map<String, String> holds = new HashMap<>();
        for (Candidate c : candidates) {
            String name = c.ensdart().toLowerCase();
            String holder = idByName.get(name);
            if (c.kind() == Kind.MOVED && holder != null && !holder.equals(c.transcript())) {
                holds.put(c.transcript(), "the marker " + holder + " already has the name " + name + ", so no transcript can be created on " + c.newGene());
            }
        }
        return holds;
    }
}
