package org.zfin.datatransfer.ensembl;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.text.StringEscapeUtils;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Step 7 of the Ensembl load: the report of a run. Three files in the working directory (the Jenkins workspace):
 * {@code ensembl_load_report.csv} (every outcome of every gene and transcript), {@code ensembl_load_summary.txt}
 * (counts; what the email carries) and {@code ensembl_load_report.html} (the summary, then one table per outcome).
 */
final class EnsemblLoadReport {

    static final String CSV = "ensembl_load_report.csv";
    static final String SUMMARY = "ensembl_load_summary.txt";
    static final String HTML = "ensembl_load_report.html";
    static final String PAGE_PATH = "/action/marker/ensembl-match/";
    static final int HTML_ROWS_PER_OUTCOME = 200;

    /** One assembly's run. {@code status} is LOADED, DRY_RUN, ABORTED_CAP or SKIPPED. */
    static final class AssemblyRun {
        String assembly, release, status = "LOADED", note = "";
        Result result;
        EnsemblGeneMatcher.Input input;
        EnsemblGeneLoader.Counts counts;
        int ensemblTranscripts;
        Map<String, Integer> transcriptCounts = new TreeMap<>();
        int maxRemovals;
        EnsemblResultWriter.Counts geneResults;
        /** transcripts the plan deletes (the transcript cap counts these) and the load-owned transcripts of the assembly */
        int transcriptDeletions;
        long ownedTranscripts;
        final List<EnsemblReportRow> rows = new ArrayList<>();
    }

    /** What the run as a whole did, for the headers. */
    record RunInfo(boolean dryRun, String runMode, int maxRemovals, String publication, Set<String> managed,
                   List<String> releaseLines, List<String> untracked, List<String> frozenInputs, String ncbiEvidence,
                   Map<String, Integer> unmappedBiotypes) {
    }

    private EnsemblLoadReport() {
    }

    // ---------------------------------------------------------------- rows from a matcher result

    static void addGeneRows(AssemblyRun run) {
        Result r = run.result;
        EnsemblGeneMatcher.Input in = run.input;
        String a = run.assembly;
        Map<String, String> sym = new HashMap<>();
        in.zfinGenes().forEach((k, g) -> sym.put(k, g.symbol()));
        Map<String, Set<String>> ncbi = new HashMap<>();
        in.zfinNcbiIds().forEach((g, v) -> ncbi.computeIfAbsent(g, k -> new TreeSet<>()).addAll(v));
        for (PairResult p : r.pairs()) {
            String evidence = (p.source() == Source.Z11_BRIDGE ? "z11 bridge" : "NCBI GeneID " + String.join("|", ncbi.getOrDefault(p.zdbId(), Set.of())))
                    + "; xref " + p.xref() + labelled(p.xrefGenes(), sym) + "; UniProt " + p.uniprot() + labelled(p.uniprotGenes(), sym)
                    + "; Ensembl biotype " + in.geneBiotypes().get(p.ensdarg())
                    + ", ZFIN type " + in.zfinGenes().get(p.zdbId()).type() + "; " + p.sorting();
            String detail = switch (p.outcome()) {
                case XREF_CONFLICT -> evidence + "; informational: UniProt agrees with NCBI and not the xref = " + p.uniprotAgreesWithNcbiNotXref();
                case BLOCKED_BY_MANUAL_LINK -> evidence + "; manual link: " + p.blockedBy();
                default -> evidence;
            };
            run.rows.add(new EnsemblReportRow(a, "gene", p.outcome().name(), p.zdbId(), sym.get(p.zdbId()), p.ensdarg(), "", detail));
            if (p.build55Only()) {
                run.rows.add(new EnsemblReportRow(a, "gene", "NCBI_BUILD55_ONLY", p.zdbId(), sym.get(p.zdbId()), p.ensdarg(), "",
                        "evidence is in NCBI build 55 only (dropped by build 56); outcome " + p.outcome()));
            }
        }
        for (LinkResult l : r.links()) {
            String s = sym.getOrDefault(l.zdbId(), "");
            switch (l.outcome()) {
                case REMOVED -> run.rows.add(new EnsemblReportRow(a, "gene", "REMOVED_" + l.reason(), l.zdbId(), s, l.ensdarg(), "",
                        "owned link removed; attributions " + String.join("|", l.attributions())));
                case MANUAL_LINK_DISAGREES -> run.rows.add(new EnsemblReportRow(a, "gene", "MANUAL_LINK_DISAGREES", l.zdbId(), s, l.ensdarg(), "",
                        "manual link kept; disagrees: " + String.join(", ", l.disagreeing()) + "; attributions " + String.join("|", l.attributions())));
                default -> {
                    if (l.action() == Action.REMOVE_LOAD_ATTRIBUTION) {
                        run.rows.add(new EnsemblReportRow(a, "gene", "LOAD_ATTRIBUTION_REMOVED", l.zdbId(), s, l.ensdarg(), "",
                                "link kept (manual attribution); the load's attribution removed: " + l.reason()));
                    }
                }
            }
        }
        for (BridgeConflict b : r.bridgeConflicts()) {
            run.rows.add(new EnsemblReportRow(a, "gene", "Z11_BRIDGE_CONFLICT", b.zdbId(), sym.getOrDefault(b.zdbId(), ""), b.row().target(a),
                    "", "z11 " + b.z11Ensdarg() + " conflict " + b.row().conflict() + "; ZFIN db genes " + b.row().conflictZfinDbGenes()
                    + "; NCBI genes " + b.row().conflictNcbiGenes() + "; xref mismatch genes " + b.row().xrefMismatchGenes()));
        }
    }

