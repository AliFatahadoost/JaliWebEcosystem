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

import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexAccessPlanner;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexLookupExecutor.LookupResult;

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

    private final SelectIndexAccessPlanner indexAccessPlanner;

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

        this.indexAccessPlanner =
                new SelectIndexAccessPlanner(
                        recordReader
                );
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
        int schemaCapacity = Math.max(
                1,
                (int) (tableColumns.size() / 0.75f) + 1
        );

        Map<String, String> actualColumnNames =
                new LinkedHashMap<>(schemaCapacity);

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

            /*
             * Normalize parameters once per query.
             */
            whereParameters =
                    whereEvaluator.prepareParameters(
                            whereParameters
                    );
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
         * Retrieve candidate records.
         *
         * When a safe unique-index lookup is available,
         * only matching index candidates are loaded.
         *
         * When no usable index exists, the normal
         * full-table snapshot is used.
         */
        List<DatabaseRecord> records;

        if (hasWhere) {

            LookupResult indexResult =
                    indexAccessPlanner.execute(
                            database,
                            tableName,
                            database.getTable(tableName).getConstraints(),
                            whereExpression,
                            whereParameters
                    );

            if (indexResult != null) {

                records = indexResult.getRecords();

            } else {

                records =
                        recordReader.snapshotTableRecords(
                                database,
                                tableName
                        );
            }

        } else {

            records =
                    recordReader.snapshotTableRecords(
                            database,
                            tableName
                    );
        }

        /*
         * Pre-size the result collection.
         */
        List<DatabaseRecord> matchingRecords =
                new ArrayList<>(records.size());

        /*
         * Filter candidate records.
         *
         * Even when an index is used, the complete
         * WHERE expression is evaluated. Index lookup
         * only narrows the candidate set.
         */
        for (DatabaseRecord record : records) {

            if (record == null) {
                continue;
            }

            /*
             * Ignore soft-deleted records without creating
             * a copied values map.
             */
            if (isDeletedRecord(record)) {
                continue;
            }

            /*
             * Only obtain the values map when WHERE
             * evaluation actually requires it.
             */
            if (hasWhere) {

                Map<String, String> values =
                        record.getValues();

                boolean matches = whereEvaluator.evaluatePrepared(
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
         * Sort keys are calculated once per record,
         * rather than repeatedly inside the comparator.
         */
        if (!orderByColumns.isEmpty()) {

            matchingRecords = sortRecords(
                    matchingRecords,
                    orderByColumns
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
     * Sorts records using precomputed ORDER BY keys.
     */
    private List<DatabaseRecord> sortRecords(
            List<DatabaseRecord> records,
            Map<String, Boolean> orderByColumns
    ) {

        List<Map.Entry<String, Boolean>> orderings =
                new ArrayList<>(orderByColumns.entrySet());

        List<SortableRecord> sortableRecords =
                new ArrayList<>(records.size());

        /*
         * Calculate every sort key once per record.
         */
        for (DatabaseRecord record : records) {

            List<OrderValue> keys =
                    new ArrayList<>(orderings.size());

            for (Map.Entry<String, Boolean> ordering : orderings) {

                String value = record.getValue(
                        ordering.getKey()
                );

                keys.add(createOrderValue(value));
            }

            sortableRecords.add(
                    new SortableRecord(record, keys)
            );
        }

        /*
         * Sort using the cached keys.
         *
         * List.sort is stable, preserving the original
         * relative order of records with equal sort keys.
         */
        sortableRecords.sort(
                (left, right) -> {

                    for (int i = 0; i < orderings.size(); i++) {

                        boolean ascending =
                                orderings.get(i).getValue();

                        int comparison = compareOrderValues(
                                left.keys.get(i),
                                right.keys.get(i)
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

        /*
         * Restore the original DatabaseRecord list.
         */
        List<DatabaseRecord> sortedRecords =
                new ArrayList<>(sortableRecords.size());

        for (SortableRecord sortableRecord : sortableRecords) {
            sortedRecords.add(sortableRecord.record);
        }

        return sortedRecords;
    }

    /**
     * Converts a stored value into a reusable sort key.
     */
    private OrderValue createOrderValue(String value) {

        if (value == null) {
            return new OrderValue(null, null);
        }

        String normalized = normalizeSqlStringValue(value);

        BigDecimal numericValue = null;

        try {

            numericValue = new BigDecimal(
                    normalized.strip()
            );

        } catch (NumberFormatException ignored) {
            /*
             * Non-numeric values retain their normalized
             * string representation for comparison.
             */
        }

        return new OrderValue(
                normalized,
                numericValue
        );
    }

    /**
     * Compares two precomputed ORDER BY values.
     *
     * Numeric values use BigDecimal when both sides
     * are numeric.
     *
     * Otherwise, values use case-insensitive comparison.
     * NULL values sort first in ascending order.
     */
    private int compareOrderValues(
            OrderValue left,
            OrderValue right
    ) {

        if (left.value == null && right.value == null) {
            return 0;
        }

        if (left.value == null) {
            return -1;
        }

        if (right.value == null) {
            return 1;
        }

        if (left.numericValue != null
                && right.numericValue != null) {

            return left.numericValue.compareTo(
                    right.numericValue
            );
        }

        return left.value.compareToIgnoreCase(
                right.value
        );
    }

    /**
     * Checks the soft-delete system column directly
     * without copying the complete record values map.
     */
    private boolean isDeletedRecord(
            DatabaseRecord record
    ) {

        String columnName = "system_made_is_deleted";

        if (!record.containsColumn(columnName)) {
            return false;
        }

        String deleted = record.getValue(columnName);

        if (deleted == null) {
            return false;
        }

        String normalized = deleted.strip();

        return normalized.equals("1")
                || normalized.equalsIgnoreCase("true");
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

    /**
     * Holds a record and its precomputed ORDER BY keys.
     */
    private static final class SortableRecord {

        private final DatabaseRecord record;
        private final List<OrderValue> keys;

        private SortableRecord(
                DatabaseRecord record,
                List<OrderValue> keys
        ) {

            this.record = record;
            this.keys = keys;
        }
    }

    /**
     * Holds a normalized value and its optional numeric form.
     */
    private static final class OrderValue {

        private final String value;
        private final BigDecimal numericValue;

        private OrderValue(
                String value,
                BigDecimal numericValue
        ) {

            this.value = value;
            this.numericValue = numericValue;
        }
    }
}