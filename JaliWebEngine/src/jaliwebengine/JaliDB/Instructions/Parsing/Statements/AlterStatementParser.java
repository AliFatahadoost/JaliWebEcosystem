package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.Locale;

public final class AlterStatementParser {

    public ParsedStatement parse(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "ALTER statement cannot be empty."
            );
        }

        if (!sql.toUpperCase(Locale.ROOT)
                .startsWith("ALTER TABLE ")) {

            throw new IllegalArgumentException(
                    "Expected ALTER TABLE."
            );
        }

        String remaining = sql.substring(12).strip();

        int addPosition = SqlParserUtils.findKeyword(
                remaining,
                "ADD",
                0
        );

        int dropPosition = SqlParserUtils.findKeyword(
                remaining,
                "DROP",
                0
        );

        if (addPosition == -1 && dropPosition == -1) {
            throw new IllegalArgumentException(
                    "Expected ADD or DROP in ALTER TABLE statement."
            );
        }

        boolean isAdd = addPosition != -1
                && (dropPosition == -1 || addPosition < dropPosition);

        int operationPosition = isAdd ? addPosition : dropPosition;

        String tableName = remaining.substring(
                0,
                operationPosition
        ).strip();

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        int keywordLength = isAdd ? 3 : 4;

        String columnDefinition = remaining.substring(
                operationPosition + keywordLength
        ).strip();

        // Support optional COLUMN keyword.
        if (columnDefinition.toUpperCase(Locale.ROOT)
                .startsWith("COLUMN")
                && (columnDefinition.length() == 6
                || Character.isWhitespace(columnDefinition.charAt(6)))) {

            columnDefinition = columnDefinition.substring(6).strip();
        }

        if (columnDefinition.isBlank()) {
            throw new IllegalArgumentException(
                    "ALTER TABLE requires a column definition."
            );
        }

        SqlStatementParser.AlterOperation operation;

        if (isAdd) {
            operation = SqlStatementParser.AlterOperation.ADD_COLUMN;
        } else {
            operation = SqlStatementParser.AlterOperation.DROP_COLUMN;

            SqlIdentifierValidator.validateIdentifier(
                    columnDefinition,
                    "column name"
            );
        }

        return ParsedStatement.builder(
                SqlStatementParser.StatementType.ALTER_TABLE,
                sql
        )
                .tableName(tableName)
                .alterOperation(operation)
                .columnDefinition(columnDefinition)
                .build();
    }
}