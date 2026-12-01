package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlIdentifierValidator;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;

import java.util.ArrayList;
import java.util.List;

public final class SelectProjectionParser {

    public List<String> parse(String projectionClause) {

        if (projectionClause == null || projectionClause.isBlank()) {
            throw new IllegalArgumentException(
                    "SELECT projection cannot be empty."
            );
        }

        List<String> projections = new ArrayList<>();

        List<String> parts = SqlParserUtils.splitTopLevel(
                projectionClause,
                ','
        );

        for (String part : parts) {

            String projection = part.strip();

            if (projection.isEmpty()) {
                throw new IllegalArgumentException(
                        "SELECT projection contains an empty column."
                );
            }

            projections.add(
                    validateProjection(projection)
            );
        }

        return List.copyOf(projections);
    }

    private String validateProjection(String projection) {

        int asPosition = SqlParserUtils.findKeyword(
                projection,
                "AS",
                0
        );

        if (asPosition != -1) {

            String expression = projection.substring(
                    0,
                    asPosition
            ).strip();

            String alias = projection.substring(
                    asPosition + 2
            ).strip();

            if (expression.isEmpty() || alias.isEmpty()) {
                throw new IllegalArgumentException(
                        "Invalid SELECT column alias: " + projection
                );
            }

            SqlIdentifierValidator.validateIdentifier(
                    alias,
                    "column alias"
            );

            return expression + " AS " + alias;
        }

        return projection;
    }
}