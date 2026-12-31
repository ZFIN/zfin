package org.zfin.framework;

import com.mchange.v2.c3p0.ComboPooledDataSource;
import org.apache.logging.log4j.LogManager; import org.apache.logging.log4j.Logger;

import org.hibernate.InvalidMappingException;
import org.hibernate.cfg.Configuration;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ScannedGenericBeanDefinition;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.filter.RegexPatternTypeFilter;
import org.zfin.properties.ZfinPropertiesEnum;
import org.zfin.util.FileUtil;

import javax.naming.Context;
import javax.naming.InitialContext;
import javax.naming.NameAlreadyBoundException;
import javax.naming.NamingException;
import java.beans.PropertyVetoException;
import java.io.File;
import java.io.FilenameFilter;
import java.net.URL;
import java.net.URLDecoder;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Class HibernateSessionCreator.  Used to handle connections without going through Tomcat explicitly.
 * <p/>
 */
public class HibernateSessionCreator {

    public static final Logger LOG = LogManager.getLogger(HibernateSessionCreator.class);

    private boolean showSql = false;
    private boolean autocommit = false;

    public HibernateSessionCreator() {
        this(false);
    }

    public HibernateSessionCreator(String dbName) {
        init(showSql, false, dbName);
    }

    public HibernateSessionCreator(boolean showSql) {
        String db = ZfinPropertiesEnum.DB_NAME.value();
        init(showSql, false, db);
    }

    public HibernateSessionCreator(boolean showSql, boolean autocommit) {
        String db = ZfinPropertiesEnum.DB_NAME.value();
        init(showSql, autocommit, db);
    }

    public void init(boolean showSql, boolean autocommit, String db) {
        this.autocommit = autocommit;
        LOG.info("Start Hibernate Session Creation");
        this.showSql = showSql;
        String showSqlString = ZfinPropertiesEnum.SHOW_SQL.value();
        if (showSqlString != null && showSqlString.equals("true")) {
            this.showSql = true;
        }
        Configuration config = createConfiguration(db);
        File[] hbmFiles = getHibernateConfigurationFiles();
        if (hbmFiles == null)
            throw new RuntimeException("No Hibernate mapping files found!");

        LOG.debug("Hibernate Mapping files being used:");
        for (File file : hbmFiles) {
            LOG.debug(file.getAbsolutePath());
        }

        // first add filter.hbm.xml bug in Hibernate!!
        for (File configurationFile : hbmFiles) {
            if (configurationFile.getName().startsWith("filters.")) {
                config.addFile(configurationFile);
                break;
            }
        }
        // now add the others
        for (File configurationFile : hbmFiles) {
            if (!configurationFile.getName().startsWith("filters.")) {
                LOG.debug("Loading Hibernate mapping file: " + configurationFile.getAbsolutePath());
                try {
                    config.addFile(configurationFile);
                } catch (InvalidMappingException e) {
                    LOG.error("Error Loading Hibernate mapping file: " + configurationFile.getAbsolutePath());
                }
            }
        }
        if (!db.equals("sysmaster")) {

            ClassPathScanningCandidateComponentProvider provider = new ClassPathScanningCandidateComponentProvider(false);
            provider.addIncludeFilter(new RegexPatternTypeFilter(Pattern.compile(".*")));
            provider.setResourceLoader(new PathMatchingResourcePatternResolver(this.getClass().getClassLoader()));
            final Set<BeanDefinition> classes = provider.findCandidateComponents("org.zfin");
            for (BeanDefinition bbean : classes) {
                try {
                    ScannedGenericBeanDefinition bean = (ScannedGenericBeanDefinition) bbean;
                    Set<String> annotationSet = bean.getMetadata().getAnnotationTypes();
                    if (annotationSet.contains("jakarta.persistence.Entity")) {
                        Class<?> clazz = Class.forName(bean.getBeanClassName());
                        config.addAnnotatedClass(clazz);
                        LOG.info("Loaded Annotated Class: " + clazz.getName());
                    }
                } catch (ClassNotFoundException e) {
                    e.printStackTrace();
                }
            }

            HibernateUtil.init(config.buildSessionFactory());
        }
    }

