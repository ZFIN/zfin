package org.zfin.db.snapshot;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads each table's columns from the database and splits them with {@link ChurnRules}. */
public final class ChurnColumns {

    /** The registry that ships with the classes (next to this file). */
    public static final String DEFAULT_REGISTRY = "churn_columns.tsv";

    private ChurnColumns() {
    }

    /** The registry at {@code path}, or the bundled one when path is null. */
    public static ChurnRules loadRegistry(Path path) throws IOException {
        if (path != null) {
            if (!Files.isRegularFile(path)) {
                throw new UsageException("registry not found: " + path);
            }
            try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                return ChurnRules.parse(r);
            }
        }
        try (java.io.InputStream in = ChurnColumns.class.getResourceAsStream(DEFAULT_REGISTRY)) {
            if (in == null) {
                return ChurnRules.empty();
            }
            return ChurnRules.parse(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    /**
     * One entry per base table (relkind 'r'), schema/table order, columns in attnum
     * order. {@code schemas} empty means all user schemas; {@code tables} empty means all.
     */
    public static Map<String, ChurnRules.TableColumns> resolve(Connection conn, List<String> schemas,
                                                              List<String> tables, ChurnRules rules) throws SQLException {
        String sql = "SELECT n.nspname, c.relname, a.attname, format_type(a.atttypid, a.atttypmod),\n"
                + "       EXISTS (SELECT 1 FROM pg_index i\n"
                + "               WHERE i.indrelid = c.oid AND i.indisprimary\n"
                + "                 AND i.indnkeyatts = 1 AND i.indkey[0] = a.attnum)\n"
                + "FROM pg_class c\n"
                + "JOIN pg_namespace n ON n.oid = c.relnamespace\n"
                + "JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped\n"
                + "WHERE c.relkind = 'r'\n"
                + SchemaFilter.sql(schemas)
                + (tables.isEmpty() ? "" : "  AND n.nspname || '.' || c.relname = ANY (?)\n")
                + "ORDER BY n.nspname, c.relname, a.attnum";
        Map<String, ChurnRules.TableColumns> out = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int i = 1;
            if (!schemas.isEmpty()) {
                ps.setArray(i++, conn.createArrayOf("text", schemas.toArray()));
            }
            if (!tables.isEmpty()) {
                ps.setArray(i, conn.createArrayOf("text", tables.toArray()));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String schema = rs.getString(1);
                    String table = rs.getString(2);
                    String fqn = schema + "." + table;
                    ChurnRules.TableColumns tc = out.computeIfAbsent(fqn, k -> new ChurnRules.TableColumns(schema, table));
                    String col = rs.getString(3);
                    if (rules.isChurn(fqn, col, rs.getString(4), rs.getBoolean(5))) {
                        tc.excluded.add(col);
                    } else {
                        tc.meaningful.add(col);
                    }
                }
            }
        }
        return out;
    }

    /** The schema restriction shared by the table-listing and column queries. */
    static final class SchemaFilter {
        private SchemaFilter() {
        }

        /** SQL fragment; with a non-empty list it has one {@code ?} for a text array. */
        static String sql(List<String> schemas) {
            if (!schemas.isEmpty()) {
                return "  AND n.nspname = ANY (?)\n";
            }
            return "  AND n.nspname NOT IN ('pg_catalog','information_schema')\n"
                    + "  AND n.nspname NOT LIKE 'pg_%'\n";
        }
    }
}