    private static String labelled(Set<String> genes, Map<String, String> sym) {
        if (genes.isEmpty()) {
            return "";
        }
        StringJoiner j = new StringJoiner(", ", " (", ")");
        genes.forEach(g -> j.add(g + " " + sym.getOrDefault(g, "")));
        return j.toString();
    }

    // ---------------------------------------------------------------- summary

    static String summary(RunInfo info, List<AssemblyRun> runs) {
        StringBuilder s = new StringBuilder();
        s.append("Ensembl load ").append(info.dryRun() ? "(DRY RUN: nothing written)" : "").append('\n');
        s.append("Run mode ").append(info.runMode()).append(", MAX_REMOVALS ").append(info.maxRemovals()).append("%, new links attributed to ")
                .append(info.publication()).append(", managed publications ").append(info.managed()).append('\n');
        for (RunAssemblyAbort a : aborts(runs)) {
            s.append("*** ABORTED: ").append(a.text()).append('\n');
        }
        s.append('\n').append("Release check\n");
        info.releaseLines().forEach(l -> s.append("  ").append(l).append('\n'));
        if (!info.untracked().isEmpty()) {
            s.append("  Zebrafish assemblies Ensembl publishes that ZFIN does not track: ").append(String.join(", ", info.untracked())).append('\n');
        }
        s.append('\n').append("Evidence: gene2ensembl for GRCz12ab and GRCz13ab; ").append(info.ncbiEvidence()).append('\n');
        s.append("The GRCz12tu evidence is FROZEN (NCBI builds 55 and 56); it does not change from week to week.\n");
        s.append("Frozen inputs:\n");
        info.frozenInputs().forEach(l -> s.append("  ").append(l).append('\n'));
        for (AssemblyRun run : runs) {
            s.append('\n').append("== ").append(run.assembly).append(" (release ").append(run.release).append("): ").append(run.status).append('\n');
            if (!run.note.isEmpty()) {
                s.append("  ").append(run.note).append('\n');
            }
            if (run.result == null) {
                continue;
            }
            Result r = run.result;
            Map<String, Integer> out = new TreeMap<>();
            Map<Sorting, Integer> sorting = new EnumMap<>(Sorting.class);
            int uniprotNow = 0, tie = 0, b55 = 0, b55Loaded = 0;
            for (PairResult p : r.pairs()) {
                out.merge(p.outcome().name(), 1, Integer::sum);
                sorting.merge(p.sorting(), 1, Integer::sum);
                if (p.sorting() == Sorting.ONE_TO_ONE) {
                    uniprotNow += p.uniprot() == State.CONFLICT ? 1 : 0;
                }
                tie += p.uniprotAgreesWithNcbiNotXref() ? 1 : 0;
                if (p.build55Only()) {
                    b55++;
                    b55Loaded += p.outcome() == PairOutcome.LOADED_NEW || p.outcome() == PairOutcome.ALREADY_LOADED ? 1 : 0;
                }
            }
            s.append("  Ensembl genes ").append(r.ensemblGenes()).append(", transcripts ").append(run.ensemblTranscripts)
                    .append("; ZFIN links now ").append(r.links().size()).append(" (owned ").append(r.ownedLinks()).append(")\n");
            s.append("  Candidate pairs ").append(r.pairs().size()).append(": ").append(sorting).append('\n');
            s.append("  Pair outcomes: ").append(out).append('\n');
            s.append("  UniProt conflict (blocks): ").append(uniprotNow).append(" of the 1:1 pairs\n");
            s.append("  Informational, xref conflicts where UniProt agrees with NCBI and not the xref: ").append(tie).append('\n');
            if (b55 > 0 || run.assembly.equals("z12tu")) {
                s.append("  NCBI_BUILD55_ONLY: ").append(b55).append(" candidate pairs rest on build 55 only; ").append(b55Loaded)
                        .append(" of them are loaded or kept\n");
            }
            Map<String, Integer> linkOut = new TreeMap<>();
            Map<String, Integer> reasons = new TreeMap<>();
            for (LinkResult l : r.links()) {
                linkOut.merge(l.kind() + " " + l.outcome(), 1, Integer::sum);
                if (l.reason() != null) {
                    reasons.merge(l.reason().name(), 1, Integer::sum);
                }
            }
            s.append("  Existing links: ").append(linkOut).append('\n');
            s.append("  Manual links: confirmed ").append(count(r, LinkOutcome.MANUAL_LINK_CONFIRMED)).append(", disagree ")
                    .append(count(r, LinkOutcome.MANUAL_LINK_DISAGREES)).append(", unconfirmed ").append(count(r, LinkOutcome.MANUAL_LINK_UNCONFIRMED)).append('\n');
            s.append("  Z11_BRIDGE_CONFLICT rows: ").append(r.bridgeConflicts().size()).append('\n');
            s.append(String.format("  Projected removals %d = %.2f%% of %d owned links (cap %d%%); reasons %s%n", r.removals().size(),
                    r.removalPercent(), r.ownedLinks(), run.maxRemovals, reasons));
            if (run.counts != null) {
                s.append("  Gene links: added ").append(run.counts.added()).append(", removed ").append(run.counts.removed())
                        .append(", load attribution removed ").append(run.counts.attributionRemoved()).append(", load attribution added to manual links ")
                        .append(run.counts.attributionAdded()).append(", assembly rows added ").append(run.counts.assemblyRowsAdded()).append('\n');
            }
            if (run.geneResults != null) {
                s.append("  ").append(run.geneResults).append('\n');
            }
            if (!run.transcriptCounts.isEmpty()) {
                s.append("  Transcripts: ").append(run.transcriptCounts).append('\n');
            }
            if (run.ownedTranscripts > 0 || run.transcriptDeletions > 0) {
                s.append(String.format("  Transcript deletions: %d of %d load-owned transcripts = %.2f%% (cap MAX_REMOVALS %d%%)%n",
                        run.transcriptDeletions, run.ownedTranscripts,
                        run.ownedTranscripts == 0 ? 0.0 : 100.0 * run.transcriptDeletions / run.ownedTranscripts, run.maxRemovals));
            }
        }
        if (!info.unmappedBiotypes().isEmpty()) {
            s.append("\nTranscript biotypes with no ZFIN type: ").append(info.unmappedBiotypes()).append('\n');
        }
        return s.toString();
    }

