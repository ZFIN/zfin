package org.zfin.db.snapshot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Command-line flags with environment-variable fallbacks. A flag given on the
 * command line always wins over its environment variable.
 * <p>
 * Flags are {@code --name value}, {@code --name=value}, or bare {@code --name} for
 * booleans. Anything that does not start with {@code --} is a positional argument
 * (only if the spec allows them). Unknown flags are errors.
 */
public class CliArgs {

    /** What a tool accepts. */
    public static class Spec {
        private final Map<String, String> envOf = new LinkedHashMap<>();
        private final Map<String, Boolean> isBool = new LinkedHashMap<>();
        private boolean positionals;

        public Spec value(String name, String env) {
            envOf.put(name, env);
            isBool.put(name, false);
            return this;
        }

        public Spec bool(String name, String env) {
            envOf.put(name, env);
            isBool.put(name, true);
            return this;
        }

        public Spec positionals() {
            positionals = true;
            return this;
        }
    }

    private final Map<String, String> given = new LinkedHashMap<>();
    private final Map<String, String> env;
    private final Spec spec;
    private final List<String> positional = new ArrayList<>();

    private CliArgs(Spec spec, Map<String, String> env) {
        this.spec = spec;
        this.env = env;
    }

    public static CliArgs parse(Spec spec, String[] argv, Map<String, String> env) {
        CliArgs a = new CliArgs(spec, env);
        for (int i = 0; i < argv.length; i++) {
            String arg = argv[i];
            if (!arg.startsWith("--")) {
                if (!spec.positionals) {
                    throw new UsageException("unexpected argument: " + arg);
                }
                a.positional.add(arg);
                continue;
            }
            String name = arg.substring(2);
            String inline = null;
            int eq = name.indexOf('=');
            if (eq >= 0) {
                inline = name.substring(eq + 1);
                name = name.substring(0, eq);
            }
            Boolean bool = spec.isBool.get(name);
            if (bool == null) {
                throw new UsageException("unknown flag: --" + name);
            }
            if (bool) {
                a.given.put(name, inline == null ? "true" : inline);
            } else if (inline != null) {
                a.given.put(name, inline);
            } else {
                if (i + 1 >= argv.length) {
                    throw new UsageException("--" + name + " needs a value");
                }
                a.given.put(name, argv[++i]);
            }
        }
        return a;
    }

    /** The flag's value, else its environment variable, else null. Empty strings count as unset. */
    public String get(String name) {
        String v = given.get(name);
        if (v != null && !v.isEmpty()) {
            return v;
        }
        String e = spec.envOf.get(name);
        if (e != null) {
            v = env.get(e);
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return null;
    }

    public String get(String name, String dflt) {
        String v = get(name);
        return v == null ? dflt : v;
    }

    /** A boolean flag: given bare (or =true/1/yes), or its environment variable set to 1/true/yes. */
    public boolean has(String name) {
        String v = get(name);
        return v != null && (v.equals("1") || v.equalsIgnoreCase("true") || v.equalsIgnoreCase("yes"));
    }

    public List<String> positional() {
        return positional;
    }

    /** Split a comma-separated list, trimming blanks; null or empty gives an empty list. */
    public static List<String> splitList(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) {
            return out;
        }
        for (String p : s.replace(" ", "").split(",")) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }
}
