package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.Execution.CreateTableInstructionHandler;
import jaliwebengine.JaliDB.Instructions.Execution.DropTableInstructionHandler;
import jaliwebengine.JaliDB.Instructions.Execution.InsertInstructionHandler;
import jaliwebengine.JaliDB.Instructions.Execution.UpdateInstructionHandler;
import jaliwebengine.JaliDB.Instructions.Execution.SelectInstructionHandler;
import jaliwebengine.JaliDB.Instructions.Execution.DeleteInstructionHandler;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;

public final class TableInstructionHandler {

    private final JaliDBMainEngine databaseEngine;

    private final CreateTableInstructionHandler createHandler;
    private final DropTableInstructionHandler dropHandler;
    private final InsertInstructionHandler insertHandler;
    private final UpdateInstructionHandler updateHandler;
    private final SelectInstructionHandler selectHandler;
    private final DeleteInstructionHandler deleteHandler;

    public TableInstructionHandler(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;

        this.createHandler =
                new CreateTableInstructionHandler(databaseEngine);

        this.dropHandler =
                new DropTableInstructionHandler(databaseEngine);

        this.insertHandler =
                new InsertInstructionHandler(databaseEngine);

        this.updateHandler =
                new UpdateInstructionHandler(databaseEngine);

        this.selectHandler =
                new SelectInstructionHandler(databaseEngine);

        this.deleteHandler =
                new DeleteInstructionHandler(databaseEngine);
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

        createHandler.registerWith(executionEngine);
        dropHandler.registerWith(executionEngine);
        insertHandler.registerWith(executionEngine);
        updateHandler.registerWith(executionEngine);
        selectHandler.registerWith(executionEngine);
        deleteHandler.registerWith(executionEngine);
    }
    
    // ---------------------------------------------------------
    // DIRECT EXECUTION (BACKWARD COMPATIBILITY)
    // ---------------------------------------------------------

    public InstructionExecutionResult execute(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            return InstructionExecutionResult.failure(
                    "Instruction cannot be null."
            );
        }

        try {

            switch (instruction.getOperation()) {

                case CREATE_TABLE:
                    return createHandler.execute(instruction);

                case DROP_TABLE:
                    return dropHandler.execute(instruction);

                case INSERT:
                    return insertHandler.execute(instruction);

                case UPDATE:
                    return updateHandler.execute(instruction);

                case SELECT:
                    return selectHandler.execute(instruction);

                case DELETE:
                    return deleteHandler.execute(instruction);

                default:
                    return InstructionExecutionResult.failure(
                            "Unsupported table operation: "
                                    + instruction.getOperation()
                    );
            }

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "Table instruction execution failed: "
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