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
     */
    public Map<String, String> normalizeWhereRecord(
            Map<String, String> values
    ) {

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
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
     */
    public List<String> normalizeWhereParameters(
            List<String> parameters
    ) {

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Parameters cannot be null."
            );
        }

        List<String> normalized = new ArrayList<>();

        for (String parameter : parameters) {

            normalized.add(
                    normalizeSqlStringValue(parameter)
            );
        }

        return normalized;
    }
}