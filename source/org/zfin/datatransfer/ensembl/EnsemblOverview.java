package org.zfin.datatransfer.ensembl;

import org.hibernate.Session;

import java.util.*;

/**
 * The before/after overview at the top of the load report and of {@code ensembl_load_summary.txt}: what the database holds for
 * each tracked assembly before the run and after it, counted by queries on the database (never from the plan's counters).
 *
 * <p><b>What is counted, per assembly.</b> Gene links: {@code db_link} rows of the assembly's Ensembl(name) reference database
 * (GRCz11's links are not this load's and are left out); genes: the distinct genes of those links. Transcripts: every
 * transcript marker (whoever owns it) that has an ENSDART {@code Ensembl_Trans} link tied to the assembly in
 * {@code db_link_assembly}; genes with a transcript: the genes of a "gene produces transcript" relationship to one of them.
 * The totals across assemblies are the union (any assembly) or the intersection (all) of the per-assembly sets, so a transcript
 * shared by two assemblies is counted once.
 *
 * <p><b>After.</b> A real run: counted in the database when the run is over. A dry run rolls back each assembly in its own
 * transaction, so no single state holds all the projected changes: each assembly's slice is counted inside its own
 * transaction, just before the rollback, and the totals across assemblies are computed from those slices. An aborted, skipped or
 * failed assembly keeps its "before" slice.
 */
final class EnsemblOverview {

    /** One assembly's sets: link IDs, genes with a link, transcripts, genes with a transcript. */
    record Slice(Set<String> links, Set<String> genes, Set<String> transcripts, Set<String> transcriptGenes) {
    }

    /** One line of the table; {@code added} and {@code removed} are null where the metric is only a count. */
    record Row(String label, long before, long after, Long added, Long removed) {
        long net() {
            return after - before;
        }

        String percent() {
            return before == 0 ? (after == 0 ? "" : "n/a") : String.format("%+.2f%%", net() * 100.0 / before);
        }
    }

    private final List<String> codes;
    private final Map<String, Slice> before, after;
    private final boolean projected;

    EnsemblOverview(List<String> codes, Map<String, Slice> before, Map<String, Slice> after, boolean projected) {
        this.codes = codes;
        this.before = before;
        this.after = after;
        this.projected = projected;
    }

    boolean projected() {
        return projected;
    }

    // ---------------------------------------------------------------- the counts

