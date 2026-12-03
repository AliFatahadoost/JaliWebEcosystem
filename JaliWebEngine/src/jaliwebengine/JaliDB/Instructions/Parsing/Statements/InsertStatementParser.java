package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class InsertStatementParser {

    public ParsedStatement parse(String sql) {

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

        // -------------------------------------------------
        // TABLE NAME AND COLUMN LIST
        // -------------------------------------------------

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

            if (column == null || column.isBlank()) {
                throw new IllegalArgumentException(
                        "INSERT column name cannot be empty."
                );
            }

            SqlIdentifierValidator.validateIdentifier(
                    column.strip(),
                    "column name"
            );
        }

        // -------------------------------------------------
        // FIND VALUES KEYWORD
        // -------------------------------------------------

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

        // -------------------------------------------------
        // EXTRACT ALL VALUE ROWS
        // -------------------------------------------------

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

        String valuesPart = sql.substring(
                valuesOpening
        ).strip();

        if (valuesPart.isEmpty()) {
            throw new IllegalArgumentException(
                    "INSERT must contain at least one VALUES row."
            );
        }

        /*
         * Split at top-level commas.
         *
         * Example:
         *
         * (1, `Alice`), (2, `Bob`)
         *
         * Produces:
         *
         * (1, `Alice`)
         * (2, `Bob`)
         *
         * Commas inside individual row parentheses
         * are not treated as row separators.
         */
        List<String> rowExpressions =
                SqlParserUtils.splitTopLevel(
                        valuesPart,
                        ','
                );

        if (rowExpressions.isEmpty()) {
            throw new IllegalArgumentException(
                    "INSERT must contain at least one VALUES row."
            );
        }

        List<List<String>> valueRows =
                new ArrayList<>();

        // -------------------------------------------------
        // PARSE EACH ROW
        // -------------------------------------------------

        for (int rowIndex = 0;
             rowIndex < rowExpressions.size();
             rowIndex++) {

            String rowExpression =
                    rowExpressions.get(rowIndex).strip();

            if (rowExpression.isEmpty()) {
                throw new IllegalArgumentException(
                        "INSERT contains an empty VALUES row at position "
                                + rowIndex
                );
            }

            if (rowExpression.charAt(0) != '(') {
                throw new IllegalArgumentException(
                        "Each INSERT VALUES row must begin with '('."
                );
            }

            int rowClosing =
                    SqlParserUtils.findMatchingParenthesis(
                            rowExpression,
                            0
                    );

            if (rowClosing == -1) {
                throw new IllegalArgumentException(
                        "Unclosed VALUES row at position "
                                + rowIndex
                );
            }

            if (rowClosing != rowExpression.length() - 1) {
                throw new IllegalArgumentException(
                        "Unexpected content after VALUES row at position "
                                + rowIndex
                );
            }

            String rowValuesPart =
                    rowExpression.substring(
                            1,
                            rowClosing
                    );

            List<String> rowValues =
                    SqlParserUtils.splitTopLevel(
                            rowValuesPart,
                            ','
                    );

            if (rowValues.size() != columns.size()) {
                throw new IllegalArgumentException(
                        "INSERT column count does not match value count "
                                + "in VALUES row "
                                + (rowIndex + 1)
                                + ". Expected "
                                + columns.size()
                                + " but received "
                                + rowValues.size()
                                + "."
                );
            }

            for (int valueIndex = 0;
                 valueIndex < rowValues.size();
                 valueIndex++) {

                String value = rowValues.get(valueIndex);

                if (value == null || value.isBlank()) {
                    throw new IllegalArgumentException(
                            "INSERT contains an empty value at row "
                                    + (rowIndex + 1)
                                    + ", column "
                                    + (valueIndex + 1)
                    );
                }

                rowValues.set(
                        valueIndex,
                        value.strip()
                );
            }

            valueRows.add(rowValues);
        }

        // -------------------------------------------------
        // BUILD PARSED STATEMENT
        // -------------------------------------------------

        return ParsedStatement.builder(
                        SqlStatementParser.StatementType.INSERT,
                        sql
                )
                .tableName(tableName)
                .addColumns(columns)
                .valueRows(valueRows)
                .build();
    }
}