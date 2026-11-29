package jaliwebengine.JaliDB.Instructions;

import java.util.Arrays;
import java.util.List;

public final class SqlWhereParser {

    private final SqlExpressionParser expressionParser;

    private static final List<String[]> END_CLAUSES = Arrays.asList(
            new String[]{"ORDER", "BY"},
            new String[]{"GROUP", "BY"},
            new String[]{"HAVING"},
            new String[]{"LIMIT"},
            new String[]{"OFFSET"},
            new String[]{"FETCH"},
            new String[]{"RETURNING"}
    );


    public SqlWhereParser() {
        this.expressionParser = new SqlExpressionParser();
    }


    /**
     * Extracts and parses the WHERE clause from a complete SQL statement.
     *
     * If no WHERE clause exists, hasWhere() returns false.
     */
    public ParsedWhere parse(String sql) throws Exception {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be null or empty."
            );
        }

        int wherePosition = findKeyword(sql, "WHERE", 0);

        if (wherePosition == -1) {
            return new ParsedWhere(false, null, null);
        }

        int conditionStart =
                wherePosition + "WHERE".length();

        int conditionEnd =
                findEndOfWhereClause(sql, conditionStart);

        String condition = sql.substring(
                conditionStart,
                conditionEnd
        ).strip();

        condition = removeTrailingSemicolon(condition);

        if (condition.isEmpty()) {
            throw new IllegalArgumentException(
                    "WHERE clause cannot be empty."
            );
        }

        SqlExpressionParser.Expression expression =
                expressionParser.parse(condition);

        return new ParsedWhere(
                true,
                condition,
                expression
        );
    }


    /**
     * Parses a condition directly without requiring a complete SQL statement.
     */
    public SqlExpressionParser.Expression parseCondition(
            String condition
    ) throws Exception {

        if (condition == null || condition.isBlank()) {
            throw new IllegalArgumentException(
                    "WHERE condition cannot be empty."
            );
        }

        String normalized =
                removeTrailingSemicolon(condition.strip());

        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(
                    "WHERE condition cannot be empty."
            );
        }

        return expressionParser.parse(normalized);
    }


    /**
     * Finds the end of a WHERE condition.
     *
     * Recognized terminating clauses:
     * ORDER BY, GROUP BY, HAVING, LIMIT, OFFSET, FETCH, RETURNING.
     *
     * Keywords inside backtick strings or nested parentheses
     * are ignored.
     */
    private int findEndOfWhereClause(
            String sql,
            int start
    ) {

        int parenthesisDepth = 0;
        boolean insideString = false;

        for (int i = start; i < sql.length(); i++) {

            char current = sql.charAt(i);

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

            if (current == '(') {

                parenthesisDepth++;
                continue;
            }

            if (current == ')') {

                parenthesisDepth--;

                if (parenthesisDepth < 0) {
                    throw new IllegalArgumentException(
                            "Unexpected closing parenthesis in WHERE clause."
                    );
                }

                continue;
            }

            if (parenthesisDepth != 0) {
                continue;
            }

            if (current == ';') {

                validateWhereTermination(
                        insideString,
                        parenthesisDepth
                );

                return i;
            }

            for (String[] clause : END_CLAUSES) {

                if (matchesClause(sql, i, clause)) {
                    return i;
                }
            }
        }

        validateWhereTermination(
                insideString,
                parenthesisDepth
        );

        return sql.length();
    }


    /**
     * Validates the lexical state at the end of a WHERE condition.
     */
    private void validateWhereTermination(
            boolean insideString,
            int parenthesisDepth
    ) {

        if (insideString) {
            throw new IllegalArgumentException(
                    "Unclosed backtick string in WHERE clause."
            );
        }

        if (parenthesisDepth != 0) {
            throw new IllegalArgumentException(
                    "Unbalanced parentheses in WHERE clause."
            );
        }
    }


    /**
     * Finds a keyword outside backtick strings.
     *
     * The keyword must be separated from surrounding text
     * by valid identifier boundaries.
     */
    private int findKeyword(
            String sql,
            String keyword,
            int start
    ) {

        boolean insideString = false;

        for (int i = start;
             i <= sql.length() - keyword.length();
             i++) {

            char current = sql.charAt(i);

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

            if (matchesKeyword(sql, i, keyword)) {
                return i;
            }
        }

        if (insideString) {
            throw new IllegalArgumentException(
                    "Unclosed backtick string in SQL statement."
            );
        }

        return -1;
    }


    /**
     * Checks whether a complete multi-keyword clause exists
     * at a given position.
     */
    private boolean matchesClause(
            String sql,
            int position,
            String[] keywords
    ) {

        int currentPosition = position;

        for (int i = 0; i < keywords.length; i++) {

            String keyword = keywords[i];

            if (!matchesKeyword(
                    sql,
                    currentPosition,
                    keyword
            )) {
                return false;
            }

            currentPosition += keyword.length();

            if (i < keywords.length - 1) {

                if (currentPosition >= sql.length()
                        || !Character.isWhitespace(
                                sql.charAt(currentPosition)
                        )) {

                    return false;
                }

                while (currentPosition < sql.length()
                        && Character.isWhitespace(
                                sql.charAt(currentPosition)
                        )) {

                    currentPosition++;
                }
            }
        }

        return true;
    }


    /**
     * Matches a keyword without matching part of an identifier.
     */
    private boolean matchesKeyword(
            String sql,
            int position,
            String keyword
    ) {

        if (position < 0
                || position + keyword.length() > sql.length()) {

            return false;
        }

        if (!sql.regionMatches(
                true,
                position,
                keyword,
                0,
                keyword.length()
        )) {

            return false;
        }

        boolean validBefore =
                position == 0
                        || !isIdentifierCharacter(
                                sql.charAt(position - 1)
                        );

        int endPosition =
                position + keyword.length();

        boolean validAfter =
                endPosition >= sql.length()
                        || !isIdentifierCharacter(
                                sql.charAt(endPosition)
                        );

        return validBefore && validAfter;
    }


    private boolean isIdentifierCharacter(char character) {

        return Character.isLetterOrDigit(character)
                || character == '_'
                || character == '$';
    }


    /**
     * Removes one optional trailing semicolon.
     */
    private String removeTrailingSemicolon(String text) {

        String result = text.strip();

        if (result.endsWith(";")) {

            result = result.substring(
                    0,
                    result.length() - 1
            ).strip();
        }

        return result;
    }


    /**
     * Immutable result of parsing a WHERE clause.
     */
    public static final class ParsedWhere {

        private final boolean hasWhere;
        private final String condition;
        private final SqlExpressionParser.Expression expression;


        private ParsedWhere(
                boolean hasWhere,
                String condition,
                SqlExpressionParser.Expression expression
        ) {

            this.hasWhere = hasWhere;
            this.condition = condition;
            this.expression = expression;
        }


        public boolean hasWhere() {
            return hasWhere;
        }


        public String getCondition() {
            return condition;
        }


        public SqlExpressionParser.Expression getExpression() {
            return expression;
        }
    }
}