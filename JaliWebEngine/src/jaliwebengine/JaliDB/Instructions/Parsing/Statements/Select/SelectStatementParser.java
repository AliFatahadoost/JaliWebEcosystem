package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SelectStatementParser {

    private static final String[] SELECT_CLAUSES = {
        "WHERE",
        "GROUP BY",
        "HAVING",
        "ORDER BY",
        "LIMIT",
        "OFFSET"
    };

    private final SelectProjectionParser projectionParser;
    private final SelectFromParser fromParser;
    private final SelectJoinParser joinParser;
    private final SelectClauseParser clauseParser;

    public SelectStatementParser() {

        this.projectionParser = new SelectProjectionParser();
        this.fromParser = new SelectFromParser();
        this.joinParser = new SelectJoinParser();
        this.clauseParser = new SelectClauseParser();
    }

    public ParsedStatement parse(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SELECT statement cannot be empty."
            );
        }

        String statement = sql.strip();

        if (!statement.regionMatches(
                true,
                0,
                "SELECT",
                0,
                6
        )) {
            throw new IllegalArgumentException(
                    "Statement must begin with SELECT."
            );
        }

        if (statement.length() == 6
                || !Character.isWhitespace(statement.charAt(6))) {
            throw new IllegalArgumentException(
                    "Invalid SELECT statement."
            );
        }

        int fromPosition = SqlParserUtils.findKeyword(
                statement,
                "FROM",
                6
        );

        if (fromPosition == -1) {
            throw new IllegalArgumentException(
                    "SELECT statement requires a FROM clause."
            );
        }

        String projectionText = statement.substring(
                6,
                fromPosition
        ).strip();

        if (projectionText.isEmpty()) {
            throw new IllegalArgumentException(
                    "SELECT projection cannot be empty."
            );
        }

        int clausesStart = findFirstClausePosition(
                statement,
                fromPosition + 4
        );

        String fromAndJoinText = statement.substring(
                fromPosition + 4,
                clausesStart
        ).strip();

        if (fromAndJoinText.isEmpty()) {
            throw new IllegalArgumentException(
                    "FROM clause cannot be empty."
            );
        }

        int joinStart = findFirstJoinStart(fromAndJoinText);

        String baseTableText;
        String joinText;

        if (joinStart == -1) {

            baseTableText = fromAndJoinText;
            joinText = "";

        } else {

            baseTableText = fromAndJoinText.substring(
                    0,
                    joinStart
            ).strip();

            joinText = fromAndJoinText.substring(
                    joinStart
            ).strip();
        }

        List<String> projections = projectionParser.parse(
                projectionText
        );

        SelectTableReference baseTable = fromParser.parse(
                baseTableText
        );

        List<SelectJoinClause> joins = joinParser.parse(
                joinText
        );

        validateAliases(baseTable, joins);

        String clauseText = clausesStart < statement.length()
                ? statement.substring(clausesStart).strip()
                : "";

        Map<String, String> clauses = clauseParser.parse(
                clauseText
        );

        return ParsedStatement.builder(
                SqlStatementParser.StatementType.SELECT,
                statement
        )
                .projections(projections)
                .baseTable(baseTable)
                .joins(joins)
                .selectClauses(clauses)
                .build();
    }

    private int findFirstClausePosition(
            String sql,
            int start
    ) {

        int firstPosition = sql.length();

        for (String clause : SELECT_CLAUSES) {

            int position = SqlParserUtils.findKeyword(
                    sql,
                    clause,
                    start
            );

            if (position >= 0 && position < firstPosition) {
                firstPosition = position;
            }
        }

        return firstPosition;
    }

    private int findFirstJoinStart(String sql) {

        int joinPosition = SqlParserUtils.findKeyword(
                sql,
                "JOIN",
                0
        );

        if (joinPosition == -1) {
            return -1;
        }

        int position = joinPosition;

        while (position > 0
                && Character.isWhitespace(sql.charAt(position - 1))) {
            position--;
        }

        int wordEnd = position;

        while (position > 0
                && Character.isLetter(sql.charAt(position - 1))) {
            position--;
        }

        String previousWord = sql.substring(
                position,
                wordEnd
        );

        if (previousWord.equalsIgnoreCase("INNER")
                || previousWord.equalsIgnoreCase("LEFT")
                || previousWord.equalsIgnoreCase("RIGHT")
                || previousWord.equalsIgnoreCase("FULL")) {

            return position;
        }

        return joinPosition;
    }

    private void validateAliases(
            SelectTableReference baseTable,
            List<SelectJoinClause> joins
    ) {

        Map<String, Boolean> aliases = new LinkedHashMap<>();

        aliases.put(
                baseTable.getAlias().toLowerCase(Locale.ROOT),
                Boolean.TRUE
        );

        for (SelectJoinClause join : joins) {

            String alias = join.getTableReference()
                    .getAlias()
                    .toLowerCase(Locale.ROOT);

            if (aliases.putIfAbsent(alias, Boolean.TRUE) != null) {
                throw new IllegalArgumentException(
                        "Duplicate table alias: " + alias
                );
            }
        }
    }
}