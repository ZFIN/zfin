package org.zfin.indexer;

import lombok.extern.log4j.Log4j2;
import org.hibernate.SessionFactory;
import org.hibernate.StatelessSession;
import org.zfin.framework.HibernateSessionCreator;
import org.zfin.framework.HibernateUtil;
import org.zfin.framework.api.Duration;
import org.zfin.framework.dao.IndexerInfoDAO;
import org.zfin.framework.dao.IndexerRunDAO;
import org.zfin.framework.dao.IndexerTaskDAO;
import org.zfin.properties.ZfinProperties;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.zfin.framework.HibernateSessionCreator.BATCH_SIZE;
import static org.zfin.repository.RepositoryFactory.getDiseasePageRepository;

@Log4j2
public abstract class UiIndexer<Entity> extends Thread {

    protected UiIndexerConfig indexerConfig;

    protected IndexerRun indexerRun;

    public UiIndexer(UiIndexerConfig indexerConfig) {
        this.indexerConfig = indexerConfig;
        indexerInfo = new IndexerInfo();
        indexerInfo.setName(indexerConfig.getTypeName());
        init();
    }

    public static void init() {
        ZfinProperties.init();
        SessionFactory sessionFactory = HibernateUtil.getSessionFactory();
        if (sessionFactory == null) {
            new HibernateSessionCreator(false);
        }
    }

    protected String getLogPrefix() {
        return "[" + indexerConfig.getTypeName() + "]";
    }

    private final IndexerInfo indexerInfo;
    private final IndexerInfoDAO infoDAO = new IndexerInfoDAO();
    private final IndexerTaskDAO taskDAO = new IndexerTaskDAO();

    public void runIndex() {
        try {
            IndexerHelper helper = new IndexerHelper();
            helper.startProcess(getLogPrefix() + " 0. Start... ");
            indexerInfo.setIndexerRun(indexerRun);
            logIndexerInfo(infoDAO, true);
            int numberOfRecords = index();
            indexerInfo.setCount(numberOfRecords);
            logIndexerInfo(infoDAO, false);
            helper.addQuickReport(getLogPrefix() + " 0. End");
        } catch (RunFailedException e) {
            // ZFIN-10368: not swallowed like the other failures; main() fails the run after the other indexers have run
            log.error(e.getMessage());
            throw e;
        } catch (Exception e) {
            e.printStackTrace();
            log.error(e.getMessage());
        }
    }


    private IndexerTask indexerTaskInputOutput;
    private IndexerTask indexerTaskDelete;
    private IndexerTask indexerTaskSave;

    protected Integer index() {
        logIndexerTask(getIndexerTask(IndexerTask.Type.INPUT_OUTPUT), true);
        List<Entity> output = createInputOutput();
        logIndexerTask(getIndexerTask(IndexerTask.Type.INPUT_OUTPUT), false);

        if (appliesInPlace()) {
            // ZFIN-10368: bring the tables to the desired state with deletes/updates/inserts
            // instead of emptying them and saving every entity again (see applyInPlace).
            // An empty result means the source data is missing, and applying it would delete every row,
            // so stop before anything is touched.
            requireNotEmpty(output);
            logIndexerTask(getIndexerTask(IndexerTask.Type.SAVE), true);
            applyOrRollBack(getLogPrefix(), inPlaceTableNames(), () -> applyInPlace(output), UiIndexer::rollBackCurrentTransaction);
            logIndexerTask(getIndexerTask(IndexerTask.Type.SAVE), false);
            return output.size();
        }

        logIndexerTask(getIndexerTask(IndexerTask.Type.DELETE), true);
        cleanUiTables();
        logIndexerTask(getIndexerTask(IndexerTask.Type.DELETE), false);

        logIndexerTask(getIndexerTask(IndexerTask.Type.SAVE), true);
        persistOutput(output);
        logIndexerTask(getIndexerTask(IndexerTask.Type.SAVE), false);
        return output.size();
    }

