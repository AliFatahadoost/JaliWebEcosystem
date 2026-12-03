package jaliwebengine.JaliDB.Instructions;

import java.util.Objects;

/**
 * Executes compiled SELECT instructions directly through the existing
 * instruction execution engine, bypassing persistent submission queues.
 *
 * This class does not modify instruction queue or persistence files.
 * Non-SELECT instructions are never executed by this class.
 */
public final class DirectSelectExecutor {

    private final SqlInstructionPipeline pipeline;
    private final InstructionExecutionEngine executionEngine;

    public DirectSelectExecutor(
            SqlInstructionPipeline pipeline,
            InstructionExecutionEngine executionEngine
    ) {
        this.pipeline = Objects.requireNonNull(
                pipeline,
                "SQL instruction pipeline cannot be null."
        );

        this.executionEngine = Objects.requireNonNull(
                executionEngine,
                "Instruction execution engine cannot be null."
        );
    }

    /**
     * Compiles the SQL and executes it directly only when it is a SELECT.
     *
     * @return the SELECT result, or null when the compiled statement is not
     *         a SELECT. A null return means the caller must use the normal
     *         durable instruction submission path.
     */
    public InstructionExecutionResult executeIfSelect(
            String sql,
            String databaseName,
            String... parameters
    ) throws Exception {

        Objects.requireNonNull(sql, "SQL cannot be null.");
        Objects.requireNonNull(databaseName, "Database name cannot be null.");
        Objects.requireNonNull(parameters, "Parameters cannot be null.");

        JaliInstruction instruction = pipeline.compileInDatabase(
                sql,
                databaseName,
                parameters
        );

        if (instruction.getOperation() != JaliInstruction.Operation.SELECT) {
            return null;
        }

        return executeCompiled(instruction);
    }

    /**
     * Executes an already-compiled SELECT instruction.
     */
    public InstructionExecutionResult executeCompiled(
            JaliInstruction instruction
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Compiled instruction cannot be null."
        );

        if (instruction.getOperation() != JaliInstruction.Operation.SELECT) {
            throw new IllegalArgumentException(
                    "DirectSelectExecutor only accepts SELECT instructions."
            );
        }

        InstructionExecutionResult result = executionEngine.execute(
                instruction
        );

        if (result == null) {
            throw new IllegalStateException(
                    "SELECT execution returned a null result."
            );
        }

        if (!result.isSuccessful()) {
            throw new IllegalStateException(
                    result.getMessage() == null || result.getMessage().isBlank()
                            ? "SELECT execution failed."
                            : result.getMessage()
            );
        }

        return result;
    }

    /**
     * Compiles and executes a SELECT statement. Non-SELECT statements are
     * rejected so they cannot accidentally bypass durable submission.
     */
    public InstructionExecutionResult executeInDatabase(
            String sql,
            String databaseName,
            String... parameters
    ) throws Exception {

        InstructionExecutionResult result = executeIfSelect(
                sql,
                databaseName,
                parameters
        );

        if (result == null) {
            throw new IllegalArgumentException(
                    "DirectSelectExecutor only accepts SELECT statements."
            );
        }

        return result;
    }
}