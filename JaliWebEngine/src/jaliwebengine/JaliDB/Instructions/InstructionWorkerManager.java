package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Coordinates the lifecycle of JaliDB instruction workers.
 *
 * Responsible for registering, starting, stopping,
 * monitoring and shutting down workers.
 */
public final class InstructionWorkerManager {

    private static final long DEFAULT_SHUTDOWN_TIMEOUT_MILLIS = 5000;

    private final WorkerQueueManager queueManager;
    private final InstructionWorker.InstructionExecutor executor;

    private final int maximumAttempts;
    private final long idleWaitMillis;

    private final Map<Integer, InstructionWorker> workers =
            new LinkedHashMap<>();


    public InstructionWorkerManager(
            WorkerQueueManager queueManager,
            InstructionWorker.InstructionExecutor executor,
            int maximumAttempts,
            long idleWaitMillis
    ) {

        this.queueManager = Objects.requireNonNull(
                queueManager,
                "Queue manager cannot be null."
        );

        this.executor = Objects.requireNonNull(
                executor,
                "Executor cannot be null."
        );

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

        this.maximumAttempts = maximumAttempts;
        this.idleWaitMillis = idleWaitMillis;
    }


    /**
     * Creates and registers an InstructionWorker for an
     * already registered worker queue.
     */
    public synchronized InstructionWorker registerWorker(
            int workerId
    ) {

        if (workers.containsKey(workerId)) {
            throw new IllegalArgumentException(
                    "Worker " + workerId + " is already registered."
            );
        }

        if (!queueManager.hasWorker(workerId)) {
            throw new IllegalArgumentException(
                    "Worker queue " + workerId + " does not exist."
            );
        }

        InstructionWorker worker =
                new InstructionWorker(
                        workerId,
                        queueManager,
                        executor,
                        maximumAttempts,
                        idleWaitMillis
                );

        workers.put(workerId, worker);

        return worker;
    }


    /**
     * Registers workers for all currently registered worker queues.
     */
    public synchronized void registerAllWorkers() {

        for (Integer workerId : queueManager.getWorkerIds()) {

            if (!workers.containsKey(workerId)) {
                registerWorker(workerId);
            }
        }
    }


    /**
     * Starts one registered worker.
     */
    public synchronized void startWorker(int workerId) {

        InstructionWorker worker = getWorker(workerId);

        worker.start();
    }


    /**
     * Starts every registered worker that is not already running.
     */
    public synchronized void startAllWorkers() {

        for (InstructionWorker worker : workers.values()) {

            if (!worker.isRunning()) {
                worker.start();
            }
        }
    }


    /**
     * Stops one worker.
     */
    public synchronized void stopWorker(int workerId) {

        InstructionWorker worker = getWorker(workerId);

        worker.stop();
    }


    /**
     * Stops all registered workers.
     */
    public synchronized void stopAllWorkers() {

        for (InstructionWorker worker : workers.values()) {
            worker.stop();
        }
    }


    /**
     * Stops all workers and waits for termination.
     *
     * Uses the default shutdown timeout.
     */
    public void shutdown() {

        shutdown(DEFAULT_SHUTDOWN_TIMEOUT_MILLIS);
    }


