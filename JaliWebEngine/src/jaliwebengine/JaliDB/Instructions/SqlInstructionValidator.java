package jaliwebengine.JaliDB.Instructions;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SqlInstructionValidator {

    private static final Pattern PARAMETER_PATTERN =
            Pattern.compile("enc\\(#([0-9]+)\\)");

    /**
     * Validates an instruction before it enters the
     * optimizer and worker pipeline.
     */
    public void validate(JaliInstruction instruction) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        validateOperation(instruction);
        validateNames(instruction);
        validateArguments(instruction);
        validateParameters(instruction);
    }


    private void validateOperation(JaliInstruction instruction) {

        if (instruction.getOperation() == null) {
            throw new IllegalArgumentException(
                    "Instruction operation cannot be null."
            );
        }
    }


    /**
     * Validates database and table identifiers.
     */
    private void validateNames(JaliInstruction instruction) {

        JaliInstruction.Operation operation =
                instruction.getOperation();

        String databaseName = instruction.getDatabaseName();
        String tableName = instruction.getTableName();

        switch (operation) {

            case CREATE_DATABASE:
            case DROP_DATABASE:

                requireName(databaseName, "Database name");

                if (tableName != null && !tableName.isBlank()) {
                    throw new IllegalArgumentException(
                            "Database-level instructions cannot specify a table name."
                    );
                }

                break;

            case CREATE_TABLE:
            case DROP_TABLE:
            case TRUNCATE_TABLE:
            case ALTER_ADD_COLUMN:
            case ALTER_DROP_COLUMN:
            case INSERT:
            case UPDATE:
            case SELECT:
            case DELETE:
                
                requireName(databaseName, "Database name");
                requireName(tableName, "Table name");

                break;

            default:

                throw new IllegalArgumentException(
                        "Unsupported instruction operation: " + operation
                );
        }
    }


    /**
     * Validates the instruction argument map.
     */
    private void validateArguments(JaliInstruction instruction) {

        Map<String, String> arguments =
                instruction.getArguments();

        if (arguments == null) {
            throw new IllegalArgumentException(
                    "Instruction arguments cannot be null."
            );
        }

        String encodedSql = arguments.get("encodedSql");

        if (encodedSql == null || encodedSql.isBlank()) {
            throw new IllegalArgumentException(
                    "Instruction must contain encodedSql."
            );
        }

        String statementType = arguments.get("statementType");

        if (statementType == null || statementType.isBlank()) {
            throw new IllegalArgumentException(
                    "Instruction must contain statementType."
            );
        }

        JaliInstruction.Operation operation =
                instruction.getOperation();

        if (operation == JaliInstruction.Operation.ALTER_ADD_COLUMN
                || operation == JaliInstruction.Operation.ALTER_DROP_COLUMN) {

            String alterOperation = arguments.get("alterOperation");
            String columnName = arguments.get("columnName");

            if (alterOperation == null || alterOperation.isBlank()) {
                throw new IllegalArgumentException(
                        "ALTER TABLE instruction requires alterOperation."
                );
            }

            if (columnName == null || columnName.isBlank()) {
                throw new IllegalArgumentException(
                        "ALTER TABLE instruction requires columnName."
                );
            }
        }

        if (operation == JaliInstruction.Operation.CREATE_TABLE) {

            String countValue =
                    arguments.get("columnDefinitionCount");

            if (countValue == null) {
                throw new IllegalArgumentException(
                        "CREATE TABLE instruction requires column definitions."
                );
            }

            int columnCount;

            try {
                columnCount = Integer.parseInt(countValue);

            } catch (NumberFormatException exception) {

                throw new IllegalArgumentException(
                        "Invalid CREATE TABLE column definition count.",
                        exception
                );
            }

            if (columnCount <= 0) {
                throw new IllegalArgumentException(
                        "CREATE TABLE must define at least one column."
                );
            }

            for (int i = 0; i < columnCount; i++) {

                String definition =
                        arguments.get("columnDefinition." + i);

                if (definition == null || definition.isBlank()) {
                    throw new IllegalArgumentException(
                            "Missing CREATE TABLE column definition at index "
                                    + i + "."
                    );
                }
            }
        }
    }


    /**
     * Validates parameter markers against the supplied parameter list.
     *
     * Parameter numbering starts at 1.
     */
    private void validateParameters(JaliInstruction instruction) {

        Map<String, String> arguments =
                instruction.getArguments();

        List<String> parameters =
                instruction.getParameters();

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Instruction parameters cannot be null."
            );
        }

        String encodedSql = arguments.get("encodedSql");

        Matcher matcher =
                PARAMETER_PATTERN.matcher(encodedSql);

        Set<Integer> referencedParameters = new HashSet<>();

        while (matcher.find()) {

            int parameterIndex;

            try {

                parameterIndex = Integer.parseInt(
                        matcher.group(1)
                );

            } catch (NumberFormatException exception) {

                throw new IllegalArgumentException(
                        "Invalid SQL parameter marker: "
                                + matcher.group(),
                        exception
                );
            }

            if (parameterIndex < 1
                    || parameterIndex > parameters.size()) {

                throw new IllegalArgumentException(
                        "SQL parameter marker enc(#"
                                + parameterIndex
                                + ") has no matching parameter."
                );
            }

            referencedParameters.add(parameterIndex);
        }

        if (referencedParameters.size() != parameters.size()) {
            throw new IllegalArgumentException(
                    "Parameter count does not match SQL parameter markers."
            );
        }

        for (int i = 1; i <= parameters.size(); i++) {

            if (!referencedParameters.contains(i)) {
                throw new IllegalArgumentException(
                        "Missing SQL parameter marker enc(#" + i + ")."
                );
            }
        }
    }


    /**
     * Checks whether a required name is present.
     */
    private void requireName(
            String value,
            String description
    ) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    description + " cannot be empty."
            );
        }
    }


    /**
     * Convenience method for checking an instruction
     * without allowing validation exceptions to escape.
     */
    public boolean isValid(JaliInstruction instruction) {

        try {

            validate(instruction);
            return true;

        } catch (IllegalArgumentException exception) {

            return false;
        }
    }
}