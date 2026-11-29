package jaliwebengine.JaliDB.Instructions;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates SQL expression trees produced by SqlExpressionParser.
 *
 * Supports:
 * - Numeric comparisons
 * - String comparisons
 * - Boolean comparisons
 * - Column references
 * - Parameter references
 * - AND / OR
 * - SQL three-valued NULL logic
 */
public final class SqlExpressionEvaluator {

    /**
     * SQL-style three-valued logical result.
     */
    public enum TruthValue {
        TRUE,
        FALSE,
        UNKNOWN
    }


    /**
     * Evaluates an expression and returns its truth value.
     *
     * UNKNOWN is preserved rather than silently converted
     * to TRUE or FALSE.
     */
    public TruthValue evaluateTruth(
            SqlExpressionParser.Expression expression,
            Map<String, String> record,
            List<String> parameters
    ) {

        Objects.requireNonNull(
                expression,
                "Expression cannot be null."
        );

        Objects.requireNonNull(
                record,
                "Record cannot be null."
        );

        if (expression instanceof SqlExpressionParser.LogicalExpression) {

            return evaluateLogical(
                    (SqlExpressionParser.LogicalExpression) expression,
                    record,
                    parameters
            );
        }

        if (expression instanceof SqlExpressionParser.ComparisonExpression) {

            return evaluateComparison(
                    (SqlExpressionParser.ComparisonExpression) expression,
                    record,
                    parameters
            );
        }

        throw new IllegalArgumentException(
                "Unsupported expression type: "
                        + expression.getClass().getName()
        );
    }


    /**
     * Evaluates an expression for use in a WHERE condition.
     *
     * SQL WHERE retains only rows whose condition is TRUE.
     * FALSE and UNKNOWN both return false here.
     */
    public boolean evaluate(
            SqlExpressionParser.Expression expression,
            Map<String, String> record,
            List<String> parameters
    ) {

        return evaluateTruth(
                expression,
                record,
                parameters
        ) == TruthValue.TRUE;
    }


    /**
     * Evaluates logical AND and OR expressions.
     */
    private TruthValue evaluateLogical(
            SqlExpressionParser.LogicalExpression expression,
            Map<String, String> record,
            List<String> parameters
    ) {

        TruthValue left = evaluateTruth(
                expression.getLeft(),
                record,
                parameters
        );

        /*
         * AND:
         * FALSE AND anything = FALSE
         */
        if (expression.getOperator()
                == SqlExpressionParser.LogicalOperator.AND) {

            if (left == TruthValue.FALSE) {
                return TruthValue.FALSE;
            }

            TruthValue right = evaluateTruth(
                    expression.getRight(),
                    record,
                    parameters
            );

            if (right == TruthValue.FALSE) {
                return TruthValue.FALSE;
            }

            if (left == TruthValue.UNKNOWN
                    || right == TruthValue.UNKNOWN) {

                return TruthValue.UNKNOWN;
            }

            return TruthValue.TRUE;
        }

        /*
         * OR:
         * TRUE OR anything = TRUE
         */
        if (left == TruthValue.TRUE) {
            return TruthValue.TRUE;
        }

        TruthValue right = evaluateTruth(
                expression.getRight(),
                record,
                parameters
        );

        if (right == TruthValue.TRUE) {
            return TruthValue.TRUE;
        }

        if (left == TruthValue.UNKNOWN
                || right == TruthValue.UNKNOWN) {

            return TruthValue.UNKNOWN;
        }

        return TruthValue.FALSE;
    }


    /**
     * Evaluates a comparison expression.
     */
    private TruthValue evaluateComparison(
            SqlExpressionParser.ComparisonExpression expression,
            Map<String, String> record,
            List<String> parameters
    ) {

        ResolvedValue left = resolveOperand(
                expression.getLeft(),
                record,
                parameters
        );

        ResolvedValue right = resolveOperand(
                expression.getRight(),
                record,
                parameters
        );

        /*
         * SQL comparison with NULL produces UNKNOWN.
         */
        if (left.value == null || right.value == null) {
            return TruthValue.UNKNOWN;
        }

        int comparison = compareValues(left, right);

        boolean result;

        switch (expression.getOperator()) {

            case EQUAL:
                result = comparison == 0;
                break;

            case NOT_EQUAL:
                result = comparison != 0;
                break;

            case LESS_THAN:
                result = comparison < 0;
                break;

            case GREATER_THAN:
                result = comparison > 0;
                break;

            case LESS_THAN_OR_EQUAL:
                result = comparison <= 0;
                break;

            case GREATER_THAN_OR_EQUAL:
                result = comparison >= 0;
                break;

            default:

                throw new IllegalArgumentException(
                        "Unsupported comparison operator."
                );
        }

        return result
                ? TruthValue.TRUE
                : TruthValue.FALSE;
    }


