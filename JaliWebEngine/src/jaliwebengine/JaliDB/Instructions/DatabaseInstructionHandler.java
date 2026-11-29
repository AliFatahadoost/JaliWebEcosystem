package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.JaliDBMainEngine;

import java.util.Objects;

/**
 * Executes database-level instructions.
 *
 * Supported operations:
 * CREATE_DATABASE
 * DROP_DATABASE
 */
public final class DatabaseInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private final JaliDBMainEngine databaseEngine;


    public DatabaseInstructionHandler(
            JaliDBMainEngine databaseEngine
    ) {

        this.databaseEngine = Objects.requireNonNull(
                databaseEngine,
                "Database engine cannot be null."
        );
    }


    /**
     * Registers this handler for database-level operations.
     *
     * Registration is performed under the execution engine's
     * monitor so another registration cannot interleave between
     * the duplicate checks and the two registrations.
     */
    public void registerWith(
            InstructionExecutionEngine executionEngine
    ) {

        Objects.requireNonNull(
                executionEngine,
                "Execution engine cannot be null."
        );

        synchronized (executionEngine) {

            if (executionEngine.hasHandler(
                    JaliInstruction.Operation.CREATE_DATABASE)) {

                throw new IllegalStateException(
                        "A CREATE_DATABASE handler is already registered."
                );
            }

            if (executionEngine.hasHandler(
                    JaliInstruction.Operation.DROP_DATABASE)) {

                throw new IllegalStateException(
                        "A DROP_DATABASE handler is already registered."
                );
            }

            executionEngine.registerHandler(
                    JaliInstruction.Operation.CREATE_DATABASE,
                    this
            );

            executionEngine.registerHandler(
                    JaliInstruction.Operation.DROP_DATABASE,
                    this
            );
        }
    }


    /**
     * Executes a database-level instruction.
     */
    @Override
    public InstructionExecutionResult execute(
            JaliInstruction instruction
    ) {

        if (instruction == null) {

            return InstructionExecutionResult.failure(
                    "Instruction cannot be null."
            );
        }

        JaliInstruction.Operation operation =
                instruction.getOperation();

        if (operation == null) {

            return InstructionExecutionResult.failure(
                    "Instruction operation cannot be null."
            );
        }

        /*
         * Reject unsupported operations before accessing
         * database metadata or performing any operation.
         */
        if (operation != JaliInstruction.Operation.CREATE_DATABASE
                && operation != JaliInstruction.Operation.DROP_DATABASE) {

            return InstructionExecutionResult.failure(
                    "Unsupported operation for DatabaseInstructionHandler: "
                            + operation
            );
        }

        String databaseName = instruction.getDatabaseName();

        if (databaseName == null || databaseName.isBlank()) {

            return InstructionExecutionResult.failure(
                    "Database name cannot be empty."
            );
        }

        try {

            switch (operation) {

                case CREATE_DATABASE:

                    databaseEngine.createDatabase(databaseName);

                    return InstructionExecutionResult.success(
                            "Database created successfully: " + databaseName,
                            0
                    );

                case DROP_DATABASE:

                    databaseEngine.dropDatabase(databaseName);

                    return InstructionExecutionResult.success(
                            "Database dropped successfully: " + databaseName,
                            0
                    );

                default:

                    /*
                     * Defensive fallback.
                     * The supported-operation check above should
                     * make this branch unreachable.
                     */
                    return InstructionExecutionResult.failure(
                            "Unsupported database operation: " + operation
                    );
            }

        } catch (Exception exception) {

            String message = exception.getMessage();

            if (message == null || message.isBlank()) {
                message = "No additional error information available.";
            }

            return InstructionExecutionResult.failure(
                    "Database operation failed ("
                            + exception.getClass().getSimpleName()
                            + "): " + message
            );
        }
    }


    /**
     * Returns the database engine used by this handler.
     */
    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}