package jaliwebengine.JaliDB.Transactions;

/**
 * Carries the stable instruction ID through the execution
 * thread so storage operations can associate mutations
 * with the instruction that caused them.
 *
 * The context is thread-local because different workers
 * execute instructions concurrently.
 */
public final class MutationContext {

    private static final ThreadLocal<String> CURRENT_INSTRUCTION_ID =
            new ThreadLocal<>();

    private MutationContext() {
        // Utility class.
    }

    /**
     * Begins a mutation context for an instruction.
     *
     * Nested contexts are supported. Closing the returned
     * scope restores the previous context.
     */
    public static Scope begin(String instructionId) {

        if (instructionId == null || instructionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Instruction ID cannot be blank."
            );
        }

        if (instructionId.length() > 128) {
            throw new IllegalArgumentException(
                    "Instruction ID exceeds maximum length."
            );
        }

        String previousInstructionId =
                CURRENT_INSTRUCTION_ID.get();

        CURRENT_INSTRUCTION_ID.set(instructionId);

        return new Scope(previousInstructionId);
    }

    /**
     * Returns the instruction ID associated with the
     * current thread, or null if no context is active.
     */
    public static String getInstructionId() {
        return CURRENT_INSTRUCTION_ID.get();
    }

    /**
     * Indicates whether a mutation context is active.
     */
    public static boolean isActive() {
        return CURRENT_INSTRUCTION_ID.get() != null;
    }

    /**
     * Restores the previous context when closed.
     */
    public static final class Scope implements AutoCloseable {

        private final String previousInstructionId;

        private boolean closed;

        private Scope(String previousInstructionId) {
            this.previousInstructionId = previousInstructionId;
            this.closed = false;
        }

        @Override
        public void close() {

            if (closed) {
                return;
            }

            closed = true;

            if (previousInstructionId == null) {
                CURRENT_INSTRUCTION_ID.remove();
            } else {
                CURRENT_INSTRUCTION_ID.set(previousInstructionId);
            }
        }
    }
}