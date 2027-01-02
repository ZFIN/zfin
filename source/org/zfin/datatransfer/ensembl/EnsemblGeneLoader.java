package org.zfin.datatransfer.ensembl;

import org.hibernate.Session;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.*;
import org.zfin.framework.HibernateUtil;
import org.zfin.marker.Marker;
import org.zfin.sequence.MarkerDBLink;
import org.zfin.sequence.ReferenceDatabase;
import org.zfin.sequence.gff.Assembly;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.zfin.repository.RepositoryFactory.getInfrastructureRepository;
import static org.zfin.repository.RepositoryFactory.getSequenceRepository;

/**
 * Step 5 of the Ensembl load: applies a {@link EnsemblGeneMatcher.Result} to the assembly's {@code db_link}s. Adds the
 * new links (with their {@code db_link_assembly} row and the attribution), removes the links the load owns that are
 * no longer supported, takes only the load's attribution off a link that also carries a manual one, and adds the
 * load's attribution to a manual link that everything confirms. It never removes a manual link. The caller checks the
 * removal cap first and owns the transaction.
 * <p>
 * New links are {@link MarkerDBLink} entities, flushed and cleared in chunks. Removals are bulk deletes of the links'
 * zdb_active_data rows (the database cascades), the attribution of a mixed link a bulk HQL delete; attributions and the
 * assembly rows of links that already exist are JDBC batches ({@link EnsemblPendingWrites}).
 */
final class EnsemblGeneLoader {

    private static final int DELETE_CHUNK = 1000;

    /** What was done, for the summary; each is a count of links. */
    record Counts(int added, int removed, int attributionRemoved, int attributionAdded, int assemblyRowsAdded) {
    }

    private EnsemblGeneLoader() {
    }

    static Counts apply(EnsemblDatabase.AssemblyInfo assembly, EnsemblDatabase.Publications pubs, EnsemblGeneMatcher.Result result) {
        Session session = HibernateUtil.currentSession();
        Map<String, String> dblinkByPair = new HashMap<>();
        for (EnsemblDatabase.ExistingLinkRow l : EnsemblDatabase.existingLinks(assembly)) {
            dblinkByPair.put(l.link().ensdarg() + "|" + l.link().zdbId(), l.dblinkId());
        }
        Set<String> assemblyLinks = getSequenceRepository().getDBLinkIdsOnAssembly(assembly.id());
        Set<String> attributed = EnsemblDatabase.attributed(pubs.attribution());
        int added = 0, removed = 0, attributionRemoved = 0, attributionAdded = 0, assemblyRows = 0;
        EnsemblPendingWrites pending = new EnsemblPendingWrites(pubs.attribution(), assembly.id());
        List<String> toRemove = new ArrayList<>();

        for (LinkResult l : result.links()) {
            String id = dblinkByPair.get(l.ensdarg() + "|" + l.zdbId());
            switch (l.action()) {
                case REMOVE_LINK -> {
                    toRemove.add(id);
                    removed++;
                }
                case REMOVE_LOAD_ATTRIBUTION -> {
                    getInfrastructureRepository().deleteAttributions(id, pubs.managed());
                    attributionRemoved++;
                }
                case ADD_LOAD_ATTRIBUTION -> {
                    if (attributed.add(id)) {
                        pending.attribute(id);
                        attributionAdded++;
                    }
                }
                default -> {
                }
            }
            // a kept or confirmed link must be tied to the assembly
            boolean keeps = l.action() == Action.NONE || l.action() == Action.ADD_LOAD_ATTRIBUTION;
            boolean supported = l.outcome() == LinkOutcome.ALREADY_LOADED || l.outcome() == LinkOutcome.KEPT_Z11_BRIDGE
                    || l.outcome() == LinkOutcome.MANUAL_LINK_CONFIRMED;
            if (keeps && supported && assemblyLinks.add(id)) {
                pending.tieToAssembly(id);
                assemblyRows++;
            }
        }
        // removals: one bulk delete per chunk of zdb_active_data rows, the database cascades to the link and what hangs off it
        for (int i = 0; i < toRemove.size(); i += DELETE_CHUNK) {
            getInfrastructureRepository().deleteActiveData(toRemove.subList(i, Math.min(toRemove.size(), i + DELETE_CHUNK)));
        }

        int sinceFlush = 0;
        for (PairResult p : result.additions()) {
            MarkerDBLink link = new MarkerDBLink();
            link.setMarker(session.getReference(Marker.class, p.zdbId()));
            link.setAccessionNumber(p.ensdarg());
            link.setReferenceDatabase(session.getReference(ReferenceDatabase.class, assembly.geneFdbcont()));
            link.setAssemblies(new HashSet<>(Set.of(session.getReference(Assembly.class, assembly.id()))));
            session.persist(link);
            pending.attribute(link.getZdbID());
            added++;
            if (++sinceFlush >= EnsemblPendingWrites.FLUSH_EVERY) {
                pending.write(session);
                sinceFlush = 0;
            }
        }
        pending.write(session);
        return new Counts(added, removed, attributionRemoved, attributionAdded, assemblyRows);
    }
}
