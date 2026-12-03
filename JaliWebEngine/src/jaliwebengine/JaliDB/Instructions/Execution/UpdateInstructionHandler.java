package jaliwebengine.JaliDB.Instructions.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;
import jaliwebengine.JaliDB.Instructions.SqlExpressionEvaluator;
import jaliwebengine.JaliDB.Instructions.SqlWhereParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UpdateInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private static final Pattern PARAMETER_VALUE_PATTERN =
            Pattern.compile("^enc\\(#([0-9]+)\\)$");

    private final JaliDBMainEngine databaseEngine;

    public UpdateInstructionHandler(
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
                JaliInstruction.Operation.UPDATE,
                this
        );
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

            String databaseName = instruction.getDatabaseName();
            String tableName = instruction.getTableName();

            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalArgumentException(
                        "Database name is required for UPDATE."
                );
            }

            if (tableName == null || tableName.isBlank()) {
                throw new IllegalArgumentException(
                        "Table name is required for UPDATE."
                );
            }

            DataBaseTemplates database =
                    databaseEngine.getDatabase(databaseName);

            return updateRecords(database, instruction);

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "UPDATE operation failed: "
                            + exception.getMessage()
            );
        }
    }

    // ---------------------------------------------------------
    // UPDATE EXECUTION
    // ---------------------------------------------------------

    private InstructionExecutionResult updateRecords(
            DataBaseTemplates database,
            JaliInstruction instruction
    ) throws Exception {

        String tableName = instruction.getTableName();

        int assignmentCount = getUpdateCount(instruction);

        if (assignmentCount <= 0) {
            throw new IllegalArgumentException(
                    "UPDATE requires at least one assignment."
            );
        }

        List<ColumnTemplates> tableColumns =
                database.getTable(tableName).getColumns();

        Map<String, String> actualColumnNames =
                new java.util.HashMap<>();

        for (ColumnTemplates column : tableColumns) {

            String columnName = column.getColumnName();

            actualColumnNames.put(
                    columnName.toLowerCase(Locale.ROOT),
                    columnName
            );
        }

        List<String> parameters = instruction.getParameters();

        Map<String, String> assignments =
                new LinkedHashMap<>();

        for (int i = 0; i < assignmentCount; i++) {

            String requestedColumn =
                    instruction.getArgument(
                            "assignment." + i + ".key"
                    );

            String encodedValue =
                    instruction.getArgument(
                            "assignment." + i + ".value"
                    );

            if (requestedColumn == null
                    || requestedColumn.isBlank()) {

                throw new IllegalArgumentException(
                        "Missing UPDATE column at position " + i
                );
            }

            if (encodedValue == null) {
                throw new IllegalArgumentException(
                        "Missing UPDATE value at position " + i
                );
            }

            String actualColumn = actualColumnNames.get(
                    requestedColumn.toLowerCase(Locale.ROOT)
            );

            if (actualColumn == null) {
                throw new IllegalArgumentException(
                        "Unknown UPDATE column: " + requestedColumn
                );
            }

            if (actualColumn.toLowerCase(Locale.ROOT)
                    .startsWith("system_made_")) {

                throw new IllegalArgumentException(
                        "System columns cannot be updated: "
                                + requestedColumn
                );
            }

            if (assignments.containsKey(actualColumn)) {
                throw new IllegalArgumentException(
                        "Duplicate UPDATE column: " + requestedColumn
                );
            }

            String resolvedValue = resolveInsertValue(
                    encodedValue,
                    parameters
            );

            assignments.put(
                    actualColumn,
                    resolvedValue
            );
        }

        String hasWhereText =
                instruction.getArgument("hasWhere");

        if (hasWhereText == null
                || (!hasWhereText.equalsIgnoreCase("true")
                && !hasWhereText.equalsIgnoreCase("false"))) {

            throw new IllegalArgumentException(
                    "Invalid UPDATE WHERE metadata."
            );
        }

        boolean hasWhere = Boolean.parseBoolean(hasWhereText);

        SqlExpressionParser.Expression whereExpression = null;

        List<String> whereParameters =
                normalizeWhereParameters(parameters);

        if (hasWhere) {

            String whereCondition =
                    instruction.getArgument("whereCondition");

            if (whereCondition == null || whereCondition.isBlank()) {
                throw new IllegalArgumentException(
                        "UPDATE WHERE condition is missing."
                );
            }

            whereExpression =
                    new SqlWhereParser().parseCondition(whereCondition);
        }

        final SqlExpressionParser.Expression finalWhereExpression =
                whereExpression;

        final boolean finalHasWhere = hasWhere;

        return databaseEngine.getTableRuntimeRegistry().execute(
                database,
                tableName,
                manager -> {

                    long recordCount = manager.getRecordCount();

                    /*
                     * Stores original values for successfully updated
                     * records so that earlier updates can be rolled
                     * back if a later update fails.
                     */
                    Map<Long, Map<String, String>> originalRecords =
                            new LinkedHashMap<>();

                    SqlExpressionEvaluator evaluator =
                            new SqlExpressionEvaluator();

                    try {

                        for (long recordId = 0;
                                recordId < recordCount;
                                recordId++) {

                            DatabaseRecord record =
                                    manager.getRecord(recordId);

                            if (record == null) {
                                continue;
                            }

                            Map<String, String> oldValues =
                                    record.getValues();

                            // Ignore soft-deleted records.
                            if (isDeletedRecord(oldValues)) {
                                continue;
                            }

                            /*
                             * Evaluate WHERE against the original
                             * record values.
                             */
                            if (finalHasWhere) {

                                Map<String, String> evaluationValues =
                                        normalizeWhereRecord(oldValues);

                                boolean matches = evaluator.evaluate(
                                        finalWhereExpression,
                                        evaluationValues,
                                        whereParameters
                                );

                                if (!matches) {
                                    continue;
                                }
                            }

                            /*
                             * TableManager.update expects a complete
                             * replacement record, not a partial map.
                             */
                            Map<String, String> newValues =
                                    new LinkedHashMap<>(oldValues);

                            /*
                             * Apply assignments using the exact column-name casing
                             * already present in the stored record.
                             *
                             * This prevents SCORE and score from becoming duplicate
                             * keys when ConstraintManager normalizes column names.
                             */
                            for (Map.Entry<String, String> assignment
                                    : assignments.entrySet()) {

                                String existingColumnName = null;

                                for (String storedColumnName : newValues.keySet()) {

                                    if (storedColumnName.equalsIgnoreCase(
                                            assignment.getKey()
                                    )) {
                                        existingColumnName = storedColumnName;
                                        break;
                                    }
                                }

                                if (existingColumnName == null) {
                                    throw new IllegalStateException(
                                            "UPDATE column is missing from the stored record: "
                                                    + assignment.getKey()
                                    );
                                }

                                newValues.put(
                                        existingColumnName,
                                        assignment.getValue()
                                );
                            }

                            /*
                             * Preserve the original record before
                             * attempting the update.
                             */
                            originalRecords.put(
                                    recordId,
                                    new LinkedHashMap<>(oldValues)
                            );

                            manager.update(
                                    recordId,
                                    newValues
                            );
                        }

                    } catch (Exception failure) {

                        /*
                         * Roll back attempted updates in reverse order.
                         */
                        List<Long> updatedRecordIds =
                                new ArrayList<>(originalRecords.keySet());

                        for (int i = updatedRecordIds.size() - 1;
                                i >= 0;
                                i--) {

                            long recordId = updatedRecordIds.get(i);

                            try {

                                manager.update(
                                        recordId,
                                        originalRecords.get(recordId)
                                );

                            } catch (Exception rollbackFailure) {

                                failure.addSuppressed(rollbackFailure);
                            }
                        }

                        throw failure;
                    }

                    long affectedRows = originalRecords.size();

                    return InstructionExecutionResult.success(
                            "UPDATE completed successfully on table '"
                                    + tableName
                                    + "'. Affected rows: "
                                    + affectedRows,
                            affectedRows
                    );
                }
        );
    }

    // ---------------------------------------------------------
    // UPDATE METADATA
    // ---------------------------------------------------------

    private int getUpdateCount(
            JaliInstruction instruction
    ) {

        String countText =
                instruction.getArgument("assignmentCount");

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Missing UPDATE assignment count."
            );
        }

        try {

            int count = Integer.parseInt(countText);

            if (count < 0 || count > 10000) {
                throw new IllegalArgumentException(
                        "Invalid UPDATE assignment count."
                );
            }

            return count;

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid UPDATE assignment count.",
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

        if (value.equalsIgnoreCase("NULL")) {
            return null;
        }

        return value;
    }

    // ---------------------------------------------------------
    // WHERE VALUE NORMALIZATION
    // ---------------------------------------------------------

    private List<String> normalizeWhereParameters(
            List<String> parameters
    ) {

        List<String> normalized = new ArrayList<>();

        for (String parameter : parameters) {

            normalized.add(
                    normalizeSqlStringValue(parameter)
            );
        }

        return normalized;
    }

    private Map<String, String> normalizeWhereRecord(
            Map<String, String> values
    ) {

        Map<String, String> normalized =
                new LinkedHashMap<>();

        for (Map.Entry<String, String> entry : values.entrySet()) {

            normalized.put(
                    entry.getKey(),
                    normalizeSqlStringValue(entry.getValue())
            );
        }

        return normalized;
    }

    private String normalizeSqlStringValue(
            String value
    ) {

        if (value == null) {
            return null;
        }

        String normalized = value.strip();

        if (normalized.length() >= 2
                && normalized.charAt(0) == '`'
                && normalized.charAt(normalized.length() - 1) == '`') {

            return normalized
                    .substring(1, normalized.length() - 1)
                    .replace("``", "`");
        }

        return value;
    }

    // ---------------------------------------------------------
    // SOFT DELETE CHECK
    // ---------------------------------------------------------

    private boolean isDeletedRecord(
            Map<String, String> values
    ) {

        String deleted = values.get("system_made_is_deleted");

        if (deleted == null) {
            return false;
        }

        String normalized = deleted.strip();

        return normalized.equals("1")
                || normalized.equalsIgnoreCase("true");
    }

    // ---------------------------------------------------------
    // ACCESSOR
    // ---------------------------------------------------------

    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}