    /** The tables an in-place indexer maintains, for the message when its result is empty. */
    protected String inPlaceTableNames() {
        return getClass().getSimpleName();
    }

    /**
     * ZFIN-10368: an in-place indexer must not apply an empty result. An empty result means the source data is
     * missing, and applying it would delete every row of the tables, so stop before anything is touched.
     */
    protected void requireNotEmpty(List<Entity> desired) {
        requireNotEmpty(getLogPrefix(), inPlaceTableNames(), desired);
    }

    static void requireNotEmpty(String logPrefix, String tables, Collection<?> desired) {
        if (desired.isEmpty()) {
            throw new EmptyResultException(logPrefix + " the result for " + tables
                + " is empty; refusing to apply it, the tables are unchanged");
        }
    }

    /**
     * ZFIN-10368: run an in-place apply; if it throws (a statement failed, now also a violation of one of the unique
     * indexes), roll the transaction back, so the indexers after this one do not reuse an aborted transaction, and
     * fail the run (ApplyFailedException is not swallowed by runIndex, see runIndexers).
     */
    static void applyOrRollBack(String logPrefix, String tables, Runnable apply, Runnable rollback) {
        try {
            apply.run();
        } catch (RuntimeException e) {
            try {
                rollback.run();
            } catch (RuntimeException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw new ApplyFailedException(logPrefix + " applying the result to " + tables
                + " failed and was rolled back, the tables are unchanged: " + e.getMessage(), e);
        }
    }

    private static void rollBackCurrentTransaction() {
        if (HibernateUtil.currentSession().getTransaction().isActive()) {
            HibernateUtil.rollbackTransaction();
        }
    }

    /** A failure that makes the run fail (see main) instead of being logged and swallowed. */
    public static class RunFailedException extends RuntimeException {
        public RunFailedException(String message) {
            super(message);
        }

        public RunFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Thrown when an in-place indexer's result is empty; makes the run fail (see main). */
    public static class EmptyResultException extends RunFailedException {
        public EmptyResultException(String message) {
            super(message);
        }
    }

    /** Thrown when applying an in-place indexer's result failed; the transaction was rolled back. */
    public static class ApplyFailedException extends RunFailedException {
        public ApplyFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Indexers that return true here update their tables in place (applyInPlace) and keep
     * the surrogate ids and creation dates of rows that did not change. All others keep the
     * old behaviour: cleanUiTables() followed by persistOutput().
     */
    protected boolean appliesInPlace() {
        return false;
    }

    /** Apply the desired state to the live tables; only called when appliesInPlace() is true. */
    protected void applyInPlace(List<Entity> desired) {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not apply in place");
    }

    private IndexerTask getIndexerTask(IndexerTask.Type type) {
        switch (type) {
            case INPUT_OUTPUT -> {
                if (indexerTaskInputOutput == null) {
                    indexerTaskInputOutput = new IndexerTask();
                    indexerTaskInputOutput.setIndexerInfo(indexerInfo);
                    indexerTaskInputOutput.setName(IndexerTask.Type.INPUT_OUTPUT.name());
                }
                return indexerTaskInputOutput;
            }
            case DELETE -> {
                if (indexerTaskDelete == null) {
                    indexerTaskDelete = new IndexerTask();
                    indexerTaskDelete.setIndexerInfo(indexerInfo);
                    indexerTaskDelete.setName(IndexerTask.Type.DELETE.name());
                }
                return indexerTaskDelete;
            }
            case SAVE -> {
                if (indexerTaskSave == null) {
                    indexerTaskSave = new IndexerTask();
                    indexerTaskSave.setIndexerInfo(indexerInfo);
                    indexerTaskSave.setName(IndexerTask.Type.SAVE.name());
                }
                return indexerTaskSave;
            }
        }
        throw new RuntimeException("No indexer task found for " + type);
    }


    protected abstract List<Entity> inputOutput();

    protected List<Entity> createInputOutput() {
        IndexerHelper helper = new IndexerHelper();
        helper.startProcess(getLogPrefix() + " 1. Start Input / Output... ");
        HibernateUtil.createTransaction();
        List<Entity> outputList = inputOutput();
        HibernateUtil.flushAndCommitCurrentSession();
        helper.addQuickReport(getLogPrefix() + " 1. Finish Input / Output... ", outputList.size());
        return outputList;
    }

    protected void persistOutput(List<Entity> resultList) {
        IndexerHelper helper = new IndexerHelper();
        helper.startProcess(getLogPrefix() + " 2. Start Persistence... ");
        saveRecords(createBatch(resultList));
        helper.addQuickReport(getLogPrefix() + " 2. Finish Persistence... ");
    }

    private Collection<List<Entity>> createBatch(List<Entity> resultList) {
        IndexerHelper helper = new IndexerHelper();
        helper.startProcess();
        int numberOfBatches = resultList.size() / BATCH_SIZE + 1;
        AtomicInteger counter = new AtomicInteger();
        Collection<List<Entity>> batchedList = resultList.stream().collect(Collectors.groupingBy(it -> counter.getAndIncrement() / numberOfBatches)).values();
        helper.addQuickReport(getLogPrefix() + " Create batches: " + batchedList.size());
        return batchedList;
    }

    protected abstract void cleanUiTables();

    protected void saveRecords(Collection<List<Entity>> batchedList) {
        if (this.getClass().equals(UiIndexerConfig.PublicationExpressionIndexer.getIndexClazz()) ||
            this.getClass().equals(UiIndexerConfig.TermPhenotypeIndexer.getIndexClazz()) ||
            this.getClass().equals(UiIndexerConfig.ChebiPhenotypeIndexer.getIndexClazz()) ||
            this.getClass().equals(UiIndexerConfig.GenesInvolvedIndexer.getIndexClazz())) {
            saveWithStatefulSession(batchedList);
        } else {
            saveWithStatelessSession(batchedList);
        }
    }

    private void saveWithStatefulSession(Collection<List<Entity>> batchedList) {
        HibernateUtil.createTransaction();
        batchedList.forEach(batch -> {
            for (Entity entity : batch) {
                HibernateUtil.currentSession().save(entity);
            }
        });
        HibernateUtil.flushAndCommitCurrentSession();
    }

    private void saveWithStatelessSession(Collection<List<Entity>> batchedList) {
        HibernateUtil.createStatelessTransaction();
        batchedList.forEach(batch -> {
            for (Entity entity : batch) {
                insertEntityGraph(HibernateUtil.currentStatelessSession(), entity);
            }
        });
        HibernateUtil.flushAndCommitCurrentStatelessSession();
    }

    protected void insertEntityGraph(StatelessSession session, Entity entity) {
        session.insert(entity);
    }

    protected void cleanoutTable(String schema, String... tables) {
        List<String> tableNames = Arrays.stream(tables).map(String::toLowerCase).map(s -> schema + "." + s).toList();
        log.info(getLogPrefix() + " Cleaning out tables: ");
        HibernateUtil.createTransaction();
        getDiseasePageRepository().deleteUiTables(tableNames.toArray(new String[0]));
        HibernateUtil.flushAndCommitCurrentSession();
    }

    public String calculateRequestDuration(LocalDateTime startTime) {
        LocalDateTime endTime = LocalDateTime.now();
        Duration duration = new Duration(startTime, endTime);
        return duration.toString();
    }

    public static void main(String[] args) throws NoSuchFieldException {

        UiIndexer.init();
        List<String> argumentSet = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            argumentSet.add(args[i]);
            log.info("Args[" + i + "]: " + args[i]);
        }

        Map<String, UiIndexer<?>> indexers = new LinkedHashMap<>();
        for (UiIndexerConfig uic : UiIndexerConfig.getAllIndexerSorted()) {
            try {
                UiIndexer<?> i = (UiIndexer<?>) uic.getIndexClazz().getDeclaredConstructor(UiIndexerConfig.class).newInstance(uic);
                indexers.put(uic.getTypeName(), i);
            } catch (Exception e) {
                e.printStackTrace();
                log.error(e.getMessage());
            }
        }

        runIndexers(indexers, argumentSet);
    }

    /**
     * Run the indexers named in argumentSet (all of them when it is empty), in order.
     *
     * <p>ZFIN-10368: an indexer that refuses an empty result or whose in-place apply failed does not stop the others;
     * the run ends by throwing, so the Gradle task (createUIIndex, runPhenotypeIndexer), and with it the Jenkins job
     * and regenPhenotypeMart.sh, fails instead of reporting success. Other failures are logged and swallowed as before.
     */
    static void runIndexers(Map<String, UiIndexer<?>> indexers, List<String> argumentSet) {
        IndexerRunDAO indexerRunDAO = new IndexerRunDAO();
        IndexerRun indexerRun = new IndexerRun();
        logRunIndexer(indexerRun, indexerRunDAO, true);
        List<String> refused = new ArrayList<>();
        boolean isThreadedExecution = false; //is this always false?
        for (String type : indexers.keySet()) {
            if (argumentSet.size() == 0 || argumentSet.contains(type)) {
                if (isThreadedExecution) {
                    indexers.get(type).start();
                } else {
                    UiIndexer<?> uiIndexer = indexers.get(type);
                    uiIndexer.indexerRun = indexerRun;
                    try {
                        uiIndexer.runIndex();
                    } catch (RunFailedException e) {
                        refused.add(e.getMessage());
                    }
                }
            } else {
                log.info("Not Starting indexer: " + type);
            }
        }
        logRunIndexer(indexerRun, indexerRunDAO, false);

        if (!refused.isEmpty()) {
            throw new RunFailedException("UI indexing failed: " + String.join("; ", refused));
        }
        log.info("Finished UI Indexing");
    }

    private static void logRunIndexer(IndexerRun indexerRun, IndexerRunDAO indexerRunDAO, Boolean isStart) {
        if (isStart) {
            indexerRun.setStartDate(LocalDateTime.now());
        } else {
            indexerRun.setEndDate(LocalDateTime.now());
            indexerRun.setDuration(java.time.Duration.between(indexerRun.getStartDate(), indexerRun.getEndDate()).toSeconds());
        }
        HibernateUtil.createTransaction();
        indexerRunDAO.entityManager = HibernateUtil.currentSession();
        if (isStart) {
            indexerRunDAO.persist(indexerRun);
        } else {
            // merge, not persist: when an indexer's apply was rolled back, the session has been cleared and the run,
            // saved when the run started, is detached (ZFIN-10368)
            HibernateUtil.currentSession().merge(indexerRun);
        }
        HibernateUtil.flushAndCommitCurrentSession();
    }

    private void logIndexerInfo(IndexerInfoDAO indexerInfoDAO, Boolean isStart) {
        if (isStart) {
            indexerInfo.setStartDate(LocalDateTime.now());
        } else {
            indexerInfo.setDuration(java.time.Duration.between(indexerInfo.getStartDate(), LocalDateTime.now()).toSeconds());
        }
        HibernateUtil.createTransaction();
        indexerInfoDAO.entityManager = HibernateUtil.currentSession();
        indexerInfoDAO.persist(indexerInfo);
        HibernateUtil.flushAndCommitCurrentSession();
    }

    private void logIndexerTask(IndexerTask indexerTask, Boolean isStart) {
        if (isStart) {
            indexerTask.setStartDate(LocalDateTime.now());
        } else {
            indexerTask.setDuration(java.time.Duration.between(indexerTask.getStartDate(), LocalDateTime.now()).toSeconds());
        }
        HibernateUtil.createTransaction();
        taskDAO.entityManager = HibernateUtil.currentSession();
        taskDAO.persist(indexerTask);
        HibernateUtil.flushAndCommitCurrentSession();
    }


}
