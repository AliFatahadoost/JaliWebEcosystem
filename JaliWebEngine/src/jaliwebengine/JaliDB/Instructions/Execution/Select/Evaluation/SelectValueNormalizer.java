package jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SelectValueNormalizer {

    public SelectValueNormalizer() {
    }

    /**
     * Removes SQL backtick delimiters from string values
     * for comparison purposes.
     *
     * Stored record values themselves are never modified.
     */
    public String normalizeSqlStringValue(String value) {

        if (value == null) {
            return null;
        }

        String normalized = value.strip();

        if (normalized.length() >= 2
                && normalized.charAt(0) == '`'
                && normalized.charAt(normalized.length() - 1) == '`') {

            return normalized
                    .substring(1, normalized.length() - 1)
                    .replace("``", "`");
        }

        return value;
    }

    /**
     * Normalizes all values in a record for WHERE evaluation.
     *
     * Returns the original map when no value requires
     * normalization, avoiding unnecessary map allocation.
     */
    public Map<String, String> normalizeWhereRecord(
            Map<String, String> values
    ) {

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        boolean requiresNormalization = false;

        for (String value : values.values()) {

            if (requiresNormalization(value)) {
                requiresNormalization = true;
                break;
            }
        }

        if (!requiresNormalization) {
            return values;
        }

        Map<String, String> normalized =
                new LinkedHashMap<>();

        for (Map.Entry<String, String> entry : values.entrySet()) {

            normalized.put(
                    entry.getKey(),
                    normalizeSqlStringValue(entry.getValue())
            );
        }

        return normalized;
    }

    /**
     * Normalizes query parameters for WHERE evaluation.
     *
     * Returns the original list when no parameter requires
     * normalization, avoiding unnecessary list allocation.
     */
    public List<String> normalizeWhereParameters(
            List<String> parameters
    ) {

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Parameters cannot be null."
            );
        }

        boolean requiresNormalization = false;

        for (String parameter : parameters) {

            if (requiresNormalization(parameter)) {
                requiresNormalization = true;
                break;
            }
        }

        if (!requiresNormalization) {
            return parameters;
        }

        List<String> normalized = new ArrayList<>(
                parameters.size()
        );

        for (String parameter : parameters) {

            normalized.add(
                    normalizeSqlStringValue(parameter)
            );
        }

        return normalized;
    }

    /**
     * Determines whether a value contains SQL backtick
     * delimiters that must be removed.
     */
    private boolean requiresNormalization(String value) {

        if (value == null) {
            return false;
        }

        String stripped = value.strip();

        return stripped.length() >= 2
                && stripped.charAt(0) == '`'
                && stripped.charAt(stripped.length() - 1) == '`';
    }
}