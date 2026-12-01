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
     * Evaluates a parsed WHERE expression against a record.
     */
    public boolean evaluate(
            SqlExpressionParser.Expression expression,
            Map<String, String> recordValues,
            List<String> parameters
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

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "WHERE parameters cannot be null."
            );
        }

        Map<String, String> normalizedRecord =
                valueNormalizer.normalizeWhereRecord(recordValues);

        List<String> normalizedParameters =
                valueNormalizer.normalizeWhereParameters(parameters);

        return expressionEvaluator.evaluate(
                expression,
                normalizedRecord,
                normalizedParameters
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