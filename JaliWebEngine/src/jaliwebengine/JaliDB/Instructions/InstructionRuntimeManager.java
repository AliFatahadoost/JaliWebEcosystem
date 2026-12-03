package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class InstructionRuntimeManager implements AutoCloseable {

    // ---------------------------------------------------------
    // DEFAULT CONFIGURATION
    // ---------------------------------------------------------

    private static final int WORKER_COUNT = 4;

    private static final int MAIN_QUEUE_CAPACITY = 100_000;
    private static final int WORKER_QUEUE_CAPACITY = 10_000;

    private static final int MAXIMUM_BATCH_SIZE = 16;
    private static final int MAXIMUM_ATTEMPTS = 3;

    private static final long WORKER_IDLE_WAIT_MILLIS = 10;
    private static final long OPTIMIZER_IDLE_WAIT_MILLIS = 10;

    private static final long SHUTDOWN_TIMEOUT_MILLIS = 5000;


    // ---------------------------------------------------------
    // LIFECYCLE LOCK
    // ---------------------------------------------------------

    private final ReentrantReadWriteLock lifecycleLock =
            new ReentrantReadWriteLock(true);


    // ---------------------------------------------------------
    // EXECUTION COMPONENTS
    // ---------------------------------------------------------

    private final InstructionQueue mainQueue;

    private final InstructionFileManager mainPersistence;

    private final WorkerQueueManager workerQueueManager;

    private final InstructionExecutionEngine executionEngine;

    private final InstructionWorkerManager workerManager;

    private final InstructionOptimizer optimizer;

    private final InstructionOptimizerService optimizerService;

    private final InstructionSubmissionManager submissionManager;

    private final InstructionQueryExecutor queryExecutor;

    private final DirectSelectExecutor directSelectExecutor;


    // ---------------------------------------------------------
    // LIFECYCLE STATE
    // ---------------------------------------------------------

    private volatile boolean acceptingQueries;

    private volatile boolean started;


    // ---------------------------------------------------------
    // CONSTRUCTOR
    // ---------------------------------------------------------

    public InstructionRuntimeManager(
            JaliDBMainEngine databaseEngine,
            DirectoryManager instructionDirectory
    ) throws Exception {

        Objects.requireNonNull(
                databaseEngine,
                "Database engine cannot be null."
        );

        Objects.requireNonNull(
                instructionDirectory,
                "Instruction directory cannot be null."
        );


        InstructionQueue createdMainQueue = null;

        InstructionFileManager createdMainPersistence = null;

        WorkerQueueManager createdWorkerQueueManager = null;

        InstructionExecutionEngine createdExecutionEngine = null;

        InstructionWorkerManager createdWorkerManager = null;

        InstructionOptimizer createdOptimizer = null;

        InstructionOptimizerService createdOptimizerService = null;

        InstructionSubmissionManager createdSubmissionManager = null;

        InstructionQueryExecutor createdQueryExecutor = null;

        DirectSelectExecutor createdDirectSelectExecutor = null;


        try {

            // -------------------------------------------------
            // 1. CREATE AND RESTORE THE MAIN QUEUE
            // -------------------------------------------------

            createdMainQueue =
                    new InstructionQueue(MAIN_QUEUE_CAPACITY);

            createdMainPersistence =
                    new InstructionFileManager(
                            instructionDirectory.createInnerFile(
                                    "main_queue.bin"
                            )
                    );

            createdMainPersistence.loadInto(
                    createdMainQueue
            );


            // -------------------------------------------------
            // 2. CREATE AND RESTORE WORKER QUEUES
            // -------------------------------------------------

            DirectoryManager workersDirectory =
                    instructionDirectory.createInnerDir("workers");

            createdWorkerQueueManager =
                    new WorkerQueueManager(workersDirectory);

            /*
             * Worker IDs remain stable across restarts.
             */
            for (int workerId = 1;
                    workerId <= WORKER_COUNT;
                    workerId++) {

                createdWorkerQueueManager.registerWorker(
                        workerId,
                        WORKER_QUEUE_CAPACITY
                );
            }


            // -------------------------------------------------
            // 3. CREATE THE EXECUTION ENGINE
            // -------------------------------------------------

            createdExecutionEngine =
                    new InstructionExecutionEngine();

            /*
             * Register database-level operations.
             */
            new DatabaseInstructionHandler(databaseEngine)
                    .registerWith(createdExecutionEngine);

            /*
             * Register currently implemented table operations.
             */
            new TableInstructionHandler(databaseEngine)
                    .registerWith(createdExecutionEngine);


            // -------------------------------------------------
            // 4. CREATE WORKER MANAGEMENT
            // -------------------------------------------------

            createdWorkerManager =
                    new InstructionWorkerManager(
                            createdWorkerQueueManager,
                            createdExecutionEngine,
                            MAXIMUM_ATTEMPTS,
                            WORKER_IDLE_WAIT_MILLIS
                    );

            createdWorkerManager.registerAllWorkers();


            // -------------------------------------------------
            // 5. CREATE THE OPTIMIZER
            // -------------------------------------------------

            createdOptimizer =
                    new InstructionOptimizer(
                            createdMainQueue,
                            createdMainPersistence,
                            createdWorkerQueueManager,
                            MAXIMUM_BATCH_SIZE
                    );

            createdOptimizerService =
                    new InstructionOptimizerService(
                            createdOptimizer,
                            OPTIMIZER_IDLE_WAIT_MILLIS
                    );


            // -------------------------------------------------
            // 6. CREATE QUERY SUBMISSION
            // -------------------------------------------------

            createdSubmissionManager =
                    new InstructionSubmissionManager(
                            new SqlInstructionPipeline(),
                            createdMainQueue,
                            createdMainPersistence
                    );


            // -------------------------------------------------
            // 7. CREATE SYNCHRONOUS QUERY EXECUTION
            // -------------------------------------------------

            createdQueryExecutor =
                    new InstructionQueryExecutor(
                            createdSubmissionManager
                    );

            createdDirectSelectExecutor =
                    new DirectSelectExecutor(
                            createdSubmissionManager.getPipeline(),
                            createdExecutionEngine
                    );


            // -------------------------------------------------
            // 8. START THE EXECUTION SYSTEM
            // -------------------------------------------------

            /*
             * Workers start first so they are ready to receive
             * instructions as soon as the optimizer starts.
             */
            createdWorkerManager.startAllWorkers();

            createdOptimizerService.start();


        } catch (Exception startupException) {

            /*
             * If startup fails, attempt to stop every component
             * that may already have started.
             */

            if (createdOptimizerService != null) {

                try {

                    createdOptimizerService.shutdown(
                            SHUTDOWN_TIMEOUT_MILLIS
                    );

                } catch (Exception cleanupException) {

                    startupException.addSuppressed(
                            cleanupException
                    );
                }
            }

            if (createdWorkerManager != null) {

                try {

                    createdWorkerManager.shutdown(
                            SHUTDOWN_TIMEOUT_MILLIS
                    );

                } catch (Exception cleanupException) {

                    startupException.addSuppressed(
                            cleanupException
                    );
                }
            }

            if (createdExecutionEngine != null) {
                createdExecutionEngine.clearHandlers();
            }

            throw startupException;
        }


        // -----------------------------------------------------
        // 9. ASSIGN INITIALIZED COMPONENTS
        // -----------------------------------------------------

        this.mainQueue = createdMainQueue;

        this.mainPersistence = createdMainPersistence;

        this.workerQueueManager = createdWorkerQueueManager;

        this.executionEngine = createdExecutionEngine;

        this.workerManager = createdWorkerManager;

        this.optimizer = createdOptimizer;

        this.optimizerService = createdOptimizerService;

        this.submissionManager = createdSubmissionManager;

        this.queryExecutor = createdQueryExecutor;

        this.directSelectExecutor = createdDirectSelectExecutor;

        this.started = true;

        this.acceptingQueries = true;
    }


    // ---------------------------------------------------------
    // QUERY EXECUTION
    // ---------------------------------------------------------

    public InstructionExecutionResult execute(
            String sql,
            String... parameters
    ) throws Exception {

        return executeWhileAccepting(
                () -> {
                    JaliInstruction instruction =
                            submissionManager.getPipeline().compile(
                                    sql,
                                    parameters
                            );

                    return executeCompiledInstruction(instruction);
                }
        );
    }


    public InstructionExecutionResult executeInDatabase(
            String sql,
            String databaseName,
            String... parameters
    ) throws Exception {

        return executeWhileAccepting(
                () -> {
                    JaliInstruction instruction =
                            submissionManager.getPipeline().compileInDatabase(
                                    sql,
                                    databaseName,
                                    parameters
                            );

                    return executeCompiledInstruction(instruction);
                }
        );
    }


    /**
     * Routes a compiled instruction to the direct read path or the existing
     * durable queue path. Only SELECT bypasses persistent queue submission.
     */
    private InstructionExecutionResult executeCompiledInstruction(
            JaliInstruction instruction
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Compiled instruction cannot be null."
        );

        if (instruction.getOperation() == JaliInstruction.Operation.SELECT) {
            return directSelectExecutor.executeCompiled(instruction);
        }

        return queryExecutor.executeCompiled(instruction);
    }


    public InstructionExecutionResult executeInDatabase(
            String sql,
            String databaseName,
            long timeoutMillis,
            String... parameters
    ) throws Exception {

        return executeWhileAccepting(
                () -> queryExecutor.executeInDatabase(
                        sql,
                        databaseName,
                        timeoutMillis,
                        parameters
                )
        );
    }


    private InstructionExecutionResult executeWhileAccepting(
            QueryOperation operation
    ) throws Exception {

        lifecycleLock.readLock().lock();

        try {

            if (!acceptingQueries || !started) {

                throw new IllegalStateException(
                        "JaliDB is not accepting queries."
                );
            }

            return operation.execute();

        } finally {

            lifecycleLock.readLock().unlock();
        }
    }


    @FunctionalInterface
    private interface QueryOperation {

        InstructionExecutionResult execute() throws Exception;
    }


    // ---------------------------------------------------------
    // SHUTDOWN
    // ---------------------------------------------------------

    public void shutdown() {

        lifecycleLock.writeLock().lock();

        try {

            if (!started) {
                return;
            }

            /*
             * No new query can enter after this point.
             *
             * The write lock also ensures existing synchronous
             * query calls have finished before shutdown continues.
             */
            acceptingQueries = false;


            // -------------------------------------------------
            // 1. STOP THE OPTIMIZER
            // -------------------------------------------------

            boolean optimizerStopped;

            try {

                optimizerStopped =
                        optimizerService.shutdown(
                                SHUTDOWN_TIMEOUT_MILLIS
                        );

            } catch (InterruptedException exception) {

                Thread.currentThread().interrupt();

                throw new IllegalStateException(
                        "Interrupted while stopping the optimizer.",
                        exception
                );
            }

            if (!optimizerStopped) {

                throw new IllegalStateException(
                        "Optimizer did not stop within the shutdown timeout."
                );
            }


            // -------------------------------------------------
            // 2. STOP THE WORKERS
            // -------------------------------------------------

            boolean workersStopped =
                    workerManager.shutdown(
                            SHUTDOWN_TIMEOUT_MILLIS
                    );

            if (!workersStopped) {

                throw new IllegalStateException(
                        "Workers did not stop within the shutdown timeout."
                );
            }


            // -------------------------------------------------
            // 3. PERSIST OUTSTANDING QUEUES
            // -------------------------------------------------

            try {

                mainPersistence.save(mainQueue);

                workerQueueManager.saveAllWorkerQueues();

            } catch (IOException exception) {

                throw new IllegalStateException(
                        "Could not persist instruction queues during shutdown.",
                        exception
                );
            }


            // -------------------------------------------------
            // 4. CLEAR EXECUTION HANDLERS
            // -------------------------------------------------

            executionEngine.clearHandlers();

            started = false;

        } finally {

            lifecycleLock.writeLock().unlock();
        }
    }


    // ---------------------------------------------------------
    // STATE
    // ---------------------------------------------------------

    public boolean isStarted() {
        return started;
    }


    public boolean isAcceptingQueries() {
        return acceptingQueries;
    }


    // ---------------------------------------------------------
    // COMPONENT ACCESSORS
    // ---------------------------------------------------------

    public InstructionQueue getMainQueue() {
        return mainQueue;
    }


    public WorkerQueueManager getWorkerQueueManager() {
        return workerQueueManager;
    }


    public InstructionExecutionEngine getExecutionEngine() {
        return executionEngine;
    }


    public InstructionWorkerManager getWorkerManager() {
        return workerManager;
    }


    public InstructionOptimizer getOptimizer() {
        return optimizer;
    }


    public InstructionOptimizerService getOptimizerService() {
        return optimizerService;
    }


    public InstructionSubmissionManager getSubmissionManager() {
        return submissionManager;
    }


    public InstructionQueryExecutor getQueryExecutor() {
        return queryExecutor;
    }


    // ---------------------------------------------------------
    // CLOSE
    // ---------------------------------------------------------

    @Override
    public void close() {
        shutdown();
    }
}