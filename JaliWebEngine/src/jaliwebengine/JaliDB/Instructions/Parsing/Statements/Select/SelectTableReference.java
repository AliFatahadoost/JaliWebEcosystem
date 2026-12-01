package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;

import java.util.Objects;

public final class SelectTableReference {

    private final String tableName;
    private final String alias;

    public SelectTableReference(
            String tableName,
            String alias
    ) {

        SqlIdentifierValidator.validateIdentifier(
                tableName,
                "table name"
        );

        if (alias == null || alias.isBlank()) {
            throw new IllegalArgumentException(
                    "Table alias cannot be empty."
            );
        }

        SqlIdentifierValidator.validateIdentifier(
                alias,
                "table alias"
        );

        this.tableName = tableName;
        this.alias = alias;
    }

    public String getTableName() {
        return tableName;
    }

    public String getAlias() {
        return alias;
    }

    @Override
    public boolean equals(Object object) {

        if (this == object) {
            return true;
        }

        if (!(object instanceof SelectTableReference)) {
            return false;
        }

        SelectTableReference other =
                (SelectTableReference) object;

        return tableName.equalsIgnoreCase(other.tableName)
                && alias.equalsIgnoreCase(other.alias);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                tableName.toLowerCase(java.util.Locale.ROOT),
                alias.toLowerCase(java.util.Locale.ROOT)
        );
    }

    @Override
    public String toString() {
        return tableName + " AS " + alias;
    }
}