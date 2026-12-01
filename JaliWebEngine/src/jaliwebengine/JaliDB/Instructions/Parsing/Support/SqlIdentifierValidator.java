package jaliwebengine.JaliDB.Instructions.Parsing.Support;

public final class SqlIdentifierValidator {

    private SqlIdentifierValidator() {
        throw new UnsupportedOperationException(
                "Utility class cannot be instantiated."
        );
    }

    public static void validateIdentifier(
            String identifier,
            String description
    ) {

        if (identifier == null || identifier.isBlank()) {
            throw new IllegalArgumentException(
                    "Invalid " + description + "."
            );
        }

        if (!identifier.matches(
                "[A-Za-z_][A-Za-z0-9_.$]*")) {

            throw new IllegalArgumentException(
                    "Invalid " + description + ": " + identifier
            );
        }
    }
}