package org.zfin.db.snapshot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Which columns are "churn": left out of the meaningful-content (real) hash.
 * <p>
 * A column is excluded when an auto rule matches and the registry does not rescue it
 * with {@code include}:
 * <ul>
 * <li>date / time / timestamp typed columns;</li>
 * <li>integer, bigint or smallint columns named {@code id} or {@code *_id} (ZFIN's real
 * identifiers are text ZDB IDs, so an integer id is a regenerated surrogate);</li>
 * <li>a single-column integer primary key, whatever its name;</li>
 * <li>anything the registry lists as {@code exclude} for the table.</li>
 * </ul>
 * Registry lines: {@code <schema.table> exclude|include col1,col2}, whitespace
 * separated, {@code #} comments. Later lines override earlier ones for the same column.
 */
public class ChurnRules {

    private static final Pattern TIME_TYPE = Pattern.compile("^(date|time|timestamp).*");
    private static final Pattern INT_TYPE = Pattern.compile("^(integer|bigint|smallint).*");
    private static final Pattern ID_NAME = Pattern.compile("(^id$|_id$)");

    private final Map<String, String> directives = new HashMap<>();

    public static ChurnRules empty() {
        return new ChurnRules();
    }

    public static ChurnRules parse(Reader reader) throws IOException {
        ChurnRules rules = new ChurnRules();
        BufferedReader in = new BufferedReader(reader);
        String line;
        while ((line = in.readLine()) != null) {
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash);
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] f = line.split("[ \\t]+");
            if (f.length < 3) {
                continue;
            }
            for (String col : f[2].split(",")) {
                if (!col.isEmpty()) {
                    rules.directives.put(f[0] + "|" + col, f[1]);
                }
            }
        }
        return rules;
    }

    /** "exclude", "include" or null. */
    public String directive(String schemaTable, String column) {
        return directives.get(schemaTable + "|" + column);
    }

    /** Is this column churn? {@code type} is the {@code format_type} text. */
    public boolean isChurn(String schemaTable, String column, String type, boolean solePrimaryKey) {
        boolean isInt = INT_TYPE.matcher(type).matches();
        boolean ex = TIME_TYPE.matcher(type).matches()
                || (isInt && ID_NAME.matcher(column).find())
                || (isInt && solePrimaryKey);
        String d = directive(schemaTable, column);
        if ("exclude".equals(d)) {
            ex = true;
        }
        if ("include".equals(d)) {
            ex = false;
        }
        return ex;
    }

    /** One table's columns, split into churn and meaningful, in attnum order. */
    public static class TableColumns {
        public final String schema;
        public final String table;
        public final List<String> excluded = new ArrayList<>();
        public final List<String> meaningful = new ArrayList<>();

        public TableColumns(String schema, String table) {
            this.schema = schema;
            this.table = table;
        }

        public String fqn() {
            return schema + "." + table;
        }

        /** ';'-separated, as stored in summary.csv. */
        public String excludedList() {
            return String.join(";", excluded);
        }

        public String meaningfulList() {
            return String.join(";", meaningful);
        }
    }
}