    // TODO-BY 2027-08-01 (ZFIN-10334): remove this scan and its use in init(), and
    // src/main/resources/org/zfin/database/sysmaster.hbm.xml, if nothing else needs them. The scan
    // finds nothing: the only mapping file is sysmaster.hbm.xml, one directory level deeper.
    public static File[] getHibernateConfigurationFiles() {
        // first in the source directory
        File hibernateConfDir = FileUtil.createFileFromStrings("src", "main", "resources", "org", "zfin");
        // if not found in the source (used for testing) then check in the classpath
        if (hibernateConfDir == null || !hibernateConfDir.exists()) {
            // a bit hacky...
            ClassLoader cl = HibernateSessionCreator.class.getClassLoader();
            String directory = cl.getResource("org/zfin").toString();
            directory = directory.replace("file:/", "/");
            hibernateConfDir = FileUtil.createFileFromStrings(directory);
        }
        File[] hibernateConfigurationFiles = hibernateConfDir.listFiles(new HibernateFilenameFilter());
        if (hibernateConfigurationFiles == null) {
            // then search in the classpath
            URL resource = ClassLoader.getSystemResource(FileUtil.createFileFromStrings("org", "zfin").getPath());

            String hibernateConfDirString = URLDecoder.decode(resource.getFile());
            LOG.debug("hibernateConfDirString: " + hibernateConfDirString);
            hibernateConfigurationFiles = (new File(hibernateConfDirString)).listFiles(new HibernateFilenameFilter());
            if (hibernateConfigurationFiles == null)
                throw new NullPointerException("No configuration files found in directory" + hibernateConfDir.getAbsolutePath());
        }
        LOG.info("Hibernate Configuration files in directory: " + hibernateConfDir.getAbsolutePath());
        return hibernateConfigurationFiles;
    }

    static class HibernateFilenameFilter implements FilenameFilter {

        public boolean accept(File dir, String name) {
            return name.endsWith(".hbm.xml");
        }
    }

    public static final int BATCH_SIZE = 2000;

    private Configuration createConfiguration(String db) {
        Configuration config = new Configuration();
        config.setInterceptor(new StringCleanInterceptor());
        config.setProperty("hibernate.connection.driver_class", "org.postgresql.Driver");
        // No hibernate.dialect: Hibernate 6 resolves it from the JDBC connection, and
        // setting it explicitly earns HHH90000025 on every startup.
        config.setProperty("hibernate.connection.autocommit", String.valueOf(autocommit));
        config.setProperty("hibernate.connection.url", getJdbcUrl(db));

//        config.setProperty("hibernate.cglib.use_reflection_optimizer", "false");
        config.setProperty("hibernate.show_sql", Boolean.toString(showSql));
        config.setProperty("hibernate.format_sql", "true");
        //config.setProperty("hibernate.connection.pool_size", "20");
//        config.setProperty("hibernate.cglib.use_reflection_optimizer", "false");
//        config.setProperty("hibernate.cache.provider_class", "net.sf.ehcache.hibernate.EhCacheProvider");
        config.setProperty("hibernate.c3p0.min_size", "2");
        config.setProperty("hibernate.c3p0.max_siz", "5");
        config.setProperty("hibernate.cache.provider_configuration_file_resource_path", "conf");
        config.setProperty("hibernate.jdbc.batch_size", String.valueOf(BATCH_SIZE));
        config.setProperty("hibernate.order_inserts", "true");
        config.setProperty("hibernate.order_updates", "true");

        //TODO: Should we consider enabling the second level cache?
        config.setProperty("hibernate.cache.use_second_level_cache", "false");
        //config.setProperty("hibernate.cache.use_query_cache", "true");
//        config.setProperty("hibernate.use_sql_comments", "true");
        return config;
    }

    private void createJndi(String db) {
        if (db == null) {
            throw new RuntimeException("No DB Name provided ");
        }
        String jdbcUrl = getJdbcUrl(db);
        try {
            // Create initial context
            System.setProperty(Context.INITIAL_CONTEXT_FACTORY,
                    "org.apache.naming.java.javaURLContextFactory");
            System.setProperty(Context.URL_PKG_PREFIXES,
                    "org.apache.naming");
            InitialContext ic = new InitialContext();
            ic.createSubcontext("java:");
            ic.createSubcontext("java:/comp");
            ic.createSubcontext("java:/comp/env");
            ic.createSubcontext("java:/comp/env/jdbc");

            // Construct DataSource
            ComboPooledDataSource cpds = new ComboPooledDataSource();
            cpds.setDriverClass("com.informix.jdbc.IfxDriver"); //loads the jdbc driver
            cpds.setJdbcUrl(jdbcUrl);
            cpds.setUser("zfinner");
            cpds.setPassword("Rtwm4ts");
            cpds.setMaxPoolSize(4);
            cpds.setMinPoolSize(2);
            cpds.setIdleConnectionTestPeriod(1200);
            ic.bind(getJndiAccessName(db), cpds);
        } catch (NamingException | PropertyVetoException ex) {
            if (!(ex instanceof NameAlreadyBoundException))
                LOG.warn(ex);
            else
                LOG.error(ex);
        }

    }

    private String getJdbcUrl(String db) {
        String jdbcUrl;
        jdbcUrl = "jdbc:postgresql://" + ZfinPropertiesEnum.PGHOST.value() + ":5432/" + db;
        return jdbcUrl;
    }

    private String getJndiAccessName(String db) {
        return "java:/comp/env/jdbc/" + db;
    }


} 


