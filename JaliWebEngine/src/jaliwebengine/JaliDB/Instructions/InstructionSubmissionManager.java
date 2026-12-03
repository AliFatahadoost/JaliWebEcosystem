package jaliwebengine.JaliDB.Instructions;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class InstructionSubmissionManager {

    private final SqlInstructionPipeline pipeline;
    private final InstructionQueue mainQueue;
    private final InstructionFileManager persistenceManager;
    private final InstructionSubmissionBatcher batcher;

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

        this.batcher = new InstructionSubmissionBatcher(
                this.mainQueue,
                this.persistenceManager
        );
    }

    // ---------------------------------------------------------
    // SUBMISSION WITHOUT DATABASE CONTEXT
    // ---------------------------------------------------------

    public JaliInstruction submit(String sql)
            throws Exception {

        return submit(sql, Collections.emptyList());
    }

    public JaliInstruction submit(
            String sql,
            String... parameters) throws Exception {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        return submit(sql, Arrays.asList(parameters));
    }

    public JaliInstruction submit(
            String sql,
            List<String> parameters) throws Exception {

        Objects.requireNonNull(
                sql,
                "SQL cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        JaliInstruction instruction = pipeline.compile(sql, parameters);

        enqueueAndPersist(instruction);

        return instruction;
    }

    // ---------------------------------------------------------
    // SUBMISSION WITH EXPLICIT DATABASE CONTEXT
    // ---------------------------------------------------------

    public JaliInstruction submitInDatabase(
            String sql,
            String databaseName) throws Exception {

        return submitInDatabase(
                sql,
                Collections.emptyList(),
                databaseName
        );
    }

    public JaliInstruction submitInDatabase(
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

    public JaliInstruction submitInDatabase(
            String sql,
            List<String> parameters,
            String databaseName) throws Exception {

        Objects.requireNonNull(
                sql,
                "SQL cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be empty."
            );
        }

        JaliInstruction instruction = pipeline.compileInDatabase(
                sql,
                parameters,
                databaseName
        );

        enqueueAndPersist(instruction);

        return instruction;
    }

    // ---------------------------------------------------------
    // SUBMISSION OF AN ALREADY-COMPILED INSTRUCTION
    // ---------------------------------------------------------

    /**
     * Persists and queues an instruction that has already passed through
     * SqlInstructionPipeline compilation and validation.
     *
     * This allows the runtime to compile a query once, execute SELECT
     * instructions directly, and submit every other operation to the
     * existing durable queue without compiling the SQL a second time.
     *
     * This method does not bypass durable queue persistence.
     */
    public JaliInstruction submitCompiled(
            JaliInstruction instruction
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Compiled instruction cannot be null."
        );

        if (instruction.getOperation() == null) {
            throw new IllegalArgumentException(
                    "Compiled instruction must have an operation."
            );
        }

        enqueueAndPersist(instruction);

        return instruction;
    }

    // ---------------------------------------------------------
    // QUEUE SUBMISSION
    // ---------------------------------------------------------

    private void enqueueAndPersist(
            JaliInstruction instruction
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Compiled instruction cannot be null."
        );

        /*
         * The batcher coordinates concurrent submissions.
         *
         * The caller returns only after its instruction's queue
         * state has been persisted successfully.
         */
        batcher.submit(instruction);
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

    public int getPendingInstructionCount() {
        return mainQueue.size();
    }

    public boolean hasPendingInstructions() {
        return !mainQueue.isEmpty();
    }
}