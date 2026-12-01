package jaliwebengine.JaliDB.Instructions.Execution.Select.Execution;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinDefinition;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.ResolvedColumn;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSide;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectWhereEvaluator;

import java.util.ArrayList;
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

        List<Map<String, String>> results =
                new ArrayList<>();

        for (DatabaseRecord baseRecord : baseRecords) {

            if (baseRecord == null
                    || isDeletedRecord(baseRecord.getValues())) {
                continue;
            }

            for (DatabaseRecord joinedRecord : joinedRecords) {

                if (joinedRecord == null
                        || isDeletedRecord(joinedRecord.getValues())) {
                    continue;
                }

                /*
                 * Combine both records before evaluating
                 * the ON expression.
                 */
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

                    /*
                     * Expression-based JOIN.
                     *
                     * Supports comparisons, AND, OR,
                     * parentheses and parameters through
                     * the existing SQL expression engine.
                     */
                    matches = whereEvaluator.evaluate(
                            definition.getOnExpression(),
                            combinedRecord,
                            parameters
                    );

                } else {

                    /*
                     * Backward-compatible simple equality JOIN.
                     */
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

        Map<String, String> baseValues =
                baseRecord.getValues();

        Map<String, String> joinedValues =
                joinedRecord.getValues();

        /*
         * Add base-table qualified columns.
         */
        for (Map.Entry<String, String> column
                : baseSchema.entrySet()) {

            String actualName = column.getValue();

            String normalized =
                    actualName.toLowerCase(Locale.ROOT);

            String value = baseValues.get(actualName);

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

            String value = joinedValues.get(actualName);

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
                        baseValues.get(column.getValue())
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
                        joinedValues.get(column.getValue())
                );
            }
        }

        return combined;
    }

    // ---------------------------------------------------------
    // DELETED RECORD DETECTION
    // ---------------------------------------------------------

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
}