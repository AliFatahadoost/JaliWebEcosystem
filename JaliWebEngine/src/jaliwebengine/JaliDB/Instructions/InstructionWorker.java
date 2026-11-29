package jaliwebengine.JaliDB.Instructions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes instructions assigned to a specific worker.
 *
 * Supports individual execution and continuous background execution.
 */
public final class InstructionWorker implements Runnable {

    @FunctionalInterface
    public interface InstructionExecutor {

        InstructionExecutionResult execute(
                JaliInstruction instruction
        ) throws Exception;
    }

    private final int workerId;
    private final InstructionQueue queue;
    private final WorkerQueueManager queueManager;
    private final InstructionExecutor executor;

    private final int maximumAttempts;
    private final long idleWaitMillis;

    private final Map<String, Integer> attemptCounts =
            new HashMap<>();

    private final List<JaliInstruction> failedInstructions =
            new ArrayList<>();

    private final AtomicBoolean running =
            new AtomicBoolean(false);

    private volatile Thread workerThread;
    private volatile Exception lastWorkerError;


    public InstructionWorker(
            int workerId,
            WorkerQueueManager queueManager,
            InstructionExecutor executor,
            int maximumAttempts,
            long idleWaitMillis
    ) {

        if (workerId <= 0) {
            throw new IllegalArgumentException(
                    "Worker ID must be greater than zero."
            );
        }

        this.queueManager = Objects.requireNonNull(
                queueManager,
                "Queue manager cannot be null."
        );

        this.executor = Objects.requireNonNull(
                executor,
                "Executor cannot be null."
        );

        if (!queueManager.hasWorker(workerId)) {
            throw new IllegalArgumentException(
                    "Worker " + workerId + " is not registered."
            );
        }

        if (maximumAttempts <= 0) {
            throw new IllegalArgumentException(
                    "Maximum attempts must be greater than zero."
            );
        }

        if (idleWaitMillis < 0) {
            throw new IllegalArgumentException(
                    "Idle wait time cannot be negative."
            );
        }

        this.workerId = workerId;
        this.queue = queueManager.getQueue(workerId);
        this.maximumAttempts = maximumAttempts;
        this.idleWaitMillis = idleWaitMillis;
    }


    /**
     * Executes one instruction from this worker's queue.
     *
     * @return true if an instruction was processed,
     *         false if the queue was empty.
     */
    public synchronized boolean executeNext() throws IOException {

        JaliInstruction instruction;

        /*
         * Validate the queue head before removing it.
         * Synchronizing on the queue prevents another thread
         * from changing the head between inspection and removal.
         */
        synchronized (queue) {

            instruction = queue.peek();

            if (instruction == null) {
                return false;
            }

            if (instruction.getWorkerId() == null
                    || instruction.getWorkerId() != workerId) {

                throw new IOException(
                        "Instruction is assigned to a different worker."
                );
            }

            if (instruction.getStatus()
                    != JaliInstruction.ExecutionStatus.NOT_STARTED) {

                throw new IOException(
                        "Instruction is not in NOT_STARTED status."
                );
            }

            JaliInstruction removed = queue.dequeue();

            if (removed != instruction) {
                throw new IOException(
                        "Queue changed unexpectedly while retrieving "
                                + "an instruction."
                );
            }
        }

        String instructionId = instruction.getInstructionId();

        int attempts = attemptCounts.getOrDefault(
                instructionId,
                0
        ) + 1;

        attemptCounts.put(instructionId, attempts);

        instruction.markRunning();

        InstructionExecutionResult result;

        /*
         * Execute the instruction.
         *
         * Persistence is deliberately outside this try block.
         * A persistence failure must not cause an already completed
         * instruction to be marked as failed.
         */
        try {

            result = executor.execute(instruction);

            if (result == null) {
                throw new IllegalStateException(
                        "Instruction executor returned a null result."
                );
            }

            if (result.hasFailed()) {
                throw new IllegalStateException(
                        result.getMessage()
                );
            }

        } catch (Exception executionError) {

            handleExecutionFailure(
                    instruction,
                    instructionId,
                    attempts,
                    executionError
            );

            return true;
        }

        /*
        * Execution succeeded.
        * Preserve the result so the submitting caller can retrieve it.
        */
        instruction.markCompleted(result);

        attemptCounts.remove(instructionId);

        /*
         * Persist the updated queue.
         *
         * If persistence fails, the exception is propagated.
         * The previously persisted queue may still contain this
         * instruction, so a process restart can replay it.
         */
        queueManager.saveWorkerQueue(workerId);

        return true;
    }