    /**
     * Stops all workers and waits for their threads to terminate.
     *
     * The timeout applies to the entire shutdown operation,
     * rather than separately to each worker.
     *
     * @param timeoutMillis maximum total wait time.
     * @return true if every worker terminated within the timeout.
     */
    public boolean shutdown(long timeoutMillis) {

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Shutdown timeout cannot be negative."
            );
        }

        List<InstructionWorker> workerSnapshot;

        synchronized (this) {
            workerSnapshot =
                    new ArrayList<>(workers.values());
        }

        /*
         * Request shutdown from every worker first.
         */
        for (InstructionWorker worker : workerSnapshot) {
            worker.stop();
        }

        /*
         * Wait for all workers using one shared deadline.
         */
        return awaitTermination(
                workerSnapshot,
                timeoutMillis
        );
    }


    /**
     * Waits for all registered workers to terminate.
     *
     * Does not request that workers stop.
     *
     * @param timeoutMillis maximum total wait time.
     * @return true if every worker terminated within the timeout.
     */
    public boolean awaitTermination(long timeoutMillis)
            throws InterruptedException {

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Timeout cannot be negative."
            );
        }

        List<InstructionWorker> workerSnapshot;

        synchronized (this) {
            workerSnapshot =
                    new ArrayList<>(workers.values());
        }

        long timeoutNanos =
                TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

        long deadline = System.nanoTime() + timeoutNanos;

        for (InstructionWorker worker : workerSnapshot) {

            long remainingNanos =
                    deadline - System.nanoTime();

            if (remainingNanos <= 0) {
                return areWorkersTerminated(workerSnapshot);
            }

            long remainingMillis =
                    TimeUnit.NANOSECONDS.toMillis(
                            remainingNanos
                    );

            if (remainingMillis == 0) {
                remainingMillis = 1;
            }

            if (!worker.awaitTermination(remainingMillis)) {
                return false;
            }
        }

        return areWorkersTerminated(workerSnapshot);
    }


    /**
     * Waits for a supplied worker snapshot to terminate.
     *
     * Interrupted shutdown preserves the interrupt status
     * and returns false.
     */
    private boolean awaitTermination(
            List<InstructionWorker> workerSnapshot,
            long timeoutMillis
    ) {

        long timeoutNanos =
                TimeUnit.MILLISECONDS.toNanos(timeoutMillis);

        long deadline = System.nanoTime() + timeoutNanos;

        for (InstructionWorker worker : workerSnapshot) {

            long remainingNanos =
                    deadline - System.nanoTime();

            if (remainingNanos <= 0) {
                return areWorkersTerminated(workerSnapshot);
            }

            long remainingMillis =
                    TimeUnit.NANOSECONDS.toMillis(
                            remainingNanos
                    );

            if (remainingMillis == 0) {
                remainingMillis = 1;
            }

            try {

                if (!worker.awaitTermination(remainingMillis)) {
                    return false;
                }

            } catch (InterruptedException exception) {

                Thread.currentThread().interrupt();

                return false;
            }
        }

        return areWorkersTerminated(workerSnapshot);
    }


    /**
     * Checks whether every worker in a snapshot has terminated.
     */
    private boolean areWorkersTerminated(
            List<InstructionWorker> workerSnapshot
    ) {

        for (InstructionWorker worker : workerSnapshot) {

            if (worker.isRunning()) {
                return false;
            }
        }

        return true;
    }


    /**
     * Returns a registered worker.
     */
    public synchronized InstructionWorker getWorker(
            int workerId
    ) {

        InstructionWorker worker = workers.get(workerId);

        if (worker == null) {
            throw new IllegalArgumentException(
                    "Worker " + workerId + " is not registered."
            );
        }

        return worker;
    }


    /**
     * Checks whether a worker is registered.
     */
    public synchronized boolean hasWorker(int workerId) {
        return workers.containsKey(workerId);
    }


    /**
     * Returns the number of registered workers.
     */
    public synchronized int getWorkerCount() {
        return workers.size();
    }


    /**
     * Returns the number of currently running workers.
     */
    public synchronized int getRunningWorkerCount() {

        int count = 0;

        for (InstructionWorker worker : workers.values()) {

            if (worker.isRunning()) {
                count++;
            }
        }

        return count;
    }


    /**
     * Returns an immutable snapshot of registered worker IDs.
     */
    public synchronized List<Integer> getWorkerIds() {

        return Collections.unmodifiableList(
                new ArrayList<>(workers.keySet())
        );
    }


    /**
     * Returns an immutable snapshot of all registered workers.
     */
    public synchronized Map<Integer, InstructionWorker>
    getWorkers() {

        return Collections.unmodifiableMap(
                new LinkedHashMap<>(workers)
        );
    }


    /**
     * Returns the pending instruction count for one worker.
     */
    public int getWorkerWorkload(int workerId) {

        return getWorker(workerId)
                .getPendingInstructionCount();
    }


    /**
     * Returns the total pending workload across registered workers.
     */
    public synchronized int getTotalWorkload() {

        int total = 0;

        for (InstructionWorker worker : workers.values()) {
            total += worker.getPendingInstructionCount();
        }

        return total;
    }


    /**
     * Returns whether every registered worker is stopped.
     */
    public synchronized boolean areAllWorkersStopped() {

        for (InstructionWorker worker : workers.values()) {

            if (worker.isRunning()) {
                return false;
            }
        }

        return true;
    }


    /**
     * Returns the queue manager used by this manager.
     */
    public WorkerQueueManager getQueueManager() {
        return queueManager;
    }


    /**
     * Returns the configured maximum execution attempts.
     */
    public int getMaximumAttempts() {
        return maximumAttempts;
    }


    /**
     * Returns the configured worker idle wait time.
     */
    public long getIdleWaitMillis() {
        return idleWaitMillis;
    }
}