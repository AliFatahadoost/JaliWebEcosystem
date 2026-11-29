package jaliwebengine.JaliDB.Instructions;

import java.util.Objects;
import java.util.concurrent.TimeoutException;

/**
 * Provides synchronous query execution on top of the
 * asynchronous instruction submission and worker system.
 *
 * A query is submitted to the main instruction queue.
 * The caller then waits until the instruction either:
 *
 * - Completes successfully.
 * - Fails permanently.
 * - Exceeds the requested timeout.
 *
 * The optimizer and workers must already be running.
 */
public final class InstructionQueryExecutor {

    private static final long DEFAULT_TIMEOUT_MILLIS = 30_000;

    private final InstructionSubmissionManager submissionManager;
    private final long defaultTimeoutMillis;


    /**
     * Creates an executor using the default timeout.
     */
    public InstructionQueryExecutor(
            InstructionSubmissionManager submissionManager
    ) {

        this(
                submissionManager,
                DEFAULT_TIMEOUT_MILLIS
        );
    }


    /**
     * Creates an executor with a configurable default timeout.
     *
     * A timeout of zero means wait indefinitely.
     */
    public InstructionQueryExecutor(
            InstructionSubmissionManager submissionManager,
            long defaultTimeoutMillis
    ) {

        this.submissionManager = Objects.requireNonNull(
                submissionManager,
                "Instruction submission manager cannot be null."
        );

        if (defaultTimeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Default timeout cannot be negative."
            );
        }

        this.defaultTimeoutMillis = defaultTimeoutMillis;
    }


    // ---------------------------------------------------------
    // EXECUTION WITHOUT DATABASE CONTEXT
    // ---------------------------------------------------------

    /**
     * Executes a query synchronously using the default timeout.
     */
    public InstructionExecutionResult execute(
            String sql,
            String... parameters
    ) throws Exception {

        return execute(
                sql,
                defaultTimeoutMillis,
                parameters
        );
    }


    /**
     * Executes a query synchronously using an explicit timeout.
     *
     * A timeout of zero means wait indefinitely.
     *
     * @throws TimeoutException if execution does not finish
     *         before the timeout.
     * @throws IllegalStateException if execution permanently fails.
     */
    public InstructionExecutionResult execute(
            String sql,
            long timeoutMillis,
            String... parameters
    ) throws Exception {

        validateTimeout(timeoutMillis);

        Objects.requireNonNull(
                sql,
                "SQL cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        JaliInstruction instruction =
                submissionManager.submit(
                        sql,
                        parameters
                );

        return awaitResult(
                instruction,
                timeoutMillis
        );
    }


    // ---------------------------------------------------------
    // EXECUTION WITH DATABASE CONTEXT
    // ---------------------------------------------------------

    /**
     * Executes a query using the specified database and
     * the default timeout.
     */
    public InstructionExecutionResult executeInDatabase(
            String sql,
            String databaseName,
            String... parameters
    ) throws Exception {

        return executeInDatabase(
                sql,
                databaseName,
                defaultTimeoutMillis,
                parameters
        );
    }


    /**
     * Executes a query using the specified database and
     * an explicit timeout.
     *
     * A timeout of zero means wait indefinitely.
     */
    public InstructionExecutionResult executeInDatabase(
            String sql,
            String databaseName,
            long timeoutMillis,
            String... parameters
    ) throws Exception {

        validateTimeout(timeoutMillis);

        Objects.requireNonNull(
                sql,
                "SQL cannot be null."
        );

        Objects.requireNonNull(
                databaseName,
                "Database name cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        if (databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be empty."
            );
        }

        JaliInstruction instruction =
                submissionManager.submitInDatabase(
                        sql,
                        databaseName,
                        parameters
                );

        return awaitResult(
                instruction,
                timeoutMillis
        );
    }


    // ---------------------------------------------------------
    // COMPLETION AND RESULT HANDLING
    // ---------------------------------------------------------

    /**
     * Waits for an instruction to reach a terminal state
     * and returns its execution result.
     */
    private InstructionExecutionResult awaitResult(
            JaliInstruction instruction,
            long timeoutMillis
    ) throws Exception {

        Objects.requireNonNull(
                instruction,
                "Instruction cannot be null."
        );

        boolean completed = instruction.awaitCompletion(
                timeoutMillis
        );

        if (!completed) {

            throw new TimeoutException(
                    "Instruction "
                            + instruction.getInstructionId()
                            + " did not complete within "
                            + timeoutMillis
                            + " milliseconds."
            );
        }

        JaliInstruction.ExecutionStatus status =
                instruction.getStatus();

        if (status == JaliInstruction.ExecutionStatus.FAILED) {

            String failureMessage =
                    instruction.getFailureMessage();

            throw new IllegalStateException(
                    "Instruction "
                            + instruction.getInstructionId()
                            + " failed permanently: "
                            + (
                                    failureMessage == null
                                            ? "Unknown failure."
                                            : failureMessage
                            )
            );
        }

        if (status != JaliInstruction.ExecutionStatus.COMPLETED) {

            throw new IllegalStateException(
                    "Instruction reached a terminal state "
                            + "with unexpected status: "
                            + status
            );
        }

        InstructionExecutionResult result =
                instruction.getExecutionResult();

        if (result == null) {

            throw new IllegalStateException(
                    "Instruction "
                            + instruction.getInstructionId()
                            + " completed without an execution result."
            );
        }

        if (!result.isSuccessful()) {

            throw new IllegalStateException(
                    "Instruction "
                            + instruction.getInstructionId()
                            + " completed with an unsuccessful result: "
                            + result.getMessage()
            );
        }

        return result;
    }


    // ---------------------------------------------------------
    // VALIDATION
    // ---------------------------------------------------------

    private void validateTimeout(long timeoutMillis) {

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Timeout cannot be negative."
            );
        }
    }


    // ---------------------------------------------------------
    // ACCESSORS
    // ---------------------------------------------------------

    public InstructionSubmissionManager getSubmissionManager() {
        return submissionManager;
    }

    public long getDefaultTimeoutMillis() {
        return defaultTimeoutMillis;
    }
}