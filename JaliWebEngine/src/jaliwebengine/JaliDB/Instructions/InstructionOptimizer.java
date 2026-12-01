package jaliwebengine.JaliDB.Instructions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Distributes pending instructions from the main queue
 * to the least-loaded available worker.
 *
 * Compatible instructions are grouped into batches.
 */
public final class InstructionOptimizer {

    private final InstructionQueue mainQueue;
    private final InstructionFileManager mainPersistence;
    private final WorkerQueueManager workerQueueManager;

    private final int maximumBatchSize;


    public InstructionOptimizer(
            InstructionQueue mainQueue,
            InstructionFileManager mainPersistence,
            WorkerQueueManager workerQueueManager,
            int maximumBatchSize
    ) {

        if (mainQueue == null
                || mainPersistence == null
                || workerQueueManager == null) {

            throw new IllegalArgumentException(
                    "Optimizer dependencies cannot be null."
            );
        }

        if (maximumBatchSize <= 0) {
            throw new IllegalArgumentException(
                    "Maximum batch size must be greater than zero."
            );
        }

        this.mainQueue = mainQueue;
        this.mainPersistence = mainPersistence;
        this.workerQueueManager = workerQueueManager;
        this.maximumBatchSize = maximumBatchSize;
    }


    /**
     * Examines the main queue and distributes one compatible batch.
     *
     * @return number of instructions successfully distributed,
     *         or zero if no suitable batch or worker is available.
     */
    public synchronized int optimizeOnce() throws IOException {
        
        synchronized (mainQueue) {
        
        
        List<JaliInstruction> mainSnapshot =
                mainQueue.snapshot();

        if (mainSnapshot.isEmpty()) {
            return 0;
        }

        JaliInstruction first = mainSnapshot.get(0);

        validateMainQueueInstruction(first);

        List<JaliInstruction> batch =
                buildBatch(mainSnapshot, first);

        if (batch.isEmpty()) {
            return 0;
        }

        Integer workerId = findLeastLoadedWorker(batch.size());

        if (workerId == null) {
            return 0;
        }

        InstructionQueue workerQueue =
                workerQueueManager.getQueue(workerId);

        List<JaliInstruction> assigned =
                new ArrayList<>();

        List<JaliInstruction> enqueued =
                new ArrayList<>();

        List<JaliInstruction> removedFromMain =
                new ArrayList<>();

        /*
         * Stage 1:
         * Assign and enqueue the entire batch.
         */
        try {

            for (JaliInstruction instruction : batch) {

                instruction.assignWorker(workerId);
                assigned.add(instruction);

                if (!workerQueue.enqueue(instruction)) {
                    throw new IOException(
                            "Worker " + workerId
                                    + " could not accept the instruction batch."
                    );
                }

                enqueued.add(instruction);
            }

        } catch (RuntimeException | IOException exception) {

            rollbackWorkerQueue(
                    workerQueue,
                    assigned,
                    enqueued,
                    workerId,
                    exception
            );

            throw new IOException(
                    "Could not prepare instruction batch for worker "
                            + workerId + ".",
                    exception
            );
        }

        /*
         * Stage 2:
         * Persist the worker queue before modifying the main queue.
         */
        try {

            workerQueueManager.saveWorkerQueue(workerId);

        } catch (IOException | RuntimeException exception) {

            rollbackWorkerQueue(
                    workerQueue,
                    assigned,
                    enqueued,
                    workerId,
                    exception
            );

            throw new IOException(
                    "Could not persist worker queue for worker "
                            + workerId + ".",
                    exception
            );
        }

        /*
         * Stage 3:
         * Remove the distributed instructions from the main queue.
         */
        try {

            for (JaliInstruction instruction : batch) {

                if (!mainQueue.remove(instruction)) {
                    throw new IOException(
                            "An instruction disappeared from the main queue "
                                    + "during optimization."
                    );
                }

                removedFromMain.add(instruction);
            }

        } catch (IOException | RuntimeException exception) {

            restoreMainQueue(
                    removedFromMain,
                    exception
            );

            rollbackWorkerQueue(
                    workerQueue,
                    assigned,
                    enqueued,
                    workerId,
                    exception
            );

            throw new IOException(
                    "Could not remove the distributed batch "
                            + "from the main queue.",
                    exception
            );
        }

        /*
         * Stage 4:
         * Persist the updated main queue.
         */
        try {

            mainPersistence.save(mainQueue);

        } catch (IOException | RuntimeException exception) {

            restoreMainQueue(
                    removedFromMain,
                    exception
            );

            rollbackWorkerQueue(
                    workerQueue,
                    assigned,
                    enqueued,
                    workerId,
                    exception
            );

            /*
             * The main queue's previous persisted snapshot may still
             * exist if saving failed. Attempt to persist the restored
             * in-memory main queue as well.
             */
            try {

                mainPersistence.save(mainQueue);

            } catch (IOException | RuntimeException rollbackException) {

                exception.addSuppressed(rollbackException);
            }

            throw new IOException(
                    "Could not persist the updated main instruction queue.",
                    exception
            );
        }

        return batch.size();
        }
    }