    private static long count(Result r, LinkOutcome o) {
        return r.links().stream().filter(l -> l.outcome() == o).count();
    }

    record RunAssemblyAbort(String text) {
    }

    static List<RunAssemblyAbort> aborts(List<AssemblyRun> runs) {
        List<RunAssemblyAbort> out = new ArrayList<>();
        for (AssemblyRun run : runs) {
            if (run.status.equals("ABORTED_CAP")) {
                out.add(new RunAssemblyAbort(run.assembly + ": " + run.note));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- files

    static void write(Path dir, RunInfo info, List<AssemblyRun> runs) throws IOException {
        List<EnsemblReportRow> all = new ArrayList<>();
        runs.forEach(r -> all.addAll(r.rows));
        try (Writer w = Files.newBufferedWriter(dir.resolve(CSV)); CSVPrinter p = new CSVPrinter(w, CSVFormat.DEFAULT)) {
            p.printRecord("assembly", "section", "outcome", "zfin_gene", "symbol", "ensdarg", "ensdart", "detail", "per_gene_page");
            for (EnsemblReportRow r : all) {
                p.printRecord(r.assembly(), r.section(), r.outcome(), r.zdbId(), r.symbol(), r.ensdarg(), r.ensdart(), r.detail(),
                        r.zdbId() == null || r.zdbId().isEmpty() || r.zdbId().contains(" ") ? "" : PAGE_PATH + r.zdbId());
            }
        }
        String summary = summary(info, runs);
        Files.writeString(dir.resolve(SUMMARY), summary);
        Files.writeString(dir.resolve(HTML), html(info, runs, summary, all));
    }

    private static String html(RunInfo info, List<AssemblyRun> runs, String summary, List<EnsemblReportRow> all) {
        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Ensembl load report</title><style>")
                .append("body{font-family:sans-serif;margin:1.5em}table{border-collapse:collapse;margin-bottom:1.5em}")
                .append("td,th{border:1px solid #bbb;padding:2px 6px;font-size:90%;vertical-align:top}th{background:#eee}")
                .append(".abort{color:#a00;font-weight:bold}pre{background:#f6f6f6;padding:.6em}</style></head><body>");
        h.append("<h1>Ensembl load report").append(info.dryRun() ? " (dry run)" : "").append("</h1><pre>")
                .append(StringEscapeUtils.escapeHtml4(summary)).append("</pre>");
        Map<String, Map<String, List<EnsemblReportRow>>> byOutcome = new TreeMap<>();
        for (EnsemblReportRow r : all) {
            byOutcome.computeIfAbsent(r.assembly(), k -> new TreeMap<>()).computeIfAbsent(r.section() + " " + r.outcome(), k -> new ArrayList<>()).add(r);
        }
        for (Map.Entry<String, Map<String, List<EnsemblReportRow>>> a : byOutcome.entrySet()) {
            h.append("<h2>").append(a.getKey()).append("</h2>");
            for (Map.Entry<String, List<EnsemblReportRow>> o : a.getValue().entrySet()) {
                List<EnsemblReportRow> rows = o.getValue();
                String id = a.getKey() + "-" + o.getKey().replace(' ', '-');
                h.append("<h3 id=\"").append(id).append("\">").append(o.getKey()).append(" (").append(rows.size()).append(")</h3>");
                h.append("<p>").append(explain(o.getKey())).append("</p>");
                h.append("<table><tr><th>ZFIN gene</th><th>Symbol</th><th>ENSDARG</th><th>ENSDART</th><th>Detail</th></tr>");
                int shown = 0;
                for (EnsemblReportRow r : rows) {
                    if (shown++ >= HTML_ROWS_PER_OUTCOME) {
                        break;
                    }
                    String gene = r.zdbId() == null || r.zdbId().isEmpty() ? "" : r.zdbId().contains(" ") ? StringEscapeUtils.escapeHtml4(r.zdbId())
                            : "<a href=\"" + PAGE_PATH + r.zdbId() + "\">" + r.zdbId() + "</a>";
                    h.append("<tr><td>").append(gene).append("</td><td>").append(StringEscapeUtils.escapeHtml4(nz(r.symbol()))).append("</td><td>")
                            .append(nz(r.ensdarg())).append("</td><td>").append(nz(r.ensdart())).append("</td><td>")
                            .append(StringEscapeUtils.escapeHtml4(nz(r.detail()))).append("</td></tr>");
                }
                h.append("</table>");
                if (rows.size() > HTML_ROWS_PER_OUTCOME) {
                    h.append("<p>First ").append(HTML_ROWS_PER_OUTCOME).append(" of ").append(rows.size()).append("; all rows are in ")
                            .append(CSV).append(".</p>");
                }
            }
        }
        return h.append("</body></html>").toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static String explain(String key) {
        String outcome = key.substring(key.indexOf(' ') + 1);
        return switch (outcome) {
            case "LOADED_NEW" -> "New link: NCBI, Ensembl's xref and UniProt agree or are silent, types fit.";
            case "LOADED_Z11_BRIDGE" -> "New link for a gene with no NCBI Gene ID, through the GRCz11 ENSDARG and the frozen z11 to z12 mapping.";
            case "ALREADY_LOADED", "KEPT_Z11_BRIDGE" -> "Existing link the load owns that is still supported.";
            case "MANUAL_LINK_CONFIRMED" -> "Manually added link that everything confirms; the load's attribution is added (summary count only). Its transcripts load under the gene, as for every manually attributed link.";
            case "MANUAL_LINK_DISAGREES" -> "Manually added link that NCBI or the xref disagrees with. It stays and its transcripts load (every manually attributed link keeps its transcripts, whatever the evidence). Check it.";
            case "MANUAL_LINK_UNCONFIRMED" -> "Manually added link that nothing confirms or contradicts. It stays and its transcripts load, as for every manually attributed link.";
            case "ONE_TO_N", "N_TO_ONE", "N_TO_M" -> "Not loaded: the candidate is not 1:1 (a gene with several ENSDARGs, an ENSDARG with several genes, or both).";
            case "XREF_CONFLICT" -> "Not loaded: Ensembl's own xref names a different ZFIN gene. An existing owned link is removed.";
            case "UNIPROT_CONFLICT" -> "Not loaded: a UniProt accession Ensembl lists for the ENSDARG is on a ZFIN gene other than the candidate. An existing owned link is removed.";
            case "TYPE_MISMATCH", "UNMAPPED_GENE_BIOTYPE" -> "Not loaded: the Ensembl gene biotype does not fit the ZFIN gene type (type table under curator review).";
            case "BLOCKED_BY_MANUAL_LINK" -> "Not loaded: a manual link for the same gene or ENSDARG wins. An existing owned link is removed.";
            case "NCBI_BUILD55_ONLY" -> "The evidence for this pair is in NCBI build 55 only (frozen GRCz12tu evidence); NCBI dropped it by build 56.";
            case "Z11_BRIDGE_CONFLICT" -> "A z11 to z12 mapping row flagged as conflicting for a gene with no NCBI Gene ID: not evidence.";
            case "LOAD_ATTRIBUTION_REMOVED" -> "The link also has a manual attribution, so it stays; only the load's attribution was removed.";
            case "TYPE_NOTICE" -> "Transcript loaded; its type differs from its gene's type.";
            case "TYPE_WARNING" -> "Transcript loaded; its type is unusual for its gene's type. Check it.";
            case "TRANSCRIPT_DELETED_ENSDARG_UNLINKED" -> "Existing transcript deleted (its gene-produces-transcript relationship, its Ensembl_Trans link and the marker): its ENSDARG has no gene this run (the link was removed, or the matcher rejected it). Only a transcript the load created and nobody has curated is deleted.";
            case "TRANSCRIPT_DELETED_ENSDARG_MOVED" -> "Existing transcript deleted because its ENSDARG is on another gene now; a new transcript was created on that gene (new ZDB ID). zdb_replaced_data records old ID to new ID.";
            case "TRANSCRIPT_KEPT_FOR_OTHER_ASSEMBLY" -> "Counted only. An existing transcript whose ENSDARG has no gene (or another gene) in this assembly, but that is also tied to another assembly where its gene still has an Ensembl link (the same ENSDART is in two assemblies' files, so it is one transcript). Not deleted.";
            case "TRANSCRIPT_CURATED_NOT_DELETED" -> "Existing transcript whose ENSDARG has no gene, or another gene, this run, but that the load does not own (another owner, another attribution, another relationship or link, or a row in some other table refers to it). Nothing was changed; the detail says what holds it, the curators decide. For a moved ENSDARG nothing is created on the new gene.";
            case "GENE_NOT_LOADED" -> "New transcript held: the matcher did not match its ENSDARG to a gene.";
            default -> outcome.startsWith("REMOVED_") ? "Owned link removed: " + outcome.substring(8).toLowerCase().replace('_', ' ') + "." : "";
        };
    }
}
