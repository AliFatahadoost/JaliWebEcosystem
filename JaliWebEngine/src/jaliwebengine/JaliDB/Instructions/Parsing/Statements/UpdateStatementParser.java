package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.SqlWhereParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.List;
import java.util.Locale;

public final class UpdateStatementParser {

    private final SqlWhereParser whereParser;

    public UpdateStatementParser() {
        this.whereParser = new SqlWhereParser();
    }

    public ParsedStatement parse(
            String sql
    ) throws Exception {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "UPDATE statement cannot be empty."
            );
        }

        int setPosition = SqlParserUtils.findKeyword(
                sql,
                "SET",
                6
        );

        if (setPosition == -1) {
            throw new IllegalArgumentException(
                    "UPDATE must contain SET."
            );
        }

        String tableName = sql.substring(
                6,
                setPosition
        ).strip();

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        int assignmentStart = setPosition + 3;

        int wherePosition = SqlParserUtils.findKeyword(
                sql,
                "WHERE",
                assignmentStart
        );

        String assignmentsPart;

        if (wherePosition == -1) {

            assignmentsPart = sql.substring(
                    assignmentStart
            ).strip();

        } else {

            assignmentsPart = sql.substring(
                    assignmentStart,
                    wherePosition
            ).strip();
        }

        if (assignmentsPart.isEmpty()) {
            throw new IllegalArgumentException(
                    "UPDATE must contain at least one assignment."
            );
        }

        List<String> assignments =
                SqlParserUtils.splitTopLevel(
                        assignmentsPart,
                        ','
                );

        ParsedStatement.Builder builder =
                ParsedStatement.builder(
                        SqlStatementParser.StatementType.UPDATE,
                        sql
                );

        builder.tableName(tableName);

        for (String assignment : assignments) {

            int equalsPosition =
                    SqlParserUtils.findOperatorOutsideStrings(
                            assignment,
                            "="
                    );

            if (equalsPosition == -1) {
                throw new IllegalArgumentException(
                        "Invalid UPDATE assignment: " + assignment
                );
            }

            String column = assignment.substring(
                    0,
                    equalsPosition
            ).strip();

            String value = assignment.substring(
                    equalsPosition + 1
            ).strip();

            SqlIdentifierValidator.validateIdentifier(
                    column,
                    "column name"
            );

            if (value.isEmpty()) {
                throw new IllegalArgumentException(
                        "UPDATE assignment has an empty value."
                );
            }

            String normalizedColumn =
                    column.toLowerCase(Locale.ROOT);

            builder.assignment(
                    normalizedColumn,
                    value
            );
        }

        if (wherePosition != -1) {

            SqlWhereParser.ParsedWhere where =
                    whereParser.parse(sql);

            builder.where(
                    where.getCondition(),
                    where.getExpression()
            );
        }

        return builder.build();
    }
}