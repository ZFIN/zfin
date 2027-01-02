package org.zfin.datatransfer.ensembl;

import org.hibernate.Session;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;

/**
 * The rows the Ensembl loads write as JDBC batches, after the entities of a chunk are flushed, because Hibernate cannot batch
 * them: {@code record_attribution} has an identity key (and its data ID has to be in zdb_active_data already, so it follows
 * the flush), and {@code db_link_assembly} of a link that already exists would otherwise load the link and its assemblies
 * just to add one row. {@link #write} also clears the session, so it does not grow.
 */
final class EnsemblPendingWrites {

    static final int FLUSH_EVERY = 500;

    private final List<String> attributions = new ArrayList<>();
    private final List<String> assemblyLinks = new ArrayList<>();
    private final String attributionPub;
    private final long assemblyId;

    EnsemblPendingWrites(String attributionPub, long assemblyId) {
        this.attributionPub = attributionPub;
        this.assemblyId = assemblyId;
    }

    void attribute(String dataId) {
        attributions.add(dataId);
    }

    void tieToAssembly(String dblinkId) {
        assemblyLinks.add(dblinkId);
    }

    boolean isEmpty() {
        return attributions.isEmpty() && assemblyLinks.isEmpty();
    }

    /** Flushes the session's entities, runs the batches, clears the session. */
    void write(Session session) {
        session.flush();
        if (!isEmpty()) {
            session.doWork(c -> {
                try (PreparedStatement insAttribution = c.prepareStatement(
                             "insert into record_attribution (recattrib_data_zdb_id, recattrib_source_zdb_id) values (?, ?)");
                     PreparedStatement insAssembly = c.prepareStatement(
                             "insert into db_link_assembly (dbla_dblink_zdb_id, dbla_a_pk_id) values (?, ?)")) {
                    for (String dataId : attributions) {
                        insAttribution.setString(1, dataId);
                        insAttribution.setString(2, attributionPub);
                        insAttribution.addBatch();
                    }
                    insAttribution.executeBatch();
                    for (String dblinkId : assemblyLinks) {
                        insAssembly.setString(1, dblinkId);
                        insAssembly.setLong(2, assemblyId);
                        insAssembly.addBatch();
                    }
                    insAssembly.executeBatch();
                }
            });
            attributions.clear();
            assemblyLinks.clear();
        }
        session.clear();
    }
}
