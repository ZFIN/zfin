package org.zfin.db.snapshot;

import org.zfin.properties.ZfinProperties;
import org.zfin.properties.ZfinPropertiesEnum;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opens the connection the tools use. Defaults to the stack's own database: JDBC_URL
 * from zfin.properties (found through ZFIN_PROPERTIES_PATH, the way compareTables.groovy
 * does). {@code --db}, {@code --host} and {@code --jdbc-url} (or DBNAME, PGHOST)
 * override parts of it; {@code --user}/PGUSER and PGPASSWORD supply credentials
 * (otherwise the driver's defaults, including ~/.pgpass, apply).
 */
public final class SnapshotDb {
    private static final Pattern URL = Pattern.compile("^(jdbc:postgresql://)([^/:]*)(:\\d+)?(/[^?]*)?(\\?.*)?$");

    private SnapshotDb() {
    }

    /** Build the URL: base, with host and database replaced when given. Pure, for tests. */
    public static String buildUrl(String base, String host, String db) {
        Matcher m = URL.matcher(base);
        if (!m.matches()) {
            if (host != null || db != null) {
                throw new UsageException("cannot apply --host/--db to this JDBC URL: " + base);
            }
            return base;
        }
        String h = host != null ? host : m.group(2);
        String port = m.group(3) == null ? "" : m.group(3);
        String path = db != null ? "/" + db : (m.group(4) == null ? "" : m.group(4));
        return m.group(1) + h + port + path + (m.group(5) == null ? "" : m.group(5));
    }

    public static Connection connect(CliArgs args, java.util.Map<String, String> env) throws SQLException {
        String base = args.get("jdbc-url");
        if (base == null) {
            String props = env.get("ZFIN_PROPERTIES_PATH");
            if (props == null || props.isEmpty()) {
                throw new UsageException("no database to connect to: set ZFIN_PROPERTIES_PATH or pass --jdbc-url");
            }
            // ZfinProperties logs to the console (stdout); keep that out of the tools' output.
            java.io.PrintStream stdout = System.out;
            System.setOut(System.err);
            try {
                ZfinProperties.init(props);
            } finally {
                System.setOut(stdout);
            }
            base = ZfinPropertiesEnum.JDBC_URL.value();
            if (base == null || base.isEmpty()) {
                throw new UsageException("JDBC_URL is not set in " + props);
            }
        }
        String url = buildUrl(base, args.get("host"), args.get("db"));
        Properties p = new Properties();
        String user = args.get("user");
        if (user != null) {
            p.setProperty("user", user);
        }
        String pw = env.get("PGPASSWORD");
        if (pw != null && !pw.isEmpty()) {
            p.setProperty("password", pw);
        }
        return DriverManager.getConnection(url, p);
    }
}
