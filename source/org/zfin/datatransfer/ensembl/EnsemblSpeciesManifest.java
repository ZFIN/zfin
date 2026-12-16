package org.zfin.datatransfer.ensembl;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads the {@code Danio_rerio} entry of Ensembl's {@code https://ftp.ebi.ac.uk/pub/ensemblorganisms/species.json}
 * (about 59 MB, other species first and last) with a streaming parser, and stops as soon as that entry is read, so
 * only the first few MB are fetched. Layout:
 * <pre>
 * species.Danio_rerio.assemblies.&lt;GCA_...&gt;.name
 * species.Danio_rerio.assemblies.&lt;GCA_...&gt;.genebuild_providers.ensembl.&lt;release&gt;.release
 * species.Danio_rerio.assemblies.&lt;GCA_...&gt;.genebuild_providers.ensembl.&lt;release&gt;.paths.genebuild.files.annotations.{cdna.fa.bgz, xref.tsv.gz}
 * </pre>
 * Paths are relative to {@code https://ftp.ebi.ac.uk/pub/ensemblorganisms/}. An assembly can have several Ensembl
 * releases; {@link Assembly#newest()} is the latest by release name ({@code 2026_09} sorts after {@code 2025_12}).
 */
public final class EnsemblSpeciesManifest {

    public static final String BASE_URL = "https://ftp.ebi.ac.uk/pub/ensemblorganisms/";
    public static final String SPECIES_URL = BASE_URL + "species.json";
    public static final String SPECIES = "Danio_rerio";

    /** One Ensembl release of one assembly's gene set. */
    public record Release(String release, String cdnaPath, String xrefPath) {
        /** Folder holding the files, with a trailing slash, e.g. {@code GCA/052/040/795/2/ensembl/2026_09/geneset/}. */
        public String folder() {
            return cdnaPath.substring(0, cdnaPath.lastIndexOf('/') + 1);
        }
    }

    /** An assembly with every Ensembl release the manifest lists for it. */
    public record Assembly(String accession, String name, Map<String, Release> releases) {
        /** The latest release that has both files; null if none. */
        public Release newest() {
            Release best = null;
            for (Release r : releases.values()) {
                if (r.cdnaPath() != null && r.xrefPath() != null && (best == null || r.release().compareTo(best.release()) > 0)) {
                    best = r;
                }
            }
            return best;
        }
    }

    private final Map<String, Assembly> assemblies = new TreeMap<>();

    public static EnsemblSpeciesManifest read(InputStream in) throws IOException {
        EnsemblSpeciesManifest manifest = new EnsemblSpeciesManifest();
        try (JsonParser p = new JsonFactory().createParser(in)) {
            if (p.nextToken() != JsonToken.START_OBJECT) {
                throw new IOException("species.json is not a JSON object");
            }
            boolean found = false;
            while (!found && p.nextToken() == JsonToken.FIELD_NAME) {
                String top = p.currentName();
                p.nextToken();
                if (!top.equals("species")) {
                    p.skipChildren();
                    continue;
                }
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    String species = p.currentName();
                    p.nextToken();
                    if (species.equals(SPECIES)) {
                        manifest.readSpecies(p);
                        found = true;
                        break;
                    }
                    p.skipChildren();
                }
            }
            if (!found) {
                throw new IOException("species.json has no " + SPECIES + " entry");
            }
        }
        return manifest;
    }

    private void readSpecies(JsonParser p) throws IOException {
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            String field = p.currentName();
            p.nextToken();
            if (!field.equals("assemblies")) {
                p.skipChildren();
                continue;
            }
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                String accession = p.currentName();
                p.nextToken();
                readAssembly(p, accession);
            }
        }
    }

    private void readAssembly(JsonParser p, String accession) throws IOException {
        String name = accession;
        Map<String, Release> releases = new TreeMap<>();
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            String field = p.currentName();
            JsonToken t = p.nextToken();
            if (field.equals("name") && t == JsonToken.VALUE_STRING) {
                name = p.getText();
            } else if (field.equals("genebuild_providers") && t == JsonToken.START_OBJECT) {
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    String provider = p.currentName();
                    p.nextToken();
                    if (!provider.equals("ensembl")) {
                        p.skipChildren();
                        continue;
                    }
                    while (p.nextToken() == JsonToken.FIELD_NAME) {
                        String key = p.currentName();
                        p.nextToken();
                        Release r = readRelease(p, key);
                        if (r != null) {
                            releases.put(r.release(), r);
                        }
                    }
                }
            } else {
                p.skipChildren();
            }
        }
        assemblies.put(accession, new Assembly(accession, name, releases));
    }

    /** One release object: its {@code release} and the genebuild annotation paths. */
    private Release readRelease(JsonParser p, String key) throws IOException {
        String release = key;
        String cdna = null, xref = null;
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            String field = p.currentName();
            JsonToken t = p.nextToken();
            if (field.equals("release") && t == JsonToken.VALUE_STRING) {
                release = p.getText();
            } else if (field.equals("paths") && t == JsonToken.START_OBJECT) {
                List<String> found = Arrays.asList(null, null);   // a release without a genebuild section has no files: newest() skips it
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    String section = p.currentName();
                    p.nextToken();
                    if (section.equals("genebuild")) {
                        found = readGenebuild(p);
                    } else {
                        p.skipChildren();
                    }
                }
                cdna = found.get(0);
                xref = found.get(1);
            } else {
                p.skipChildren();
            }
        }
        return new Release(release, cdna, xref);
    }

    /** {@code genebuild.files.annotations}: returns [cdna path, xref path] (null when absent). */
    private List<String> readGenebuild(JsonParser p) throws IOException {
        String[] result = new String[2];
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            String field = p.currentName();
            p.nextToken();
            if (!field.equals("files")) {
                p.skipChildren();
                continue;
            }
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                String group = p.currentName();
                p.nextToken();
                if (!group.equals("annotations")) {
                    p.skipChildren();
                    continue;
                }
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    String file = p.currentName();
                    JsonToken t = p.nextToken();
                    if (t == JsonToken.VALUE_STRING && file.equals("cdna.fa.bgz")) {
                        result[0] = p.getText();
                    } else if (t == JsonToken.VALUE_STRING && file.equals("xref.tsv.gz")) {
                        result[1] = p.getText();
                    } else {
                        p.skipChildren();
                    }
                }
            }
        }
        return java.util.Arrays.asList(result);
    }

    /** Every assembly of the species, by accession (GCA_...). */
    public Map<String, Assembly> assemblies() {
        return assemblies;
    }
}
