package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SelectJoinParser {

    private final SelectFromParser fromParser;

    public SelectJoinParser() {
        this.fromParser = new SelectFromParser();
    }

    public List<SelectJoinClause> parse(String joinClause) {

        if (joinClause == null || joinClause.isBlank()) {
            return List.of();
        }

        List<SelectJoinClause> joins = new ArrayList<>();

        int position = 0;

        while (position < joinClause.length()) {

            while (position < joinClause.length()
                    && Character.isWhitespace(joinClause.charAt(position))) {
                position++;
            }

            if (position >= joinClause.length()) {
                break;
            }

            int joinKeyword = SqlParserUtils.findKeyword(
                    joinClause,
                    "JOIN",
                    position
            );

            if (joinKeyword == -1) {
                throw new IllegalArgumentException(
                        "Invalid JOIN clause: JOIN keyword expected."
                );
            }

            String prefix = joinClause.substring(
                    position,
                    joinKeyword
            ).strip();

            SelectJoinClause.JoinType joinType;

            if (prefix.isEmpty()) {
                joinType = SelectJoinClause.JoinType.INNER;

            } else if (prefix.equalsIgnoreCase("INNER")) {
                joinType = SelectJoinClause.JoinType.INNER;

            } else if (prefix.equalsIgnoreCase("LEFT")) {
                joinType = SelectJoinClause.JoinType.LEFT;

            } else if (prefix.equalsIgnoreCase("RIGHT")) {
                joinType = SelectJoinClause.JoinType.RIGHT;

            } else if (prefix.equalsIgnoreCase("FULL")) {
                joinType = SelectJoinClause.JoinType.FULL;

            } else {
                throw new IllegalArgumentException(
                        "Unsupported JOIN type: " + prefix
                );
            }

            int onPosition = SqlParserUtils.findKeyword(
                    joinClause,
                    "ON",
                    joinKeyword + 4
            );

            if (onPosition == -1) {
                throw new IllegalArgumentException(
                        "JOIN requires an ON condition."
                );
            }

            String tableReferenceText = joinClause.substring(
                    joinKeyword + 4,
                    onPosition
            ).strip();

            SelectTableReference tableReference =
                    fromParser.parse(tableReferenceText);

            int nextJoinKeyword = SqlParserUtils.findKeyword(
                    joinClause,
                    "JOIN",
                    onPosition + 2
            );

            int nextJoinStart = nextJoinKeyword == -1
                    ? joinClause.length()
                    : findNextJoinStart(
                            joinClause,
                            nextJoinKeyword
                    );

            String onExpression = joinClause.substring(
                    onPosition + 2,
                    nextJoinStart
            ).strip();

            if (onExpression.isBlank()) {
                throw new IllegalArgumentException(
                        "JOIN ON expression cannot be empty."
                );
            }

            joins.add(
                    new SelectJoinClause(
                            joinType,
                            tableReference,
                            onExpression
                    )
            );

            position = nextJoinStart;
        }

        return List.copyOf(joins);
    }

    private int findNextJoinStart(
            String sql,
            int joinKeywordPosition
    ) {

        int end = joinKeywordPosition;

        while (end > 0
                && Character.isWhitespace(sql.charAt(end - 1))) {
            end--;
        }

        int wordEnd = end;

        while (end > 0
                && Character.isLetter(sql.charAt(end - 1))) {
            end--;
        }

        String previousWord = sql.substring(
                end,
                wordEnd
        ).toUpperCase(Locale.ROOT);

        if (previousWord.equals("INNER")
                || previousWord.equals("LEFT")
                || previousWord.equals("RIGHT")
                || previousWord.equals("FULL")) {

            return end;
        }

        return joinKeywordPosition;
    }
}