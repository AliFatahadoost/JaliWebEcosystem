package jaliwebengine.JaliDB.Instructions.Execution.Select.Execution;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinDefinition;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.ResolvedColumn;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSide;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectWhereEvaluator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SelectJoinExecutor {

    private final SelectWhereEvaluator whereEvaluator;

    public SelectJoinExecutor() {
        this.whereEvaluator = new SelectWhereEvaluator();
    }

    /**
     * Executes an INNER JOIN between two record snapshots.
     *
     * This compatibility overload executes joins without
     * query parameters.
     */
    public List<Map<String, String>> executeInnerJoin(
            List<DatabaseRecord> baseRecords,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            String baseTable,
            String joinedTable,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        return executeInnerJoin(
                baseRecords,
                joinedRecords,
                definition,
                baseTable,
                joinedTable,
                baseSchema,
                joinedSchema,
                new ArrayList<>()
        );
    }

    /**
     * Executes an INNER JOIN using the complete ON expression.
     *
     * Simple equality JOINs use a hash index.
     * Complex ON expressions retain the expression evaluator.
     *
     * The supplied schemas map lowercase column names
     * to their actual schema names.
     */
    public List<Map<String, String>> executeInnerJoin(
            List<DatabaseRecord> baseRecords,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            String baseTable,
            String joinedTable,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema,
            List<String> parameters
    ) {

        validateArguments(
                baseRecords,
                joinedRecords,
                definition,
                baseTable,
                joinedTable,
                baseSchema,
                joinedSchema,
                parameters
        );

        if (definition.getJoinType()
                != SelectJoinResolver.JoinType.INNER) {

            throw new IllegalArgumentException(
                    "SelectJoinExecutor only handles INNER JOIN."
            );
        }

        ResolvedColumn leftColumn =
                definition.getLeftColumn();

        ResolvedColumn rightColumn =
                definition.getRightColumn();

        /*
         * Optimize simple equality JOINs when one column
         * belongs to the base table and the other belongs
         * to the joined table.
         *
         * Expression-based JOINs retain the nested-loop path.
         */
        if (!definition.hasOnExpression()
                && leftColumn != null
                && rightColumn != null
                && leftColumn.getSide() != rightColumn.getSide()) {

            ResolvedColumn baseColumn =
                    leftColumn.getSide() == TableSide.BASE
                            ? leftColumn
                            : rightColumn;

            ResolvedColumn joinedColumn =
                    leftColumn.getSide() == TableSide.JOINED
                            ? leftColumn
                            : rightColumn;

            return executeHashJoin(
                    baseRecords,
                    joinedRecords,
                    definition,
                    baseTable,
                    joinedTable,
                    baseSchema,
                    joinedSchema,
                    baseColumn,
                    joinedColumn
            );
        }

        /*
         * Prepare expression parameters once for the complete
         * JOIN rather than normalizing them for every row pair.
         */
        List<String> preparedParameters =
                definition.hasOnExpression()
                        ? whereEvaluator.prepareParameters(parameters)
                        : parameters;

        /*
         * Original nested-loop implementation.
         *
         * Retained for complex ON expressions and unsupported
         * column-side combinations.
         */
        List<Map<String, String>> results =
                new ArrayList<>(baseRecords.size());

        for (DatabaseRecord baseRecord : baseRecords) {

            if (isDeletedRecord(baseRecord)) {
                continue;
            }

            for (DatabaseRecord joinedRecord : joinedRecords) {

                if (isDeletedRecord(joinedRecord)) {
                    continue;
                }

                Map<String, String> combinedRecord =
                        combineRecords(
                                baseRecord,
                                joinedRecord,
                                baseTable,
                                joinedTable,
                                definition.getBaseAlias(),
                                definition.getJoinAlias(),
                                baseSchema,
                                joinedSchema
                        );

                boolean matches;

                if (definition.hasOnExpression()) {

                    matches = whereEvaluator.evaluatePrepared(
                            definition.getOnExpression(),
                            combinedRecord,
                            preparedParameters
                    );

                } else {

                    if (leftColumn == null || rightColumn == null) {

                        throw new IllegalArgumentException(
                                "JOIN requires either an ON expression "
                                        + "or two resolved columns."
                        );
                    }

                    String leftValue = getJoinValue(
                            leftColumn,
                            baseRecord,
                            joinedRecord
                    );

                    String rightValue = getJoinValue(
                            rightColumn,
                            baseRecord,
                            joinedRecord
                    );

                    matches = valuesMatch(
                            leftValue,
                            rightValue
                    );
                }

                if (!matches) {
                    continue;
                }

                results.add(combinedRecord);
            }
        }

        return results;
    }

    // ---------------------------------------------------------
    // HASH JOIN
    // ---------------------------------------------------------

    private List<Map<String, String>> executeHashJoin(
            List<DatabaseRecord> baseRecords,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            String baseTable,
            String joinedTable,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema,
            ResolvedColumn baseColumn,
            ResolvedColumn joinedColumn
    ) {

        /*
         * Build a hash index over the joined table.
         *
         * Each key maps to a list rather than a single record,
         * preserving duplicate JOIN values.
         */
        Map<String, List<DatabaseRecord>> joinedIndex =
                new HashMap<>(
                        calculateMapCapacity(joinedRecords.size())
                );

        for (DatabaseRecord joinedRecord : joinedRecords) {

            if (isDeletedRecord(joinedRecord)) {
                continue;
            }

            String joinValue =
                    getJoinValue(
                            joinedColumn,
                            null,
                            joinedRecord
                    );

            /*
             * SQL equality does not match NULL with NULL.
             */
            if (joinValue == null) {
                continue;
            }

            joinedIndex.computeIfAbsent(
                    joinValue,
                    ignored -> new ArrayList<>()
            ).add(joinedRecord);
        }

        /*
         * Probe the hash index for every base record.
         *
         * Iterating base records first and preserving each
         * index list's insertion order maintains the original
         * nested-loop result ordering.
         */
        List<Map<String, String>> results =
                new ArrayList<>(baseRecords.size());

        for (DatabaseRecord baseRecord : baseRecords) {

            if (isDeletedRecord(baseRecord)) {
                continue;
            }

            String baseValue =
                    getJoinValue(
                            baseColumn,
                            baseRecord,
                            null
                    );

            if (baseValue == null) {
                continue;
            }

            List<DatabaseRecord> matchingRecords =
                    joinedIndex.get(baseValue);

            if (matchingRecords == null) {
                continue;
            }

            for (DatabaseRecord joinedRecord : matchingRecords) {

                Map<String, String> combinedRecord =
                        combineRecords(
                                baseRecord,
                                joinedRecord,
                                baseTable,
                                joinedTable,
                                definition.getBaseAlias(),
                                definition.getJoinAlias(),
                                baseSchema,
                                joinedSchema
                        );

                results.add(combinedRecord);
            }
        }

        return results;
    }

    // ---------------------------------------------------------
    // VALIDATION
    // ---------------------------------------------------------

    private void validateArguments(
            List<DatabaseRecord> baseRecords,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            String baseTable,
            String joinedTable,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema,
            List<String> parameters
    ) {

        if (baseRecords == null || joinedRecords == null) {

            throw new IllegalArgumentException(
                    "JOIN record collections cannot be null."
            );
        }

        if (definition == null) {

            throw new IllegalArgumentException(
                    "JOIN definition cannot be null."
            );
        }

        if (baseTable == null || baseTable.isBlank()
                || joinedTable == null || joinedTable.isBlank()) {

            throw new IllegalArgumentException(
                    "JOIN table names cannot be empty."
            );
        }

        if (baseSchema == null || joinedSchema == null) {

            throw new IllegalArgumentException(
                    "JOIN schemas cannot be null."
            );
        }

        if (parameters == null) {

            throw new IllegalArgumentException(
                    "JOIN parameters cannot be null."
            );
        }

        if (!definition.hasOnExpression()
                && (definition.getLeftColumn() == null
                || definition.getRightColumn() == null)) {

            throw new IllegalArgumentException(
                    "JOIN requires a valid ON expression "
                            + "or two resolved columns."
            );
        }
    }

    // ---------------------------------------------------------
    // JOIN VALUE RESOLUTION
    // ---------------------------------------------------------

    private String getJoinValue(
            ResolvedColumn column,
            DatabaseRecord baseRecord,
            DatabaseRecord joinedRecord
    ) {

        if (column.getSide() == TableSide.BASE) {

            return baseRecord.getValue(
                    column.getColumnName()
            );
        }

        return joinedRecord.getValue(
                column.getColumnName()
        );
    }

    /**
     * SQL equality does not match NULL with NULL.
     */
    private boolean valuesMatch(
            String left,
            String right
    ) {

        if (left == null || right == null) {
            return false;
        }

        return left.equals(right);
    }

    // ---------------------------------------------------------
    // RECORD COMBINATION
    // ---------------------------------------------------------

    private Map<String, String> combineRecords(
            DatabaseRecord baseRecord,
            DatabaseRecord joinedRecord,
            String baseTable,
            String joinedTable,
            String baseAlias,
            String joinedAlias,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        Map<String, String> combined =
                new LinkedHashMap<>();

        /*
         * Read values directly from DatabaseRecord.
         * getValues() returns a copied map, which is unnecessary
         * when only individual column values are required.
         */
        /*
         * Add base-table qualified columns.
         */
        for (Map.Entry<String, String> column
                : baseSchema.entrySet()) {

            String actualName = column.getValue();

            String normalized =
                    actualName.toLowerCase(Locale.ROOT);

            String value =
                    baseRecord.getValue(actualName);

            combined.put(
                    baseTable.toLowerCase(Locale.ROOT)
                            + "." + normalized,
                    value
            );

            if (!baseAlias.equalsIgnoreCase(baseTable)) {

                combined.put(
                        baseAlias.toLowerCase(Locale.ROOT)
                                + "." + normalized,
                        value
                );
            }
        }

        /*
         * Add joined-table qualified columns.
         */
        for (Map.Entry<String, String> column
                : joinedSchema.entrySet()) {

            String actualName = column.getValue();

            String normalized =
                    actualName.toLowerCase(Locale.ROOT);

            String value =
                    joinedRecord.getValue(actualName);

            combined.put(
                    joinedTable.toLowerCase(Locale.ROOT)
                            + "." + normalized,
                    value
            );

            if (!joinedAlias.equalsIgnoreCase(joinedTable)) {

                combined.put(
                        joinedAlias.toLowerCase(Locale.ROOT)
                                + "." + normalized,
                        value
                );
            }
        }

        /*
         * Add unqualified base columns only when unambiguous.
         */
        for (Map.Entry<String, String> column
                : baseSchema.entrySet()) {

            String normalized = column.getKey();

            if (!joinedSchema.containsKey(normalized)) {

                combined.put(
                        normalized,
                        baseRecord.getValue(column.getValue())
                );
            }
        }

        /*
         * Add unqualified joined columns only when unambiguous.
         */
        for (Map.Entry<String, String> column
                : joinedSchema.entrySet()) {

            String normalized = column.getKey();

            if (!baseSchema.containsKey(normalized)) {

                combined.put(
                        normalized,
                        joinedRecord.getValue(column.getValue())
                );
            }
        }

        return combined;
    }

    // ---------------------------------------------------------
    // DELETED RECORD DETECTION
    // ---------------------------------------------------------

    private boolean isDeletedRecord(
            DatabaseRecord record
    ) {

        if (record == null) {
            return true;
        }

        String deletedColumn =
                "system_made_is_deleted";

        if (!record.containsColumn(deletedColumn)) {
            return false;
        }

        String deleted =
                record.getValue(deletedColumn);

        if (deleted == null) {
            return false;
        }

        String normalized = deleted.strip();

        return normalized.equals("1")
                || normalized.equalsIgnoreCase("true");
    }

    // ---------------------------------------------------------
    // CAPACITY HELPERS
    // ---------------------------------------------------------

    private int calculateMapCapacity(int expectedSize) {

        if (expectedSize < 3) {
            return expectedSize + 1;
        }

        if (expectedSize >= 1_000_000_000) {
            return Integer.MAX_VALUE;
        }

        return (int) (expectedSize / 0.75f) + 1;
    }
}