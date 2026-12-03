package jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation;

import jaliwebengine.JaliDB.Instructions.SqlExpressionEvaluator;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;
import jaliwebengine.JaliDB.Instructions.SqlWhereParser;

import java.util.List;
import java.util.Map;

public final class SelectWhereEvaluator {

    private final SqlWhereParser whereParser;
    private final SqlExpressionEvaluator expressionEvaluator;
    private final SelectValueNormalizer valueNormalizer;

    public SelectWhereEvaluator() {

        this.whereParser = new SqlWhereParser();
        this.expressionEvaluator = new SqlExpressionEvaluator();
        this.valueNormalizer = new SelectValueNormalizer();
    }

    /**
     * Parses a WHERE condition into an expression.
     */
    public SqlExpressionParser.Expression parse(
            String whereCondition
    ) throws Exception {

        if (whereCondition == null || whereCondition.isBlank()) {
            throw new IllegalArgumentException(
                    "WHERE condition cannot be empty."
            );
        }

        return whereParser.parseCondition(whereCondition);
    }

    /**
     * Prepares query parameters once for repeated record evaluation.
     */
    public List<String> prepareParameters(
            List<String> parameters
    ) {

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "WHERE parameters cannot be null."
            );
        }

        return valueNormalizer.normalizeWhereParameters(
                parameters
        );
    }

    /**
     * Evaluates a parsed WHERE expression against a record.
     *
     * Parameters are normalized on this call for compatibility
     * with existing callers.
     */
    public boolean evaluate(
            SqlExpressionParser.Expression expression,
            Map<String, String> recordValues,
            List<String> parameters
    ) {

        List<String> preparedParameters =
                prepareParameters(parameters);

        return evaluatePrepared(
                expression,
                recordValues,
                preparedParameters
        );
    }

    /**
     * Evaluates a parsed WHERE expression using parameters
     * that have already been normalized.
     *
     * Use this method when evaluating many records against
     * the same query parameters.
     */
    public boolean evaluatePrepared(
            SqlExpressionParser.Expression expression,
            Map<String, String> recordValues,
            List<String> preparedParameters
    ) {

        if (expression == null) {
            throw new IllegalArgumentException(
                    "WHERE expression cannot be null."
            );
        }

        if (recordValues == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        if (preparedParameters == null) {
            throw new IllegalArgumentException(
                    "WHERE parameters cannot be null."
            );
        }

        Map<String, String> normalizedRecord =
                valueNormalizer.normalizeWhereRecord(
                        recordValues
                );

        return expressionEvaluator.evaluate(
                expression,
                normalizedRecord,
                preparedParameters
        );
    }

    /**
     * Parses and immediately evaluates a WHERE condition.
     */
    public boolean evaluate(
            String whereCondition,
            Map<String, String> recordValues,
            List<String> parameters
    ) throws Exception {

        SqlExpressionParser.Expression expression =
                parse(whereCondition);

        return evaluate(
                expression,
                recordValues,
                parameters
        );
    }
}