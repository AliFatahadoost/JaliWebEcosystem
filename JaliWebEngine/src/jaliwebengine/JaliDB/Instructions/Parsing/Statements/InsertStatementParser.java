package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;

import java.util.List;
import java.util.Locale;

public final class InsertStatementParser {

    public ParsedStatement parse(
            String sql
    ) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "INSERT statement cannot be empty."
            );
        }

        String upper = sql.toUpperCase(Locale.ROOT);

        if (!upper.startsWith("INSERT INTO ")) {
            throw new IllegalArgumentException(
                    "Expected INSERT INTO."
            );
        }

        int intoPosition = 11;

        int openingParenthesis =
                SqlParserUtils.findCharacterOutsideStrings(
                        sql,
                        '(',
                        intoPosition
                );

        if (openingParenthesis == -1) {
            throw new IllegalArgumentException(
                    "INSERT must specify its columns."
            );
        }

        String tableName = sql.substring(
                intoPosition,
                openingParenthesis
        ).strip();

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        int closingParenthesis =
                SqlParserUtils.findMatchingParenthesis(
                        sql,
                        openingParenthesis
                );

        if (closingParenthesis == -1) {
            throw new IllegalArgumentException(
                    "Unclosed column list in INSERT."
            );
        }

        String columnPart = sql.substring(
                openingParenthesis + 1,
                closingParenthesis
        );

        List<String> columns =
                SqlParserUtils.splitTopLevel(
                        columnPart,
                        ','
                );

        if (columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "INSERT must contain at least one column."
            );
        }

        for (String column : columns) {

            SqlIdentifierValidator.validateIdentifier(
                    column.strip(),
                    "column name"
            );
        }

        int valuesPosition =
                SqlParserUtils.findKeyword(
                        sql,
                        "VALUES",
                        closingParenthesis + 1
                );

        if (valuesPosition == -1) {
            throw new IllegalArgumentException(
                    "INSERT must contain VALUES."
            );
        }

        int valuesOpening =
                SqlParserUtils.findCharacterOutsideStrings(
                        sql,
                        '(',
                        valuesPosition + 6
                );

        if (valuesOpening == -1) {
            throw new IllegalArgumentException(
                    "INSERT VALUES must contain parentheses."
            );
        }

        int valuesClosing =
                SqlParserUtils.findMatchingParenthesis(
                        sql,
                        valuesOpening
                );

        if (valuesClosing == -1) {
            throw new IllegalArgumentException(
                    "Unclosed VALUES list."
            );
        }

        String valuesPart = sql.substring(
                valuesOpening + 1,
                valuesClosing
        );

        List<String> values =
                SqlParserUtils.splitTopLevel(
                        valuesPart,
                        ','
                );

        if (columns.size() != values.size()) {
            throw new IllegalArgumentException(
                    "INSERT column count does not match value count."
            );
        }

        String trailing = sql.substring(
                valuesClosing + 1
        ).strip();

        if (!trailing.isEmpty()) {
            throw new IllegalArgumentException(
                    "Unexpected content after INSERT VALUES: "
                            + trailing
            );
        }

        return ParsedStatement.builder(
                        SqlStatementParser.StatementType.INSERT,
                        sql
                )
                .tableName(tableName)
                .addColumns(columns)
                .addValues(values)
                .build();
    }
}