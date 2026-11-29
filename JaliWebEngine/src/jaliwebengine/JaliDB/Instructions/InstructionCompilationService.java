package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class InstructionCompilationService {

    private final SqlInstructionPipeline pipeline;
    private final InstructionQueue mainQueue;
    private final InstructionFileManager persistenceManager;

    private final ThreadPoolExecutor compilationExecutor;

    private final Object persistenceLock = new Object();

    public InstructionCompilationService(
            SqlInstructionPipeline pipeline,
            InstructionQueue mainQueue,
            InstructionFileManager persistenceManager,
            int compilationThreads,
            int maximumPendingCompilations) {

        this.pipeline = Objects.requireNonNull(
                pipeline,
                "SQL instruction pipeline cannot be null."
        );

        this.mainQueue = Objects.requireNonNull(
                mainQueue,
                "Main instruction queue cannot be null."
        );

        this.persistenceManager = Objects.requireNonNull(
                persistenceManager,
                "Instruction persistence manager cannot be null."
        );

        if (compilationThreads <= 0) {
            throw new IllegalArgumentException(
                    "Compilation thread count must be greater than zero."
            );
        }

        if (maximumPendingCompilations <= 0) {
            throw new IllegalArgumentException(
                    "Maximum pending compilations must be greater than zero."
            );
        }

        ThreadFactory threadFactory = new ThreadFactory() {

            private int threadNumber = 1;

            @Override
            public synchronized Thread newThread(Runnable runnable) {

                Thread thread = new Thread(
                        runnable,
                        "JaliDB-SQL-Compiler-" + threadNumber++
                );

                thread.setDaemon(false);

                return thread;
            }
        };

        this.compilationExecutor = new ThreadPoolExecutor(
                compilationThreads,
                compilationThreads,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(
                        maximumPendingCompilations
                ),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    // ---------------------------------------------------------
    // ASYNCHRONOUS SUBMISSION WITHOUT DATABASE CONTEXT
    // ---------------------------------------------------------

    public CompletableFuture<JaliInstruction> submitAsync(String sql) {

        return submitAsync(sql, Collections.emptyList());
    }

    public CompletableFuture<JaliInstruction> submitAsync(
            String sql,
            String... parameters) {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        List<String> parameterList = new ArrayList<>(
                Arrays.asList(parameters)
        );

        return submitAsync(sql, parameterList);
    }

    public CompletableFuture<JaliInstruction> submitAsync(
            String sql,
            List<String> parameters) {

        validateSubmissionArguments(sql, parameters);

        return submitAsyncInternal(
                sql,
                parameters,
                null,
                false
        );
    }

    // ---------------------------------------------------------
    // ASYNCHRONOUS SUBMISSION WITH DATABASE CONTEXT
    // ---------------------------------------------------------

    public CompletableFuture<JaliInstruction> submitAsyncInDatabase(
            String sql,
            String databaseName) {

        return submitAsyncInDatabase(
                sql,
                Collections.emptyList(),
                databaseName
        );
    }

    public CompletableFuture<JaliInstruction> submitAsyncInDatabase(
            String sql,
            String databaseName,
            String... parameters) {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        return submitAsyncInDatabase(
                sql,
                Arrays.asList(parameters),
                databaseName
        );
    }

    public CompletableFuture<JaliInstruction> submitAsyncInDatabase(
            String sql,
            List<String> parameters,
            String databaseName) {

        validateSubmissionArguments(sql, parameters);

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be empty."
            );
        }

        return submitAsyncInternal(
                sql,
                parameters,
                databaseName,
                true
        );
    }

    // ---------------------------------------------------------
    // INTERNAL ASYNCHRONOUS COMPILATION AND SUBMISSION
    // ---------------------------------------------------------

    private CompletableFuture<JaliInstruction> submitAsyncInternal(
            String sql,
            List<String> parameters,
            String databaseName,
            boolean useDatabaseContext) {

        List<String> safeParameters =
                Collections.unmodifiableList(
                        new ArrayList<>(parameters)
                );

        return CompletableFuture.supplyAsync(() -> {

            try {

                // Step 1: Compile and validate concurrently.
                JaliInstruction instruction;

                if (useDatabaseContext) {

                    instruction = pipeline.compileInDatabase(
                            sql,
                            safeParameters,
                            databaseName
                    );

                } else {

                    instruction = pipeline.compile(
                            sql,
                            safeParameters
                    );
                }

                // Step 2: Persist the instruction in the main queue.
                synchronized (persistenceLock) {

                    // Reject submission if the main queue has reached capacity.
                    boolean enqueued = mainQueue.enqueue(instruction);

                    if (!enqueued) {
                        throw new IllegalStateException(
                                "Instruction submission rejected: "
                                        + "the main instruction queue is full."
                        );
                    }

                    try {

                        persistenceManager.save(mainQueue);

                    } catch (Exception persistenceException) {

                        // Roll back the in-memory queue insertion.
                        mainQueue.remove(instruction);

                        // Attempt to persist the restored queue.
                        try {

                            persistenceManager.save(mainQueue);

                        } catch (Exception rollbackException) {

                            persistenceException.addSuppressed(
                                    rollbackException
                            );
                        }

                        throw new IllegalStateException(
                                "Could not persist the submitted instruction.",
                                persistenceException
                        );
                    }
                }

                // Step 3: Return the successfully submitted instruction.
                return instruction;

            } catch (Exception exception) {

                throw new CompletionException(exception);
            }

        }, compilationExecutor);
    }

    // ---------------------------------------------------------
    // VALIDATION
    // ---------------------------------------------------------

    private void validateSubmissionArguments(
            String sql,
            List<String> parameters) {

        Objects.requireNonNull(
                sql,
                "SQL cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );
    }

    // ---------------------------------------------------------
    // EXECUTOR LIFECYCLE
    // ---------------------------------------------------------

    public void shutdown() {

        compilationExecutor.shutdown();
    }

    public void shutdownNow() {

        compilationExecutor.shutdownNow();
    }

    public boolean awaitTermination(long timeoutMillis)
            throws InterruptedException {

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Timeout cannot be negative."
            );
        }

        return compilationExecutor.awaitTermination(
                timeoutMillis,
                TimeUnit.MILLISECONDS
        );
    }

    public boolean isShutdown() {

        return compilationExecutor.isShutdown();
    }

    public boolean isTerminated() {

        return compilationExecutor.isTerminated();
    }

    // ---------------------------------------------------------
    // EXECUTOR STATISTICS
    // ---------------------------------------------------------

    public int getActiveCompilationCount() {

        return compilationExecutor.getActiveCount();
    }

    public int getPendingCompilationCount() {

        return compilationExecutor.getQueue().size();
    }

    public int getCompletedCompilationCount() {

        return (int) compilationExecutor.getCompletedTaskCount();
    }

    public int getCompilationThreadCount() {

        return compilationExecutor.getCorePoolSize();
    }

    // ---------------------------------------------------------
    // ACCESSORS
    // ---------------------------------------------------------

    public InstructionQueue getMainQueue() {

        return mainQueue;
    }

    public SqlInstructionPipeline getPipeline() {

        return pipeline;
    }

    public InstructionFileManager getPersistenceManager() {

        return persistenceManager;
    }
}