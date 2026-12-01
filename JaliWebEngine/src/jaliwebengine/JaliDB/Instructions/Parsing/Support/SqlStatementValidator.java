package jaliwebengine.JaliDB.Instructions.Parsing.Support;

public final class SqlStatementValidator {

    private static final int MAX_SQL_NESTING_DEPTH = 256;

    private SqlStatementValidator() {
        throw new UnsupportedOperationException(
                "Utility class cannot be instantiated."
        );
    }

    /**
     * Validates the complete SQL statement before parsing.
     *
     * Guarantees:
     * - Backtick strings are properly terminated.
     * - Parentheses are balanced.
     * - Nesting cannot exceed the configured limit.
     * - Only one SQL statement is accepted.
     * - A single optional trailing semicolon is allowed.
     *
     * Semicolons and parentheses inside backtick strings
     * are treated as literal content.
     */
    public static void validateStatementEnvelope(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        boolean insideString = false;
        int parenthesisDepth = 0;

        for (int i = 0; i < sql.length(); i++) {

            char current = sql.charAt(i);

            // Handle backtick strings and escaped backticks.

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < sql.length()
                            && sql.charAt(i + 1) == '`') {

                        i++;
                        continue;
                    }

                    insideString = false;

                } else {

                    insideString = true;
                }

                continue;
            }

            if (insideString) {
                continue;
            }

            // Reject multiple SQL statements.

            if (current == ';') {

                for (int j = i + 1; j < sql.length(); j++) {

                    if (!Character.isWhitespace(sql.charAt(j))) {

                        throw new IllegalArgumentException(
                                "Multiple SQL statements are not supported."
                        );
                    }
                }

                continue;
            }

            // Validate parentheses.

            if (current == '(') {

                parenthesisDepth++;

                if (parenthesisDepth > MAX_SQL_NESTING_DEPTH) {

                    throw new IllegalArgumentException(
                            "Maximum SQL nesting depth exceeded."
                    );
                }

            } else if (current == ')') {

                parenthesisDepth--;

                if (parenthesisDepth < 0) {

                    throw new IllegalArgumentException(
                            "Unexpected closing parenthesis."
                    );
                }
            }
        }

        if (insideString) {

            throw new IllegalArgumentException(
                    "SQL contains an unclosed backtick string."
            );
        }

        if (parenthesisDepth != 0) {

            throw new IllegalArgumentException(
                    "SQL contains unbalanced parentheses."
            );
        }
    }
}