    /**
     * Resolves an operand into its actual value.
     */
    private ResolvedValue resolveOperand(
            SqlExpressionParser.Operand operand,
            Map<String, String> record,
            List<String> parameters
    ) {

        if (operand == null) {
            throw new IllegalArgumentException(
                    "Operand cannot be null."
            );
        }

        switch (operand.getType()) {

            case COLUMN:

                return new ResolvedValue(
                        findColumnValue(record, operand.getValue()),
                        SqlExpressionParser.OperandType.COLUMN
                );

            case STRING:

                return new ResolvedValue(
                        operand.getValue(),
                        SqlExpressionParser.OperandType.STRING
                );

            case NUMBER:

                return new ResolvedValue(
                        operand.getValue(),
                        SqlExpressionParser.OperandType.NUMBER
                );

            case BOOLEAN:

                return new ResolvedValue(
                        operand.getValue(),
                        SqlExpressionParser.OperandType.BOOLEAN
                );

            case NULL:

                return new ResolvedValue(
                        null,
                        SqlExpressionParser.OperandType.NULL
                );

            case PARAMETER:

                return new ResolvedValue(
                        resolveParameter(
                                operand.getValue(),
                                parameters
                        ),
                        SqlExpressionParser.OperandType.PARAMETER
                );

            default:

                throw new IllegalArgumentException(
                        "Unsupported operand type: "
                                + operand.getType()
                );
        }
    }


    /**
     * Resolves a column value.
     *
     * Column names are compared case-insensitively.
     */
    private String findColumnValue(
            Map<String, String> record,
            String columnName
    ) {

        if (record.containsKey(columnName)) {
            return record.get(columnName);
        }

        for (Map.Entry<String, String> entry : record.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(columnName)) {
                return entry.getValue();
            }
        }

        /*
         * An absent column is not silently treated as NULL.
         */
        throw new IllegalArgumentException(
                "Column does not exist in record: " + columnName
        );
    }


    /**
     * Resolves a one-based encoded parameter index.
     */
    private String resolveParameter(
            String parameterIndex,
            List<String> parameters
    ) {

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Parameter list cannot be null."
            );
        }

        int index;

        try {
            index = Integer.parseInt(parameterIndex);

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid parameter index: " + parameterIndex
            );
        }

        if (index <= 0 || index > parameters.size()) {

            throw new IllegalArgumentException(
                    "Parameter index out of range: " + index
            );
        }

        return parameters.get(index - 1);
    }


    /**
     * Compares two resolved values.
     *
     * Numeric values use BigDecimal.
     * Boolean values use Boolean comparison.
     * Remaining values use case-sensitive string comparison.
     */
    private int compareValues(
            ResolvedValue left,
            ResolvedValue right
    ) {

        /*
         * If both values are numeric literals or numeric-looking
         * values, compare them numerically.
         */
        if (isNumeric(left.value) && isNumeric(right.value)) {

            BigDecimal leftNumber =
                    new BigDecimal(left.value);

            BigDecimal rightNumber =
                    new BigDecimal(right.value);

            return leftNumber.compareTo(rightNumber);
        }

        /*
         * Boolean comparison.
         */
        if (isBoolean(left.value) && isBoolean(right.value)) {

            Boolean leftBoolean =
                    Boolean.valueOf(left.value);

            Boolean rightBoolean =
                    Boolean.valueOf(right.value);

            return leftBoolean.compareTo(rightBoolean);
        }

        /*
         * Default string comparison.
         */
        return left.value.compareTo(right.value);
    }


    /**
     * Checks whether a value can be interpreted as a number.
     */
    private boolean isNumeric(String value) {

        if (value == null || value.trim().isEmpty()) {
            return false;
        }

        try {
            new BigDecimal(value.trim());
            return true;

        } catch (NumberFormatException exception) {
            return false;
        }
    }


    /**
     * Checks whether a value represents a Boolean.
     */
    private boolean isBoolean(String value) {

        return "true".equalsIgnoreCase(value)
                || "false".equalsIgnoreCase(value);
    }


    /**
     * Internal resolved operand representation.
     */
    private static final class ResolvedValue {

        private final String value;

        private final SqlExpressionParser.OperandType type;


        private ResolvedValue(
                String value,
                SqlExpressionParser.OperandType type
        ) {

            this.value = value;
            this.type = type;
        }
    }
}