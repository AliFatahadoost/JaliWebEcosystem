package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;

import java.util.Locale;

public final class SelectFromParser {

    public SelectTableReference parse(String fromClause) {

        if (fromClause == null || fromClause.isBlank()) {
            throw new IllegalArgumentException(
                    "FROM clause cannot be empty."
            );
        }

        String[] parts = fromClause.strip().split("\\s+");

        String tableName;
        String alias;

        if (parts.length == 1) {

            tableName = parts[0];
            alias = tableName;

        } else if (parts.length == 2) {

            tableName = parts[0];
            alias = parts[1];

        } else if (parts.length == 3
                && parts[1].equalsIgnoreCase("AS")) {

            tableName = parts[0];
            alias = parts[2];

        } else {

            throw new IllegalArgumentException(
                    "Invalid FROM table reference: " + fromClause
            );
        }

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        SqlIdentifierValidator.validateIdentifier(
                alias,
                "table alias"
        );

        return new SelectTableReference(
                tableName,
                alias
        );
    }
}