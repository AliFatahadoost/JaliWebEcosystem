package jaliwebengine.JaliDB.Instructions.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Storage.TableRuntimeRegistry;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;

public final class InsertInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private static final Pattern PARAMETER_VALUE_PATTERN =
            Pattern.compile("^enc\\(#([0-9]+)\\)$");

    private final JaliDBMainEngine databaseEngine;

    public InsertInstructionHandler(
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
                JaliInstruction.Operation.INSERT,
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

            return insertRecord(database, instruction);

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "Table operation failed: "
                            + exception.getMessage()
            );
        }
    }

    // ---------------------------------------------------------
    // INSERT
    // ---------------------------------------------------------

    private InstructionExecutionResult insertRecord(
            DataBaseTemplates database,
            JaliInstruction instruction
    ) throws Exception {

        String tableName = instruction.getTableName();

        int columnCount = getInsertCount(
                instruction,
                "columnCount"
        );

        if (columnCount <= 0) {
            throw new IllegalArgumentException(
                    "INSERT requires at least one column."
            );
        }

        // -----------------------------------------------------
        // DETERMINE ROW COUNT
        // -----------------------------------------------------

        String rowCountMetadata =
                instruction.getArgument("valueRowCount");

        boolean hasBatchMetadata =
                rowCountMetadata != null;

        int rowCount;

        if (hasBatchMetadata) {

            rowCount = getInsertCount(
                    instruction,
                    "valueRowCount"
            );

        } else {

            // Backward compatibility with older instructions.
            rowCount = 1;
        }

        if (rowCount <= 0) {
            throw new IllegalArgumentException(
                    "INSERT requires at least one VALUES row."
            );
        }

        // -----------------------------------------------------
        // TABLE SCHEMA
        // -----------------------------------------------------

        List<ColumnTemplates> tableColumns =
                database.getTable(tableName).getColumns();

        Map<String, String> actualColumnNames =
                new HashMap<>();

        for (ColumnTemplates column : tableColumns) {

            String columnName = column.getColumnName();

            actualColumnNames.put(
                    columnName.toLowerCase(Locale.ROOT),
                    columnName
            );
        }

        List<String> parameters =
                instruction.getParameters();

        List<Map<String, String>> records =
                new ArrayList<>(rowCount);

        // -----------------------------------------------------
        // PREPARE EVERY ROW
        // -----------------------------------------------------

        for (int rowIndex = 0;
             rowIndex < rowCount;
             rowIndex++) {

            String rowPrefix =
                    "valueRow." + rowIndex;

            int valueCount;

            if (hasBatchMetadata) {

                valueCount = getInsertCount(
                        instruction,
                        rowPrefix + ".valueCount"
                );

            } else {

                valueCount = getInsertCount(
                        instruction,
                        "valueCount"
                );
            }

            if (columnCount != valueCount) {
                throw new IllegalArgumentException(
                        "INSERT column count does not match value count "
                                + "in row "
                                + (rowIndex + 1)
                                + ". Expected "
                                + columnCount
                                + " but received "
                                + valueCount
                                + "."
                );
            }

            Map<String, String> recordValues =
                    new LinkedHashMap<>();

            // Initialize all schema columns.
            for (ColumnTemplates column : tableColumns) {

                recordValues.put(
                        column.getColumnName(),
                        null
                );
            }

            // Initialize system columns.
            recordValues.put(
                    "system_made_row_id",
                    "0"
            );

            recordValues.put(
                    "system_made_is_deleted",
                    "0"
            );

            recordValues.put(
                    "system_made_row_threadLock_id",
                    "0"
            );

            Set<String> assignedColumns =
                    new HashSet<>();

            // -------------------------------------------------
            // RESOLVE VALUES
            // -------------------------------------------------

            for (int valueIndex = 0;
                 valueIndex < columnCount;
                 valueIndex++) {

                String requestedColumn =
                        instruction.getArgument(
                                "column." + valueIndex
                        );

                String valueArgument =
                        hasBatchMetadata
                                ? rowPrefix + ".value." + valueIndex
                                : "value." + valueIndex;

                String encodedValue =
                        instruction.getArgument(valueArgument);

                if (requestedColumn == null
                        || requestedColumn.isBlank()) {

                    throw new IllegalArgumentException(
                            "Missing INSERT column at position "
                                    + valueIndex
                    );
                }

                if (encodedValue == null) {
                    throw new IllegalArgumentException(
                            "Missing INSERT value in row "
                                    + (rowIndex + 1)
                                    + ", column "
                                    + (valueIndex + 1)
                    );
                }

                String actualColumn =
                        actualColumnNames.get(
                                requestedColumn.toLowerCase(Locale.ROOT)
                        );

                if (actualColumn == null) {
                    throw new IllegalArgumentException(
                            "Unknown INSERT column: "
                                    + requestedColumn
                    );
                }

                if (actualColumn.startsWith("system_made_")) {
                    throw new IllegalArgumentException(
                            "System columns cannot be explicitly inserted: "
                                    + requestedColumn
                    );
                }

                if (!assignedColumns.add(
                        actualColumn.toLowerCase(Locale.ROOT)
                )) {

                    throw new IllegalArgumentException(
                            "Duplicate INSERT column: "
                                    + requestedColumn
                    );
                }

                String resolvedValue = resolveInsertValue(
                        encodedValue,
                        parameters
                );

                recordValues.put(
                        actualColumn,
                        resolvedValue
                );
            }

            records.add(recordValues);
        }

        // -----------------------------------------------------
        // EXECUTE ONE BATCH AGAINST THE TABLE RUNTIME
        // -----------------------------------------------------

        List<Long> insertedIds =
                databaseEngine.getTableRuntimeRegistry().execute(
                        database,
                        tableName,
                        manager -> manager.insertBatch(records)
                );

        if (insertedIds == null
                || insertedIds.size() != records.size()) {

            throw new IllegalStateException(
                    "INSERT batch returned an unexpected number of record IDs."
            );
        }

        return InstructionExecutionResult.success(
                records.size()
                        + " record(s) inserted successfully into table '"
                        + tableName
                        + "'. First record ID: "
                        + insertedIds.get(0)
                        + ", last record ID: "
                        + insertedIds.get(insertedIds.size() - 1)
                        + ".",
                records.size()
        );
    }

    // ---------------------------------------------------------
    // INSERT METADATA VALIDATION
    // ---------------------------------------------------------

    private int getInsertCount(
            JaliInstruction instruction,
            String argumentName
    ) {

        String countText =
                instruction.getArgument(argumentName);

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Missing INSERT argument: " + argumentName
            );
        }

        try {

            int count = Integer.parseInt(countText);

            if (count < 0 || count > 10000) {
                throw new IllegalArgumentException(
                        "Invalid INSERT count: " + argumentName
                );
            }

            return count;

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid INSERT count: " + argumentName,
                    exception
            );
        }
    }

    // ---------------------------------------------------------
    // PARAMETER RESOLUTION
    // ---------------------------------------------------------

    private String resolveInsertValue(
            String encodedValue,
            List<String> parameters
    ) {

        String value = encodedValue.strip();

        Matcher matcher =
                PARAMETER_VALUE_PATTERN.matcher(value);

        if (matcher.matches()) {

            int parameterIndex;

            try {

                parameterIndex = Integer.parseInt(
                        matcher.group(1)
                );

            } catch (NumberFormatException exception) {

                throw new IllegalArgumentException(
                        "Invalid SQL parameter reference: " + value,
                        exception
                );
            }

            if (parameterIndex < 1
                    || parameterIndex > parameters.size()) {

                throw new IllegalArgumentException(
                        "SQL parameter reference is out of range: "
                                + value
                );
            }

            return parameters.get(parameterIndex - 1);
        }

        // SQL NULL is represented internally as Java null.
        if (value.equalsIgnoreCase("NULL")) {
            return null;
        }

        // Preserve numeric values and backtick-delimited strings.
        return value;
    }

    // ---------------------------------------------------------
    // ACCESSOR
    // ---------------------------------------------------------

    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}