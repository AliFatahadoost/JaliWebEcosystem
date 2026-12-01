package jaliwebengine.JaliDB.Instructions;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class InstructionSubmissionManager {

    private final SqlInstructionPipeline pipeline;
    private final InstructionQueue mainQueue;
    private final InstructionFileManager persistenceManager;

    public InstructionSubmissionManager(
            SqlInstructionPipeline pipeline,
            InstructionQueue mainQueue,
            InstructionFileManager persistenceManager) {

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
    }

    // ---------------------------------------------------------
    // SUBMISSION WITHOUT DATABASE CONTEXT
    // ---------------------------------------------------------

    public synchronized JaliInstruction submit(String sql)
            throws Exception {

        return submit(sql, Collections.emptyList());
    }

    public synchronized JaliInstruction submit(
            String sql,
            String... parameters) throws Exception {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        return submit(sql, Arrays.asList(parameters));
    }

    public synchronized JaliInstruction submit(
            String sql,
            List<String> parameters) throws Exception {

        Objects.requireNonNull(sql, "SQL cannot be null.");

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        JaliInstruction instruction =
                pipeline.compile(sql, parameters);

        return enqueueAndPersist(instruction);
    }

    // ---------------------------------------------------------
    // SUBMISSION WITH EXPLICIT DATABASE CONTEXT
    // ---------------------------------------------------------

    public synchronized JaliInstruction submitInDatabase(
            String sql,
            String databaseName) throws Exception {

        return submitInDatabase(
                sql,
                Collections.emptyList(),
                databaseName
        );
    }

    public synchronized JaliInstruction submitInDatabase(
            String sql,
            String databaseName,
            String... parameters) throws Exception {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        return submitInDatabase(
                sql,
                Arrays.asList(parameters),
                databaseName
        );
    }

    public synchronized JaliInstruction submitInDatabase(
            String sql,
            List<String> parameters,
            String databaseName) throws Exception {

        Objects.requireNonNull(sql, "SQL cannot be null.");

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be empty."
            );
        }

        // Compile with the explicitly supplied database context.
        JaliInstruction instruction =
                pipeline.compileInDatabase(
                        sql,
                        parameters,
                        databaseName
                );

        return enqueueAndPersist(instruction);
    }

    // ---------------------------------------------------------
    // QUEUE SUBMISSION AND PERSISTENCE
    // ---------------------------------------------------------

    private JaliInstruction enqueueAndPersist(
            JaliInstruction instruction
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Compiled instruction cannot be null."
        );

        /*
         * Coordinate submission with the optimizer.
         *
         * The optimizer uses the same mainQueue monitor while
         * transferring and persisting instructions.
         */
        synchronized (mainQueue) {

            // Step 1: Add the instruction to the main queue.
            boolean enqueued = mainQueue.enqueue(instruction);

            if (!enqueued) {
                throw new IllegalStateException(
                        "Instruction submission rejected: "
                                + "the main instruction queue is full."
                );
            }

            // Step 2: Persist the updated queue.
            try {

                persistenceManager.save(mainQueue);

            } catch (Exception persistenceException) {

                // Remove the newly submitted instruction.
                mainQueue.remove(instruction);

                // Persist the restored queue state.
                try {

                    persistenceManager.save(mainQueue);

                } catch (Exception rollbackException) {

                    persistenceException.addSuppressed(
                            rollbackException
                    );
                }

                throw new IllegalStateException(
                        "Instruction submission failed because "
                                + "the main queue could not be persisted.",
                        persistenceException
                );
            }

            return instruction;
        }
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

    public synchronized int getPendingInstructionCount() {
        return mainQueue.size();
    }

    public synchronized boolean hasPendingInstructions() {
        return !mainQueue.isEmpty();
    }
}