    /**
     * Handles an execution failure and either retries the
     * instruction or records it as permanently failed.
     */
    private void handleExecutionFailure(
            JaliInstruction instruction,
            String instructionId,
            int attempts,
            Exception executionError
    ) throws IOException {

        String failureMessage =
                executionError.getMessage() == null
                        ? executionError.getClass().getSimpleName()
                        : executionError.getMessage();

        instruction.markFailed(failureMessage);

        lastWorkerError = executionError;

        if (attempts < maximumAttempts) {

            /*
             * Reset the instruction for another attempt.
             *
             * resetForRetry() clears its previous worker assignment.
             * Assign this worker again before re-enqueuing it.
             */
            instruction.resetForRetry();
            instruction.assignWorker(workerId);

            if (!queue.enqueue(instruction)) {
                throw new IOException(
                        "Could not requeue failed instruction.",
                        executionError
                );
            }

        } else {

            /*
            * Maximum attempts reached.
            * Mark the instruction as permanently failed so
            * waiting callers are notified.
            */
            instruction.markPermanentlyFailed();

            failedInstructions.add(instruction);

            attemptCounts.remove(instructionId);
        }

        /*
         * Persist the updated queue after handling the failure.
         */
        queueManager.saveWorkerQueue(workerId);
    }


    /**
     * Starts this worker as a background thread.
     */
    public synchronized void start() {

        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "Worker is already running."
            );
        }

        workerThread = new Thread(
                this,
                "JaliDB-Worker-" + workerId
        );

        workerThread.setDaemon(true);
        workerThread.start();
    }


    /**
     * Requests that the background worker stop.
     */
    public synchronized void stop() {

        running.set(false);

        if (workerThread != null) {
            workerThread.interrupt();
        }
    }


    /**
     * Background execution loop.
     */
    @Override
    public void run() {

        try {

            while (running.get()) {

                try {

                    boolean processed = executeNext();

                    if (!processed && idleWaitMillis > 0) {
                        Thread.sleep(idleWaitMillis);
                    }

                } catch (InterruptedException exception) {

                    if (!running.get()) {
                        break;
                    }

                    Thread.currentThread().interrupt();
                    lastWorkerError = exception;
                    break;

                } catch (Exception exception) {

                    lastWorkerError = exception;

                    if (idleWaitMillis > 0) {

                        try {
                            Thread.sleep(idleWaitMillis);

                        } catch (InterruptedException interrupted) {

                            if (!running.get()) {
                                break;
                            }

                            Thread.currentThread().interrupt();
                            lastWorkerError = interrupted;
                            break;
                        }
                    }
                }
            }

        } finally {
            running.set(false);
        }
    }


    /**
     * Waits for this worker's background thread to terminate.
     *
     * @param timeoutMillis maximum time to wait in milliseconds.
     * @return true if the worker terminated, false if it is
     *         still running after the timeout.
     */
    public boolean awaitTermination(long timeoutMillis)
            throws InterruptedException {

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Timeout cannot be negative."
            );
        }

        Thread thread = workerThread;

        if (thread == null) {
            return true;
        }

        if (thread == Thread.currentThread()) {
            return false;
        }

        thread.join(timeoutMillis);

        return !thread.isAlive();
    }


    /**
     * Returns whether the worker background thread is running.
     */
    public boolean isRunning() {
        return running.get();
    }


    /**
     * Returns this worker's ID.
     */
    public int getWorkerId() {
        return workerId;
    }


    /**
     * Returns the number of pending instructions.
     */
    public int getPendingInstructionCount() {
        return queue.size();
    }


    /**
     * Returns the configured maximum execution attempts.
     */
    public int getMaximumAttempts() {
        return maximumAttempts;
    }


    /**
     * Returns the last execution or worker error.
     */
    public Exception getLastWorkerError() {
        return lastWorkerError;
    }


    /**
     * Returns an immutable copy of permanently failed instructions.
     */
    public synchronized List<JaliInstruction> getFailedInstructions() {

        return Collections.unmodifiableList(
                new ArrayList<>(failedInstructions)
        );
    }


    /**
     * Returns the worker's instruction queue.
     */
    public InstructionQueue getQueue() {
        return queue;
    }
}