package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;

import java.util.Locale;

public final class DropStatementParser {

    public ParsedStatement parse(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "DROP statement cannot be empty."
            );
        }

        String upper = sql.toUpperCase(Locale.ROOT);

        // DROP DATABASE
        if (upper.startsWith("DROP DATABASE ")) {

            String databaseName = sql.substring(14).strip();

            SqlIdentifierValidator.validateIdentifier(
                    databaseName,
                    "database name"
            );

            return ParsedStatement.builder(
                    SqlStatementParser.StatementType.DROP_DATABASE,
                    sql
            )
                    .databaseName(databaseName)
                    .build();
        }

        // DROP TABLE
        if (upper.startsWith("DROP TABLE ")) {

            String tableName = sql.substring(11).strip();

            SqlIdentifierValidator.validateIdentifier(
                    tableName,
                    "table name"
            );

            return ParsedStatement.builder(
                    SqlStatementParser.StatementType.DROP_TABLE,
                    sql
            )
                    .tableName(tableName)
                    .build();
        }

        throw new IllegalArgumentException(
                "Unsupported DROP statement."
        );
    }
}