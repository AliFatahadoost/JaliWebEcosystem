package jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution;

import jaliwebengine.JaliDB.Instructions.JaliInstruction;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SelectJoinProjectionResolver {

    public static final class Projection {

        private final String outputName;
        private final String columnKey;

        public Projection(String outputName, String columnKey) {

            if (outputName == null || outputName.isBlank()) {
                throw new IllegalArgumentException(
                        "Projection output name cannot be empty."
                );
            }

            if (columnKey == null || columnKey.isBlank()) {
                throw new IllegalArgumentException(
                        "Projection column key cannot be empty."
                );
            }

            this.outputName = outputName;
            this.columnKey = columnKey;
        }

        public String getOutputName() {
            return outputName;
        }

        public String getColumnKey() {
            return columnKey;
        }
    }

    public SelectJoinProjectionResolver() {
    }

    public List<Projection> resolve(
            JaliInstruction instruction,
            String baseTable,
            String joinedTable,
            String baseAlias,
            String joinedAlias,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        validateName(baseTable, "Base table");
        validateName(joinedTable, "Joined table");
        validateName(baseAlias, "Base alias");
        validateName(joinedAlias, "Joined alias");

        if (baseSchema == null || joinedSchema == null) {
            throw new IllegalArgumentException(
                    "JOIN schemas cannot be null."
            );
        }

        String countText =
                instruction.getArgument("columnCount");

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Missing SELECT column count."
            );
        }

        int count;

        try {
            count = Integer.parseInt(countText);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Invalid SELECT column count.",
                    exception
            );
        }

        if (count <= 0 || count > 10000) {
            throw new IllegalArgumentException(
                    "SELECT requires at least one valid column."
            );
        }

        List<Projection> result = new ArrayList<>();

        if (count == 1
                && "*".equals(
                        instruction.getArgument("column.0").strip()
                )) {

            addWildcardColumns(
                    result,
                    baseTable,
                    baseSchema
            );

            addWildcardColumns(
                    result,
                    joinedTable,
                    joinedSchema
            );

            if (result.isEmpty()) {
                throw new IllegalArgumentException(
                        "JOIN SELECT contains no selectable columns."
                );
            }

            return result;
        }

        for (int i = 0; i < count; i++) {

            String requested =
                    instruction.getArgument("column." + i);

            if (requested == null || requested.isBlank()) {
                throw new IllegalArgumentException(
                        "Missing JOIN SELECT column at position " + i
                );
            }

            String normalized = requested.strip();

            String resolved = resolveColumnKey(
                    normalized,
                    baseTable,
                    joinedTable,
                    baseAlias,
                    joinedAlias,
                    baseSchema,
                    joinedSchema
            );

            for (Projection existing : result) {

                if (existing.getColumnKey()
                        .equalsIgnoreCase(resolved)) {

                    throw new IllegalArgumentException(
                            "Duplicate JOIN SELECT column: " + requested
                    );
                }
            }

            result.add(
                    new Projection(normalized, resolved)
            );
        }

        return result;
    }

    private String resolveColumnKey(
            String requested,
            String baseTable,
            String joinedTable,
            String baseAlias,
            String joinedAlias,
            Map<String, String> baseSchema,
            Map<String, String> joinedSchema
    ) {

        int separator = requested.indexOf('.');

        if (separator >= 0) {

            if (separator != requested.lastIndexOf('.')
                    || separator == 0
                    || separator == requested.length() - 1) {

                throw new IllegalArgumentException(
                        "Invalid qualified SELECT column: " + requested
                );
            }

            String qualifier =
                    requested.substring(0, separator).strip();

            String column =
                    requested.substring(separator + 1).strip();

            if (qualifier.equalsIgnoreCase(baseTable)
                    || qualifier.equalsIgnoreCase(baseAlias)) {

                String actual = resolveActualColumn(
                        column,
                        baseSchema
                );

                return buildColumnKey(baseTable, actual);
            }

            if (qualifier.equalsIgnoreCase(joinedTable)
                    || qualifier.equalsIgnoreCase(joinedAlias)) {

                String actual = resolveActualColumn(
                        column,
                        joinedSchema
                );

                return buildColumnKey(joinedTable, actual);
            }

            throw new IllegalArgumentException(
                    "Unknown SELECT table or alias: " + qualifier
            );
        }

        boolean inBase = containsColumn(requested, baseSchema);
        boolean inJoined = containsColumn(requested, joinedSchema);

        if (inBase && inJoined) {
            throw new IllegalArgumentException(
                    "Ambiguous SELECT column: " + requested
                            + ". Qualify it with its table name or alias."
            );
        }

        if (!inBase && !inJoined) {
            throw new IllegalArgumentException(
                    "Unknown SELECT column: " + requested
            );
        }

        if (inBase) {
            return buildColumnKey(
                    baseTable,
                    resolveActualColumn(requested, baseSchema)
            );
        }

        return buildColumnKey(
                joinedTable,
                resolveActualColumn(requested, joinedSchema)
        );
    }

    private String resolveActualColumn(
            String requested,
            Map<String, String> schema
    ) {

        String actual = null;

        for (Map.Entry<String, String> entry : schema.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {

                actual = entry.getValue();
                break;
            }
        }

        if (actual == null) {
            throw new IllegalArgumentException(
                    "Unknown SELECT column: " + requested
            );
        }

        if (isSystemColumn(actual)) {
            throw new IllegalArgumentException(
                    "System columns cannot be selected: " + requested
            );
        }

        return actual;
    }

    private boolean containsColumn(
            String requested,
            Map<String, String> schema
    ) {

        for (Map.Entry<String, String> entry : schema.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {
                return true;
            }
        }

        return false;
    }

    private void addWildcardColumns(
            List<Projection> result,
            String tableName,
            Map<String, String> schema
    ) {

        for (Map.Entry<String, String> column : schema.entrySet()) {

            String actualName = column.getValue();

            if (isSystemColumn(actualName)) {
                continue;
            }

            String key = buildColumnKey(
                    tableName,
                    actualName
            );

            result.add(
                    new Projection(key, key)
            );
        }
    }

    private String buildColumnKey(
            String tableName,
            String columnName
    ) {

        return tableName.toLowerCase(Locale.ROOT)
                + "."
                + columnName.toLowerCase(Locale.ROOT);
    }

    private boolean isSystemColumn(String columnName) {

        return columnName.toLowerCase(Locale.ROOT)
                .startsWith("system_made_");
    }

    private void validateName(
            String value,
            String description
    ) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    description + " cannot be empty."
            );
        }
    }
}