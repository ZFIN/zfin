package org.zfin.datatransfer.ensembl;

import org.hibernate.Session;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.ExistingLink;
import org.zfin.datatransfer.ensembl.EnsemblGeneMatcher.ZfinGene;
import org.zfin.framework.HibernateUtil;
import org.zfin.infrastructure.RecordAttribution;
import org.zfin.sequence.ForeignDB;
import org.zfin.sequence.ForeignDBDataType;
import org.zfin.sequence.ReferenceDatabase;
import org.zfin.sequence.gff.Assembly;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.zfin.repository.RepositoryFactory.*;

/**
 * Reads of the ZFIN side of the Ensembl load, and the small lookups the loaders share, through the Hibernate repositories
 * (HQL projections, no entities loaded for the bulk reads). Reference databases are found by name, never by ZDB ID: the
 * {@code foreign_db_contains} IDs differ between database copies.
 */
final class EnsemblDatabase {

    static final String LOAD_NAME = "Ensembl";
    /** The publication of the old mapping load: always in the managed set, so its links stay owned and removable. */
    static final String OLD_LOAD_PUBLICATION = "ZDB-PUB-261020-6";

    private EnsemblDatabase() {
    }

    /** What the load needs to know about one assembly in this database. {@code geneFdbcont} is the ID of its Ensembl(name) reference database. */
    record AssemblyInfo(long id, String name, String code, String gcfIdentifier, String geneFdbcont) {
    }

    /** The configuration in {@code load_publication}: the managed set, and the publication new links are attributed to. */
    record Publications(Set<String> managed, String attribution) {
    }

    /** The lookup the load makes by name: exactly one row, or the "Expected exactly one ..." error. */
    static <T> T exactlyOne(String what, java.util.function.Supplier<T> lookup) {
        T found;
        try {
            found = lookup.get();
        } catch (jakarta.persistence.NonUniqueResultException | org.hibernate.NonUniqueResultException e) {
            throw new IllegalStateException("Expected exactly one " + what + " but found more", e);
        }
        if (found == null) {
            throw new IllegalStateException("Expected exactly one " + what + " but found 0");
        }
        return found;
    }

    /** {@code GRCz12ab} to {@code z12ab}: the name the frozen files and the reports use. */
    static String code(String assemblyName) {
        return assemblyName.startsWith("GRC") ? assemblyName.substring(3) : assemblyName;
    }

    /** The Zebrafish "summary page" reference database named {@code name} (a gene page link: Gene, Ensembl(GRCz12ab), ...), or null. */
    static ReferenceDatabase summaryPageDatabase(String name) {
        ForeignDB.AvailableName available;
        try {
            available = ForeignDB.AvailableName.getType(name);
        } catch (RuntimeException e) {
            return null;
        }
        return getSequenceRepository().getReferenceDatabase(available, ForeignDBDataType.DataType.OTHER,
                ForeignDBDataType.SuperType.SUMMARY_PAGE, org.zfin.Species.Type.ZEBRAFISH);
    }

    /** The current assemblies ZFIN loads Ensembl data for: current, with a GenBank identifier and an Ensembl(name) database. */
    static List<AssemblyInfo> trackedAssemblies() {
        List<AssemblyInfo> out = new ArrayList<>();
        for (Assembly a : HibernateUtil.currentSession().createQuery(
                "from Assembly a where a.current = true and a.gcfIdentifier is not null order by a.name", Assembly.class).list()) {
            ReferenceDatabase database = summaryPageDatabase("Ensembl(" + a.getName() + ")");
            if (database != null) {
                out.add(new AssemblyInfo(a.getId(), a.getName(), code(a.getName()), a.getGcfIdentifier(), database.getZdbID()));
            }
        }
        return out;
    }

