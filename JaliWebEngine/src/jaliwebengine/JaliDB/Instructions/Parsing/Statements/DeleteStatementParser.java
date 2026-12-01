package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.SqlWhereParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

public final class DeleteStatementParser {

    private final SqlWhereParser whereParser;

    public DeleteStatementParser() {
        this.whereParser = new SqlWhereParser();
    }

    public ParsedStatement parse(
            String sql
    ) throws Exception {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "DELETE statement cannot be empty."
            );
        }

        if (!sql.toUpperCase(java.util.Locale.ROOT)
                .startsWith("DELETE FROM ")) {

            throw new IllegalArgumentException(
                    "Expected DELETE FROM."
            );
        }

        String remaining = sql.substring(12).strip();

        int wherePosition = SqlParserUtils.findKeyword(
                remaining,
                "WHERE",
                0
        );

        String tableName;

        if (wherePosition == -1) {
            tableName = remaining;
        } else {
            tableName = remaining.substring(
                    0,
                    wherePosition
            ).strip();
        }

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        ParsedStatement.Builder builder =
                ParsedStatement.builder(
                        SqlStatementParser.StatementType.DELETE,
                        sql
                );

        builder.tableName(tableName);

        if (wherePosition != -1) {

            SqlWhereParser.ParsedWhere where =
                    whereParser.parse(
                            "SELECT * FROM " + remaining
                    );

            builder.where(
                    where.getCondition(),
                    where.getExpression()
            );
        }

        return builder.build();
    }
}