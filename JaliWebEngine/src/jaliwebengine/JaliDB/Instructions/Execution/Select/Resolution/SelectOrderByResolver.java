package jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution;

import jaliwebengine.JaliDB.Instructions.JaliInstruction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SelectOrderByResolver {

    public SelectOrderByResolver() {
    }

    public Map<String, Boolean> resolve(
            JaliInstruction instruction,
            Map<String, String> actualColumnNames
    ) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        if (actualColumnNames == null) {
            throw new IllegalArgumentException(
                    "Column metadata cannot be null."
            );
        }

        String countText =
                instruction.getArgument("additionalClauseCount");

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Missing SELECT additional clause count."
            );
        }

        int clauseCount;

        try {
            clauseCount = Integer.parseInt(countText);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Invalid SELECT additional clause count.",
                    exception
            );
        }

        if (clauseCount < 0 || clauseCount > 10000) {
            throw new IllegalArgumentException(
                    "Invalid SELECT additional clause count."
            );
        }

        String orderByText = null;

        for (int i = 0; i < clauseCount; i++) {

            String key = instruction.getArgument(
                    "additionalClause." + i + ".key"
            );

            String value = instruction.getArgument(
                    "additionalClause." + i + ".value"
            );

            if (key == null || value == null) {
                throw new IllegalArgumentException(
                        "Incomplete SELECT additional clause."
                );
            }

            if (key.equalsIgnoreCase("ORDER BY")) {

                if (orderByText != null) {
                    throw new IllegalArgumentException(
                            "Duplicate ORDER BY clause."
                    );
                }

                orderByText = value;

            } else {

                throw new UnsupportedOperationException(
                        "SELECT clause is not yet supported: " + key
                );
            }
        }

        Map<String, Boolean> result =
                new LinkedHashMap<>();

        if (orderByText == null) {
            return result;
        }

        if (orderByText.isBlank()) {
            throw new IllegalArgumentException(
                    "ORDER BY requires at least one column."
            );
        }

        List<String> expressions =
                splitTopLevel(orderByText, ',');

        for (String expression : expressions) {

            String[] parts = expression.strip().split("\\s+");

            if (parts.length < 1 || parts.length > 2
                    || parts[0].isBlank()) {

                throw new IllegalArgumentException(
                        "Invalid ORDER BY expression: " + expression
                );
            }

            String requestedColumn = parts[0];

            String actualColumn = actualColumnNames.get(
                    requestedColumn.toLowerCase(Locale.ROOT)
            );

            if (actualColumn == null) {
                throw new IllegalArgumentException(
                        "Unknown ORDER BY column: " + requestedColumn
                );
            }

            if (actualColumn.toLowerCase(Locale.ROOT)
                    .startsWith("system_made_")) {

                throw new IllegalArgumentException(
                        "System columns cannot be used in ORDER BY."
                );
            }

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

            if (result.containsKey(actualColumn)) {
                throw new IllegalArgumentException(
                        "Duplicate ORDER BY column: " + requestedColumn
                );
            }

            result.put(actualColumn, ascending);
        }

        return result;
    }

    private List<String> splitTopLevel(
            String input,
            char delimiter
    ) {

        if (input == null) {
            throw new IllegalArgumentException(
                    "Input cannot be null."
            );
        }

        List<String> parts = new ArrayList<>();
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