    /**
     * The load's publications: every {@code lp_load_managed} row, and the precedence 1 one is where new links go.
     * Native SQL: {@code load_publication} has no entity.
     */
    @SuppressWarnings("unchecked")
    static Publications publications() {
        Set<String> managed = new TreeSet<>();
        String attribution = null;
        Long loads = HibernateUtil.currentSession().createQuery("select count(*) from Load where name = :name", Long.class)
                .setParameter("name", LOAD_NAME).uniqueResult();
        if (loads == null || loads == 0) {
            throw new IllegalStateException("There is no '" + LOAD_NAME + "' row in the load table: the migration "
                    + "0100-ZFIN-10629-ensembl-load.sql has not run. Nothing was done.");
        }
        List<Object[]> rows = HibernateUtil.currentSession().createNativeQuery("""
                select lp_pub_zdb_id, lp_precedence from load_publication join load on lp_ld_id = ld_id
                 where ld_name = :name and lp_load_managed order by lp_precedence nulls last, lp_pub_zdb_id""")
                .setParameter("name", LOAD_NAME).getResultList();
        for (Object[] r : rows) {
            managed.add((String) r[0]);
            if (r[1] != null && ((Number) r[1]).intValue() == 1) {
                attribution = (String) r[0];
            }
        }
        if (managed.isEmpty()) {
            throw new IllegalStateException("The '" + LOAD_NAME + "' load has no managed publication in load_publication. "
                    + "Migration 0101-ZFIN-10629-weekly-load-publication.sql adds one (lp_load_managed = true, lp_precedence = 1) for ZDB-PUB-261208-14; it skips that row when the publication is not in the database.");
        }
        if (!managed.contains(OLD_LOAD_PUBLICATION)) {
            throw new IllegalStateException("The '" + LOAD_NAME + "' load's managed publications " + managed + " do not include "
                    + OLD_LOAD_PUBLICATION + " (the old mapping load's publication); without it its links would not be owned. "
                    + "The migration 0100-ZFIN-10629-ensembl-load.sql inserts that row.");
        }
        if (attribution == null) {
            throw new IllegalStateException("None of the '" + LOAD_NAME + "' load's managed publications has lp_precedence = 1; "
                    + "that one is where new links and transcripts are attributed. Managed: " + managed);
        }
        return new Publications(managed, attribution);
    }

    /** The last Ensembl release processed for an assembly (from the load_file_log of its files), or null. */
    static String lastRelease(String accession) {
        return HibernateUtil.currentSession().createQuery("""
                        select max(l.releaseNumber) from LoadFileLog l
                         where l.loadName = :name and l.processedDate is not null and l.source like :folder""", String.class)
                .setParameter("name", LOAD_NAME)
                .setParameter("folder", folderPattern(accession))
                .uniqueResult();
    }

    /**
     * The count of ZFIN genes in the assembly's xref at its last real run (from the notes of that file's load_file_log row,
     * see {@link EnsemblXrefGuard}), or null when there is none or it predates the count.
     */
    static Integer lastXrefZfinGenes(String accession, String assemblyCode) {
        String notes = HibernateUtil.currentSession().createQuery("""
                        select l.notes from LoadFileLog l
                         where l.loadName = :name and l.processedDate is not null and l.source like :folder
                           and l.filename = :file
                         order by l.lfl_id desc""", String.class)
                .setParameter("name", LOAD_NAME)
                .setParameter("folder", folderPattern(accession))
                .setParameter("file", assemblyCode + ".xref.tsv.gz")
                .setMaxResults(1)
                .uniqueResult();
        return EnsemblXrefGuard.parseCount(notes);
    }

