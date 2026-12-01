package jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class SelectJoinOrderByResolver {

    public SelectJoinOrderByResolver() {
    }

    public Map<String, Boolean> resolve(
            Map<String, String> clauses,
            String baseTable,
            String joinedTable,
            String baseAlias,
            String joinedAlias,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        if (clauses == null
                || baseSchema == null
                || joinedSchema == null) {

            throw new IllegalArgumentException(
                    "JOIN clauses and schemas cannot be null."
            );
        }

        validateName(baseTable, "Base table");
        validateName(joinedTable, "Joined table");
        validateName(baseAlias, "Base alias");
        validateName(joinedAlias, "Joined alias");

        Map<String, Boolean> result =
                new LinkedHashMap<>();

        for (Map.Entry<String, String> clause
                : clauses.entrySet()) {

            String key = clause.getKey();

            if (isJoinMetadata(key)) {
                continue;
            }

            if (!key.equalsIgnoreCase("ORDER BY")) {
                throw new UnsupportedOperationException(
                        "JOIN clause is not yet supported: " + key
                );
            }

            resolveOrderExpressions(
                    clause.getValue(),
                    baseTable,
                    joinedTable,
                    baseAlias,
                    joinedAlias,
                    baseSchema,
                    joinedSchema,
                    result
            );
        }

        return result;
    }

    private void resolveOrderExpressions(
            String orderText,
            String baseTable,
            String joinedTable,
            String baseAlias,
            String joinedAlias,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema,
            Map<String, Boolean> result
    ) {

        if (orderText == null || orderText.isBlank()) {
            throw new IllegalArgumentException(
                    "ORDER BY requires at least one column."
            );
        }

        for (String expression : splitTopLevel(orderText, ',')) {

            String[] parts = expression.strip().split("\\s+");

            if (parts.length < 1
                    || parts.length > 2
                    || parts[0].isBlank()) {

                throw new IllegalArgumentException(
                        "Invalid JOIN ORDER BY expression: " + expression
                );
            }

            String columnKey = resolveColumnKey(
                    parts[0],
                    baseTable,
                    joinedTable,
                    baseAlias,
                    joinedAlias,
                    baseSchema,
                    joinedSchema
            );

            boolean ascending = true;

            if (parts.length == 2) {

                if (parts[1].equalsIgnoreCase("ASC")) {
                    ascending = true;

                } else if (parts[1].equalsIgnoreCase("DESC")) {
                    ascending = false;

                } else {
                    throw new IllegalArgumentException(
                            "Invalid ORDER BY direction: " + parts[1]
                    );
                }
            }

            if (result.containsKey(columnKey)) {
                throw new IllegalArgumentException(
                        "Duplicate JOIN ORDER BY column: " + parts[0]
                );
            }

            result.put(columnKey, ascending);
        }
    }

    private String resolveColumnKey(
            String requested,
            String baseTable,
            String joinedTable,
            String baseAlias,
            String joinedAlias,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        String value = requested.strip();

        int separator = value.indexOf('.');

        if (separator >= 0) {

            if (separator != value.lastIndexOf('.')
                    || separator == 0
                    || separator == value.length() - 1) {

                throw new IllegalArgumentException(
                        "Invalid qualified ORDER BY column: " + requested
                );
            }

            String qualifier =
                    value.substring(0, separator).strip();

            String column =
                    value.substring(separator + 1).strip();

            if (qualifier.equalsIgnoreCase(baseTable)
                    || qualifier.equalsIgnoreCase(baseAlias)) {

                return buildColumnKey(
                        baseTable,
                        resolveActualColumn(column, baseSchema)
                );
            }

            if (qualifier.equalsIgnoreCase(joinedTable)
                    || qualifier.equalsIgnoreCase(joinedAlias)) {

                return buildColumnKey(
                        joinedTable,
                        resolveActualColumn(column, joinedSchema)
                );
            }

            throw new IllegalArgumentException(
                    "Unknown ORDER BY table or alias: " + qualifier
            );
        }

        boolean inBase = containsColumn(value, baseSchema);
        boolean inJoined = containsColumn(value, joinedSchema);

        if (inBase && inJoined) {
            throw new IllegalArgumentException(
                    "Ambiguous ORDER BY column: " + value
                            + ". Qualify it with its table or alias."
            );
        }

        if (!inBase && !inJoined) {
            throw new IllegalArgumentException(
                    "Unknown ORDER BY column: " + value
            );
        }

        if (inBase) {
            return buildColumnKey(
                    baseTable,
                    resolveActualColumn(value, baseSchema)
            );
        }

        return buildColumnKey(
                joinedTable,
                resolveActualColumn(value, joinedSchema)
        );
    }

    private String resolveActualColumn(
            String requested,
            Map<String, String> schema
    ) {

        String actual = null;

        for (Map.Entry<String, String> entry : schema.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {

                actual = entry.getValue();
                break;
            }
        }

        if (actual == null) {
            throw new IllegalArgumentException(
                    "Unknown ORDER BY column: " + requested
            );
        }

        if (isSystemColumn(actual)) {
            throw new IllegalArgumentException(
                    "System columns cannot be used in ORDER BY."
            );
        }

        return actual;
    }

    private boolean containsColumn(
            String requested,
            Map<String, String> schema
    ) {

        for (Map.Entry<String, String> entry : schema.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {
                return true;
            }
        }

        return false;
    }

    private String buildColumnKey(
            String tableName,
            String columnName
    ) {

        return tableName.toLowerCase(Locale.ROOT)
                + "."
                + columnName.toLowerCase(Locale.ROOT);
    }

    /**
     * Identifies both legacy JOIN metadata and indexed
     * multi-JOIN metadata.
     */
    private boolean isJoinMetadata(String key) {

        if (key == null) {
            return false;
        }

        String normalized = key.toLowerCase(Locale.ROOT);

        // Legacy single-JOIN metadata.
        if (normalized.equals("jointype")
                || normalized.equals("jointable")
                || normalized.equals("joinleftcolumn")
                || normalized.equals("joinrightcolumn")
                || normalized.equals("basealias")
                || normalized.equals("joinalias")
                || normalized.equals("joinonexpression")) {

            return true;
        }

        // Multi-JOIN metadata.
        if (normalized.equals("joincount")
                || normalized.equals("joinbasetable")
                || normalized.equals("joinbasealias")) {

            return true;
        }

        // Indexed metadata:
        // join.0.type
        // join.0.table
        // join.0.alias
        // join.0.onExpression
        return normalized.matches(
                "join\\.\\d+\\.(type|table|alias|onexpression)"
        );
    }

    private boolean isSystemColumn(String columnName) {

        return columnName.toLowerCase(Locale.ROOT)
                .startsWith("system_made_");
    }

    private void validateName(
            String value,
            String description
    ) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    description + " cannot be empty."
            );
        }
    }

    private java.util.List<String> splitTopLevel(
            String input,
            char delimiter
    ) {

        if (input == null) {
            throw new IllegalArgumentException(
                    "ORDER BY expression cannot be null."
            );
        }

        java.util.List<String> parts =
                new java.util.ArrayList<>();

        StringBuilder current = new StringBuilder();

        int parenthesesDepth = 0;
        boolean insideString = false;

        for (int i = 0; i < input.length(); i++) {

            char character = input.charAt(i);

            if (character == '`') {

                current.append(character);

                if (insideString
                        && i + 1 < input.length()
                        && input.charAt(i + 1) == '`') {

                    current.append('`');
                    i++;
                    continue;
                }

                insideString = !insideString;
                continue;
            }

            if (!insideString) {

                if (character == '(') {
                    parenthesesDepth++;

                } else if (character == ')') {

                    parenthesesDepth--;

                    if (parenthesesDepth < 0) {
                        throw new IllegalArgumentException(
                                "Unbalanced closing parenthesis."
                        );
                    }
                }

                if (character == delimiter
                        && parenthesesDepth == 0) {

                    parts.add(current.toString().strip());
                    current.setLength(0);
                    continue;
                }
            }

            current.append(character);
        }

        if (insideString) {
            throw new IllegalArgumentException(
                    "Unterminated backtick-delimited string."
            );
        }

        if (parenthesesDepth != 0) {
            throw new IllegalArgumentException(
                    "Unbalanced parentheses."
            );
        }

        parts.add(current.toString().strip());

        return parts;
    }
}