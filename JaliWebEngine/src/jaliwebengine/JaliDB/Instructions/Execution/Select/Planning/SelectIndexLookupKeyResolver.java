package jaliwebengine.JaliDB.Instructions.Execution.Select.Planning;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser.OperandType;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexPredicateExtractor.EqualityPredicate;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectValueNormalizer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves equality predicate values into exact UNIQUE-index keys.
 *
 * The generated keys must use the same encoding as
 * ConstraintManager.buildUniqueKey().
 *
 * That encoding is:
 *
 *     value.length() + ":" + value
 *
 * This length prefix is used even for single-column indexes.
 *
 * Numeric and Boolean comparisons are deliberately excluded
 * because their WHERE comparison semantics are not equivalent
 * to exact string-key comparisons.
 */
public final class SelectIndexLookupKeyResolver {

    private final SelectValueNormalizer valueNormalizer;

    public SelectIndexLookupKeyResolver() {

        this.valueNormalizer =
                new SelectValueNormalizer();
    }

    /**
     * Resolves possible exact index keys for an equality predicate.
     *
     * An empty result means that the predicate must not be used
     * for an exact hash-index lookup.
     */
    public List<String> resolve(
            EqualityPredicate predicate,
            List<String> parameters
    ) {

        if (predicate == null) {
            throw new IllegalArgumentException(
                    "Equality predicate cannot be null."
            );
        }

        OperandType type = predicate.getValueType();

        switch (type) {

            case STRING:

                return resolveStringLiteral(
                        predicate.getValue()
                );

            case PARAMETER:

                return resolveParameter(
                        predicate.getValue(),
                        parameters
                );

            case NUMBER:
            case BOOLEAN:
            case NULL:
            case COLUMN:
            default:

                return Collections.emptyList();
        }
    }

    /**
     * Resolves a SQL string literal.
     *
     * The expression parser removes SQL backtick delimiters
     * and unescapes doubled backticks.
     *
     * Stored values may retain their SQL backtick delimiters.
     * Both representations are therefore considered.
     */
    private List<String> resolveStringLiteral(
            String value
    ) {

        if (value == null || isAmbiguousComparisonValue(value)) {
            return Collections.emptyList();
        }

        Set<String> keys = new LinkedHashSet<>();

        addIndexKey(keys, value);

        addIndexKey(
                keys,
                encodeSqlString(value)
        );

        return immutableKeys(keys);
    }

    /**
     * Resolves a one-based parameter reference.
     *
     * Includes the original parameter representation,
     * normalized representation and SQL-delimited representation.
     */
    private List<String> resolveParameter(
            String parameterIndex,
            List<String> parameters
    ) {

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Query parameters cannot be null."
            );
        }

        if (parameterIndex == null) {
            throw new IllegalArgumentException(
                    "Parameter index cannot be null."
            );
        }

        int index;

        try {

            index = Integer.parseInt(parameterIndex);

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid parameter index: " + parameterIndex,
                    exception
            );
        }

        if (index <= 0 || index > parameters.size()) {
            throw new IllegalArgumentException(
                    "Parameter index out of range: " + index
            );
        }

        String originalValue = parameters.get(index - 1);

        if (originalValue == null) {
            return Collections.emptyList();
        }

        String normalizedValue =
                valueNormalizer.normalizeSqlStringValue(
                        originalValue
                );

        if (normalizedValue == null
                || isAmbiguousComparisonValue(normalizedValue)) {

            return Collections.emptyList();
        }

        Set<String> keys = new LinkedHashSet<>();

        /*
         * Preserve the exact value supplied by the caller.
         */
        addIndexKey(
                keys,
                originalValue
        );

        /*
         * Include the value used by WHERE evaluation.
         */
        addIndexKey(
                keys,
                normalizedValue
        );

        /*
         * Include the SQL-delimited representation used by
         * ordinary SQL INSERT string literals.
         */
        addIndexKey(
                keys,
                encodeSqlString(normalizedValue)
        );

        return immutableKeys(keys);
    }

    /**
     * Applies the exact key encoding used by
     * ConstraintManager.buildUniqueKey().
     *
     * The encoding is applied to every candidate representation.
     */
    private void addIndexKey(
            Set<String> keys,
            String value
    ) {

        if (value == null) {
            return;
        }

        keys.add(
                value.length() + ":" + value
        );
    }

    /**
     * Determines whether the WHERE evaluator could apply
     * numeric or Boolean comparison semantics.
     *
     * Such values are excluded from exact-key lookup.
     */
    private boolean isAmbiguousComparisonValue(
            String value
    ) {

        return isNumeric(value)
                || isBoolean(value);
    }

    private boolean isNumeric(
            String value
    ) {

        if (value == null || value.strip().isEmpty()) {
            return false;
        }

        try {

            new BigDecimal(value.strip());

            return true;

        } catch (NumberFormatException exception) {

            return false;
        }
    }

    private boolean isBoolean(
            String value
    ) {

        return "true".equalsIgnoreCase(value)
                || "false".equalsIgnoreCase(value);
    }

    /**
     * Reconstructs a backtick-delimited SQL string.
     *
     * Embedded backticks are escaped by doubling them.
     */
    private String encodeSqlString(
            String value
    ) {

        return "`"
                + value.replace("`", "``")
                + "`";
    }

    private List<String> immutableKeys(
            Set<String> keys
    ) {

        return Collections.unmodifiableList(
                new ArrayList<>(keys)
        );
    }
}