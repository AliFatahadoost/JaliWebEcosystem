package jaliwebengine.JaliDB.Instructions.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.SqlExpressionEvaluator;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;
import jaliwebengine.JaliDB.Instructions.SqlWhereParser;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.TableRuntimeRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DeleteInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private final JaliDBMainEngine databaseEngine;

    public DeleteInstructionHandler(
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
                JaliInstruction.Operation.DELETE,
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

            String databaseName =
                    instruction.getDatabaseName();

            String tableName =
                    instruction.getTableName();

            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalArgumentException(
                        "Database name is required."
                );
            }

            if (tableName == null || tableName.isBlank()) {
                throw new IllegalArgumentException(
                        "Table name is required."
                );
            }

            DataBaseTemplates database =
                    databaseEngine.getDatabase(databaseName);

            return deleteRecords(
                    database,
                    instruction
            );

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "DELETE operation failed: "
                            + exception.getMessage()
            );
        }
    }

    // ---------------------------------------------------------
    // DELETE RECORDS
    // ---------------------------------------------------------

    private InstructionExecutionResult deleteRecords(
            DataBaseTemplates database,
            JaliInstruction instruction
    ) throws Exception {

        String tableName =
                instruction.getTableName();

        List<ColumnTemplates> tableColumns =
                database.getTable(tableName).getColumns();

        /*
         * Resolve actual schema column names.
         */
        Map<String, String> actualColumnNames =
                new LinkedHashMap<>();

        for (ColumnTemplates column : tableColumns) {

            String columnName =
                    column.getColumnName();

            actualColumnNames.put(
                    columnName.toLowerCase(Locale.ROOT),
                    columnName
            );
        }

        String deletedColumn =
                actualColumnNames.get(
                        "system_made_is_deleted"
                );

        if (deletedColumn == null) {
            throw new IllegalStateException(
                    "Table is missing the system deletion column."
            );
        }

        /*
         * Validate WHERE metadata.
         *
         * DELETE without WHERE is allowed.
         */
        String hasWhereText =
                instruction.getArgument("hasWhere");

        if (hasWhereText == null
                || (!hasWhereText.equalsIgnoreCase("true")
                && !hasWhereText.equalsIgnoreCase("false"))) {

            throw new IllegalArgumentException(
                    "Invalid DELETE WHERE metadata."
            );
        }

        boolean hasWhere =
                Boolean.parseBoolean(hasWhereText);

        SqlExpressionParser.Expression whereExpression = null;

        List<String> whereParameters =
                normalizeWhereParameters(
                        instruction.getParameters()
                );

        if (hasWhere) {

            String whereCondition =
                    instruction.getArgument("whereCondition");

            if (whereCondition == null
                    || whereCondition.isBlank()) {

                throw new IllegalArgumentException(
                        "DELETE WHERE condition is missing."
                );
            }

            whereExpression =
                    new SqlWhereParser().parseCondition(
                            whereCondition
                    );
        }

        final SqlExpressionParser.Expression finalWhereExpression =
                whereExpression;

        final boolean finalHasWhere =
                hasWhere;

        /*
         * Execute against the shared runtime.
         */
        return databaseEngine
                .getTableRuntimeRegistry()
                .execute(
                        database,
                        tableName,
                        manager -> executeDelete(
                                manager,
                                tableName,
                                deletedColumn,
                                finalHasWhere,
                                finalWhereExpression,
                                whereParameters
                        )
                );
    }

    // ---------------------------------------------------------
    // DELETE EXECUTION
    // ---------------------------------------------------------

    private InstructionExecutionResult executeDelete(
            TableManager manager,
            String tableName,
            String deletedColumn,
            boolean hasWhere,
            SqlExpressionParser.Expression whereExpression,
            List<String> whereParameters
    ) throws Exception {

        long recordCount =
                manager.getRecordCount();

        /*
         * Preserve original records so earlier deletions
         * can be rolled back if a later update fails.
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

                /*
                 * Never count or modify already-deleted records.
                 */
                if (isDeletedRecord(oldValues)) {
                    continue;
                }

                /*
                 * Evaluate WHERE against the original record.
                 */
                if (hasWhere) {

                    Map<String, String> evaluationValues =
                            normalizeWhereRecord(oldValues);

                    boolean matches =
                            evaluator.evaluate(
                                    whereExpression,
                                    evaluationValues,
                                    whereParameters
                            );

                    if (!matches) {
                        continue;
                    }
                }

                /*
                 * Preserve every existing column value.
                 * Only change the deletion marker.
                 */
                Map<String, String> newValues =
                        new LinkedHashMap<>(oldValues);

                newValues.put(
                        deletedColumn,
                        "1"
                );

                /*
                 * Save original state before attempting update.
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
             * Roll back attempted deletions in reverse order.
             */
            List<Long> attemptedRecordIds =
                    new ArrayList<>(
                            originalRecords.keySet()
                    );

            for (int i = attemptedRecordIds.size() - 1;
                    i >= 0;
                    i--) {

                long recordId =
                        attemptedRecordIds.get(i);

                try {

                    manager.update(
                            recordId,
                            originalRecords.get(recordId)
                    );

                } catch (Exception rollbackFailure) {

                    failure.addSuppressed(
                            rollbackFailure
                    );
                }
            }

            throw failure;
        }

        long affectedRows =
                originalRecords.size();

        return InstructionExecutionResult.success(
                "DELETE completed successfully on table '"
                        + tableName
                        + "'. Affected rows: "
                        + affectedRows,
                affectedRows
        );
    }

    // ---------------------------------------------------------
    // SOFT DELETE CHECK
    // ---------------------------------------------------------

    private boolean isDeletedRecord(
            Map<String, String> values
    ) {

        String deleted = null;

        for (Map.Entry<String, String> entry
                : values.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(
                    "system_made_is_deleted"
            )) {

                deleted = entry.getValue();
                break;
            }
        }

        if (deleted == null) {
            return false;
        }

        String normalized =
                deleted.strip();

        return normalized.equals("1")
                || normalized.equalsIgnoreCase("true");
    }

    // ---------------------------------------------------------
    // WHERE NORMALIZATION
    // ---------------------------------------------------------

    private Map<String, String> normalizeWhereRecord(
            Map<String, String> values
    ) {

        Map<String, String> normalized =
                new LinkedHashMap<>();

        for (Map.Entry<String, String> entry
                : values.entrySet()) {

            normalized.put(
                    entry.getKey(),
                    normalizeSqlStringValue(
                            entry.getValue()
                    )
            );
        }

        return normalized;
    }

    private List<String> normalizeWhereParameters(
            List<String> parameters
    ) {

        List<String> normalized =
                new ArrayList<>();

        for (String parameter : parameters) {

            normalized.add(
                    normalizeSqlStringValue(parameter)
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

        String normalized =
                value.strip();

        if (normalized.length() >= 2
                && normalized.charAt(0) == '`'
                && normalized.charAt(
                        normalized.length() - 1
                ) == '`') {

            return normalized
                    .substring(1, normalized.length() - 1)
                    .replace("``", "`");
        }

        return value;
    }
}