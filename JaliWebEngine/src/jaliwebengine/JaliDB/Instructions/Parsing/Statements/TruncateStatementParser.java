package jaliwebengine.JaliDB.Instructions.Parsing.Statements;

import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;

import java.util.Locale;

public final class TruncateStatementParser {

    public ParsedStatement parse(String sql) {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "TRUNCATE statement cannot be empty."
            );
        }

        if (!sql.toUpperCase(Locale.ROOT)
                .startsWith("TRUNCATE TABLE ")) {

            throw new IllegalArgumentException(
                    "Expected TRUNCATE TABLE."
            );
        }

        String tableName = sql.substring(15).strip();

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        return ParsedStatement.builder(
                SqlStatementParser.StatementType.TRUNCATE_TABLE,
                sql
        )
                .tableName(tableName)
                .build();
    }
}