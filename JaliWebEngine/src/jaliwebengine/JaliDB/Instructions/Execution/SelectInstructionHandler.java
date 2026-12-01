package jaliwebengine.JaliDB.Instructions.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Execution.SelectQueryExecutor;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Execution.SelectJoinQueryExecutor;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectMetadataReader;

public final class SelectInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private final JaliDBMainEngine databaseEngine;

    private final SelectMetadataReader metadataReader;
    private final SelectQueryExecutor queryExecutor;
    private final SelectJoinQueryExecutor joinQueryExecutor;

    public SelectInstructionHandler(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;

        this.metadataReader = new SelectMetadataReader();

        this.queryExecutor =
                new SelectQueryExecutor(databaseEngine);

        this.joinQueryExecutor =
                new SelectJoinQueryExecutor(databaseEngine);
    }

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

            String databaseName =
                    instruction.getDatabaseName();

            String tableName =
                    instruction.getTableName();

            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalArgumentException(
                        "Database name is required for SELECT."
                );
            }

            if (tableName == null || tableName.isBlank()) {
                throw new IllegalArgumentException(
                        "Table name is required for SELECT."
                );
            }

            DataBaseTemplates database =
                    databaseEngine.getDatabase(databaseName);

            if (database == null) {
                throw new IllegalArgumentException(
                        "Database does not exist: " + databaseName
                );
            }

            if (database.getTable(tableName) == null) {
                throw new IllegalArgumentException(
                        "Table does not exist: " + tableName
                );
            }

            if (metadataReader.hasJoinMetadata(instruction)) {

                return joinQueryExecutor.execute(
                        database,
                        instruction
                );
            }

            return queryExecutor.execute(
                    database,
                    instruction
            );

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "SELECT operation failed: "
                            + exception.getMessage()
            );
        }
    }

    public void registerWith(
            InstructionExecutionEngine executionEngine
    ) {

        if (executionEngine == null) {
            throw new IllegalArgumentException(
                    "Execution engine cannot be null."
            );
        }

        executionEngine.registerHandler(
                JaliInstruction.Operation.SELECT,
                this
        );
    }
}