package jaliwebengine.JaliDB.Instructions.Execution.Select.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectWhereEvaluator;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectColumnResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectOrderByResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectMetadataReader;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectRecordReader;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectResultProjector;

import java.math.BigDecimal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SelectQueryExecutor {

    private final JaliDBMainEngine databaseEngine;

    private final SelectMetadataReader metadataReader;
    private final SelectRecordReader recordReader;
    private final SelectColumnResolver columnResolver;
    private final SelectOrderByResolver orderByResolver;
    private final SelectWhereEvaluator whereEvaluator;
    private final SelectResultProjector resultProjector;

    public SelectQueryExecutor(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;

        this.metadataReader = new SelectMetadataReader();
        this.recordReader = new SelectRecordReader(databaseEngine);
        this.columnResolver = new SelectColumnResolver();
        this.orderByResolver = new SelectOrderByResolver();
        this.whereEvaluator = new SelectWhereEvaluator();
        this.resultProjector = new SelectResultProjector();
    }

    /**
     * Executes a standard SELECT query.
     *
     * JOIN queries are handled by a separate executor.
     */
    public InstructionExecutionResult execute(
            DataBaseTemplates database,
            JaliInstruction instruction
    ) throws Exception {

        if (database == null) {
            throw new IllegalArgumentException(
                    "Database cannot be null."
            );
        }

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        String tableName = instruction.getTableName();

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name is required for SELECT."
            );
        }

        /*
         * Read table schema.
         */
        List<ColumnTemplates> tableColumns =
                database.getTable(tableName).getColumns();

        /*
         * Resolve output columns.
         */
        List<String> selectedColumns =
                columnResolver.resolveSelectedColumns(
                        instruction,
                        tableColumns
                );

        /*
         * Build a case-insensitive schema lookup.
         */
        Map<String, String> actualColumnNames =
                new LinkedHashMap<>();

        for (ColumnTemplates column : tableColumns) {

            String columnName = column.getColumnName();

            actualColumnNames.put(
                    columnName.toLowerCase(Locale.ROOT),
                    columnName
            );
        }

        /*
         * Read WHERE metadata.
         */
        boolean hasWhere = metadataReader.hasWhere(instruction);

        SqlExpressionParser.Expression whereExpression = null;

        List<String> whereParameters =
                new ArrayList<>(
                        instruction.getParameters()
                );

        if (hasWhere) {

            String whereCondition =
                    instruction.getArgument("whereCondition");

            whereExpression =
                    whereEvaluator.parse(whereCondition);
        }

        /*
         * Resolve ORDER BY.
         */
        Map<String, Boolean> orderByColumns =
                orderByResolver.resolve(
                        instruction,
                        actualColumnNames
                );

        /*
         * Take a consistent snapshot of the table records.
         */
        List<DatabaseRecord> records =
                recordReader.snapshotTableRecords(
                        database,
                        tableName
                );

        /*
         * Filter records.
         */
        List<DatabaseRecord> matchingRecords =
                new ArrayList<>();

        for (DatabaseRecord record : records) {

            if (record == null) {
                continue;
            }

            Map<String, String> values =
                    record.getValues();

            /*
             * Ignore soft-deleted records.
             */
            if (isDeletedRecord(values)) {
                continue;
            }

            /*
             * Evaluate WHERE.
             */
            if (hasWhere) {

                boolean matches = whereEvaluator.evaluate(
                        whereExpression,
                        values,
                        whereParameters
                );

                if (!matches) {
                    continue;
                }
            }

            matchingRecords.add(record);
        }

        /*
         * Apply ORDER BY before projection.
         *
         * This allows ORDER BY to reference columns that
         * are not included in the SELECT projection.
         */
        if (!orderByColumns.isEmpty()) {

            matchingRecords.sort(
                    (left, right) -> {

                        for (Map.Entry<String, Boolean> order
                                : orderByColumns.entrySet()) {

                            String columnName = order.getKey();

                            boolean ascending = order.getValue();

                            int comparison = compareOrderValues(
                                    left.getValue(columnName),
                                    right.getValue(columnName)
                            );

                            if (comparison != 0) {

                                return ascending
                                        ? comparison
                                        : -comparison;
                            }
                        }

                        return 0;
                    }
            );
        }

        /*
         * Project the final result.
         */
        List<DatabaseRecord> resultRows =
                resultProjector.project(
                        matchingRecords,
                        selectedColumns
                );

        return InstructionExecutionResult.success(
                "SELECT completed successfully on table '"
                        + tableName
                        + "'. Returned rows: "
                        + resultRows.size(),
                resultRows,
                0
        );
    }

    /**
     * Checks the soft-delete system column.
     */
    private boolean isDeletedRecord(
            Map<String, String> values
    ) {

        String deleted =
                values.get("system_made_is_deleted");

        if (deleted == null) {
            return false;
        }

        String normalized = deleted.strip();

        return normalized.equals("1")
                || normalized.equalsIgnoreCase("true");
    }

    /**
     * Compares stored values for ORDER BY.
     *
     * Numeric values use BigDecimal.
     * Other values use case-insensitive comparison.
     * NULL values sort first in ascending order.
     */
    private int compareOrderValues(
            String left,
            String right
    ) {

        if (left == null && right == null) {
            return 0;
        }

        if (left == null) {
            return -1;
        }

        if (right == null) {
            return 1;
        }

        String normalizedLeft = normalizeSqlStringValue(left);
        String normalizedRight = normalizeSqlStringValue(right);

        try {

            BigDecimal leftNumber =
                    new BigDecimal(normalizedLeft.strip());

            BigDecimal rightNumber =
                    new BigDecimal(normalizedRight.strip());

            return leftNumber.compareTo(rightNumber);

        } catch (NumberFormatException ignored) {

            return normalizedLeft.compareToIgnoreCase(
                    normalizedRight
            );
        }
    }

    private String normalizeSqlStringValue(String value) {

        if (value == null) {
            return null;
        }

        String normalized = value.strip();

        if (normalized.length() >= 2
                && normalized.charAt(0) == '`'
                && normalized.charAt(normalized.length() - 1) == '`') {

            return normalized.substring(
                    1,
                    normalized.length() - 1
            ).replace("``", "`");
        }

        return value;
    }
}