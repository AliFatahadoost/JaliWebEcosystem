package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages persistent instruction queues for JaliDB workers.
 *
 * Each worker has:
 * - A stable worker ID.
 * - An in-memory instruction queue.
 * - A persistent instruction queue file.
 */
public final class WorkerQueueManager {

    private static final String WORKER_FILE_PREFIX = "worker_";
    private static final String WORKER_FILE_EXTENSION = ".bin";

    private final DirectoryManager workersDirectory;

    private final Map<Integer, WorkerQueue> workers;


    /**
     * Creates a manager for all worker queues.
     */
    public WorkerQueueManager(DirectoryManager workersDirectory) {

        if (workersDirectory == null) {
            throw new IllegalArgumentException(
                    "Workers directory cannot be null."
            );
        }

        this.workersDirectory = workersDirectory;
        this.workers = new LinkedHashMap<>();
    }


    /**
     * Registers a worker or restores its existing queue.
     *
     * A worker is added to the registry only after its
     * persistent queue has been successfully restored.
     */
    public synchronized void registerWorker(
            int workerId,
            int maximumQueueCapacity
    ) throws Exception {

        validateWorkerId(workerId);

        if (workers.containsKey(workerId)) {
            throw new IllegalStateException(
                    "Worker " + workerId + " is already registered."
            );
        }

        if (maximumQueueCapacity < 0) {
            throw new IllegalArgumentException(
                    "Maximum queue capacity cannot be negative."
            );
        }

        InstructionQueue queue =
                new InstructionQueue(maximumQueueCapacity);

        FileManager fileManager =
                workersDirectory.createInnerFile(
                        getWorkerFileName(workerId)
                );

        WorkerInstructionFileManager persistenceManager =
                new WorkerInstructionFileManager(
                        fileManager,
                        workerId
                );

        /*
         * Restore previously persisted instructions.
         *
         * If restoration fails, the worker is not registered.
         * The existing file is preserved for diagnosis or recovery.
         */
        persistenceManager.loadInto(queue);

        WorkerQueue workerQueue =
                new WorkerQueue(
                        workerId,
                        queue,
                        persistenceManager
                );

        workers.put(workerId, workerQueue);
    }


    /**
     * Registers a worker with unlimited queue capacity.
     */
    public synchronized void registerWorker(int workerId)
            throws Exception {

        registerWorker(workerId, 0);
    }


    /**
     * Returns whether a worker is currently registered.
     */
    public synchronized boolean hasWorker(int workerId) {

        return workers.containsKey(workerId);
    }


    /**
     * Retrieves a worker's instruction queue.
     */
    public synchronized InstructionQueue getQueue(int workerId) {

        return getWorker(workerId).queue;
    }


    /**
     * Retrieves a worker's persistence manager.
     */
    public synchronized WorkerInstructionFileManager
    getPersistenceManager(int workerId) {

        return getWorker(workerId).persistenceManager;
    }


    /**
     * Persists the current queue of one worker.
     */
    public synchronized void saveWorkerQueue(int workerId)
            throws IOException {

        WorkerQueue worker = getWorker(workerId);

        worker.persistenceManager.save(worker.queue);
    }


    /**
     * Persists every registered worker's queue.
     *
     * Stops and reports the first persistence failure.
     */
    public synchronized void saveAllWorkerQueues()
            throws IOException {

        for (WorkerQueue worker : workers.values()) {

            worker.persistenceManager.save(worker.queue);
        }
    }


    /**
     * Removes a worker only when its queue is empty.
     *
     * The worker is removed from the registry only after
     * its persistent queue file has been successfully deleted.
     */
    public synchronized void removeWorker(int workerId)
            throws IOException {

        WorkerQueue worker = getWorker(workerId);

        if (!worker.queue.isEmpty()) {
            throw new IllegalStateException(
                    "Cannot remove worker " + workerId
                            + " because its queue is not empty."
            );
        }

        FileManager fileManager =
                worker.persistenceManager.getFileManager();

        /*
         * Delete the persistent file first.
         *
         * If deletion fails, the worker remains registered
         * and its persistence file is not deliberately cleared.
         */
        if (fileManager.exists()) {
            fileManager.deleteFile();
        }

        /*
         * Only unregister after successful file deletion.
         */
        workers.remove(workerId);
    }


    /**
     * Returns the number of registered workers.
     */
    public synchronized int getWorkerCount() {

        return workers.size();
    }


    /**
     * Returns the IDs of all registered workers.
     */
    public synchronized List<Integer> getWorkerIds() {

        return Collections.unmodifiableList(
                new ArrayList<>(workers.keySet())
        );
    }


    /**
     * Returns the current workload of a worker.
     *
     * Workload is measured by pending instruction count.
     */
    public synchronized int getWorkerWorkload(int workerId) {

        return getWorker(workerId).queue.size();
    }


    /**
     * Returns the total number of pending instructions
     * across all registered workers.
     */
    public synchronized int getTotalPendingInstructions() {

        int total = 0;

        for (WorkerQueue worker : workers.values()) {

            total = Math.addExact(
                    total,
                    worker.queue.size()
            );
        }

        return total;
    }


    /**
     * Returns a snapshot of all worker workloads.
     */
    public synchronized Map<Integer, Integer> getWorkerWorkloads() {

        Map<Integer, Integer> workloads =
                new LinkedHashMap<>();

        for (WorkerQueue worker : workers.values()) {

            workloads.put(
                    worker.workerId,
                    worker.queue.size()
            );
        }

        return Collections.unmodifiableMap(workloads);
    }


    /**
     * Checks whether every registered worker has an empty queue.
     */
    public synchronized boolean areAllQueuesEmpty() {

        for (WorkerQueue worker : workers.values()) {

            if (!worker.queue.isEmpty()) {
                return false;
            }
        }

        return true;
    }


    /**
     * Returns the workers directory.
     */
    public DirectoryManager getWorkersDirectory() {

        return workersDirectory;
    }


    /**
     * Internal worker lookup.
     */
    private WorkerQueue getWorker(int workerId) {

        WorkerQueue worker = workers.get(workerId);

        if (worker == null) {
            throw new IllegalArgumentException(
                    "Worker " + workerId + " is not registered."
            );
        }

        return worker;
    }


    /**
     * Validates a worker ID.
     */
    private void validateWorkerId(int workerId) {

        if (workerId <= 0) {
            throw new IllegalArgumentException(
                    "Worker ID must be greater than zero."
            );
        }
    }


    /**
     * Generates a deterministic filename for a worker.
     */
    private String getWorkerFileName(int workerId) {

        return WORKER_FILE_PREFIX
                + workerId
                + WORKER_FILE_EXTENSION;
    }


    /**
     * Internal representation of a registered worker.
     */
    private static final class WorkerQueue {

        private final int workerId;

        private final InstructionQueue queue;

        private final WorkerInstructionFileManager persistenceManager;


        private WorkerQueue(
                int workerId,
                InstructionQueue queue,
                WorkerInstructionFileManager persistenceManager
        ) {

            this.workerId = workerId;
            this.queue = queue;
            this.persistenceManager = persistenceManager;
        }
    }
}