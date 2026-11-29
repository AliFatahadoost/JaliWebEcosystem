package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class SqlStatementParser {

    public enum StatementType {
        CREATE_DATABASE,
        DROP_DATABASE,
        CREATE_TABLE,
        DROP_TABLE,
        TRUNCATE_TABLE,
        ALTER_TABLE,
        INSERT,
        UPDATE,
        DELETE,
        SELECT
    }

    public enum AlterOperation {
        ADD_COLUMN,
        DROP_COLUMN
    }

    private final SqlWhereParser whereParser;

    public SqlStatementParser() {
        this.whereParser = new SqlWhereParser();
    }

    public ParsedStatement parse(String sql) throws Exception {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        String input = sql.strip();

        validateStatementEnvelope(input);

        String statement = removeTrailingSemicolon(input);

        if (statement.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        String keyword = readFirstKeyword(statement);

        switch (keyword.toUpperCase(Locale.ROOT)) {

            case "SELECT":
                return parseSelect(statement);

            case "INSERT":
                return parseInsert(statement);

            case "UPDATE":
                return parseUpdate(statement);

            case "DELETE":
                return parseDelete(statement);

            case "CREATE":
                return parseCreate(statement);

            case "DROP":
                return parseDrop(statement);

            case "TRUNCATE":
                return parseTruncate(statement);

            case "ALTER":
                return parseAlter(statement);

            default:
                throw new IllegalArgumentException(
                        "Unsupported SQL statement: " + keyword
                );
        }
    }

    // ---------------------------------------------------------
    // SELECT
    // ---------------------------------------------------------

    private ParsedStatement parseSelect(String sql) throws Exception {

        int fromPosition = findKeyword(sql, "FROM", 6);

        if (fromPosition == -1) {
            throw new IllegalArgumentException(
                    "SELECT statement must contain FROM."
            );
        }

        String columnsPart = sql.substring(6, fromPosition).strip();

        if (columnsPart.isEmpty()) {
            throw new IllegalArgumentException(
                    "SELECT must specify at least one column."
            );
        }

        int tableStart = fromPosition + 4;

        String remaining = sql.substring(tableStart).strip();

        if (remaining.isEmpty()) {
            throw new IllegalArgumentException(
                    "SELECT must specify a table."
            );
        }

        int tableEnd = findFirstClausePosition(
                remaining,
                "WHERE",
                "ORDER BY",
                "GROUP BY",
                "HAVING",
                "LIMIT",
                "OFFSET",
                "JOIN"
        );

        String tableName;

        if (tableEnd == -1) {
            tableName = remaining.strip();
        } else {
            tableName = remaining.substring(0, tableEnd).strip();
        }

        validateIdentifier(tableName, "table name");

        List<String> columns = splitTopLevel(columnsPart, ',');

        for (String column : columns) {
            if (column.isBlank()) {
                throw new IllegalArgumentException(
                        "Invalid empty column in SELECT."
                );
            }
        }

        SqlWhereParser.ParsedWhere where = whereParser.parse(sql);

        ParsedStatement result = new ParsedStatement(
                StatementType.SELECT,
                sql
        );

        result.tableName = tableName;
        result.columns.addAll(columns);

        if (where.hasWhere()) {
            result.whereCondition = where.getCondition();
            result.whereExpression = where.getExpression();
        }

        result.additionalClauses.putAll(
            extractAdditionalClauses(
                    remaining.substring(tableName.length())
            )
        );
        return result;
    }

    // ---------------------------------------------------------
    // INSERT
    // ---------------------------------------------------------

    private ParsedStatement parseInsert(String sql) throws Exception {

        String upper = sql.toUpperCase(Locale.ROOT);

        if (!upper.startsWith("INSERT INTO ")) {
            throw new IllegalArgumentException(
                    "Expected INSERT INTO."
            );
        }

        int intoPosition = 11;

        int openingParenthesis = findCharacterOutsideStrings(
                sql,
                '(',
                intoPosition
        );

        if (openingParenthesis == -1) {
            throw new IllegalArgumentException(
                    "INSERT must specify its columns."
            );
        }

        String tableName = sql.substring(
                intoPosition,
                openingParenthesis
        ).strip();

        validateIdentifier(tableName, "table name");

        int closingParenthesis = findMatchingParenthesis(
                sql,
                openingParenthesis
        );

        if (closingParenthesis == -1) {
            throw new IllegalArgumentException(
                    "Unclosed column list in INSERT."
            );
        }

        String columnPart = sql.substring(
                openingParenthesis + 1,
                closingParenthesis
        );

        List<String> columns = splitTopLevel(columnPart, ',');

        if (columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "INSERT must contain at least one column."
            );
        }

        for (String column : columns) {
            validateIdentifier(column.strip(), "column name");
        }

        int valuesPosition = findKeyword(
                sql,
                "VALUES",
                closingParenthesis + 1
        );

        if (valuesPosition == -1) {
            throw new IllegalArgumentException(
                    "INSERT must contain VALUES."
            );
        }

        int valuesOpening = findCharacterOutsideStrings(
                sql,
                '(',
                valuesPosition + 6
        );

        if (valuesOpening == -1) {
            throw new IllegalArgumentException(
                    "INSERT VALUES must contain parentheses."
            );
        }

        int valuesClosing = findMatchingParenthesis(
                sql,
                valuesOpening
        );

        if (valuesClosing == -1) {
            throw new IllegalArgumentException(
                    "Unclosed VALUES list."
            );
        }

        String valuesPart = sql.substring(
                valuesOpening + 1,
                valuesClosing
        );

        List<String> values = splitTopLevel(valuesPart, ',');

        if (columns.size() != values.size()) {
            throw new IllegalArgumentException(
                    "INSERT column count does not match value count."
            );
        }

        String trailing = sql.substring(valuesClosing + 1).strip();

        if (!trailing.isEmpty()) {
            throw new IllegalArgumentException(
                    "Unexpected content after INSERT VALUES: " + trailing
            );
        }

        ParsedStatement result = new ParsedStatement(
                StatementType.INSERT,
                sql
        );

        result.tableName = tableName;
        result.columns.addAll(columns);
        result.values.addAll(values);

        return result;
    }

    // ---------------------------------------------------------
    // UPDATE
    // ---------------------------------------------------------

    private ParsedStatement parseUpdate(String sql) throws Exception {

        int setPosition = findKeyword(sql, "SET", 6);

        if (setPosition == -1) {
            throw new IllegalArgumentException(
                    "UPDATE must contain SET."
            );
        }

        String tableName = sql.substring(6, setPosition).strip();

        validateIdentifier(tableName, "table name");

        int assignmentStart = setPosition + 3;

        int wherePosition = findKeyword(
                sql,
                "WHERE",
                assignmentStart
        );

        String assignmentsPart;

        if (wherePosition == -1) {
            assignmentsPart = sql.substring(assignmentStart).strip();
        } else {
            assignmentsPart = sql.substring(
                    assignmentStart,
                    wherePosition
            ).strip();
        }

        if (assignmentsPart.isEmpty()) {
            throw new IllegalArgumentException(
                    "UPDATE must contain at least one assignment."
            );
        }

        List<String> assignments = splitTopLevel(
                assignmentsPart,
                ','
        );

        ParsedStatement result = new ParsedStatement(
                StatementType.UPDATE,
                sql
        );

        result.tableName = tableName;

        for (String assignment : assignments) {

            int equalsPosition = findOperatorOutsideStrings(
                    assignment,
                    "="
            );

            if (equalsPosition == -1) {
                throw new IllegalArgumentException(
                        "Invalid UPDATE assignment: " + assignment
                );
            }

            String column = assignment.substring(
                    0,
                    equalsPosition
            ).strip();

            String value = assignment.substring(
                    equalsPosition + 1
            ).strip();

            validateIdentifier(column, "column name");

            if (value.isEmpty()) {
                throw new IllegalArgumentException(
                        "UPDATE assignment has an empty value."
                );
            }

            String normalizedColumn = column.toLowerCase(Locale.ROOT);

            if (result.assignments.containsKey(normalizedColumn)) {
                throw new IllegalArgumentException(
                        "Duplicate UPDATE assignment: " + column
                );
            }

            result.assignments.put(normalizedColumn, value);
        }

        if (wherePosition != -1) {

            SqlWhereParser.ParsedWhere where = whereParser.parse(sql);

            result.whereCondition = where.getCondition();
            result.whereExpression = where.getExpression();
        }

        return result;
    }

    // ---------------------------------------------------------
    // DELETE
    // ---------------------------------------------------------

    private ParsedStatement parseDelete(String sql) throws Exception {

        if (!sql.toUpperCase(Locale.ROOT).startsWith("DELETE FROM ")) {
            throw new IllegalArgumentException(
                    "Expected DELETE FROM."
            );
        }

        String remaining = sql.substring(12).strip();

        int wherePosition = findKeyword(remaining, "WHERE", 0);

        String tableName;

        if (wherePosition == -1) {
            tableName = remaining;
        } else {
            tableName = remaining.substring(0, wherePosition).strip();
        }

        validateIdentifier(tableName, "table name");

        ParsedStatement result = new ParsedStatement(
                StatementType.DELETE,
                sql
        );

        result.tableName = tableName;

        if (wherePosition != -1) {

            SqlWhereParser.ParsedWhere where = whereParser.parse(
                    "SELECT * FROM " + remaining
            );

            result.whereCondition = where.getCondition();
            result.whereExpression = where.getExpression();
        }

        return result;
    }

    // ---------------------------------------------------------
    // CREATE
    // ---------------------------------------------------------

    private ParsedStatement parseCreate(String sql) throws Exception {

        String upper = sql.toUpperCase(Locale.ROOT);

        if (upper.startsWith("CREATE DATABASE ")) {

            String databaseName = sql.substring(16).strip();

            validateIdentifier(databaseName, "database name");

            ParsedStatement result = new ParsedStatement(
                    StatementType.CREATE_DATABASE,
                    sql
            );

            result.databaseName = databaseName;

            return result;
        }

        if (!upper.startsWith("CREATE TABLE ")) {
            throw new IllegalArgumentException(
                    "Unsupported CREATE statement."
            );
        }

        int opening = findCharacterOutsideStrings(sql, '(', 13);

        if (opening == -1) {
            throw new IllegalArgumentException(
                    "CREATE TABLE requires column definitions."
            );
        }

        int closing = findMatchingParenthesis(sql, opening);

        if (closing == -1) {
            throw new IllegalArgumentException(
                    "Unclosed CREATE TABLE definition."
            );
        }

        String tableName = sql.substring(13, opening).strip();

        validateIdentifier(tableName, "table name");

        String definitions = sql.substring(opening + 1, closing);

        List<String> columnDefinitions = splitTopLevel(
                definitions,
                ','
        );

        if (columnDefinitions.isEmpty()) {
            throw new IllegalArgumentException(
                    "CREATE TABLE requires at least one column."
            );
        }

        for (String definition : columnDefinitions) {
            if (definition.isBlank()) {
                throw new IllegalArgumentException(
                        "Empty column definition in CREATE TABLE."
                );
            }
        }

        if (!sql.substring(closing + 1).isBlank()) {
            throw new IllegalArgumentException(
                    "Unexpected content after CREATE TABLE definition."
            );
        }

        ParsedStatement result = new ParsedStatement(
                StatementType.CREATE_TABLE,
                sql
        );

        result.tableName = tableName;
        result.columnDefinitions.addAll(columnDefinitions);

        return result;
    }

    // ---------------------------------------------------------
    // DROP
    // ---------------------------------------------------------

    private ParsedStatement parseDrop(String sql) throws Exception {

        String upper = sql.toUpperCase(Locale.ROOT);

        if (upper.startsWith("DROP DATABASE ")) {

            String databaseName = sql.substring(14).strip();

            validateIdentifier(databaseName, "database name");

            ParsedStatement result = new ParsedStatement(
                    StatementType.DROP_DATABASE,
                    sql
            );

            result.databaseName = databaseName;

            return result;
        }

        if (upper.startsWith("DROP TABLE ")) {

            String tableName = sql.substring(11).strip();

            validateIdentifier(tableName, "table name");

            ParsedStatement result = new ParsedStatement(
                    StatementType.DROP_TABLE,
                    sql
            );

            result.tableName = tableName;

            return result;
        }

        throw new IllegalArgumentException(
                "Unsupported DROP statement."
        );
    }

    // ---------------------------------------------------------
    // TRUNCATE
    // ---------------------------------------------------------

    private ParsedStatement parseTruncate(String sql) throws Exception {

        String upper = sql.toUpperCase(Locale.ROOT);

        if (!upper.startsWith("TRUNCATE TABLE ")) {
            throw new IllegalArgumentException(
                    "Expected TRUNCATE TABLE."
            );
        }

        String tableName = sql.substring(15).strip();

        validateIdentifier(tableName, "table name");

        ParsedStatement result = new ParsedStatement(
                StatementType.TRUNCATE_TABLE,
                sql
        );

        result.tableName = tableName;

        return result;
    }

    // ---------------------------------------------------------
    // ALTER
    // ---------------------------------------------------------

    private ParsedStatement parseAlter(String sql) throws Exception {

        if (!sql.toUpperCase(Locale.ROOT).startsWith("ALTER TABLE ")) {
            throw new IllegalArgumentException(
                    "Expected ALTER TABLE."
            );
        }

        String remaining = sql.substring(12).strip();

        int addPosition = findKeyword(remaining, "ADD", 0);
        int dropPosition = findKeyword(remaining, "DROP", 0);

        int operationPosition;
        AlterOperation operation;

        if (addPosition != -1
                && (dropPosition == -1 || addPosition < dropPosition)) {

            operationPosition = addPosition;
            operation = AlterOperation.ADD_COLUMN;

        } else if (dropPosition != -1) {

            operationPosition = dropPosition;
            operation = AlterOperation.DROP_COLUMN;

        } else {
            throw new IllegalArgumentException(
                    "ALTER TABLE must contain ADD or DROP."
            );
        }

        String tableName = remaining.substring(
                0,
                operationPosition
        ).strip();

        validateIdentifier(tableName, "table name");

        int keywordLength =
                operation == AlterOperation.ADD_COLUMN ? 3 : 4;

        String columnDefinition = remaining.substring(
                operationPosition + keywordLength
        ).strip();

        // COLUMN is optional in the grammar, but must not become
        // part of the actual column definition or column name.
        if (columnDefinition.length() >= 6
                && columnDefinition.regionMatches(
                        true, 0, "COLUMN", 0, 6)
                && (columnDefinition.length() == 6
                    || Character.isWhitespace(columnDefinition.charAt(6)))) {

            columnDefinition = columnDefinition.substring(6).strip();
        }

        if (operation == AlterOperation.ADD_COLUMN) {

            if (columnDefinition.isEmpty()) {
                throw new IllegalArgumentException(
                        "ADD requires a column definition."
                );
            }

        } else {

            validateIdentifier(columnDefinition, "column name");
        }

        ParsedStatement result = new ParsedStatement(
                StatementType.ALTER_TABLE,
                sql
        );

        result.tableName = tableName;
        result.alterOperation = operation;
        result.columnDefinition = columnDefinition;

        return result;
    }

    // ---------------------------------------------------------
    // GENERAL PARSING HELPERS
    // ---------------------------------------------------------

    private static final int MAX_SQL_NESTING_DEPTH = 256;


    /**
     * Validates the complete SQL statement before parsing.
     *
     * Guarantees:
     * - Backtick strings are properly terminated.
     * - Parentheses are balanced.
     * - Nesting cannot exceed the configured limit.
     * - Only one SQL statement is accepted.
     * - A single optional trailing semicolon is allowed.
     *
     * Semicolons and parentheses inside backtick strings
     * are treated as literal content.
     */
    private void validateStatementEnvelope(String sql) {

        boolean insideString = false;

        int parenthesisDepth = 0;

        for (int i = 0; i < sql.length(); i++) {

            char current = sql.charAt(i);

            // Handle backtick strings and escaped backticks.

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < sql.length()
                            && sql.charAt(i + 1) == '`') {

                        i++;
                        continue;
                    }

                    insideString = false;

                } else {

                    insideString = true;
                }

                continue;
            }

            if (insideString) {
                continue;
            }

            // Reject multiple SQL statements.

            if (current == ';') {

                for (int j = i + 1; j < sql.length(); j++) {

                    if (!Character.isWhitespace(sql.charAt(j))) {

                        throw new IllegalArgumentException(
                                "Multiple SQL statements are not supported."
                        );
                    }
                }

                continue;
            }

            // Validate parentheses.

            if (current == '(') {

                parenthesisDepth++;

                if (parenthesisDepth > MAX_SQL_NESTING_DEPTH) {

                    throw new IllegalArgumentException(
                            "Maximum SQL nesting depth exceeded."
                    );
                }

            } else if (current == ')') {

                parenthesisDepth--;

                if (parenthesisDepth < 0) {

                    throw new IllegalArgumentException(
                            "Unexpected closing parenthesis."
                    );
                }
            }
        }

        if (insideString) {

            throw new IllegalArgumentException(
                    "SQL contains an unclosed backtick string."
            );
        }

        if (parenthesisDepth != 0) {

            throw new IllegalArgumentException(
                    "SQL contains unbalanced parentheses."
            );
        }
    }
    
    private String readFirstKeyword(String sql) {

        int position = 0;

        while (position < sql.length()
                && Character.isWhitespace(sql.charAt(position))) {
            position++;
        }

        int start = position;

        while (position < sql.length()
                && Character.isLetter(sql.charAt(position))) {
            position++;
        }

        if (start == position) {
            throw new IllegalArgumentException(
                    "Could not identify SQL statement."
            );
        }

        return sql.substring(start, position);
    }

    private int findKeyword(String sql, String keyword, int start) {

        boolean insideString = false;
        int depth = 0;

        for (int i = Math.max(0, start);
             i <= sql.length() - keyword.length();
             i++) {

            char current = sql.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < sql.length()
                            && sql.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }

                    insideString = false;

                } else {
                    insideString = true;
                }

                continue;
            }

            if (insideString) {
                continue;
            }

            if (current == '(') {
                depth++;
                continue;
            }

            if (current == ')') {
                depth--;
                continue;
            }

            if (depth != 0) {
                continue;
            }

            if (sql.regionMatches(
                    true,
                    i,
                    keyword,
                    0,
                    keyword.length())) {

                boolean validBefore = i == 0
                        || !isIdentifierCharacter(sql.charAt(i - 1));

                int end = i + keyword.length();

                boolean validAfter = end >= sql.length()
                        || !isIdentifierCharacter(sql.charAt(end));

                if (validBefore && validAfter) {
                    return i;
                }
            }
        }

        return -1;
    }

    private int findFirstClausePosition(
            String sql,
            String... clauses) {

        int earliest = -1;

        for (String clause : clauses) {

            int position = findKeyword(sql, clause, 0);

            if (position != -1
                    && (earliest == -1 || position < earliest)) {
                earliest = position;
            }
        }

        return earliest;
    }

    private int findCharacterOutsideStrings(
            String sql,
            char target,
            int start) {

        boolean insideString = false;

        for (int i = start; i < sql.length(); i++) {

            char current = sql.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < sql.length()
                            && sql.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }

                    insideString = false;

                } else {
                    insideString = true;
                }

                continue;
            }

            if (!insideString && current == target) {
                return i;
            }
        }

        return -1;
    }

    private int findMatchingParenthesis(
            String sql,
            int openingPosition) {

        boolean insideString = false;
        int depth = 0;

        for (int i = openingPosition; i < sql.length(); i++) {

            char current = sql.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < sql.length()
                            && sql.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }

                    insideString = false;

                } else {
                    insideString = true;
                }

                continue;
            }

            if (insideString) {
                continue;
            }

            if (current == '(') {
                depth++;
            } else if (current == ')') {

                depth--;

                if (depth == 0) {
                    return i;
                }
            }
        }

        return -1;
    }

    private List<String> splitTopLevel(String text, char delimiter) {

        List<String> parts = new ArrayList<>();

        boolean insideString = false;
        int depth = 0;
        int start = 0;

        for (int i = 0; i < text.length(); i++) {

            char current = text.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < text.length()
                            && text.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }

                    insideString = false;

                } else {
                    insideString = true;
                }

                continue;
            }

            if (insideString) {
                continue;
            }

            if (current == '(') {
                depth++;
            } else if (current == ')') {
                depth--;
            } else if (current == delimiter && depth == 0) {

                parts.add(text.substring(start, i).strip());
                start = i + 1;
            }
        }

        parts.add(text.substring(start).strip());

        return parts;
    }

    private int findOperatorOutsideStrings(
            String text,
            String operator) {

        boolean insideString = false;
        int depth = 0;

        for (int i = 0; i <= text.length() - operator.length(); i++) {

            char current = text.charAt(i);

            if (current == '`') {

                if (insideString) {

                    if (i + 1 < text.length()
                            && text.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }

                    insideString = false;

                } else {
                    insideString = true;
                }

                continue;
            }

            if (insideString) {
                continue;
            }

            if (current == '(') {
                depth++;
                continue;
            }

            if (current == ')') {
                depth--;
                continue;
            }

            if (depth == 0
                    && text.startsWith(operator, i)) {
                return i;
            }
        }

        return -1;
    }

    private void validateIdentifier(
            String identifier,
            String description) {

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

    private boolean isIdentifierCharacter(char character) {

        return Character.isLetterOrDigit(character)
                || character == '_'
                || character == '$';
    }

    private String removeTrailingSemicolon(String sql) {

        String result = sql.strip();

        if (result.endsWith(";")) {
            return result.substring(0, result.length() - 1).strip();
        }

        return result;
    }

    private void validateStringDelimiters(String sql) {

        boolean insideString = false;

        for (int i = 0; i < sql.length(); i++) {

            if (sql.charAt(i) == '`') {

                if (insideString) {

                    if (i + 1 < sql.length()
                            && sql.charAt(i + 1) == '`') {
                        i++;
                        continue;
                    }

                    insideString = false;

                } else {
                    insideString = true;
                }
            }
        }

        if (insideString) {
            throw new IllegalArgumentException(
                    "SQL contains an unclosed backtick string."
            );
        }
    }

    private Map<String, String> extractAdditionalClauses(String text) {

        Map<String, String> clauses = new LinkedHashMap<>();

        if (text == null || text.isBlank()) {
            return clauses;
        }

        String[] supported = {
                "ORDER BY",
                "GROUP BY",
                "HAVING",
                "LIMIT",
                "OFFSET",
                "JOIN"
        };

        for (String clause : supported) {

            int position = findKeyword(text, clause, 0);

            if (position != -1) {

                int valueStart = position + clause.length();

                int nextPosition = findFirstClausePosition(
                        text.substring(valueStart),
                        supported
                );

                String value;

                if (nextPosition == -1) {
                    value = text.substring(valueStart).strip();
                } else {
                    value = text.substring(
                            valueStart,
                            valueStart + nextPosition
                    ).strip();
                }

                clauses.put(clause, value);
            }
        }

        return clauses;
    }

    // ---------------------------------------------------------
    // PARSED STATEMENT
    // ---------------------------------------------------------

    public static final class ParsedStatement {

        private final StatementType type;
        private final String originalSql;

        private String databaseName;
        private String tableName;

        private final List<String> columns = new ArrayList<>();
        private final List<String> values = new ArrayList<>();
        private final List<String> columnDefinitions = new ArrayList<>();

        private final Map<String, String> assignments =
                new LinkedHashMap<>();

        private final Map<String, String> additionalClauses =
                new LinkedHashMap<>();

        private String whereCondition;

        private SqlExpressionParser.Expression whereExpression;

        private AlterOperation alterOperation;

        private String columnDefinition;

        private ParsedStatement(
                StatementType type,
                String originalSql) {

            this.type = Objects.requireNonNull(type);
            this.originalSql = Objects.requireNonNull(originalSql);
        }

        public StatementType getType() {
            return type;
        }

        public String getOriginalSql() {
            return originalSql;
        }

        public String getDatabaseName() {
            return databaseName;
        }

        public String getTableName() {
            return tableName;
        }

        public List<String> getColumns() {
            return Collections.unmodifiableList(columns);
        }

        public List<String> getValues() {
            return Collections.unmodifiableList(values);
        }

        public List<String> getColumnDefinitions() {
            return Collections.unmodifiableList(columnDefinitions);
        }

        public Map<String, String> getAssignments() {
            return Collections.unmodifiableMap(assignments);
        }

        public String getWhereCondition() {
            return whereCondition;
        }

        public SqlExpressionParser.Expression getWhereExpression() {
            return whereExpression;
        }

        public AlterOperation getAlterOperation() {
            return alterOperation;
        }

        public String getColumnDefinition() {
            return columnDefinition;
        }

        public Map<String, String> getAdditionalClauses() {
            return Collections.unmodifiableMap(additionalClauses);
        }

        public boolean hasWhere() {
            return whereExpression != null;
        }
    }
}