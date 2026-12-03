package jaliwebengine.JaliDB.Instructions.Execution.Select.Planning;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.ComparisonExpression;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.ComparisonOperator;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.Expression;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.LogicalExpression;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.LogicalOperator;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.Operand;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.OperandType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Extracts equality predicates that may be useful for index lookups.
 *
 * Only predicates that are logically necessary conditions are extracted.
 *
 * For example:
 *
 *     email = `alice`
 *
 *     email = `alice` AND active = true
 *
 *     (email = `alice` OR email = `bob`) AND active = true
 *
 * The extractor does not use predicates inside OR expressions because
 * selecting only one OR branch could exclude valid records.
 *
 * This class does not execute index searches.
 */
public final class SelectIndexPredicateExtractor {

    public SelectIndexPredicateExtractor() {
    }

    /**
     * Extracts index candidates from a parsed WHERE expression.
     *
     * Returns an empty list when no safe equality predicate exists.
     */
    public List<EqualityPredicate> extract(
            Expression expression
    ) {

        if (expression == null) {
            return List.of();
        }

        List<EqualityPredicate> predicates =
                new ArrayList<>();

        extractNecessaryPredicates(
                expression,
                predicates
        );

        return Collections.unmodifiableList(predicates);
    }

    /**
     * Recursively extracts predicates that must be true
     * for the complete expression to be true.
     */
    private void extractNecessaryPredicates(
            Expression expression,
            List<EqualityPredicate> result
    ) {

        if (expression instanceof LogicalExpression) {

            LogicalExpression logical =
                    (LogicalExpression) expression;

            /*
             * Every condition in an AND expression must be true.
             *
             * Therefore, an indexable equality condition from
             * either side is safe to use to narrow candidates.
             */
            if (logical.getOperator() == LogicalOperator.AND) {

                extractNecessaryPredicates(
                        logical.getLeft(),
                        result
                );

                extractNecessaryPredicates(
                        logical.getRight(),
                        result
                );
            }

            /*
             * OR expressions are deliberately not traversed.
             *
             * Using only one OR branch would produce incomplete
             * query results.
             */

            return;
        }

        if (!(expression instanceof ComparisonExpression)) {
            return;
        }

        ComparisonExpression comparison =
                (ComparisonExpression) expression;

        if (comparison.getOperator() != ComparisonOperator.EQUAL) {
            return;
        }

        Operand left = comparison.getLeft();
        Operand right = comparison.getRight();

        /*
         * Normal form:
         *
         *     column = value
         */
        if (isColumn(left) && isUsableValue(right)) {

            result.add(
                    new EqualityPredicate(
                            left.getValue(),
                            right
                    )
            );

            return;
        }

        /*
         * Also support:
         *
         *     value = column
         */
        if (isColumn(right) && isUsableValue(left)) {

            result.add(
                    new EqualityPredicate(
                            right.getValue(),
                            left
                    )
            );
        }
    }

    private boolean isColumn(
            Operand operand
    ) {

        return operand != null
                && operand.getType() == OperandType.COLUMN
                && operand.getValue() != null
                && !operand.getValue().isBlank();
    }

    private boolean isUsableValue(
            Operand operand
    ) {

        if (operand == null) {
            return false;
        }

        switch (operand.getType()) {

            case STRING:
            case NUMBER:
            case BOOLEAN:
            case PARAMETER:
                return true;

            /*
             * SQL equality against NULL cannot produce TRUE.
             * It is not a useful index lookup.
             */
            case NULL:
            case COLUMN:
            default:
                return false;
        }
    }

    /**
     * Immutable representation of an extracted equality condition.
     */
    public static final class EqualityPredicate {

        private final String columnName;
        private final Operand valueOperand;

        private EqualityPredicate(
                String columnName,
                Operand valueOperand
        ) {

            this.columnName = columnName;
            this.valueOperand = valueOperand;
        }

        public String getColumnName() {
            return columnName;
        }

        public Operand getValueOperand() {
            return valueOperand;
        }

        public OperandType getValueType() {
            return valueOperand.getType();
        }

        public String getValue() {
            return valueOperand.getValue();
        }

        public boolean isParameterized() {

            return valueOperand.getType()
                    == OperandType.PARAMETER;
        }
    }
}