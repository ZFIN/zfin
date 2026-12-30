package org.zfin.datatransfer.ensembl;

import org.hibernate.Session;
import org.zfin.Species;
import org.zfin.framework.HibernateUtil;
import org.zfin.framework.VocabularyTerm;
import org.zfin.framework.services.VocabularyService;
import org.zfin.marker.Marker;
import org.zfin.marker.MarkerRelationship;
import org.zfin.marker.MarkerType;
import org.zfin.marker.Transcript;
import org.zfin.marker.TranscriptType;
import org.zfin.mutant.Genotype;
import org.zfin.profile.Person;
import org.zfin.sequence.ForeignDB;
import org.zfin.sequence.ForeignDBDataType;
import org.zfin.sequence.ReferenceDatabase;
import org.zfin.sequence.TranscriptDBLink;
import org.zfin.sequence.gff.Assembly;
import org.zfin.sequence.load.EnsemblTranscriptFastaReadProcess;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.zfin.datatransfer.ensembl.EnsemblDatabase.exactlyOne;
import static org.zfin.repository.RepositoryFactory.*;

/**
 * Step 6 of the Ensembl load: the transcripts (ENSDARTs) of the genes that carry an ENSDARG after the gene load, as
 * ZDB-TSCRIPT markers, as the 10613 transcript load did: a marker/transcript named by the lower-cased ENSDART, a
 * "gene produces transcript" relationship, an {@code Ensembl_Trans} link with length tied to the assembly, and the
 * attribution. A new transcript whose ENSDARG is on a gene the matcher rejected is held ({@code GENE_NOT_LOADED}); one whose
 * type does not fit its gene is listed as {@code TYPE_NOTICE} or {@code TYPE_WARNING} (it loads either way, see {@link EnsemblTypeRules}).
 *
 * <p><b>Deleting.</b> An existing transcript whose ENSDARG no longer has its gene is deleted before the new ones are created:
 * {@code TRANSCRIPT_DELETED_ENSDARG_UNLINKED} (the ENSDARG has no gene this run) or {@code TRANSCRIPT_DELETED_ENSDARG_MOVED} (it
 * is on another gene now; the transcript is then created on the new gene, with a {@code zdb_replaced_data} row old to new). Only
 * what the load owns is deleted ({@link EnsemblTranscriptDeletion}); anything else stays and is reported as
 * {@code TRANSCRIPT_CURATED_NOT_DELETED} with what holds it. The deletions are planned first ({@link #plan}) so that the run can
 * abort at the deletion cap before anything is written.
 */
final class EnsemblTranscriptLoader {

    // The person who owns the created transcripts (the same as the 10613 transcript load; the GRCz11 load uses a different owner).
    static final String OWNER_ZDB_ID = "ZDB-PERS-210917-1";
    static final String ANNOTATION_METHOD = "Ensembl";
    static final String TU_GENOTYPE = "ZDB-GENO-990623-3";
    static final String AB_GENOTYPE = "ZDB-GENO-960809-7";

    /** What happens to a new ENSDART whose ENSDARG has no loaded, kept or manual gene this run; {@code row} false means counted only (NO_GENE). */
    record Held(String outcome, String gene, String detail, boolean row) {
    }

    /**
     * {@code GENE_NOT_LOADED} when the matcher considered the ENSDARG and rejected its gene(s), {@code NO_GENE} when it never did.
     * (An existing transcript is not decided here: see {@link EnsemblTranscriptDeletion}.)
     */
    static Held heldOutcome(String ensdarg, Set<String> held) {
        return heldOutcome(ensdarg, held, null);
    }

    /**
     * @param blockedBy what blocked the gene when the matcher held it for a manual link (the link's gene or ENSDARG), or null:
     *                  the outcome is then {@code BLOCKED_BY_MANUAL_LINK} and names the link
     */
    static Held heldOutcome(String ensdarg, Set<String> held, String blockedBy) {
        if (held.isEmpty()) {
            return new Held("NO_GENE", "", "", false);
        }
        if (blockedBy != null) {
            return new Held("BLOCKED_BY_MANUAL_LINK", String.join(" ", held),
                    "the gene is blocked by a manual link (" + blockedBy + "), so the transcript of " + ensdarg + " is held; needs curator review", true);
        }
        return new Held("GENE_NOT_LOADED", String.join(" ", held),
                "the matcher did not match " + ensdarg + " to a gene, so its transcript is held", true);
    }

