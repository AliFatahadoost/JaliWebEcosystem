package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select.SelectJoinClause;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select.SelectTableReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;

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

    public JaliInstruction build(
            String sql,
            List<String> parameters,
            String databaseName
    ) throws Exception {

        SqlStatementParser.ParsedStatement statement =
                statementParser.parse(sql);

        return build(statement, parameters, databaseName);
    }

    public JaliInstruction build(
            SqlStatementParser.ParsedStatement statement,
            List<String> parameters
    ) throws Exception {

        return build(statement, parameters, null);
    }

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

        arguments.put(
                "originalSql",
                statement.getOriginalSql()
        );

        arguments.put(
                "encodedSql",
                statement.getOriginalSql()
        );

        // -----------------------------------------------------
        // DATABASE AND TABLE INFORMATION
        // -----------------------------------------------------

        putIfPresent(
                arguments,
                "databaseName",
                instructionDatabaseName
        );

        String instructionTableName = statement.getTableName();

        if (statement.getType()
                == SqlStatementParser.StatementType.SELECT) {

            SelectTableReference baseTable =
                    statement.getBaseTable();

            if (baseTable == null) {
                throw new IllegalArgumentException(
                        "SELECT requires a valid base table."
                );
            }

            instructionTableName =
                    baseTable.getTableName();
        }

        putIfPresent(
                arguments,
                "tableName",
                instructionTableName
        );

        // -----------------------------------------------------
        // SELECT PROJECTIONS AND INSERT COLUMNS
        // -----------------------------------------------------

        if (statement.getType()
                == SqlStatementParser.StatementType.SELECT) {

            putList(
                    arguments,
                    "column",
                    statement.getProjections()
            );

        } else {

            putList(
                    arguments,
                    "column",
                    statement.getColumns()
            );
        }

        // -----------------------------------------------------
        // INSERT VALUES
        // -----------------------------------------------------

        putList(
                arguments,
                "value",
                statement.getValues()
        );

        // -----------------------------------------------------
        // MULTI-ROW INSERT VALUES
        // -----------------------------------------------------

        if (statement.getType()
                == SqlStatementParser.StatementType.INSERT) {

            List<List<String>> valueRows =
                    statement.getValueRows();

            if (valueRows == null || valueRows.isEmpty()) {
                throw new IllegalArgumentException(
                        "INSERT requires at least one VALUES row."
                );
            }

            if (valueRows.size() > 10000) {
                throw new IllegalArgumentException(
                        "INSERT cannot contain more than 10000 rows."
                );
            }

            int columnCount = statement.getColumns().size();

            arguments.put(
                    "valueRowCount",
                    Integer.toString(valueRows.size())
            );

            for (int rowIndex = 0;
                 rowIndex < valueRows.size();
                 rowIndex++) {

                List<String> row = valueRows.get(rowIndex);

                if (row == null || row.size() != columnCount) {
                    throw new IllegalArgumentException(
                            "INSERT row " + (rowIndex + 1)
                                    + " has an invalid number of values."
                    );
                }

                String rowPrefix = "valueRow." + rowIndex;

                arguments.put(
                        rowPrefix + ".valueCount",
                        Integer.toString(row.size())
                );

                for (int valueIndex = 0;
                     valueIndex < row.size();
                     valueIndex++) {

                    String value = row.get(valueIndex);

                    if (value == null || value.isBlank()) {
                        throw new IllegalArgumentException(
                                "INSERT contains an empty value at row "
                                        + (rowIndex + 1)
                                        + ", column "
                                        + (valueIndex + 1)
                        );
                    }

                    arguments.put(
                            rowPrefix + ".value." + valueIndex,
                            value
                    );
                }
            }
        }

        // -----------------------------------------------------
        // CREATE TABLE DEFINITIONS
        // -----------------------------------------------------

        putList(
                arguments,
                "columnDefinition",
                statement.getColumnDefinitions()
        );

        // -----------------------------------------------------
        // UPDATE ASSIGNMENTS
        // -----------------------------------------------------

        putMap(
                arguments,
                "assignment",
                statement.getAssignments()
        );

        // -----------------------------------------------------
        // WHERE CONDITION
        // -----------------------------------------------------

        String whereCondition =
                statement.getWhereCondition();

        boolean hasWhere =
                statement.hasWhere();

        if (statement.getType()
                == SqlStatementParser.StatementType.SELECT) {

            whereCondition =
                    statement.getSelectClauses().get("where");

            hasWhere = whereCondition != null;
        }

        putIfPresent(
                arguments,
                "whereCondition",
                whereCondition
        );

        arguments.put(
                "hasWhere",
                Boolean.toString(hasWhere)
        );

        // -----------------------------------------------------
        // ALTER TABLE INFORMATION
        // -----------------------------------------------------

        if (statement.getAlterOperation() != null) {

            SqlStatementParser.AlterOperation alterOperation =
                    statement.getAlterOperation();

            String columnDefinition =
                    statement.getColumnDefinition();

            if (columnDefinition == null
                    || columnDefinition.isBlank()) {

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

                for (int i = 0;
                     i < columnDefinition.length();
                     i++) {

                    if (Character.isWhitespace(
                            columnDefinition.charAt(i))) {

                        separator = i;
                        break;
                    }
                }

                if (separator <= 0) {
                    throw new IllegalArgumentException(
                            "ADD COLUMN requires a column name and datatype."
                    );
                }

                columnName =
                        columnDefinition.substring(0, separator).strip();

            } else {

                columnName =
                        columnDefinition.strip();
            }

            arguments.put(
                    "columnName",
                    columnName
            );
        }

        // -----------------------------------------------------
        // ADDITIONAL SELECT CLAUSES AND JOIN METADATA
        // -----------------------------------------------------

        Map<String, String> additionalClauses =
                new LinkedHashMap<>();

        if (statement.getType()
                == SqlStatementParser.StatementType.SELECT) {

            for (Map.Entry<String, String> entry
                    : statement.getSelectClauses().entrySet()) {

                String key = entry.getKey();

                if (key.equalsIgnoreCase("where")) {
                    continue;
                }

                String normalizedKey;

                switch (key.toLowerCase(Locale.ROOT)) {

                    case "order_by":
                        normalizedKey = "ORDER BY";
                        break;

                    case "group_by":
                        normalizedKey = "GROUP BY";
                        break;

                    default:
                        normalizedKey =
                                key.toUpperCase(Locale.ROOT);
                        break;
                }

                additionalClauses.put(
                        normalizedKey,
                        entry.getValue()
                );
            }

            // -------------------------------------------------
            // MULTI-JOIN METADATA
            // -------------------------------------------------

            List<SelectJoinClause> joins =
                    statement.getJoins();

            if (joins == null) {
                throw new IllegalArgumentException(
                        "SELECT JOIN collection cannot be null."
                );
            }

            if (!joins.isEmpty()) {

                SelectTableReference baseTable =
                        statement.getBaseTable();

                if (baseTable == null) {
                    throw new IllegalArgumentException(
                            "JOIN requires a base table."
                    );
                }

                additionalClauses.put(
                        "joinCount",
                        Integer.toString(joins.size())
                );

                additionalClauses.put(
                        "joinBaseTable",
                        baseTable.getTableName()
                );

                additionalClauses.put(
                        "joinBaseAlias",
                        baseTable.getAlias()
                );

                for (int i = 0; i < joins.size(); i++) {

                    SelectJoinClause join = joins.get(i);

                    if (join == null) {
                        throw new IllegalArgumentException(
                                "JOIN at position " + i + " cannot be null."
                        );
                    }

                    SelectTableReference joinedTable =
                            join.getTableReference();

                    if (joinedTable == null) {
                        throw new IllegalArgumentException(
                                "JOIN at position " + i
                                        + " requires a valid table reference."
                        );
                    }

                    String onExpression =
                            join.getOnExpression();

                    if (onExpression == null
                            || onExpression.isBlank()) {

                        throw new IllegalArgumentException(
                                "JOIN at position " + i
                                        + " requires a valid ON expression."
                        );
                    }

                    String prefix = "join." + i + ".";

                    additionalClauses.put(
                            prefix + "type",
                            join.getJoinType().name()
                    );

                    additionalClauses.put(
                            prefix + "table",
                            joinedTable.getTableName()
                    );

                    additionalClauses.put(
                            prefix + "alias",
                            joinedTable.getAlias()
                    );

                    additionalClauses.put(
                            prefix + "onExpression",
                            onExpression
                    );
                }

                /*
                 * Backward compatibility:
                 *
                 * Existing single-JOIN execution components and
                 * tests can continue reading the original metadata
                 * keys while the multi-JOIN execution pipeline
                 * is introduced.
                 */
                SelectJoinClause firstJoin = joins.get(0);

                SelectTableReference firstJoinedTable =
                        firstJoin.getTableReference();

                additionalClauses.put(
                        "joinOnExpression",
                        firstJoin.getOnExpression()
                );

                additionalClauses.put(
                        "joinType",
                        firstJoin.getJoinType().name()
                );

                additionalClauses.put(
                        "joinTable",
                        firstJoinedTable.getTableName()
                );

                additionalClauses.put(
                        "baseAlias",
                        baseTable.getAlias()
                );

                additionalClauses.put(
                        "joinAlias",
                        firstJoinedTable.getAlias()
                );
            }

        } else {

            additionalClauses.putAll(
                    statement.getAdditionalClauses()
            );
        }

        putMap(
                arguments,
                "additionalClause",
                additionalClauses
        );

        // -----------------------------------------------------
        // BUILD INSTRUCTION
        // -----------------------------------------------------

        return new JaliInstruction(
                operation,
                instructionDatabaseName,
                instructionTableName,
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

                return statement.getDatabaseName();

            default:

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
                return JaliInstruction.Operation.DELETE;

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