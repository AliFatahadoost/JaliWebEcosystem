package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class InstructionSubmissionBatcher {

    private static final long GROUP_COMMIT_WINDOW_NANOS =
            1_000_000L;

    private final InstructionQueue mainQueue;
    private final InstructionFileManager persistenceManager;

    private final ReentrantLock lock;
    private final Condition stateChanged;

    private final List<Submission> pendingSubmissions;

    private boolean flushing;

    public InstructionSubmissionBatcher(
            InstructionQueue mainQueue,
            InstructionFileManager persistenceManager
    ) {

        this.mainQueue = Objects.requireNonNull(
                mainQueue,
                "Main instruction queue cannot be null."
        );

        this.persistenceManager = Objects.requireNonNull(
                persistenceManager,
                "Instruction persistence manager cannot be null."
        );

        this.lock = new ReentrantLock();
        this.stateChanged = lock.newCondition();

        this.pendingSubmissions = new ArrayList<>();

        this.flushing = false;
    }

    // ---------------------------------------------------------
    // PUBLIC SUBMISSION
    // ---------------------------------------------------------

    public void submit(JaliInstruction instruction)
            throws Exception {

        Objects.requireNonNull(
                instruction,
                "Instruction cannot be null."
        );

        Submission submission =
                new Submission(instruction);

        boolean becomeFlusher = false;

        lock.lock();

        try {

            pendingSubmissions.add(submission);

            if (!flushing) {

                flushing = true;
                becomeFlusher = true;
            }

            stateChanged.signalAll();

        } finally {

            lock.unlock();
        }

        /*
         * One submitting thread becomes the batch flusher.
         *
         * Other submitting threads wait for their instructions
         * to be durably persisted.
         */
        if (becomeFlusher) {
            flushPendingSubmissions();
        }

        awaitSubmissionCompletion(submission);
    }

    // ---------------------------------------------------------
    // GROUP COMMIT
    // ---------------------------------------------------------

    private void flushPendingSubmissions() {

        boolean interrupted = false;

        try {

            while (true) {

                List<Submission> batch;

                lock.lock();

                try {

                    if (pendingSubmissions.isEmpty()) {

                        flushing = false;

                        stateChanged.signalAll();

                        return;
                    }

                    /*
                     * Allow a short window for other submitting
                     * threads to join the same persistence batch.
                     */
                    long remainingNanos =
                            GROUP_COMMIT_WINDOW_NANOS;

                    while (remainingNanos > 0) {

                        try {

                            remainingNanos =
                                    stateChanged.awaitNanos(
                                            remainingNanos
                                    );

                        } catch (InterruptedException exception) {

                            interrupted = true;
                            break;
                        }
                    }

                    batch = new ArrayList<>(
                            pendingSubmissions
                    );

                    pendingSubmissions.clear();

                } finally {

                    lock.unlock();
                }

                Exception failure = null;

                try {

                    persistBatch(batch);

                } catch (Exception exception) {

                    failure = exception;
                }

                completeBatch(
                        batch,
                        failure
                );
            }

        } finally {

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ---------------------------------------------------------
    // DURABLE BATCH PERSISTENCE
    // ---------------------------------------------------------

    private void persistBatch(
            List<Submission> batch
    ) throws Exception {

        if (batch == null || batch.isEmpty()) {
            return;
        }

        synchronized (mainQueue) {

            int maximumCapacity =
                    mainQueue.getMaximumCapacity();

            int currentSize =
                    mainQueue.size();

            if (maximumCapacity > 0
                    && (long) currentSize + batch.size()
                    > maximumCapacity) {

                throw new IllegalStateException(
                        "Instruction submission rejected: "
                                + "the main instruction queue "
                                + "does not have enough capacity "
                                + "for the submission batch."
                );
            }

            List<JaliInstruction> enqueued =
                    new ArrayList<>(batch.size());

            /*
             * Stage 1:
             * Add the complete batch to the main queue.
             *
             * The optimizer cannot access the queue while this
             * monitor is held.
             */
            try {

                for (Submission submission : batch) {

                    JaliInstruction instruction =
                            submission.instruction;

                    if (!mainQueue.enqueue(instruction)) {

                        throw new IllegalStateException(
                                "Instruction submission rejected: "
                                        + "the main instruction queue "
                                        + "is full."
                        );
                    }

                    enqueued.add(instruction);
                }

            } catch (Exception enqueueException) {

                rollbackEnqueuedInstructions(
                        enqueued,
                        enqueueException
                );

                throw enqueueException;
            }

            /*
             * Stage 2:
             * Persist the updated queue once for the whole batch.
             */
            try {

                persistenceManager.save(mainQueue);

            } catch (Exception persistenceException) {

                rollbackEnqueuedInstructions(
                        enqueued,
                        persistenceException
                );

                /*
                 * Attempt to persist the restored queue state.
                 */
                try {

                    persistenceManager.save(mainQueue);

                } catch (Exception rollbackPersistenceException) {

                    persistenceException.addSuppressed(
                            rollbackPersistenceException
                    );
                }

                throw new IllegalStateException(
                        "Instruction submission failed because "
                                + "the main queue could not be persisted.",
                        persistenceException
                );
            }
        }
    }

    // ---------------------------------------------------------
    // ROLLBACK
    // ---------------------------------------------------------

    private void rollbackEnqueuedInstructions(
            List<JaliInstruction> instructions,
            Exception originalException
    ) {

        for (JaliInstruction instruction : instructions) {

            try {

                if (!mainQueue.remove(instruction)) {

                    originalException.addSuppressed(
                            new IllegalStateException(
                                    "Could not remove an instruction "
                                            + "during submission rollback."
                            )
                    );
                }

            } catch (RuntimeException rollbackException) {

                originalException.addSuppressed(
                        rollbackException
                );
            }
        }
    }

    // ---------------------------------------------------------
    // COMPLETION NOTIFICATION
    // ---------------------------------------------------------

    private void completeBatch(
            List<Submission> batch,
            Exception failure
    ) {

        lock.lock();

        try {

            for (Submission submission : batch) {

                submission.failure = failure;
                submission.completed = true;
            }

            stateChanged.signalAll();

        } finally {

            lock.unlock();
        }
    }

    // ---------------------------------------------------------
    // WAIT FOR DURABLE COMPLETION
    // ---------------------------------------------------------

    private void awaitSubmissionCompletion(
            Submission submission
    ) throws Exception {

        boolean interrupted = false;

        lock.lock();

        try {

            while (!submission.completed) {

                try {

                    stateChanged.await();

                } catch (InterruptedException exception) {

                    /*
                     * Do not abandon an accepted submission.
                     * Continue waiting for its durable outcome.
                     */
                    interrupted = true;
                }
            }

        } finally {

            lock.unlock();

            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        if (submission.failure != null) {

            throw new IllegalStateException(
                    "Instruction submission could not be completed.",
                    submission.failure
            );
        }
    }

    // ---------------------------------------------------------
    // INTERNAL SUBMISSION
    // ---------------------------------------------------------

    private static final class Submission {

        private final JaliInstruction instruction;

        private boolean completed;
        private Exception failure;

        private Submission(JaliInstruction instruction) {

            this.instruction = instruction;
            this.completed = false;
            this.failure = null;
        }
    }
}