    private EnsemblTranscriptLoader() {
    }

    /** ZFIN transcript type ID by Ensembl biotype; {@code typeNameById} is filled with the type names by ID. */
    private static Map<String, Long> biotypeTypeIds(Map<String, String> biotypeOverrides, Map<String, String> typeNameById) {
        Map<String, Long> typeIds = new HashMap<>();
        for (TranscriptType type : getMarkerRepository().getAllTranscriptTypes()) {
            typeNameById.put(String.valueOf(type.getId()), type.getType().toString());
            typeIds.put(type.getType().toString(), type.getId());
        }
        Map<String, Long> biotypeTypeIds = new HashMap<>();
        EnsemblTranscriptFastaReadProcess.BIOTYPE_TO_ZFIN_TYPE.forEach((biotype, type) -> {
            Long id = typeIds.get(type.toString());
            if (id != null) {
                biotypeTypeIds.put(biotype, id);
            }
        });
        biotypeOverrides.forEach((biotype, typeName) -> {
            Long id = typeIds.get(typeName);
            if (id == null) {
                throw new IllegalArgumentException("BIOTYPE_OVERRIDES: no transcript type named '" + typeName
                        + "'. Types: " + new TreeSet<>(typeIds.keySet()));
            }
            biotypeTypeIds.put(biotype, id);
        });
        return biotypeTypeIds;
    }

    /**
     * The existing transcripts whose ENSDARG has no gene this run (UNLINKED) or another gene (MOVED), judged by the guard of
     * {@link EnsemblTranscriptDeletion}. Reads only; {@link #load} carries the plan out.
     * @param loadPublications the load's managed publications ({@code load_publication}), the same set the gene side uses
     */
    static EnsemblTranscriptDeletion.Plan plan(EnsemblDatabase.AssemblyInfo assembly, Set<String> loadPublications,
                                               EnsemblTranscriptFastaFile fasta, Map<String, Set<String>> genesByEnsdarg,
                                               Map<String, String> biotypeOverrides) {
        Session session = HibernateUtil.currentSession();
        Map<String, Long> biotypeTypeIds = biotypeTypeIds(biotypeOverrides, new HashMap<>());
        Map<String, String> transcriptByEnsdart = getMarkerRepository().getTranscriptIdsByEnsdart();
        Map<String, Set<String>> genesOfTranscript = getMarkerRepository().getGeneIdsByTranscriptId();
        List<EnsemblTranscriptDeletion.Candidate> candidates = new ArrayList<>();
        for (EnsemblTranscriptFastaFile.Entry e : fasta.entries()) {
            String transcript = transcriptByEnsdart.get(e.ensdart());
            Set<String> producedBy = transcript == null ? Set.of() : genesOfTranscript.getOrDefault(transcript, Set.of());
            if (producedBy.isEmpty()) {
                continue;
            }
            Set<String> genes = genesByEnsdarg.getOrDefault(e.ensdarg(), Set.of());
            if (genes.isEmpty()) {
                candidates.add(new EnsemblTranscriptDeletion.Candidate(e.ensdarg(), e.ensdart(), transcript,
                        EnsemblTranscriptDeletion.Kind.UNLINKED, producedBy, null));
            } else if (genes.size() == 1 && biotypeTypeIds.containsKey(e.biotype()) && !producedBy.contains(genes.iterator().next())) {
                candidates.add(new EnsemblTranscriptDeletion.Candidate(e.ensdarg(), e.ensdart(), transcript,
                        EnsemblTranscriptDeletion.Kind.MOVED, producedBy, genes.iterator().next()));
            }
        }
        return EnsemblTranscriptDeletion.plan(session, assembly.id(), loadPublications, candidates, moveNameHolds(session, candidates));
    }


