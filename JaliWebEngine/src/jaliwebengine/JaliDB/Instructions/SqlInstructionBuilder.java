package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class SqlInstructionBuilder {

    private final SqlStatementParser statementParser;

    public SqlInstructionBuilder() {
        this.statementParser = new SqlStatementParser();
    }

    // ---------------------------------------------------------
    // PUBLIC BUILD METHODS
    // ---------------------------------------------------------

    public JaliInstruction build(String sql) throws Exception {

        SqlStatementParser.ParsedStatement statement =
                statementParser.parse(sql);

        return build(statement, new ArrayList<>(), null);
    }

    public JaliInstruction build(
            String sql,
            List<String> parameters
    ) throws Exception {

        SqlStatementParser.ParsedStatement statement =
                statementParser.parse(sql);

        return build(statement, parameters, null);
    }

    /**
     * Builds an instruction using an explicit database context.
     *
     * The database context belongs to this instruction only.
     * It is never stored as shared mutable state.
     */
    public JaliInstruction build(
            String sql,
            List<String> parameters,
            String databaseName
    ) throws Exception {

        SqlStatementParser.ParsedStatement statement =
                statementParser.parse(sql);

        return build(statement, parameters, databaseName);
    }

    /**
     * Builds an instruction from an already parsed statement.
     */
    public JaliInstruction build(
            SqlStatementParser.ParsedStatement statement,
            List<String> parameters
    ) throws Exception {

        return build(statement, parameters, null);
    }

    /**
     * Builds an instruction with an explicit database context.
     */
    public JaliInstruction build(
            SqlStatementParser.ParsedStatement statement,
            List<String> parameters,
            String databaseContext
    ) throws Exception {

        Objects.requireNonNull(
                statement,
                "Parsed statement cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        JaliInstruction.Operation operation;

        if (statement.getType()
                == SqlStatementParser.StatementType.ALTER_TABLE) {

            operation = mapAlterOperation(statement);

        } else {

            operation = mapOperation(statement.getType());
        }

        String instructionDatabaseName =
                resolveDatabaseName(
                        operation,
                        statement,
                        databaseContext
                );

        Map<String, String> arguments = new LinkedHashMap<>();

        arguments.put(
                "statementType",
                statement.getType().name()
        );

        // Preserve original SQL and encoded parameter markers.
        arguments.put(
                "originalSql",
                statement.getOriginalSql()
        );

        arguments.put(
                "encodedSql",
                statement.getOriginalSql()
        );

        // Database and table information.
        putIfPresent(
                arguments,
                "databaseName",
                instructionDatabaseName
        );

        putIfPresent(
                arguments,
                "tableName",
                statement.getTableName()
        );

        // SELECT and INSERT columns.
        putList(
                arguments,
                "column",
                statement.getColumns()
        );

        // INSERT values.
        putList(
                arguments,
                "value",
                statement.getValues()
        );

        // CREATE TABLE definitions.
        putList(
                arguments,
                "columnDefinition",
                statement.getColumnDefinitions()
        );

        // UPDATE assignments.
        putMap(
                arguments,
                "assignment",
                statement.getAssignments()
        );

        // WHERE condition.
        putIfPresent(
                arguments,
                "whereCondition",
                statement.getWhereCondition()
        );

        arguments.put(
                "hasWhere",
                Boolean.toString(statement.hasWhere())
        );

        // ALTER TABLE information.
        if (statement.getAlterOperation() != null) {

            SqlStatementParser.AlterOperation alterOperation =
                    statement.getAlterOperation();

            String columnDefinition = statement.getColumnDefinition();

            if (columnDefinition == null || columnDefinition.isBlank()) {
                throw new IllegalArgumentException(
                        "ALTER TABLE requires a column definition or column name."
                );
            }

            arguments.put(
                    "alterOperation",
                    alterOperation.name()
            );

            arguments.put(
                    "alterColumnDefinition",
                    columnDefinition
            );

            String columnName;

            if (alterOperation
                    == SqlStatementParser.AlterOperation.ADD_COLUMN) {

                int separator = -1;

                for (int i = 0; i < columnDefinition.length(); i++) {

                    if (Character.isWhitespace(columnDefinition.charAt(i))) {
                        separator = i;
                        break;
                    }
                }

                if (separator <= 0) {
                    throw new IllegalArgumentException(
                            "ADD COLUMN requires a column name and datatype."
                    );
                }

                columnName = columnDefinition.substring(0, separator).strip();

            } else {

                columnName = columnDefinition.strip();
            }

            arguments.put(
                    "columnName",
                    columnName
            );
        }

        // Additional SELECT clauses.
        putMap(
                arguments,
                "additionalClause",
                statement.getAdditionalClauses()
        );

        return new JaliInstruction(
                operation,
                instructionDatabaseName,
                statement.getTableName(),
                arguments,
                new ArrayList<>(parameters)
        );
    }

    // ---------------------------------------------------------
    // DATABASE CONTEXT
    // ---------------------------------------------------------

    private String resolveDatabaseName(
            JaliInstruction.Operation operation,
            SqlStatementParser.ParsedStatement statement,
            String databaseContext
    ) {

        switch (operation) {

            case CREATE_DATABASE:
            case DROP_DATABASE:

                // Database-management instructions target the
                // database explicitly named in the SQL statement.
                return statement.getDatabaseName();

            default:

                // Table and record operations use the caller's
                // database context.
                if (databaseContext == null) {
                    return null;
                }

                if (databaseContext.isBlank()) {
                    throw new IllegalArgumentException(
                            "Database context cannot be blank."
                    );
                }

                return databaseContext.trim();
        }
    }

    // ---------------------------------------------------------
    // OPERATION MAPPING
    // ---------------------------------------------------------

    private JaliInstruction.Operation mapOperation(
            SqlStatementParser.StatementType type
    ) {

        switch (type) {

            case CREATE_DATABASE:
                return JaliInstruction.Operation.CREATE_DATABASE;

            case DROP_DATABASE:
                return JaliInstruction.Operation.DROP_DATABASE;

            case CREATE_TABLE:
                return JaliInstruction.Operation.CREATE_TABLE;

            case DROP_TABLE:
                return JaliInstruction.Operation.DROP_TABLE;

            case TRUNCATE_TABLE:
                return JaliInstruction.Operation.TRUNCATE_TABLE;

            case INSERT:
                return JaliInstruction.Operation.INSERT;

            case UPDATE:
                return JaliInstruction.Operation.UPDATE;

            case SELECT:
                return JaliInstruction.Operation.SELECT;

            case ALTER_TABLE:

                throw new IllegalStateException(
                        "ALTER_TABLE must be mapped using ParsedStatement."
                );

            case DELETE:

                throw new UnsupportedOperationException(
                        "DELETE instructions are not yet supported by "
                                + "JaliInstruction.Operation."
                );

            default:

                throw new IllegalArgumentException(
                        "Unsupported SQL statement type: " + type
                );
        }
    }

    private JaliInstruction.Operation mapAlterOperation(
            SqlStatementParser.ParsedStatement statement
    ) {

        if (statement.getAlterOperation()
                == SqlStatementParser.AlterOperation.ADD_COLUMN) {

            return JaliInstruction.Operation.ALTER_ADD_COLUMN;
        }

        if (statement.getAlterOperation()
                == SqlStatementParser.AlterOperation.DROP_COLUMN) {

            return JaliInstruction.Operation.ALTER_DROP_COLUMN;
        }

        throw new IllegalArgumentException(
                "Unknown ALTER TABLE operation."
        );
    }

    // ---------------------------------------------------------
    // ARGUMENT ENCODING
    // ---------------------------------------------------------

    private void putIfPresent(
            Map<String, String> arguments,
            String key,
            String value
    ) {

        if (value != null) {
            arguments.put(key, value);
        }
    }

    /**
     * Stores lists using indexed keys.
     *
     * This prevents commas and other delimiters inside values
     * from corrupting the instruction arguments.
     */
    private void putList(
            Map<String, String> arguments,
            String prefix,
            List<String> values
    ) {

        arguments.put(
                prefix + "Count",
                Integer.toString(values.size())
        );

        for (int i = 0; i < values.size(); i++) {

            arguments.put(
                    prefix + "." + i,
                    values.get(i)
            );
        }
    }

    /**
     * Stores maps using indexed key/value pairs.
     */
    private void putMap(
            Map<String, String> arguments,
            String prefix,
            Map<String, String> values
    ) {

        arguments.put(
                prefix + "Count",
                Integer.toString(values.size())
        );

        int index = 0;

        for (Map.Entry<String, String> entry : values.entrySet()) {

            arguments.put(
                    prefix + "." + index + ".key",
                    entry.getKey()
            );

            arguments.put(
                    prefix + "." + index + ".value",
                    entry.getValue()
            );

            index++;
        }
    }
}