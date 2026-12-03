package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Manages persistent instruction queues for JaliDB workers.
 *
 * Each worker has a stable ID, an in-memory queue, and a persistent file.
 * Persistence operations are serialized per worker, not globally.
 */
public final class WorkerQueueManager {

    private static final String WORKER_FILE_PREFIX = "worker_";
    private static final String WORKER_FILE_EXTENSION = ".bin";

    private final DirectoryManager workersDirectory;
    private final Map<Integer, WorkerQueue> workers;

    public WorkerQueueManager(DirectoryManager workersDirectory) {
        if (workersDirectory == null) {
            throw new IllegalArgumentException(
                    "Workers directory cannot be null."
            );
        }

        this.workersDirectory = workersDirectory;
        this.workers = new LinkedHashMap<>();
    }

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

        persistenceManager.loadInto(queue);

        workers.put(
                workerId,
                new WorkerQueue(
                        workerId,
                        queue,
                        persistenceManager
                )
        );
    }

    public synchronized void registerWorker(int workerId)
            throws Exception {
        registerWorker(workerId, 0);
    }

    public synchronized boolean hasWorker(int workerId) {
        return workers.containsKey(workerId);
    }

    public synchronized InstructionQueue getQueue(int workerId) {
        return getWorker(workerId).queue;
    }

    public synchronized WorkerInstructionFileManager
    getPersistenceManager(int workerId) {
        return getWorker(workerId).persistenceManager;
    }

    /**
     * Persists one worker queue without blocking persistence for other
     * workers. Calls for the same worker remain serialized.
     */
    public void saveWorkerQueue(int workerId) throws IOException {
        WorkerQueue worker = getWorkerSnapshot(workerId);

        worker.persistenceLock.lock();
        try {
            worker.persistenceManager.save(worker.queue);
        } finally {
            worker.persistenceLock.unlock();
        }
    }

    /**
     * Persists all registered queues. Each worker's persistence lock
     * prevents overlapping snapshots.
     */
    public synchronized void saveAllWorkerQueues()
            throws IOException {
        for (WorkerQueue worker : workers.values()) {
            worker.persistenceLock.lock();
            try {
                worker.persistenceManager.save(worker.queue);
            } finally {
                worker.persistenceLock.unlock();
            }
        }
    }

    public synchronized void removeWorker(int workerId)
            throws IOException {
        WorkerQueue worker = getWorker(workerId);

        if (!worker.queue.isEmpty()) {
            throw new IllegalStateException(
                    "Cannot remove worker " + workerId
                            + " because its queue is not empty."
            );
        }

        worker.persistenceLock.lock();
        try {
            FileManager fileManager =
                    worker.persistenceManager.getFileManager();

            if (fileManager.exists()) {
                fileManager.deleteFile();
            }

            workers.remove(workerId);
        } finally {
            worker.persistenceLock.unlock();
        }
    }

    public synchronized int getWorkerCount() {
        return workers.size();
    }

    public synchronized List<Integer> getWorkerIds() {
        return Collections.unmodifiableList(
                new ArrayList<>(workers.keySet())
        );
    }

    public synchronized int getWorkerWorkload(int workerId) {
        return getWorker(workerId).queue.size();
    }

    public synchronized int getTotalPendingInstructions() {
        int total = 0;

        for (WorkerQueue worker : workers.values()) {
            total = Math.addExact(total, worker.queue.size());
        }

        return total;
    }

    public synchronized Map<Integer, Integer> getWorkerWorkloads() {
        Map<Integer, Integer> workloads = new LinkedHashMap<>();

        for (WorkerQueue worker : workers.values()) {
            workloads.put(worker.workerId, worker.queue.size());
        }

        return Collections.unmodifiableMap(workloads);
    }

    public synchronized boolean areAllQueuesEmpty() {
        for (WorkerQueue worker : workers.values()) {
            if (!worker.queue.isEmpty()) {
                return false;
            }
        }

        return true;
    }

    public DirectoryManager getWorkersDirectory() {
        return workersDirectory;
    }

    private synchronized WorkerQueue getWorkerSnapshot(int workerId) {
        return getWorker(workerId);
    }

    private WorkerQueue getWorker(int workerId) {
        WorkerQueue worker = workers.get(workerId);

        if (worker == null) {
            throw new IllegalArgumentException(
                    "Worker " + workerId + " is not registered."
            );
        }

        return worker;
    }

    private void validateWorkerId(int workerId) {
        if (workerId <= 0) {
            throw new IllegalArgumentException(
                    "Worker ID must be greater than zero."
            );
        }
    }

    private String getWorkerFileName(int workerId) {
        return WORKER_FILE_PREFIX
                + workerId
                + WORKER_FILE_EXTENSION;
    }

    private static final class WorkerQueue {

        private final int workerId;
        private final InstructionQueue queue;
        private final WorkerInstructionFileManager persistenceManager;
        private final ReentrantLock persistenceLock = new ReentrantLock();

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