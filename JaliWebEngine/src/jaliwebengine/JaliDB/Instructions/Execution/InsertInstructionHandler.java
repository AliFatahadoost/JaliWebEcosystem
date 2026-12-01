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

        int valueCount = getInsertCount(
                instruction,
                "valueCount"
        );

        if (columnCount <= 0) {
            throw new IllegalArgumentException(
                    "INSERT requires at least one column."
            );
        }

        if (columnCount != valueCount) {
            throw new IllegalArgumentException(
                    "INSERT column count does not match value count."
            );
        }

        List<ColumnTemplates> tableColumns =
                database.getTable(tableName).getColumns();

        Map<String, String> recordValues =
                new LinkedHashMap<>();

        Map<String, String> actualColumnNames =
                new HashMap<>();

        Set<String> assignedColumns =
                new HashSet<>();

        /*
         * Initialize every schema column.
         *
         * TableManager requires a complete record.
         */
        for (ColumnTemplates column : tableColumns) {

            String columnName = column.getColumnName();

            recordValues.put(columnName, null);

            actualColumnNames.put(
                    columnName.toLowerCase(Locale.ROOT),
                    columnName
            );
        }

        /*
         * Initialize the three system columns.
         */
        recordValues.put("system_made_row_id", "0");
        recordValues.put("system_made_is_deleted", "0");
        recordValues.put("system_made_row_threadLock_id", "0");

        List<String> parameters = instruction.getParameters();

        /*
         * Resolve each supplied column and value.
         */
        for (int i = 0; i < columnCount; i++) {

            String requestedColumn =
                    instruction.getArgument("column." + i);

            String encodedValue =
                    instruction.getArgument("value." + i);

            if (requestedColumn == null
                    || requestedColumn.isBlank()) {

                throw new IllegalArgumentException(
                        "Missing INSERT column at position " + i
                );
            }

            if (encodedValue == null) {
                throw new IllegalArgumentException(
                        "Missing INSERT value at position " + i
                );
            }

            String actualColumn = actualColumnNames.get(
                    requestedColumn.toLowerCase(Locale.ROOT)
            );

            if (actualColumn == null) {
                throw new IllegalArgumentException(
                        "Unknown INSERT column: " + requestedColumn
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
                        "Duplicate INSERT column: " + requestedColumn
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

        /*
         * Execute against the shared table runtime.
         */
        long recordId =
                databaseEngine.getTableRuntimeRegistry().execute(
                        database,
                        tableName,
                        manager -> manager.insert(recordValues)
                );

        return InstructionExecutionResult.success(
                "Record inserted successfully into table '"
                        + tableName
                        + "'. Record ID: "
                        + recordId,
                1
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