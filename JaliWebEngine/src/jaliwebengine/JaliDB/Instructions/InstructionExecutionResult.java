package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Represents the result of executing a JaliDB instruction.
 */
public final class InstructionExecutionResult {

    private final boolean successful;
    private final String message;
    private final List<DatabaseRecord> rows;
    private final long affectedRows;

    private InstructionExecutionResult(
            boolean successful,
            String message,
            List<DatabaseRecord> rows,
            long affectedRows) {

        if (affectedRows < 0) {
            throw new IllegalArgumentException(
                    "Affected row count cannot be negative."
            );
        }

        this.successful = successful;
        this.message = message == null ? "" : message;

        this.rows = Collections.unmodifiableList(
                new ArrayList<>(
                        rows == null
                                ? Collections.emptyList()
                                : rows
                )
        );

        this.affectedRows = affectedRows;
    }

    /**
     * Creates a successful execution result without returned rows.
     */
    public static InstructionExecutionResult success(String message) {

        return new InstructionExecutionResult(
                true,
                message,
                Collections.emptyList(),
                0
        );
    }

    /**
     * Creates a successful execution result with returned rows.
     */
    public static InstructionExecutionResult success(
            String message,
            List<DatabaseRecord> rows) {

        return new InstructionExecutionResult(
                true,
                message,
                rows,
                0
        );
    }

    /**
     * Creates a successful execution result with an affected row count.
     */
    public static InstructionExecutionResult success(
            String message,
            long affectedRows) {

        return new InstructionExecutionResult(
                true,
                message,
                Collections.emptyList(),
                affectedRows
        );
    }

    /**
     * Creates a successful execution result containing rows
     * and an affected row count.
     */
    public static InstructionExecutionResult success(
            String message,
            List<DatabaseRecord> rows,
            long affectedRows) {

        return new InstructionExecutionResult(
                true,
                message,
                rows,
                affectedRows
        );
    }

    /**
     * Creates a failed execution result.
     */
    public static InstructionExecutionResult failure(String message) {

        return new InstructionExecutionResult(
                false,
                message,
                Collections.emptyList(),
                0
        );
    }

    public boolean isSuccessful() {
        return successful;
    }

    public boolean hasFailed() {
        return !successful;
    }

    public String getMessage() {
        return message;
    }

    public List<DatabaseRecord> getRows() {
        return rows;
    }

    public long getAffectedRows() {
        return affectedRows;
    }

    public int getReturnedRowCount() {
        return rows.size();
    }

    public boolean hasRows() {
        return !rows.isEmpty();
    }

    @Override
    public String toString() {

        return "InstructionExecutionResult{" +
                "successful=" + successful +
                ", message='" + message + '\'' +
                ", returnedRows=" + rows.size() +
                ", affectedRows=" + affectedRows +
                '}';
    }
}