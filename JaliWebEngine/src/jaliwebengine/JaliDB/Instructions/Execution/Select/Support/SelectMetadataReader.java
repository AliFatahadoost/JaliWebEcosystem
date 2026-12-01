package jaliwebengine.JaliDB.Instructions.Execution.Select.Support;

import jaliwebengine.JaliDB.Instructions.JaliInstruction;

import java.util.LinkedHashMap;
import java.util.Map;

public final class SelectMetadataReader {

    public SelectMetadataReader() {
    }

    /**
     * Reads and validates the SELECT column count.
     */
    public int getSelectCount(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        String countText =
                instruction.getArgument("columnCount");

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Missing SELECT column count."
            );
        }

        try {

            int count = Integer.parseInt(countText);

            if (count < 0 || count > 10000) {
                throw new IllegalArgumentException(
                        "Invalid SELECT column count."
                );
            }

            return count;

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid SELECT column count.",
                    exception
            );
        }
    }

    /**
     * Reads and validates additional clause metadata.
     */
    public Map<String, String> readAdditionalClauses(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        String countText =
                instruction.getArgument("additionalClauseCount");

        if (countText == null) {
            return new LinkedHashMap<>();
        }

        int count;

        try {

            count = Integer.parseInt(countText);

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid additional clause count.",
                    exception
            );
        }

        if (count < 0 || count > 10000) {
            throw new IllegalArgumentException(
                    "Invalid additional clause count."
            );
        }

        Map<String, String> clauses =
                new LinkedHashMap<>();

        for (int i = 0; i < count; i++) {

            String key = instruction.getArgument(
                    "additionalClause." + i + ".key"
            );

            String value = instruction.getArgument(
                    "additionalClause." + i + ".value"
            );

            if (key == null || value == null) {
                throw new IllegalArgumentException(
                        "Incomplete additional clause metadata."
                );
            }

            if (clauses.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException(
                        "Duplicate additional clause: " + key
                );
            }
        }

        return clauses;
    }

    /**
     * Determines whether the instruction contains JOIN metadata.
     */
    public boolean hasJoinMetadata(
            JaliInstruction instruction
    ) {

        return readAdditionalClauses(instruction)
                .containsKey("joinType");
    }

    /**
     * Reads and validates the hasWhere argument.
     */
    public boolean hasWhere(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        String hasWhereText =
                instruction.getArgument("hasWhere");

        if (hasWhereText == null
                || (!hasWhereText.equalsIgnoreCase("true")
                && !hasWhereText.equalsIgnoreCase("false"))) {

            throw new IllegalArgumentException(
                    "Invalid SELECT WHERE metadata."
            );
        }

        return Boolean.parseBoolean(hasWhereText);
    }
}