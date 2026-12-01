package jaliwebengine.JaliDB.Instructions.Execution.Select.Execution;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinDefinition;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinType;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.ResolvedColumn;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSide;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectWhereEvaluator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SelectOuterJoinExecutor {

    private final SelectWhereEvaluator whereEvaluator;

    public SelectOuterJoinExecutor() {
        this.whereEvaluator = new SelectWhereEvaluator();
    }

    /**
     * Backward-compatible execution method.
     * Executes without query parameters.
     */
    public List<Map<String, String>> execute(
            List<DatabaseRecord> baseRecords,
            List<DatabaseRecord> joinedRecords,
            JoinDefinition definition,
            String baseTable,
            String joinedTable,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        return execute(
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
     * Executes LEFT, RIGHT or FULL OUTER JOIN.
     *
     * Matching is based exclusively on the complete JOIN
     * condition. WHERE filtering must happen afterward.
     */
    public List<Map<String, String>> execute(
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

        JoinType joinType = definition.getJoinType();

        if (joinType == JoinType.INNER) {
            throw new IllegalArgumentException(
                    "INNER JOIN must use SelectJoinExecutor."
            );
        }

        if (joinType != JoinType.LEFT
                && joinType != JoinType.RIGHT
                && joinType != JoinType.FULL) {

            throw new UnsupportedOperationException(
                    "Unsupported outer JOIN type: " + joinType
            );
        }

        Set<Integer> matchedJoinedRecords =
                new HashSet<>();

        List<Map<String, String>> results =
                new ArrayList<>();

        /*
         * Process every base-table record.
         */
        for (DatabaseRecord baseRecord : baseRecords) {

            if (baseRecord == null
                    || isDeletedRecord(baseRecord.getValues())) {
                continue;
            }

            boolean matchedOnCondition = false;

            for (int joinedIndex = 0;
                    joinedIndex < joinedRecords.size();
                    joinedIndex++) {

                DatabaseRecord joinedRecord =
                        joinedRecords.get(joinedIndex);

                if (joinedRecord == null
                        || isDeletedRecord(joinedRecord.getValues())) {
                    continue;
                }

                /*
                 * Build the combined row before evaluating ON.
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

                /*
                 * Evaluate the complete ON condition.
                 */
                if (!matchesJoinCondition(
                        baseRecord,
                        joinedRecord,
                        combinedRecord,
                        definition,
                        parameters
                )) {
                    continue;
                }

                /*
                 * Only a successful ON evaluation counts
                 * as a matched record.
                 */
                matchedOnCondition = true;
                matchedJoinedRecords.add(joinedIndex);

                results.add(combinedRecord);
            }

            /*
             * LEFT JOIN and FULL JOIN preserve unmatched
             * base-table records.
             */
            if ((joinType == JoinType.LEFT
                    || joinType == JoinType.FULL)
                    && !matchedOnCondition) {

                results.add(
                        combineRecords(
                                baseRecord,
                                null,
                                baseTable,
                                joinedTable,
                                definition.getBaseAlias(),
                                definition.getJoinAlias(),
                                baseSchema,
                                joinedSchema
                        )
                );
            }
        }

        /*
         * RIGHT JOIN and FULL JOIN preserve unmatched
         * joined-table records.
         */
        if (joinType == JoinType.RIGHT
                || joinType == JoinType.FULL) {

            for (int joinedIndex = 0;
                    joinedIndex < joinedRecords.size();
                    joinedIndex++) {

                if (matchedJoinedRecords.contains(joinedIndex)) {
                    continue;
                }

                DatabaseRecord joinedRecord =
                        joinedRecords.get(joinedIndex);

                if (joinedRecord == null
                        || isDeletedRecord(joinedRecord.getValues())) {
                    continue;
                }

                results.add(
                        combineRecords(
                                null,
                                joinedRecord,
                                baseTable,
                                joinedTable,
                                definition.getBaseAlias(),
                                definition.getJoinAlias(),
                                baseSchema,
                                joinedSchema
                        )
                );
            }
        }

        return results;
    }

    /**
     * Evaluates the JOIN condition.
     *
     * Expression-based conditions use the existing SQL
     * expression evaluator.
     *
     * Legacy simple equality conditions remain supported.
     */
    private boolean matchesJoinCondition(
            DatabaseRecord baseRecord,
            DatabaseRecord joinedRecord,
            Map<String, String> combinedRecord,
            JoinDefinition definition,
            List<String> parameters
    ) {

        if (definition.hasOnExpression()) {

            return whereEvaluator.evaluate(
                    definition.getOnExpression(),
                    combinedRecord,
                    parameters
            );
        }

        ResolvedColumn leftColumn =
                definition.getLeftColumn();

        ResolvedColumn rightColumn =
                definition.getRightColumn();

        if (leftColumn == null || rightColumn == null) {

            throw new IllegalArgumentException(
                    "JOIN requires an ON expression "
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

        /*
         * SQL equality does not match NULL with NULL.
         */
        if (leftValue == null || rightValue == null) {
            return false;
        }

        return leftValue.equals(rightValue);
    }

    private String getJoinValue(
            ResolvedColumn column,
            DatabaseRecord baseRecord,
            DatabaseRecord joinedRecord
    ) {

        if (column.getSide() == TableSide.BASE) {
            return baseRecord.getValue(column.getColumnName());
        }

        return joinedRecord.getValue(column.getColumnName());
    }

    /**
     * Combines records and supports either side being null.
     *
     * Qualified column names are always included.
     * Unqualified names are included only when unambiguous.
     */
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
                baseRecord == null
                        ? null
                        : baseRecord.getValues();

        Map<String, String> joinedValues =
                joinedRecord == null
                        ? null
                        : joinedRecord.getValues();

        /*
         * Base-table qualified columns.
         */
        for (Map.Entry<String, String> column
                : baseSchema.entrySet()) {

            String actualName = column.getValue();

            String normalized =
                    actualName.toLowerCase(Locale.ROOT);

            String value = baseValues == null
                    ? null
                    : baseValues.get(actualName);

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
         * Joined-table qualified columns.
         */
        for (Map.Entry<String, String> column
                : joinedSchema.entrySet()) {

            String actualName = column.getValue();

            String normalized =
                    actualName.toLowerCase(Locale.ROOT);

            String value = joinedValues == null
                    ? null
                    : joinedValues.get(actualName);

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
         * Unqualified base columns.
         */
        for (Map.Entry<String, String> column
                : baseSchema.entrySet()) {

            String normalized = column.getKey();

            if (!joinedSchema.containsKey(normalized)) {

                String value = baseValues == null
                        ? null
                        : baseValues.get(column.getValue());

                combined.put(normalized, value);
            }
        }

        /*
         * Unqualified joined columns.
         */
        for (Map.Entry<String, String> column
                : joinedSchema.entrySet()) {

            String normalized = column.getKey();

            if (!baseSchema.containsKey(normalized)) {

                String value = joinedValues == null
                        ? null
                        : joinedValues.get(column.getValue());

                combined.put(normalized, value);
            }
        }

        return combined;
    }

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
                    "JOIN requires an ON expression "
                            + "or two resolved columns."
            );
        }
    }
}