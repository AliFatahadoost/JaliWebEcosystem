package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.Transactions.MutationContext;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Routes compiled JaliDB instructions to their corresponding
 * execution handlers.
 *
 * Establishes a mutation context while a handler executes,
 * allowing storage operations to identify their originating
 * instruction.
 *
 * This class is designed to be used by InstructionWorker.
 */
public class InstructionExecutionEngine
        implements InstructionWorker.InstructionExecutor {

    /**
     * Handles the actual execution of a particular instruction.
     */
    @FunctionalInterface
    public interface OperationHandler {

        InstructionExecutionResult execute(
                JaliInstruction instruction
        ) throws Exception;
    }

    private final Map<JaliInstruction.Operation, OperationHandler> handlers;

    public InstructionExecutionEngine() {

        this.handlers = new EnumMap<>(
                JaliInstruction.Operation.class
        );
    }

    /**
     * Registers a handler for an instruction operation.
     */
    public synchronized void registerHandler(
            JaliInstruction.Operation operation,
            OperationHandler handler) {

        Objects.requireNonNull(
                operation,
                "Operation cannot be null."
        );

        Objects.requireNonNull(
                handler,
                "Operation handler cannot be null."
        );

        handlers.put(operation, handler);
    }

    /**
     * Removes a registered operation handler.
     */
    public synchronized boolean unregisterHandler(
            JaliInstruction.Operation operation) {

        Objects.requireNonNull(
                operation,
                "Operation cannot be null."
        );

        return handlers.remove(operation) != null;
    }

    /**
     * Checks whether an operation has a registered handler.
     */
    public synchronized boolean hasHandler(
            JaliInstruction.Operation operation) {

        Objects.requireNonNull(
                operation,
                "Operation cannot be null."
        );

        return handlers.containsKey(operation);
    }

    /**
     * Executes an instruction by routing it to its registered handler.
     *
     * The instruction ID remains available to storage operations
     * for the complete duration of handler execution.
     */
    @Override
    public InstructionExecutionResult execute(
            JaliInstruction instruction
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Instruction cannot be null."
        );

        JaliInstruction.Operation operation =
                Objects.requireNonNull(
                        instruction.getOperation(),
                        "Instruction operation cannot be null."
                );

        OperationHandler handler;

        synchronized (this) {
            handler = handlers.get(operation);
        }

        if (handler == null) {
            throw new UnsupportedOperationException(
                    "No execution handler registered for operation: "
                            + operation
            );
        }

        /*
         * Establish the instruction context for this execution.
         *
         * try-with-resources guarantees that the previous context
         * is restored even if the handler throws an exception.
         */
        try (MutationContext.Scope ignored =
                     MutationContext.begin(
                             instruction.getInstructionId()
                     )) {

            InstructionExecutionResult result =
                    handler.execute(instruction);

            if (result == null) {
                throw new IllegalStateException(
                        "Execution handler returned a null result for operation: "
                                + operation
                );
            }

            return result;
        }
    }

    /**
     * Returns the number of registered handlers.
     */
    public synchronized int getHandlerCount() {

        return handlers.size();
    }

    /**
     * Removes all registered handlers.
     */
    public synchronized void clearHandlers() {

        handlers.clear();
    }
}