    /** {@code GCA_052040795.1} to a LIKE pattern for its folder: {@code %/GCA/052/040/795/1/ensembl/%}. */
    static String folderPattern(String accession) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("GCA_(\\d{3})(\\d{3})(\\d{3})\\.(\\d+)").matcher(accession);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a GenBank assembly accession: " + accession);
        }
        return "%/GCA/" + m.group(1) + "/" + m.group(2) + "/" + m.group(3) + "/" + m.group(4) + "/ensembl/%";
    }

    /** Reads everything the matcher needs from ZFIN for one assembly, into an {@link EnsemblGeneMatcher.Input}. */
    @SuppressWarnings("unchecked")
    static EnsemblGeneMatcher.Input matcherInput(AssemblyInfo assembly, Publications pubs,
                                                 Map<String, String> geneBiotypes, EnsemblXrefFile xref,
                                                 NcbiEnsemblEvidence ncbi, Z11Z12Mapping mapping) {
        Session session = HibernateUtil.currentSession();
        ReferenceDatabase ncbiDatabase = exactlyOne("Zebrafish NCBI Gene reference database", () -> summaryPageDatabase("Gene"));
        ReferenceDatabase uniprotDatabase = exactlyOne("Zebrafish UniProtKB polypeptide reference database", () -> getSequenceRepository().getReferenceDatabase(
                ForeignDB.AvailableName.UNIPROTKB, ForeignDBDataType.DataType.POLYPEPTIDE, ForeignDBDataType.SuperType.SEQUENCE, org.zfin.Species.Type.ZEBRAFISH));
        ReferenceDatabase z11Database = exactlyOne("Zebrafish Ensembl(GRCz11) reference database", () -> summaryPageDatabase("Ensembl(GRCz11)"));

        Map<String, ZfinGene> genes = new TreeMap<>();
        for (String[] r : getMarkerRepository().getGeneDomainMarkerRows()) {
            genes.put(r[0], new ZfinGene(r[0], r[1], r[2]));
        }
        // Native SQL: zdb_replaced_data has no entity
        Map<String, String> replaced = new TreeMap<>();
        for (Object[] r : (List<Object[]>) session.createNativeQuery("select zrepld_old_zdb_id, zrepld_new_zdb_id from zdb_replaced_data").getResultList()) {
            replaced.put((String) r[0], (String) r[1]);
        }
        Map<String, Set<String>> ncbiIds = new TreeMap<>(getSequenceRepository().getAccessionsByLinkedRecordId(ncbiDatabase));
        Map<String, Set<String>> z11 = new TreeMap<>(getSequenceRepository().getAccessionsByLinkedRecordId(z11Database));
        Map<String, Set<String>> genesByUniprot = new TreeMap<>(getSequenceRepository().getLinkedRecordIdsByAccession(uniprotDatabase));
        List<ExistingLink> links = new ArrayList<>();
        for (ExistingLinkRow l : existingLinks(assembly)) {
            links.add(l.link());
        }
        String column = assembly.code();
        return new EnsemblGeneMatcher.Input(assembly.code(), geneBiotypes, xref.zfinIdsByEnsdarg(), xref.uniprotByEnsdarg(), ncbi,
                mapping.evidence(column), mapping.conflicts(column), genes, replaced, ncbiIds, genesByUniprot, z11, links,
                pubs.managed());
    }

    /**
     * What the z11 to z12 mapping needs from ZFIN, read once before the run changes anything: [gene to its GRCz11 ENSDARGs,
     * gene to its NCBI Gene IDs]. (The load only writes GRCz12 and GRCz13 links, so these never change during a run.)
     */
    static List<Map<String, Set<String>>> zfinLinksForMapping() {
        ReferenceDatabase ncbiDatabase = exactlyOne("Zebrafish NCBI Gene reference database", () -> summaryPageDatabase("Gene"));
        ReferenceDatabase z11Database = exactlyOne("Zebrafish Ensembl(GRCz11) reference database", () -> summaryPageDatabase("Ensembl(GRCz11)"));
        return List.of(new TreeMap<>(getSequenceRepository().getAccessionsByLinkedRecordId(z11Database)),
                new TreeMap<>(getSequenceRepository().getAccessionsByLinkedRecordId(ncbiDatabase)));
    }

    /** One existing Ensembl link of the assembly and its db_link ZDB ID. */
    record ExistingLinkRow(ExistingLink link, String dblinkId) {
    }

    /** The assembly's Ensembl links, ordered by gene and ENSDARG, with all their attributions. */
    static List<ExistingLinkRow> existingLinks(AssemblyInfo assembly) {
        ReferenceDatabase database = HibernateUtil.currentSession().getReference(ReferenceDatabase.class, assembly.geneFdbcont());
        Map<String, Set<String>> attributions = getInfrastructureRepository().getAttributionSourcesOfDBLinks(database);
        List<ExistingLinkRow> out = new ArrayList<>();
        for (String[] r : getSequenceRepository().getDBLinkRows(database)) {
            out.add(new ExistingLinkRow(new ExistingLink(r[0], r[1], attributions.getOrDefault(r[2], new TreeSet<>())), r[2]));
        }
        return out;
    }

    /** The ZDB IDs of the records attributed to {@code pub} with the standard attribution type. */
    static Set<String> attributed(String pub) {
        return getInfrastructureRepository().getAttributedDataIds(pub, RecordAttribution.SourceType.STANDARD);
    }
}