    /** Counts one assembly from the database (the caller's transaction, flushed first so that its own writes are seen). */
    static Slice snapshot(Session session, EnsemblDatabase.AssemblyInfo assembly) {
        session.flush();
        Set<String> links = new HashSet<>(), genes = new HashSet<>(), transcripts = new HashSet<>(), transcriptGenes = new HashSet<>();
        for (Object[] r : rows(session, "select dblink_zdb_id, dblink_linked_recid from db_link where dblink_fdbcont_zdb_id = :f",
                "f", assembly.geneFdbcont())) {
            links.add((String) r[0]);
            genes.add((String) r[1]);
        }
        for (Object[] r : rows(session, """
                select distinct l.dblink_linked_recid, rel.mrel_mrkr_1_zdb_id
                  from db_link_assembly la
                  join db_link l on l.dblink_zdb_id = la.dbla_dblink_zdb_id and l.dblink_acc_num like 'ENSDART%'
                  join marker m on m.mrkr_zdb_id = l.dblink_linked_recid and m.mrkr_type = 'TSCRIPT'
                  left join marker_relationship rel on rel.mrel_mrkr_2_zdb_id = m.mrkr_zdb_id and rel.mrel_type = 'gene produces transcript'
                 where la.dbla_a_pk_id = :a""", "a", assembly.id())) {
            transcripts.add((String) r[0]);
            if (r[1] != null) {
                transcriptGenes.add((String) r[1]);
            }
        }
        return new Slice(links, genes, transcripts, transcriptGenes);
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> rows(Session session, String sql, String name, Object value) {
        List<Object[]> out = new ArrayList<>();
        for (Object o : session.createNativeQuery(sql).setParameter(name, value).getResultList()) {
            out.add(o instanceof Object[] a ? a : new Object[]{o});
        }
        return out;
    }

    // ---------------------------------------------------------------- the table

    private static Set<String> union(Collection<Set<String>> sets) {
        Set<String> u = new HashSet<>();
        sets.forEach(u::addAll);
        return u;
    }

    private static Set<String> intersection(Collection<Set<String>> sets) {
        Set<String> i = null;
        for (Set<String> s : sets) {
            if (i == null) {
                i = new HashSet<>(s);
            } else {
                i.retainAll(s);
            }
        }
        return i == null ? Set.of() : i;
    }

    private interface Pick {
        Set<String> of(Slice s);
    }

    private Row count(String label, Pick pick, boolean all) {
        List<Set<String>> b = new ArrayList<>(), a = new ArrayList<>();
        codes.forEach(c -> {
            b.add(pick.of(before.get(c)));
            a.add(pick.of(after.get(c)));
        });
        return new Row(label, (all ? intersection(b) : union(b)).size(), (all ? intersection(a) : union(a)).size(), null, null);
    }

    List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        String n = codes.size() == 3 ? "all three assemblies" : "all " + codes.size() + " assemblies";
        rows.add(count("Genes with an ENSDARG on any assembly", Slice::genes, false));
        rows.add(count("Genes with an ENSDARG on " + n, Slice::genes, true));
        for (String c : codes) {
            rows.add(new Row("Genes with an ENSDARG on " + c, before.get(c).genes().size(), after.get(c).genes().size(), null, null));
        }
        rows.add(count("Genes with an ENSDART transcript, any assembly", Slice::transcriptGenes, false));
        for (String c : codes) {
            rows.add(new Row("Genes with an ENSDART transcript on " + c, before.get(c).transcriptGenes().size(), after.get(c).transcriptGenes().size(), null, null));
        }
        rows.add(count("ENSDART transcripts, total (a transcript on two assemblies counts once)", Slice::transcripts, false));
        for (String c : codes) {
            rows.add(new Row("ENSDART transcripts on " + c, before.get(c).transcripts().size(), after.get(c).transcripts().size(), null, null));
        }
        for (String c : codes) {
            Set<String> b = before.get(c).links(), a = after.get(c).links();
            rows.add(new Row("Gene links on " + c + " (Ensembl(GRCz...) links; one gene can have several)", b.size(), a.size(),
                    a.stream().filter(x -> !b.contains(x)).count(), b.stream().filter(x -> !a.contains(x)).count()));
        }
        return rows;
    }

    /** The link rows whose net change is not added minus removed (it cannot happen unless the counts are wrong). */
    List<String> inconsistencies() {
        List<String> bad = new ArrayList<>();
        for (Row r : rows()) {
            if (r.added() != null && r.net() != r.added() - r.removed()) {
                bad.add(r.label() + ": net " + r.net() + " but added " + r.added() + " - removed " + r.removed());
            }
        }
        return bad;
    }

    static final String NOTE = "GRCz11 links are not this load's and are not counted. Transcripts: every transcript with an ENSDART link tied to "
            + "the assembly, whoever owns it. Counted in the database before and after the run.";

    String afterLabel() {
        return projected ? "After (projected)" : "After";
    }

    String text() {
        StringBuilder s = new StringBuilder();
        s.append("Overview").append(projected ? " (dry run: \"After\" is the projected state, nothing was written)" : "").append('\n');
        s.append(String.format("  %-86s %9s %9s %8s %8s %8s %9s%n", "", "Before", projected ? "Projected" : "After", "Added", "Removed", "Net", "%"));
        for (Row r : rows()) {
            s.append(String.format("  %-86s %9d %9d %8s %8s %+8d %9s%n", r.label(), r.before(), r.after(),
                    r.added() == null ? "" : r.added(), r.removed() == null ? "" : r.removed(), r.net(), r.percent()));
        }
        s.append("  ").append(NOTE).append('\n');
        inconsistencies().forEach(i -> s.append("  *** COUNT MISMATCH: ").append(i).append('\n'));
        return s.toString();
    }
}
