package jaliwebengine.JaliDB.Instructions.Parsing.Support;

import java.util.ArrayList;
import java.util.List;

public final class SqlParserUtils {

    private SqlParserUtils() {
        throw new UnsupportedOperationException(
                "Utility class cannot be instantiated."
        );
    }

    // =========================================================
    // KEYWORD READING
    // =========================================================

    public static String readFirstKeyword(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        int position = 0;

        while (position < sql.length()
                && Character.isWhitespace(sql.charAt(position))) {
            position++;
        }

        int start = position;

        while (position < sql.length()
                && Character.isLetter(sql.charAt(position))) {
            position++;
        }

        if (start == position) {
            throw new IllegalArgumentException(
                    "Could not identify SQL statement."
            );
        }

        return sql.substring(start, position);
    }


    // =========================================================
    // KEYWORD SEARCH
    // =========================================================

    public static int findKeyword(
            String sql,
            String keyword,
            int start
    ) {

        if (sql == null || keyword == null || keyword.isEmpty()) {
            throw new IllegalArgumentException(
                    "SQL and keyword must be provided."
            );
        }

        boolean insideString = false;
        int depth = 0;

        for (int i = Math.max(0, start);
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

            if (current == '(') {
                depth++;
                continue;
            }

            if (current == ')') {
                depth--;
                continue;
            }

            if (depth != 0) {
                continue;
            }

            if (sql.regionMatches(
                    true,
                    i,
                    keyword,
                    0,
                    keyword.length())) {

                boolean validBefore = i == 0
                        || !isIdentifierCharacter(sql.charAt(i - 1));

                int end = i + keyword.length();

                boolean validAfter = end >= sql.length()
                        || !isIdentifierCharacter(sql.charAt(end));

                if (validBefore && validAfter) {
                    return i;
                }
            }
        }

        return -1;
    }


    public static int findFirstClausePosition(
            String sql,
            String... clauses
    ) {

        int earliest = -1;

        for (String clause : clauses) {

            int position = findKeyword(sql, clause, 0);

            if (position != -1
                    && (earliest == -1 || position < earliest)) {
                earliest = position;
            }
        }

        return earliest;
    }


    // =========================================================
    // CHARACTER SEARCH
    // =========================================================

    public static int findCharacterOutsideStrings(
            String sql,
            char target,
            int start
    ) {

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

            if (!insideString && current == target) {
                return i;
            }
        }

        return -1;
    }


    // =========================================================
    // PARENTHESIS HANDLING
    // =========================================================

    public static int findMatchingParenthesis(
            String sql,
            int openingPosition
    ) {

        if (sql == null
                || openingPosition < 0
                || openingPosition >= sql.length()
                || sql.charAt(openingPosition) != '(') {

            throw new IllegalArgumentException(
                    "Invalid opening parenthesis position."
            );
        }

        boolean insideString = false;
        int depth = 0;

        for (int i = openingPosition; i < sql.length(); i++) {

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
                depth++;

            } else if (current == ')') {

                depth--;

                if (depth == 0) {
                    return i;
                }
            }
        }

        return -1;
    }


    // =========================================================
    // TOP-LEVEL SPLITTING
    // =========================================================

    public static List<String> splitTopLevel(
            String text,
            char delimiter
    ) {

        if (text == null) {
            throw new IllegalArgumentException(
                    "Text cannot be null."
            );
        }

        List<String> parts = new ArrayList<>();

        boolean insideString = false;
        int depth = 0;
        int start = 0;

        for (int i = 0; i < text.length(); i++) {

            char current = text.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < text.length()
                            && text.charAt(i + 1) == '`') {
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
                depth++;

            } else if (current == ')') {
                depth--;

            } else if (current == delimiter && depth == 0) {

                parts.add(
                        text.substring(start, i).strip()
                );

                start = i + 1;
            }
        }

        parts.add(
                text.substring(start).strip()
        );

        return parts;
    }


    // =========================================================
    // OPERATOR SEARCH
    // =========================================================

    public static int findOperatorOutsideStrings(
            String text,
            String operator
    ) {

        if (text == null
                || operator == null
                || operator.isEmpty()) {

            throw new IllegalArgumentException(
                    "Text and operator must be provided."
            );
        }

        boolean insideString = false;
        int depth = 0;

        for (int i = 0;
             i <= text.length() - operator.length();
             i++) {

            char current = text.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < text.length()
                            && text.charAt(i + 1) == '`') {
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
                depth++;
                continue;
            }

            if (current == ')') {
                depth--;
                continue;
            }

            if (depth == 0
                    && text.startsWith(operator, i)) {
                return i;
            }
        }

        return -1;
    }


    // =========================================================
    // IDENTIFIER CHARACTER
    // =========================================================

    public static boolean isIdentifierCharacter(
            char character
    ) {

        return Character.isLetterOrDigit(character)
                || character == '_'
                || character == '$';
    }


    // =========================================================
    // SEMICOLON HANDLING
    // =========================================================

    public static String removeTrailingSemicolon(String sql) {

        if (sql == null) {
            throw new IllegalArgumentException(
                    "SQL cannot be null."
            );
        }

        String result = sql.strip();

        if (result.endsWith(";")) {
            return result.substring(
                    0,
                    result.length() - 1
            ).strip();
        }

        return result;
    }
}