    /**
     * Candidates that moved to another gene but could not get a new transcript there because another marker already has the name
     * (the ENSDART in lower case): transcript ID to the reason it is held. Without this the old transcript would be deleted and
     * nothing created.
     */
    private static Map<String, String> moveNameHolds(Session session, List<EnsemblTranscriptDeletion.Candidate> candidates) {
        List<String> names = candidates.stream().filter(c -> c.kind() == EnsemblTranscriptDeletion.Kind.MOVED)
                .map(c -> c.ensdart().toLowerCase()).toList();
        Map<String, String> idByName = new HashMap<>();
        for (int i = 0; i < names.size(); i += 500) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = session.createNativeQuery("select mrkr_name, mrkr_zdb_id from marker where mrkr_name in (:names)")
                    .setParameterList("names", names.subList(i, Math.min(names.size(), i + 500))).getResultList();
            rows.forEach(r -> idByName.put((String) r[0], (String) r[1]));
        }
        return EnsemblTranscriptDeletion.nameHolds(candidates, idByName);
    }

    /**
     * @param genesByEnsdarg ENSDARG to the genes whose transcripts load (after the gene load)
     * @param heldGenes      ENSDARG to the genes the matcher considered and rejected
     * @param blockedByManual ENSDARG to the manual link(s) that blocked its held gene(s)
     * @param removedLinkNotes ENSDARG to the gene(s) whose owned link to it this run removed, with the reason
     * @param geneTypes      ZFIN marker type by gene ZDB ID
     * @param symbols        gene symbol by ZDB ID
     * @param plan           the deletions {@link #plan} decided; carried out first
     * @param counts         outcome counts (all transcripts, including the ones not listed as rows)
     */
    static void load(EnsemblDatabase.AssemblyInfo assembly, String attributionPub,
                     EnsemblTranscriptFastaFile fasta, Map<String, Set<String>> genesByEnsdarg,
                     Map<String, Set<String>> heldGenes, Map<String, String> blockedByManual, Map<String, String> removedLinkNotes, Map<String, String> geneTypes, Map<String, String> symbols,
                     Map<String, String> biotypeOverrides, List<EnsemblReportRow> report, Map<String, Integer> counts,
                     Map<String, Integer> unmappedBiotypes, EnsemblTranscriptDeletion.Plan plan) {
        Session session = HibernateUtil.currentSession();
        String asm = assembly.code();
        Map<String, String> typeNameById = new HashMap<>();
        Map<String, Long> biotypeTypeIds = biotypeTypeIds(biotypeOverrides, typeNameById);
        // the reference database and the annotation method are looked up by name: their IDs differ between databases
        ReferenceDatabase transcriptDatabase = exactlyOne("Zebrafish Ensembl_Trans RNA reference database", () -> getSequenceRepository().getReferenceDatabase(
                ForeignDB.AvailableName.ENSEMBL_TRANS, ForeignDBDataType.DataType.RNA, ForeignDBDataType.SuperType.SEQUENCE, Species.Type.ZEBRAFISH));
        String genotypeId = assembly.name().endsWith("tu") ? TU_GENOTYPE : assembly.name().endsWith("ab") ? AB_GENOTYPE : null;
        if (genotypeId == null) {
            throw new IllegalStateException("Cannot tell the strain of assembly " + assembly.name() + ": its name ends in neither tu nor ab");
        }
        VocabularyTerm annotationMethod = exactlyOne("transcript annotation method '" + ANNOTATION_METHOD + "'",
                () -> new VocabularyService().getVocabularyTerm("transcript annotation method", ANNOTATION_METHOD));

        // deletions first: the maps below are read afterwards, so a deleted transcript is simply gone from them, and a moved
        // ENSDARG gets a new transcript on its new gene in the loop
        Map<String, EnsemblTranscriptDeletion.Decision> decided = new HashMap<>();
        plan.decisions().forEach(d -> decided.put(d.candidate().ensdart(), d));
        EnsemblTranscriptDeletion.delete(session, plan);
        if (plan.keptForOtherAssembly() > 0) {
            counts.merge("TRANSCRIPT_KEPT_FOR_OTHER_ASSEMBLY", plan.keptForOtherAssembly(), Integer::sum);
        }
        Map<String, String[]> replaced = new LinkedHashMap<>();   // old transcript -> {new transcript, old name}

        Map<String, String> transcriptByEnsdart = getMarkerRepository().getTranscriptIdsByEnsdart();
        Map<String, String> dblinkByTranscript = getSequenceRepository().getDBLinkIdsByLinkedRecordId(transcriptDatabase);
        Set<String> assemblyLinks = getSequenceRepository().getDBLinkIdsOnAssembly(assembly.id());
        Set<String> attributed = EnsemblDatabase.attributed(attributionPub);
        Map<String, String> typeNameByTranscript = getMarkerRepository().getTranscriptTypeNamesByTranscriptId();
        Map<String, String> onAssembly = getMarkerRepository().getTranscriptIdsByEnsdartOnAssembly(transcriptDatabase, assembly.id());
        Set<String> takenNames = getMarkerRepository().getMarkerNamesStartingWith("ensdart");
        Map<String, Set<String>> genesOfTranscript = getMarkerRepository().getGeneIdsByTranscriptId();

        // New transcripts are persisted as entities and flushed in chunks; the session is cleared after each chunk, so what the
        // loop shares between rows is fetched again by id (a reference from before the clear is detached).
        EnsemblPendingWrites pending = new EnsemblPendingWrites(attributionPub, assembly.id());
        int sinceFlush = 0;

        for (EnsemblTranscriptFastaFile.Entry e : fasta.entries()) {
            Set<String> genes = genesByEnsdarg.getOrDefault(e.ensdarg(), Set.of());
            if (genes.isEmpty()) {
                EnsemblTranscriptDeletion.Decision d = decided.get(e.ensdart());
                if (d != null) {
                    String why = removedLinkNotes.get(e.ensdarg()) != null ? "its link was removed: " + removedLinkNotes.get(e.ensdarg())
                            : !heldGenes.getOrDefault(e.ensdarg(), Set.of()).isEmpty()
                            ? "the matcher rejected " + String.join(" ", heldGenes.get(e.ensdarg())) : "no gene is matched to it";
                    String genesOf = String.join(" ", d.candidate().producedBy());
                    String symbol = symbols.getOrDefault(d.candidate().producedBy().iterator().next(), "");
                    if (d.deletable()) {
                        count(counts, "TRANSCRIPT_DELETED_ENSDARG_UNLINKED");
                        report.add(new EnsemblReportRow(asm, "transcript", "TRANSCRIPT_DELETED_ENSDARG_UNLINKED", genesOf, symbol, e.ensdarg(), e.ensdart(),
                                d.candidate().transcript() + " (of " + genesOf + ") deleted: " + e.ensdarg() + " has no gene this run; " + why));
                    } else {
                        count(counts, "TRANSCRIPT_CURATED_NOT_DELETED");
                        report.add(new EnsemblReportRow(asm, "transcript", "TRANSCRIPT_CURATED_NOT_DELETED", genesOf, symbol, e.ensdarg(), e.ensdart(),
                                d.candidate().transcript() + " (of " + genesOf + ") kept although " + e.ensdarg() + " has no gene this run (" + why
                                        + "): " + String.join("; ", d.holds())));
                    }
                    continue;
                }
                Held h = heldOutcome(e.ensdarg(), heldGenes.getOrDefault(e.ensdarg(), Set.of()), blockedByManual.get(e.ensdarg()));
                count(counts, h.outcome());
                if (h.row()) {
                    report.add(new EnsemblReportRow(asm, "transcript", h.outcome(), h.gene(), symbols.getOrDefault(h.gene().split(" ")[0], ""),
                            e.ensdarg(), e.ensdart(), h.detail()));
                }
                continue;
            }
            if (genes.size() > 1) {
                count(counts, "AMBIGUOUS_GENE");
                report.add(new EnsemblReportRow(asm, "transcript", "AMBIGUOUS_GENE", String.join(" ", genes), "", e.ensdarg(), e.ensdart(),
                        e.ensdarg() + " is on " + genes.size() + " genes"));
                continue;
            }
            String gene = genes.iterator().next();
            Long typeId = biotypeTypeIds.get(e.biotype());
            if (typeId == null) {
                unmappedBiotypes.merge(asm + " " + e.biotype(), 1, Integer::sum);
                count(counts, "UNMAPPED_BIOTYPE");
                report.add(new EnsemblReportRow(asm, "transcript", "UNMAPPED_BIOTYPE", gene, symbols.getOrDefault(gene, ""), e.ensdarg(), e.ensdart(),
                        "biotype " + e.biotype() + " has no ZFIN transcript type"));
                continue;
            }
            EnsemblTranscriptDeletion.Decision moved = decided.get(e.ensdart());
            if (moved != null && !moved.deletable()) {
                count(counts, "TRANSCRIPT_CURATED_NOT_DELETED");
                report.add(new EnsemblReportRow(asm, "transcript", "TRANSCRIPT_CURATED_NOT_DELETED", gene, symbols.getOrDefault(gene, ""), e.ensdarg(), e.ensdart(),
                        moved.candidate().transcript() + " kept on " + String.join(" ", moved.candidate().producedBy()) + " although " + e.ensdarg()
                                + " is now on " + gene + " (nothing created on " + gene + "): " + String.join("; ", moved.holds())));
                continue;
            }
            String name = e.ensdart().toLowerCase();
            String transcript = transcriptByEnsdart.get(e.ensdart());
            boolean created = transcript == null;
            boolean changed = false;
            String dblink = dblinkByTranscript.get(transcript);
            if (created) {
                if (takenNames.contains(name)) {
                    count(counts, "NAME_TAKEN");
                    report.add(new EnsemblReportRow(asm, "transcript", "NAME_TAKEN", gene, symbols.getOrDefault(gene, ""), e.ensdarg(), e.ensdart(),
                            "a marker named " + name + " exists that is not this ENSDART's transcript"));
                    continue;
                }
                Transcript newTranscript = new Transcript();
                newTranscript.setName(name);
                newTranscript.setAbbreviation(name);
                newTranscript.setMarkerType(session.get(MarkerType.class, Marker.Type.TSCRIPT.name()));
                newTranscript.setOwner(session.get(Person.class, OWNER_ZDB_ID));
                newTranscript.setTranscriptType(session.getReference(TranscriptType.class, typeId));
                newTranscript.setEnsdartId(e.ensdart());
                newTranscript.setStrain(session.get(Genotype.class, genotypeId));
                newTranscript.setAnnotationMethod(session.get(VocabularyTerm.class, annotationMethod.getId()));
                session.persist(newTranscript);
                transcript = newTranscript.getZdbID();

                MarkerRelationship relationship = new MarkerRelationship();
                relationship.setType(MarkerRelationship.Type.GENE_PRODUCES_TRANSCRIPT);
                relationship.setFirstMarker(session.getReference(Marker.class, gene));
                relationship.setSecondMarker(newTranscript);
                session.persist(relationship);
                if (attributed.add(relationship.getZdbID())) {
                    pending.attribute(relationship.getZdbID());
                }
                takenNames.add(name);
                transcriptByEnsdart.put(e.ensdart(), transcript);
                typeNameByTranscript.put(transcript, typeNameById.get(String.valueOf(typeId)));

                TranscriptDBLink link = newLink(session, newTranscript, e, assembly, transcriptDatabase);
                dblink = link.getZdbID();
                dblinkByTranscript.put(transcript, dblink);
                assemblyLinks.add(dblink);
                changed = true;
            } else {
                if (dblink == null) {
                    TranscriptDBLink link = newLink(session, session.getReference(Transcript.class, transcript), e, assembly, transcriptDatabase);
                    dblink = link.getZdbID();
                    dblinkByTranscript.put(transcript, dblink);
                    assemblyLinks.add(dblink);
                    changed = true;
                } else if (assemblyLinks.add(dblink)) {
                    // a link that is already there: adding the assembly through the entity would load the link and its assemblies
                    pending.tieToAssembly(dblink);
                    changed = true;
                }
            }
            if (attributed.add(transcript)) {
                pending.attribute(transcript);
                changed = true;
            }
            String outcome = created ? "TRANSCRIPT_ADDED" : changed ? "TRANSCRIPT_ASSEMBLY_OR_ATTRIBUTION_ADDED" : "TRANSCRIPT_ALREADY_LOADED";
            count(counts, outcome);
            if (!outcome.equals("TRANSCRIPT_ALREADY_LOADED")) {
                report.add(new EnsemblReportRow(asm, "transcript", outcome, gene, symbols.getOrDefault(gene, ""), e.ensdarg(), e.ensdart(), transcript));
            }
            if (moved != null && created) {
                replaced.put(moved.candidate().transcript(), new String[]{transcript, name});
                count(counts, "TRANSCRIPT_DELETED_ENSDARG_MOVED");
                report.add(new EnsemblReportRow(asm, "transcript", "TRANSCRIPT_DELETED_ENSDARG_MOVED", gene, symbols.getOrDefault(gene, ""), e.ensdarg(), e.ensdart(),
                        moved.candidate().transcript() + " (of " + String.join(" ", moved.candidate().producedBy()) + ") deleted: " + e.ensdarg()
                                + " is now on " + gene + "; created " + transcript + " on " + gene + " (zdb_replaced_data " + moved.candidate().transcript() + " -> " + transcript + ")"));
            }
            String transcriptType = typeNameByTranscript.getOrDefault(transcript, "");
            TranscriptType.Type type = TranscriptType.Type.getTranscriptType(transcriptType);
            String geneType = geneTypes.getOrDefault(gene, "");
            EnsemblTypeRules.Level level = EnsemblTypeRules.transcriptLevel(geneType, type);
            if (level != EnsemblTypeRules.Level.NONE) {
                String o = level == EnsemblTypeRules.Level.WARNING ? "TYPE_WARNING" : "TYPE_NOTICE";
                count(counts, o);
                report.add(new EnsemblReportRow(asm, "transcript", o, gene, symbols.getOrDefault(gene, ""), e.ensdarg(), e.ensdart(),
                        "transcript type " + transcriptType + " (Ensembl " + e.biotype() + ") under gene type " + geneType));
            }
            if (changed && ++sinceFlush >= EnsemblPendingWrites.FLUSH_EVERY) {
                pending.write(session);
                sinceFlush = 0;
            }
        }
        pending.write(session);
        EnsemblTranscriptDeletion.recordReplaced(session, replaced);
        Set<String> inFile = new HashSet<>();
        fasta.entries().forEach(e -> inFile.add(e.ensdart()));
        onAssembly.forEach((ensdart, transcript) -> {
            if (!inFile.contains(ensdart)) {
                count(counts, "NOT_IN_FILE");
                report.add(new EnsemblReportRow(asm, "transcript", "NOT_IN_FILE", "", "", "", ensdart,
                        transcript + " is on " + asm + " in ZFIN but this release has no " + ensdart));
            }
        });
    }

    private static void count(Map<String, Integer> counts, String key) {
        counts.merge(key, 1, Integer::sum);
    }

    private static TranscriptDBLink newLink(Session session, Transcript transcript, EnsemblTranscriptFastaFile.Entry e,
                                            EnsemblDatabase.AssemblyInfo assembly, ReferenceDatabase transcriptDatabase) {
        TranscriptDBLink link = new TranscriptDBLink();
        link.setTranscript(transcript);
        link.setAccessionNumber(e.ensdart());
        link.setReferenceDatabase(session.getReference(ReferenceDatabase.class, transcriptDatabase.getZdbID()));
        link.setLength(e.length());
        link.setLinkInfo("Ensembl Load, " + assembly.name());
        link.setAssemblies(new HashSet<>(Set.of(session.getReference(Assembly.class, assembly.id()))));
        session.persist(link);
        return link;
    }
}