    /**
     * Attempts to remove the batch from the worker queue,
     * unassign its instructions and persist the rollback.
     *
     * Any rollback failures are attached to the original exception.
     */
    private void rollbackWorkerQueue(
            InstructionQueue workerQueue,
            List<JaliInstruction> assigned,
            List<JaliInstruction> enqueued,
            int workerId,
            Throwable originalException
    ) {

        for (JaliInstruction instruction : enqueued) {

            if (!workerQueue.remove(instruction)) {

                originalException.addSuppressed(
                        new IllegalStateException(
                                "Could not remove instruction "
                                        + instruction.getInstructionId()
                                        + " from worker queue "
                                        + workerId + "."
                        )
                );
            }
        }

        for (JaliInstruction instruction : assigned) {

            try {

                if (instruction.getWorkerId() != null) {
                    instruction.unassignWorker(workerId);
                }

            } catch (RuntimeException rollbackException) {

                originalException.addSuppressed(rollbackException);
            }
        }

        try {

            workerQueueManager.saveWorkerQueue(workerId);

        } catch (IOException | RuntimeException rollbackException) {

            originalException.addSuppressed(rollbackException);
        }
    }


    /**
     * Attempts to restore removed instructions to the main queue.
     *
     * Note that the queue abstraction supports appending, not
     * insertion at an arbitrary original position. Consequently,
     * this restores membership but cannot guarantee original ordering
     * if a partial removal occurred.
     */
    private void restoreMainQueue(
            List<JaliInstruction> removedInstructions,
            Throwable originalException
    ) {

        for (JaliInstruction instruction : removedInstructions) {

            if (!mainQueue.enqueue(instruction)) {

                originalException.addSuppressed(
                        new IllegalStateException(
                                "Could not restore instruction "
                                        + instruction.getInstructionId()
                                        + " to the main queue."
                        )
                );
            }
        }
    }


    /**
     * Builds a batch containing instructions with the same
     * operation, database and table.
     */
    private List<JaliInstruction> buildBatch(
            List<JaliInstruction> snapshot,
            JaliInstruction first
    ) throws IOException {

        List<JaliInstruction> batch =
                new ArrayList<>();

        for (JaliInstruction instruction : snapshot) {

            validateMainQueueInstruction(instruction);

            if (isCompatible(first, instruction)) {

                batch.add(instruction);

                if (batch.size() >= maximumBatchSize) {
                    break;
                }
            }
        }

        return batch;
    }


    /**
     * Determines whether two instructions can share a batch.
     */
    private boolean isCompatible(
            JaliInstruction first,
            JaliInstruction candidate
    ) {

        return first.getOperation() == candidate.getOperation()
                && Objects.equals(
                        first.getDatabaseName(),
                        candidate.getDatabaseName()
                )
                && Objects.equals(
                        first.getTableName(),
                        candidate.getTableName()
                );
    }


    /**
     * Ensures that instructions in the main queue are pending
     * and have not already been assigned to a worker.
     */
    private void validateMainQueueInstruction(
            JaliInstruction instruction
    ) throws IOException {

        if (instruction == null) {
            throw new IOException(
                    "Main queue contains a null instruction."
            );
        }

        if (instruction.getStatus()
                != JaliInstruction.ExecutionStatus.NOT_STARTED) {

            throw new IOException(
                    "Main queue contains an instruction "
                            + "that has already started."
            );
        }

        if (instruction.getWorkerId() != null) {
            throw new IOException(
                    "Main queue contains an already assigned instruction."
            );
        }
    }


    /**
     * Finds the worker with the lowest workload that has
     * enough available queue capacity for the entire batch.
     *
     * Ties are resolved by the lowest worker ID.
     */
    private Integer findLeastLoadedWorker(int batchSize) {

        Integer selectedWorker = null;
        int lowestWorkload = Integer.MAX_VALUE;

        List<Integer> workerIds =
                workerQueueManager.getWorkerIds();

        for (Integer workerId : workerIds) {

            InstructionQueue queue =
                    workerQueueManager.getQueue(workerId);

            int maximumCapacity =
                    queue.getMaximumCapacity();

            if (maximumCapacity > 0
                    && (long) queue.size() + batchSize
                    > maximumCapacity) {

                continue;
            }

            if (queue.isFull()) {
                continue;
            }

            int workload =
                    workerQueueManager.getWorkerWorkload(workerId);

            if (selectedWorker == null
                    || workload < lowestWorkload
                    || (workload == lowestWorkload
                    && workerId < selectedWorker)) {

                selectedWorker = workerId;
                lowestWorkload = workload;
            }
        }

        return selectedWorker;
    }


    /**
     * Returns the configured maximum batch size.
     */
    public int getMaximumBatchSize() {
        return maximumBatchSize;
    }


    /**
     * Returns the current number of pending main-queue instructions.
     */
    public int getPendingMainInstructions() {
        return mainQueue.size();
    }


    /**
     * Returns the total pending workload across all workers.
     */
    public int getTotalWorkerWorkload() {
        return workerQueueManager.getTotalPendingInstructions();
    }


    public InstructionQueue getMainQueue() {
        return mainQueue;
    }


    public WorkerQueueManager getWorkerQueueManager() {
        return workerQueueManager;
    }
}