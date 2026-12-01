package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class SelectClauseParser {

    private static final String[] CLAUSES = {
        "WHERE",
        "GROUP BY",
        "HAVING",
        "ORDER BY",
        "LIMIT",
        "OFFSET"
    };

    public Map<String, String> parse(String clauseText) {

        if (clauseText == null || clauseText.isBlank()) {
            return Map.of();
        }

        Map<String, String> clauses = new LinkedHashMap<>();

        int position = 0;

        while (position < clauseText.length()) {

            while (position < clauseText.length()
                    && Character.isWhitespace(clauseText.charAt(position))) {
                position++;
            }

            if (position >= clauseText.length()) {
                break;
            }

            String matchedClause = null;
            int matchedPosition = -1;

            for (String clause : CLAUSES) {

                int candidate = SqlParserUtils.findKeyword(
                        clauseText,
                        clause,
                        position
                );

                if (candidate == position) {
                    matchedClause = clause;
                    matchedPosition = candidate;
                    break;
                }
            }

            if (matchedClause == null) {
                throw new IllegalArgumentException(
                        "Unexpected SELECT clause content: "
                        + clauseText.substring(position)
                );
            }

            int contentStart = matchedPosition + matchedClause.length();

            int nextPosition = findNextClause(
                    clauseText,
                    contentStart
            );

            String content = clauseText.substring(
                    contentStart,
                    nextPosition
            ).strip();

            if (content.isEmpty()) {
                throw new IllegalArgumentException(
                        matchedClause + " clause cannot be empty."
                );
            }

            String key = matchedClause
                    .toLowerCase(Locale.ROOT)
                    .replace(' ', '_');

            if (clauses.putIfAbsent(key, content) != null) {
                throw new IllegalArgumentException(
                        "Duplicate SELECT clause: " + matchedClause
                );
            }

            position = nextPosition;
        }

        return Map.copyOf(clauses);
    }

    private int findNextClause(
            String sql,
            int start
    ) {

        int nextPosition = sql.length();

        for (String clause : CLAUSES) {

            int candidate = SqlParserUtils.findKeyword(
                    sql,
                    clause,
                    start
            );

            if (candidate >= 0 && candidate < nextPosition) {
                nextPosition = candidate;
            }
        }

        return nextPosition;
    }
}