package jaliwebengine.JaliDB.Instructions.Execution.Select.Execution;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinDefinition;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinType;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.ResolvedColumn;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSchema;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSide;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectWhereEvaluator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SelectMultiJoinExecutor {

    private final SelectWhereEvaluator whereEvaluator;

    public SelectMultiJoinExecutor() {
        this.whereEvaluator = new SelectWhereEvaluator();
    }

    /**
     * Executes one JOIN stage against an accumulated result set.
     *
     * Simple equality JOINs use a hash-based lookup.
     * Complex ON expressions retain the nested-loop path.
     */
    public List<Map<String, String>> execute(
            List<Map<String, String>> existingRows,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            List<TableSchema> existingTables,
            TableSchema joinedTable,
            List<String> parameters
    ) {

        validateArguments(
                existingRows,
                joinedRecords,
                definition,
                existingTables,
                joinedTable,
                parameters
        );

        JoinType joinType = definition.getJoinType();

        /*
         * Use a hash JOIN for simple equality conditions.
         */
        if (!definition.hasOnExpression()) {

            ResolvedColumn left =
                    definition.getLeftColumn();

            ResolvedColumn right =
                    definition.getRightColumn();

            boolean leftIsJoined =
                    belongsToJoinedTable(left, joinedTable);

            boolean rightIsJoined =
                    belongsToJoinedTable(right, joinedTable);

            if (leftIsJoined != rightIsJoined) {

                ResolvedColumn joinedColumn =
                        leftIsJoined ? left : right;

                ResolvedColumn existingColumn =
                        leftIsJoined ? right : left;

                return executeHashJoin(
                        existingRows,
                        joinedRecords,
                        definition,
                        existingTables,
                        joinedTable,
                        parameters,
                        existingColumn,
                        joinedColumn
                );
            }
        }

        /*
         * Complex ON expressions and unsupported legacy
         * column metadata retain the nested-loop path.
         */
        return executeNestedLoopJoin(
                existingRows,
                joinedRecords,
                definition,
                existingTables,
                joinedTable,
                parameters
        );
    }

    // ---------------------------------------------------------
    // HASH JOIN
    // ---------------------------------------------------------

    private List<Map<String, String>> executeHashJoin(
            List<Map<String, String>> existingRows,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            List<TableSchema> existingTables,
            TableSchema joinedTable,
            List<String> parameters,
            ResolvedColumn existingColumn,
            ResolvedColumn joinedColumn
    ) {

        JoinType joinType = definition.getJoinType();

        /*
         * Index the new table by its JOIN column.
         *
         * Each key maps to every matching record index.
         * This preserves duplicate JOIN values.
         */
        Map<String, List<Integer>> joinedIndex =
                new HashMap<>(calculateMapCapacity(joinedRecords.size()));

        for (int joinedIndexPosition = 0;
                joinedIndexPosition < joinedRecords.size();
                joinedIndexPosition++) {

            DatabaseRecord joinedRecord =
                    joinedRecords.get(joinedIndexPosition);

            if (isInvalidRecord(joinedRecord)) {
                continue;
            }

            String joinValue =
                    joinedRecord.getValue(
                            joinedColumn.getColumnName()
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
            ).add(joinedIndexPosition);
        }

        boolean tracksRightSideMatches =
                joinType == JoinType.RIGHT
                        || joinType == JoinType.FULL;

        Set<Integer> matchedJoinedRecords =
                tracksRightSideMatches
                        ? new HashSet<>()
                        : null;

        List<Map<String, String>> results =
                new ArrayList<>(existingRows.size());

        /*
         * Probe the hash index for every accumulated row.
         */
        for (Map<String, String> existingRow : existingRows) {

            if (existingRow == null) {
                continue;
            }

            String existingValue =
                    getResolvedValue(
                            existingRow,
                            null,
                            existingColumn
                    );

            List<Integer> matchingIndexes =
                    existingValue == null
                            ? null
                            : joinedIndex.get(existingValue);

            boolean matched = false;

            if (matchingIndexes != null) {

                for (Integer joinedRecordIndex : matchingIndexes) {

                    DatabaseRecord joinedRecord =
                            joinedRecords.get(joinedRecordIndex);

                    Map<String, String> combined =
                            combineRows(
                                    existingRow,
                                    joinedRecord,
                                    existingTables,
                                    joinedTable
                            );

                    matched = true;

                    if (tracksRightSideMatches) {
                        matchedJoinedRecords.add(
                                joinedRecordIndex
                        );
                    }

                    results.add(combined);
                }
            }

            /*
             * LEFT and FULL preserve unmatched accumulated rows.
             */
            if ((joinType == JoinType.LEFT
                    || joinType == JoinType.FULL)
                    && !matched) {

                results.add(
                        combineRows(
                                existingRow,
                                null,
                                existingTables,
                                joinedTable
                        )
                );
            }
        }

        /*
         * RIGHT and FULL preserve unmatched new-table records.
         */
        if (tracksRightSideMatches) {

            for (int joinedIndexPosition = 0;
                    joinedIndexPosition < joinedRecords.size();
                    joinedIndexPosition++) {

                if (matchedJoinedRecords.contains(
                        joinedIndexPosition
                )) {
                    continue;
                }

                DatabaseRecord joinedRecord =
                        joinedRecords.get(joinedIndexPosition);

                if (isInvalidRecord(joinedRecord)) {
                    continue;
                }

                results.add(
                        combineRows(
                                null,
                                joinedRecord,
                                existingTables,
                                joinedTable
                        )
                );
            }
        }

        return results;
    }

    /**
     * Determines whether a resolved column belongs to the
     * table currently being introduced by this JOIN stage.
     */
    private boolean belongsToJoinedTable(
            ResolvedColumn column,
            TableSchema joinedTable
    ) {

        if (column == null) {
            return false;
        }

        String tableName = column.getTableName();
        String tableAlias = column.getTableAlias();

        if (tableName != null
                && !tableName.equalsIgnoreCase(
                        joinedTable.getTableName()
                )) {
            return false;
        }

        if (tableAlias != null
                && !tableAlias.equalsIgnoreCase(
                        joinedTable.getAlias()
                )) {
            return false;
        }

        if (tableName != null || tableAlias != null) {
            return true;
        }

        return column.getSide() == TableSide.JOINED;
    }

    // ---------------------------------------------------------
    // NESTED-LOOP JOIN
    // ---------------------------------------------------------

    private List<Map<String, String>> executeNestedLoopJoin(
            List<Map<String, String>> existingRows,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            List<TableSchema> existingTables,
            TableSchema joinedTable,
            List<String> parameters
    ) throws RuntimeException {

        JoinType joinType = definition.getJoinType();

        /*
         * Parse the ON expression and normalize its parameters
         * once for this entire JOIN stage.
         */
        SqlExpressionParser.Expression onExpression = null;

        List<String> preparedParameters = parameters;

        if (definition.hasOnExpression()) {

            onExpression = definition.getOnExpression();

            preparedParameters =
                    whereEvaluator.prepareParameters(parameters);
        }

        boolean tracksRightSideMatches =
                joinType == JoinType.RIGHT
                        || joinType == JoinType.FULL;

        Set<Integer> matchedJoinedRecords =
                tracksRightSideMatches
                        ? new HashSet<>()
                        : null;

        List<Map<String, String>> results =
                new ArrayList<>(existingRows.size());

        /*
         * Process every accumulated row.
         */
        for (Map<String, String> existingRow : existingRows) {

            if (existingRow == null) {
                continue;
            }

            boolean matched = false;

            for (int joinedIndex = 0;
                    joinedIndex < joinedRecords.size();
                    joinedIndex++) {

                DatabaseRecord joinedRecord =
                        joinedRecords.get(joinedIndex);

                if (isInvalidRecord(joinedRecord)) {
                    continue;
                }

                Map<String, String> combined =
                        combineRows(
                                existingRow,
                                joinedRecord,
                                existingTables,
                                joinedTable
                        );

                if (!matchesCondition(
                        combined,
                        joinedRecord,
                        definition,
                        onExpression,
                        preparedParameters
                )) {
                    continue;
                }

                matched = true;

                if (tracksRightSideMatches) {
                    matchedJoinedRecords.add(joinedIndex);
                }

                results.add(combined);
            }

            /*
             * LEFT and FULL preserve unmatched accumulated rows.
             */
            if ((joinType == JoinType.LEFT
                    || joinType == JoinType.FULL)
                    && !matched) {

                results.add(
                        combineRows(
                                existingRow,
                                null,
                                existingTables,
                                joinedTable
                        )
                );
            }
        }

        /*
         * RIGHT and FULL preserve unmatched new-table records.
         */
        if (tracksRightSideMatches) {

            for (int joinedIndex = 0;
                    joinedIndex < joinedRecords.size();
                    joinedIndex++) {

                if (matchedJoinedRecords.contains(joinedIndex)) {
                    continue;
                }

                DatabaseRecord joinedRecord =
                        joinedRecords.get(joinedIndex);

                if (isInvalidRecord(joinedRecord)) {
                    continue;
                }

                results.add(
                        combineRows(
                                null,
                                joinedRecord,
                                existingTables,
                                joinedTable
                        )
                );
            }
        }

        return results;
    }

    // ---------------------------------------------------------
    // JOIN CONDITION
    // ---------------------------------------------------------

    private boolean matchesCondition(
            Map<String, String> combined,
            DatabaseRecord joinedRecord,
            JoinDefinition definition,
            SqlExpressionParser.Expression onExpression,
            List<String> preparedParameters
    ) {

        if (definition.hasOnExpression()) {

            return whereEvaluator.evaluatePrepared(
                    onExpression,
                    combined,
                    preparedParameters
            );
        }

        ResolvedColumn left =
                definition.getLeftColumn();

        ResolvedColumn right =
                definition.getRightColumn();

        if (left == null || right == null) {

            throw new IllegalArgumentException(
                    "JOIN requires an ON expression "
                            + "or two resolved columns."
            );
        }

        String leftValue =
                getResolvedValue(
                        combined,
                        joinedRecord,
                        left
                );

        String rightValue =
                getResolvedValue(
                        combined,
                        joinedRecord,
                        right
                );

        /*
         * SQL equality does not match NULL with NULL.
         */
        if (leftValue == null || rightValue == null) {
            return false;
        }

        return leftValue.equals(rightValue);
    }

    private String getResolvedValue(
            Map<String, String> combined,
            DatabaseRecord joinedRecord,
            ResolvedColumn column
    ) {

        if (column.getTableName() != null) {

            String tableKey =
                    column.getTableName().toLowerCase(Locale.ROOT)
                            + "."
                            + column.getColumnName().toLowerCase(Locale.ROOT);

            if (combined.containsKey(tableKey)) {
                return combined.get(tableKey);
            }
        }

        if (column.getTableAlias() != null) {

            String aliasKey =
                    column.getTableAlias().toLowerCase(Locale.ROOT)
                            + "."
                            + column.getColumnName().toLowerCase(Locale.ROOT);

            if (combined.containsKey(aliasKey)) {
                return combined.get(aliasKey);
            }
        }

        return combined.get(
                column.getColumnName().toLowerCase(Locale.ROOT)
        );
    }

    // ---------------------------------------------------------
    // ROW COMBINATION
    // ---------------------------------------------------------

    private Map<String, String> combineRows(
            Map<String, String> existingRow,
            DatabaseRecord joinedRecord,
            List<TableSchema> existingTables,
            TableSchema joinedTable
    ) {

        Map<String, String> combined =
                existingRow == null
                        ? new LinkedHashMap<>()
                        : new LinkedHashMap<>(existingRow);

        /*
         * When the accumulated side is unmatched during a
         * RIGHT or FULL JOIN, preserve every earlier table's
         * qualified columns with NULL values.
         */
        if (existingRow == null) {

            for (TableSchema table : existingTables) {

                for (String actualName : table.getColumns().values()) {

                    String normalized =
                            actualName.toLowerCase(Locale.ROOT);

                    combined.put(
                            table.getTableName().toLowerCase(Locale.ROOT)
                                    + "." + normalized,
                            null
                    );

                    if (!table.getAlias().equalsIgnoreCase(
                            table.getTableName()
                    )) {

                        combined.put(
                                table.getAlias().toLowerCase(Locale.ROOT)
                                        + "." + normalized,
                                null
                        );
                    }
                }
            }
        }

        String tableName =
                joinedTable.getTableName();

        String alias =
                joinedTable.getAlias();

        /*
         * Add the new table's qualified columns.
         *
         * Read values directly from DatabaseRecord rather
         * than creating a copied values map for every match.
         */
        for (Map.Entry<String, String> column
                : joinedTable.getColumns().entrySet()) {

            String actualName = column.getValue();

            String normalized =
                    actualName.toLowerCase(Locale.ROOT);

            String value = joinedRecord == null
                    ? null
                    : joinedRecord.getValue(actualName);

            combined.put(
                    tableName.toLowerCase(Locale.ROOT)
                            + "." + normalized,
                    value
            );

            if (!alias.equalsIgnoreCase(tableName)) {

                combined.put(
                        alias.toLowerCase(Locale.ROOT)
                                + "." + normalized,
                        value
                );
            }
        }

        /*
         * Rebuild unqualified column values.
         *
         * First remove all unqualified keys belonging to
         * participating schemas. Qualified keys are retained.
         */
        Set<String> participatingColumns =
                new HashSet<>();

        for (TableSchema table : existingTables) {

            for (String column : table.getColumns().keySet()) {
                participatingColumns.add(
                        column.toLowerCase(Locale.ROOT)
                );
            }
        }

        for (String column : joinedTable.getColumns().keySet()) {

            participatingColumns.add(
                    column.toLowerCase(Locale.ROOT)
            );
        }

        for (String column : participatingColumns) {
            combined.remove(column);
        }

        /*
         * Add unqualified columns from existing tables only
         * when exactly one existing table contains that column
         * and the new table does not also contain it.
         */
        for (TableSchema table : existingTables) {

            for (Map.Entry<String, String> column
                    : table.getColumns().entrySet()) {

                String normalized =
                        column.getKey().toLowerCase(Locale.ROOT);

                if (containsColumn(
                        normalized,
                        joinedTable.getColumns()
                )) {
                    continue;
                }

                int occurrences =
                        countColumnOccurrences(
                                normalized,
                                existingTables
                        );

                if (occurrences != 1) {
                    continue;
                }

                String value = existingRow == null
                        ? null
                        : existingRow.get(normalized);

                combined.put(normalized, value);
            }
        }

        /*
         * Add unqualified new-table columns only when no
         * existing table contains the same column.
         */
        for (Map.Entry<String, String> column
                : joinedTable.getColumns().entrySet()) {

            String normalized =
                    column.getKey().toLowerCase(Locale.ROOT);

            if (countColumnOccurrences(
                    normalized,
                    existingTables
            ) != 0) {
                continue;
            }

            String value = joinedRecord == null
                    ? null
                    : joinedRecord.getValue(column.getValue());

            combined.put(normalized, value);
        }

        return combined;
    }

    // ---------------------------------------------------------
    // SCHEMA HELPERS
    // ---------------------------------------------------------

    private int countColumnOccurrences(
            String columnName,
            List<TableSchema> tables
    ) {

        int count = 0;

        for (TableSchema table : tables) {

            if (containsColumn(
                    columnName,
                    table.getColumns()
            )) {
                count++;
            }
        }

        return count;
    }

    private boolean containsColumn(
            String columnName,
            Map<String, String> schema
    ) {

        for (Map.Entry<String, String> column
                : schema.entrySet()) {

            if (column.getKey().equalsIgnoreCase(columnName)
                    || column.getValue().equalsIgnoreCase(columnName)) {

                return true;
            }
        }

        return false;
    }

    // ---------------------------------------------------------
    // RECORD VALIDATION
    // ---------------------------------------------------------

    private boolean isInvalidRecord(
            DatabaseRecord record
    ) {

        if (record == null) {
            return true;
        }

        /*
         * Check the soft-delete marker directly.
         * Avoid copying the complete record values map.
         */
        String deletedColumn = "system_made_is_deleted";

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

    // ---------------------------------------------------------
    // ARGUMENT VALIDATION
    // ---------------------------------------------------------

    private void validateArguments(
            List<Map<String, String>> existingRows,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            List<TableSchema> existingTables,
            TableSchema joinedTable,
            List<String> parameters
    ) {

        if (existingRows == null || joinedRecords == null) {

            throw new IllegalArgumentException(
                    "JOIN record collections cannot be null."
            );
        }

        if (definition == null) {

            throw new IllegalArgumentException(
                    "JOIN definition cannot be null."
            );
        }

        if (existingTables == null || existingTables.isEmpty()) {

            throw new IllegalArgumentException(
                    "Existing JOIN table schemas cannot be empty."
            );
        }

        if (joinedTable == null) {

            throw new IllegalArgumentException(
                    "New JOIN table schema cannot be null."
            );
        }

        if (parameters == null) {

            throw new IllegalArgumentException(
                    "JOIN parameters cannot be null."
            );
        }

        if (definition.getJoinType() == null) {

            throw new IllegalArgumentException(
                    "JOIN type cannot be null."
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
}