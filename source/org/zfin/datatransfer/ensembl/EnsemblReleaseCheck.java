package org.zfin.datatransfer.ensembl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Step 0 of the Ensembl load: is there an Ensembl release ZFIN has not processed? Pure; the manifest and the last
 * processed releases are passed in.
 *
 * <p>ZFIN's assemblies map to Ensembl's through the GenBank accession in {@code assembly.a_gcf_identifier}
 * ({@code GCF_049306965.1_GRCz12tu} is {@code GCA_049306965.1}). Assemblies of the species that ZFIN does not track are
 * listed, so a new one (as GRCz13ab was) is noticed; {@link #IGNORED_ASSEMBLY_NAMES} are known and not wanted.
 */
public final class EnsemblReleaseCheck {

    /** Other zebrafish assemblies Ensembl publishes that ZFIN has decided not to use. */
    public static final Set<String> IGNORED_ASSEMBLY_NAMES = Set.of("ASM3317019v3", "GRCz11");

    /**
     * {@code OLDER_THAN_PROCESSED}: Ensembl's newest release for the assembly is older than the one ZFIN processed last
     * (Ensembl withdrew a release, or species.json was served from a stale mirror); the load refuses it rather than
     * move the database back to older data.
     */
    public enum Status {NEW_RELEASE, UNCHANGED, NOT_IN_MANIFEST, OLDER_THAN_PROCESSED}

    /** @param lastLoaded the release processed last, or null if never */
    public record AssemblyCheck(String assembly, String accession, Status status, String latest, String lastLoaded,
                                EnsemblSpeciesManifest.Release release) {
    }

    public record Result(List<AssemblyCheck> checks, List<String> untracked) {
        public boolean anyNewRelease() {
            return checks.stream().anyMatch(c -> c.status() == Status.NEW_RELEASE);
        }
    }

    private EnsemblReleaseCheck() {
    }

    /** {@code GCF_049306965.1_GRCz12tu} to {@code GCA_049306965.1}; null if the identifier is not of that form. */
    public static String genbankAccession(String gcfIdentifier) {
        if (gcfIdentifier == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^GCF_(\\d+\\.\\d+)").matcher(gcfIdentifier);
        return m.find() ? "GCA_" + m.group(1) : null;
    }

    /**
     * @param tracked    ZFIN assembly name (e.g. GRCz12tu) to its a_gcf_identifier
     * @param lastLoaded ZFIN assembly name to the last release processed (absent when never)
     */
    public static Result check(EnsemblSpeciesManifest manifest, Map<String, String> tracked, Map<String, String> lastLoaded) {
        List<AssemblyCheck> checks = new ArrayList<>();
        Map<String, String> trackedAccessions = new TreeMap<>();
        for (Map.Entry<String, String> t : tracked.entrySet()) {
            String accession = genbankAccession(t.getValue());
            trackedAccessions.put(t.getKey(), accession);
            EnsemblSpeciesManifest.Assembly a = accession == null ? null : manifest.assemblies().get(accession);
            EnsemblSpeciesManifest.Release newest = a == null ? null : a.newest();
            String last = lastLoaded.get(t.getKey());
            if (newest == null) {
                checks.add(new AssemblyCheck(t.getKey(), accession, Status.NOT_IN_MANIFEST, null, last, null));
            } else if (last == null || newest.release().compareTo(last) > 0) {
                checks.add(new AssemblyCheck(t.getKey(), accession, Status.NEW_RELEASE, newest.release(), last, newest));
            } else if (newest.release().compareTo(last) < 0) {
                checks.add(new AssemblyCheck(t.getKey(), accession, Status.OLDER_THAN_PROCESSED, newest.release(), last, newest));
            } else {
                checks.add(new AssemblyCheck(t.getKey(), accession, Status.UNCHANGED, newest.release(), last, newest));
            }
        }
        List<String> untracked = new ArrayList<>();
        for (EnsemblSpeciesManifest.Assembly a : manifest.assemblies().values()) {
            if (!trackedAccessions.containsValue(a.accession()) && !IGNORED_ASSEMBLY_NAMES.contains(a.name())) {
                untracked.add(a.name() + " (" + a.accession() + ")");
            }
        }
        return new Result(checks, untracked);
    }
}
