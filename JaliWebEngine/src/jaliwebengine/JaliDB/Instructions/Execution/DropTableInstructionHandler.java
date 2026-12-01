package jaliwebengine.JaliDB.Instructions.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;

public final class DropTableInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private final JaliDBMainEngine databaseEngine;

    public DropTableInstructionHandler(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;
    }

    // ---------------------------------------------------------
    // REGISTRATION
    // ---------------------------------------------------------

    public void registerWith(
            InstructionExecutionEngine executionEngine
    ) {

        if (executionEngine == null) {
            throw new IllegalArgumentException(
                    "Execution engine cannot be null."
            );
        }

        executionEngine.registerHandler(
                JaliInstruction.Operation.DROP_TABLE,
                this
        );
    }

    // ---------------------------------------------------------
    // EXECUTION
    // ---------------------------------------------------------

    @Override
    public InstructionExecutionResult execute(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            return InstructionExecutionResult.failure(
                    "Instruction cannot be null."
            );
        }

        try {

            String databaseName = instruction.getDatabaseName();
            String tableName = instruction.getTableName();

            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalArgumentException(
                        "Database name is required for table operations."
                );
            }

            if (tableName == null || tableName.isBlank()) {
                throw new IllegalArgumentException(
                        "Table name is required."
                );
            }

            DataBaseTemplates database =
                    databaseEngine.getDatabase(databaseName);

            /*
             * Close and remove the table's active runtime before
             * dropping its persistent table definition.
             *
             * This prevents stale runtime instances from surviving
             * a DROP TABLE operation.
             */
            databaseEngine.getTableRuntimeRegistry().dropTable(
                    database,
                    tableName
            );

            return InstructionExecutionResult.success(
                    "Table '" + tableName
                            + "' was dropped from database '"
                            + databaseName + "'.",
                    0
            );

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "Table operation failed: "
                            + exception.getMessage()
            );
        }
    }

    // ---------------------------------------------------------
    // ACCESSOR
    // ---------------------------------------------------------

    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}