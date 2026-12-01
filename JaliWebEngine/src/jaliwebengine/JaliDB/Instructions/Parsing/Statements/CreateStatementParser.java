package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.List;
import java.util.Locale;

public final class CreateStatementParser {

    public ParsedStatement parse(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "CREATE statement cannot be empty."
            );
        }

        String upper = sql.toUpperCase(Locale.ROOT);

        // CREATE DATABASE
        if (upper.startsWith("CREATE DATABASE ")) {

            String databaseName = sql.substring(16).strip();

            SqlIdentifierValidator.validateIdentifier(
                    databaseName,
                    "database name"
            );

            return ParsedStatement.builder(
                    SqlStatementParser.StatementType.CREATE_DATABASE,
                    sql
            )
                    .databaseName(databaseName)
                    .build();
        }

        // CREATE TABLE
        if (!upper.startsWith("CREATE TABLE ")) {
            throw new IllegalArgumentException(
                    "Unsupported CREATE statement."
            );
        }

        int opening = SqlParserUtils.findCharacterOutsideStrings(
                sql,
                '(',
                13
        );

        if (opening == -1) {
            throw new IllegalArgumentException(
                    "CREATE TABLE requires column definitions."
            );
        }

        int closing = SqlParserUtils.findMatchingParenthesis(
                sql,
                opening
        );

        if (closing == -1) {
            throw new IllegalArgumentException(
                    "Unclosed CREATE TABLE definition."
            );
        }

        String tableName = sql.substring(
                13,
                opening
        ).strip();

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        String definitions = sql.substring(
                opening + 1,
                closing
        );

        List<String> columnDefinitions =
                SqlParserUtils.splitTopLevel(
                        definitions,
                        ','
                );

        if (columnDefinitions.isEmpty()) {
            throw new IllegalArgumentException(
                    "CREATE TABLE requires at least one column."
            );
        }

        for (String definition : columnDefinitions) {

            if (definition.isBlank()) {
                throw new IllegalArgumentException(
                        "Empty column definition in CREATE TABLE."
                );
            }
        }

        if (!sql.substring(closing + 1).isBlank()) {
            throw new IllegalArgumentException(
                    "Unexpected content after CREATE TABLE definition."
            );
        }

        return ParsedStatement.builder(
                SqlStatementParser.StatementType.CREATE_TABLE,
                sql
        )
                .tableName(tableName)
                .addColumnDefinitions(columnDefinitions)
                .build();
    }
}