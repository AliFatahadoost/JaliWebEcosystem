package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.ConstraintsTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Templates.DataTypeTemplates;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TableInstructionHandler
        implements InstructionExecutionEngine.OperationHandler {

    private static final Pattern COLUMN_PATTERN = Pattern.compile(
            "^([A-Za-z_][A-Za-z0-9_]*)\\s+"
                    + "([A-Za-z]+(?:\\s*\\([^)]*\\))?)(.*)$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern IDENTITY_PATTERN = Pattern.compile(
            "^(identity|auto_increment|autoincrement)"
                    + "(?:\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\))?",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern RELATED_PATTERN = Pattern.compile(
            "^(?:related|references)\\s*\\(\\s*"
                    + "([A-Za-z_][A-Za-z0-9_]*)\\s*\\)",
            Pattern.CASE_INSENSITIVE
    );

    private final JaliDBMainEngine databaseEngine;

    public TableInstructionHandler(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;
    }

    // ---------------------------------------------------------
    // REGISTRATION
    // ---------------------------------------------------------

    public void registerWith(
            InstructionExecutionEngine executionEngine
    ) {

        if (executionEngine == null) {
            throw new IllegalArgumentException(
                    "Execution engine cannot be null."
            );
        }

        executionEngine.registerHandler(
                JaliInstruction.Operation.CREATE_TABLE,
                this
        );

        executionEngine.registerHandler(
                JaliInstruction.Operation.DROP_TABLE,
                this
        );
    }

    // ---------------------------------------------------------
    // INSTRUCTION EXECUTION
    // ---------------------------------------------------------

    @Override
    public InstructionExecutionResult execute(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            return InstructionExecutionResult.failure(
                    "Instruction cannot be null."
            );
        }

        try {

            String databaseName = instruction.getDatabaseName();
            String tableName = instruction.getTableName();

            if (databaseName == null || databaseName.isBlank()) {
                throw new IllegalArgumentException(
                        "Database name is required for table operations."
                );
            }

            if (tableName == null || tableName.isBlank()) {
                throw new IllegalArgumentException(
                        "Table name is required."
                );
            }

            // Resolve the database for this specific instruction.
            DataBaseTemplates database =
                    databaseEngine.getDatabase(databaseName);

            switch (instruction.getOperation()) {

                case CREATE_TABLE:

                    return createTable(
                            database,
                            instruction
                    );

                case DROP_TABLE:

                    database.dropTable(tableName);

                    return InstructionExecutionResult.success(
                            "Table '" + tableName
                                    + "' was dropped from database '"
                                    + databaseName + "'.",
                            0
                    );

                default:

                    throw new UnsupportedOperationException(
                            "Table handler does not support operation: "
                                    + instruction.getOperation()
                    );
            }

        } catch (Exception exception) {

            return InstructionExecutionResult.failure(
                    "Table operation failed: "
                            + exception.getMessage()
            );
        }
    }

    // ---------------------------------------------------------
    // CREATE TABLE
    // ---------------------------------------------------------

    private InstructionExecutionResult createTable(
            DataBaseTemplates database,
            JaliInstruction instruction
    ) throws Exception {

        List<ColumnTemplates> columns =
                new ArrayList<>();

        List<ConstraintsTemplates> constraints =
                new ArrayList<>();

        int definitionCount = getDefinitionCount(instruction);

        if (definitionCount <= 0) {
            throw new IllegalArgumentException(
                    "CREATE TABLE requires at least one column."
            );
        }

        // Parse every column definition.
        for (int i = 0; i < definitionCount; i++) {

            String definition = instruction.getArgument(
                    "columnDefinition." + i
            );

            if (definition == null || definition.isBlank()) {
                throw new IllegalArgumentException(
                        "Missing column definition at position " + i
                );
            }

            parseColumnDefinition(
                    definition,
                    columns,
                    constraints
            );
        }

        database.createTable(
                instruction.getTableName(),
                columns,
                constraints
        );

        return InstructionExecutionResult.success(
                "Table '" + instruction.getTableName()
                        + "' was created in database '"
                        + database.getDBName() + "'.",
                0
        );
    }

    private int getDefinitionCount(
            JaliInstruction instruction
    ) {

        String countText = instruction.getArgument(
                "columnDefinitionCount"
        );

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Column definition count is missing."
            );
        }

        try {

            int count = Integer.parseInt(countText);

            if (count < 0 || count > 10000) {
                throw new IllegalArgumentException(
                        "Invalid number of column definitions."
                );
            }

            return count;

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid column definition count.",
                    exception
            );
        }
    }

    // ---------------------------------------------------------
    // COLUMN DEFINITION PARSING
    // ---------------------------------------------------------

    private void parseColumnDefinition(
            String definition,
            List<ColumnTemplates> columns,
            List<ConstraintsTemplates> constraints
    ) throws Exception {

        Matcher matcher = COLUMN_PATTERN.matcher(
                definition.strip()
        );

        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "Invalid column definition: " + definition
            );
        }

        String columnName = matcher.group(1);

        String typeMetadata = matcher.group(2).strip();

        String remainingConstraints = matcher.group(3).strip();

        DataTypeTemplates dataType =
                DataTypeTemplates.loadDataTypeFromMetaData(
                        typeMetadata
                );

        ColumnTemplates column =
                new ColumnTemplates(
                        columnName,
                        dataType
                );

        columns.add(column);

        parseInlineConstraints(
                column,
                remainingConstraints,
                constraints
        );
    }

    // ---------------------------------------------------------
    // INLINE CONSTRAINT PARSING
    // ---------------------------------------------------------

    private void parseInlineConstraints(
            ColumnTemplates column,
            String remaining,
            List<ConstraintsTemplates> constraints
    ) {

        String input = remaining.strip();

        while (!input.isEmpty()) {

            String lower = input.toLowerCase(Locale.ROOT);

            // NOT NULL
            if (lower.startsWith("not null")) {

                constraints.add(
                        new ConstraintsTemplates(
                                "not null",
                                column
                        )
                );

                input = input.substring(8).strip();
                continue;
            }

            // PRIMARY KEY
            if (lower.startsWith("primary key")) {

                constraints.add(
                        new ConstraintsTemplates(
                                "primary key",
                                column
                        )
                );

                input = input.substring(11).strip();
                continue;
            }

            // UNIQUE
            if (lower.startsWith("unique")) {

                constraints.add(
                        new ConstraintsTemplates(
                                "unique",
                                column
                        )
                );

                input = input.substring(6).strip();
                continue;
            }

            // IDENTITY / AUTO_INCREMENT
            Matcher identityMatcher =
                    IDENTITY_PATTERN.matcher(input);

            if (identityMatcher.find()) {

                int startingValue = 1;
                int increment = 1;

                if (identityMatcher.group(2) != null) {

                    startingValue = Integer.parseInt(
                            identityMatcher.group(2)
                    );

                    increment = Integer.parseInt(
                            identityMatcher.group(3)
                    );
                }

                constraints.add(
                        new ConstraintsTemplates(
                                "identity",
                                column,
                                startingValue,
                                increment
                        )
                );

                input = input.substring(
                        identityMatcher.end()
                ).strip();

                continue;
            }

            // RELATED / REFERENCES
            Matcher relatedMatcher =
                    RELATED_PATTERN.matcher(input);

            if (relatedMatcher.find()) {

                constraints.add(
                        new ConstraintsTemplates(
                                "related",
                                column,
                                relatedMatcher.group(1)
                        )
                );

                input = input.substring(
                        relatedMatcher.end()
                ).strip();

                continue;
            }

            // CHECK is deliberately rejected until its SQL
            // expression grammar is integrated here.
            if (lower.startsWith("check")) {

                throw new UnsupportedOperationException(
                        "CHECK constraints are not yet supported "
                                + "by TableInstructionHandler."
                );
            }

            throw new UnsupportedOperationException(
                    "Unsupported constraint syntax: " + input
            );
        }
    }

    // ---------------------------------------------------------
    // ACCESSOR
    // ---------------------------------------------------------

    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}