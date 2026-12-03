package jaliwebengine.JaliDB.Instructions.Parsing;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;
import jaliwebengine.JaliDB.Instructions.SqlStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select.SelectJoinClause;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select.SelectTableReference;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class ParsedStatement {

    private final SqlStatementParser.StatementType type;
    private final String originalSql;

    private String databaseName;
    private String tableName;

    private final List<String> columns = new ArrayList<>();
    private final List<String> values = new ArrayList<>();
    private final List<List<String>> valueRows = new ArrayList<>();
    private final List<String> columnDefinitions = new ArrayList<>();

    private final Map<String, String> assignments =
            new LinkedHashMap<>();

    private final Map<String, String> additionalClauses =
            new LinkedHashMap<>();

    private String whereCondition;

    private SqlExpressionParser.Expression whereExpression;

    private SqlStatementParser.AlterOperation alterOperation;

    private String columnDefinition;

    // SELECT-specific information

    private final List<String> projections = new ArrayList<>();

    private SelectTableReference baseTable;

    private final List<SelectJoinClause> joins = new ArrayList<>();

    private final Map<String, String> selectClauses =
            new LinkedHashMap<>();


    // ---------------------------------------------------------
    // CONSTRUCTORS
    // ---------------------------------------------------------

    ParsedStatement(
            SqlStatementParser.StatementType type,
            String originalSql
    ) {

        this.type = Objects.requireNonNull(type);
        this.originalSql = Objects.requireNonNull(originalSql);
    }
    
    /*
     * Compatibility constructor.
     *
     * Allows SqlStatementParser.ParsedStatement to extend
     * this class while preserving the existing public API.
     */
    protected ParsedStatement(ParsedStatement source) {

        Objects.requireNonNull(source);

        this.type = source.type;
        this.originalSql = source.originalSql;

        this.databaseName = source.databaseName;
        this.tableName = source.tableName;

        this.columns.addAll(source.columns);
        this.values.addAll(source.values);

        for (List<String> row : source.valueRows) {
            this.valueRows.add(
                    new ArrayList<>(row)
            );
        }

        if (this.valueRows.isEmpty() && !this.values.isEmpty()) {
            this.valueRows.add(
                    new ArrayList<>(this.values)
            );
        }

        this.columnDefinitions.addAll(source.columnDefinitions);

        this.assignments.putAll(source.assignments);
        this.additionalClauses.putAll(source.additionalClauses);

        this.whereCondition = source.whereCondition;
        this.whereExpression = source.whereExpression;

        this.alterOperation = source.alterOperation;
        this.columnDefinition = source.columnDefinition;

        this.projections.addAll(source.projections);
        this.baseTable = source.baseTable;
        this.joins.addAll(source.joins);
        this.selectClauses.putAll(source.selectClauses);
    }


    private ParsedStatement(Builder builder) {

        this.type = Objects.requireNonNull(builder.type);
        this.originalSql = Objects.requireNonNull(builder.originalSql);

        this.databaseName = builder.databaseName;
        this.tableName = builder.tableName;

        this.columns.addAll(builder.columns);
        this.values.addAll(builder.values);

        for (List<String> row : builder.valueRows) {
            this.valueRows.add(
                    new ArrayList<>(row)
            );
        }

        if (this.valueRows.isEmpty() && !this.values.isEmpty()) {
            this.valueRows.add(
                    new ArrayList<>(this.values)
            );
        }

        this.columnDefinitions.addAll(builder.columnDefinitions);

        this.assignments.putAll(builder.assignments);
        this.additionalClauses.putAll(builder.additionalClauses);

        this.whereCondition = builder.whereCondition;
        this.whereExpression = builder.whereExpression;

        this.alterOperation = builder.alterOperation;
        this.columnDefinition = builder.columnDefinition;

        this.projections.addAll(builder.projections);
        this.baseTable = builder.baseTable;
        this.joins.addAll(builder.joins);
        this.selectClauses.putAll(builder.selectClauses);
    }


    // ---------------------------------------------------------
    // BUILDER FACTORY
    // ---------------------------------------------------------

    public static Builder builder(
            SqlStatementParser.StatementType type,
            String originalSql
    ) {

        return new Builder(type, originalSql);
    }


    // ---------------------------------------------------------
    // GENERAL GETTERS
    // ---------------------------------------------------------

    public SqlStatementParser.StatementType getType() {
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
    
    public List<List<String>> getValueRows() {

        List<List<String>> result = new ArrayList<>();

        for (List<String> row : valueRows) {
            result.add(
                    Collections.unmodifiableList(
                            new ArrayList<>(row)
                    )
            );
        }

        return Collections.unmodifiableList(result);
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

    public SqlStatementParser.AlterOperation getAlterOperation() {
        return alterOperation;
    }

    public String getColumnDefinition() {
        return columnDefinition;
    }

    public Map<String, String> getAdditionalClauses() {
        return Collections.unmodifiableMap(additionalClauses);
    }

    public boolean hasWhere() {
        return whereExpression != null
                || (whereCondition != null && !whereCondition.isBlank())
                || selectClauses.containsKey("where");
    }


    // ---------------------------------------------------------
    // SELECT GETTERS
    // ---------------------------------------------------------

    public List<String> getProjections() {
        return Collections.unmodifiableList(projections);
    }

    public SelectTableReference getBaseTable() {
        return baseTable;
    }

    public List<SelectJoinClause> getJoins() {
        return Collections.unmodifiableList(joins);
    }

    public Map<String, String> getSelectClauses() {
        return Collections.unmodifiableMap(selectClauses);
    }

    public boolean hasJoins() {
        return !joins.isEmpty();
    }


    // ---------------------------------------------------------
    // BUILDER
    // ---------------------------------------------------------

    public static final class Builder {

        private final SqlStatementParser.StatementType type;
        private final String originalSql;

        private String databaseName;
        private String tableName;

        private final List<String> columns = new ArrayList<>();
        private final List<String> values = new ArrayList<>();
        private final List<List<String>> valueRows = new ArrayList<>();
        private final List<String> columnDefinitions = new ArrayList<>();

        private final Map<String, String> assignments =
                new LinkedHashMap<>();

        private final Map<String, String> additionalClauses =
                new LinkedHashMap<>();

        private String whereCondition;

        private SqlExpressionParser.Expression whereExpression;

        private SqlStatementParser.AlterOperation alterOperation;

        private String columnDefinition;

        // SELECT-specific builder fields

        private final List<String> projections = new ArrayList<>();

        private SelectTableReference baseTable;

        private final List<SelectJoinClause> joins = new ArrayList<>();

        private final Map<String, String> selectClauses =
                new LinkedHashMap<>();


        private Builder(
                SqlStatementParser.StatementType type,
                String originalSql
        ) {

            this.type = Objects.requireNonNull(type);
            this.originalSql = Objects.requireNonNull(originalSql);
        }


        // -----------------------------------------------------
        // GENERAL BUILDER METHODS
        // -----------------------------------------------------

        public Builder databaseName(String databaseName) {

            this.databaseName = databaseName;

            return this;
        }


        public Builder tableName(String tableName) {

            this.tableName = tableName;

            return this;
        }


        public Builder addColumn(String column) {

            this.columns.add(Objects.requireNonNull(column));

            return this;
        }


        public Builder addColumns(List<String> columns) {

            if (columns == null) {
                throw new IllegalArgumentException(
                        "Columns cannot be null."
                );
            }

            for (String column : columns) {
                addColumn(column);
            }

            return this;
        }


        public Builder addValue(String value) {

            this.values.add(Objects.requireNonNull(value));

            return this;
        }


        public Builder addValues(List<String> values) {

            if (values == null) {
                throw new IllegalArgumentException(
                        "Values cannot be null."
                );
            }

            for (String value : values) {
                addValue(value);
            }

            return this;
        }
        
        public Builder addValueRow(List<String> row) {

        if (row == null) {
            throw new IllegalArgumentException(
                    "INSERT value row cannot be null."
            );
        }

        List<String> copy = new ArrayList<>();

        for (String value : row) {
            copy.add(
                    Objects.requireNonNull(
                            value,
                            "INSERT value cannot be null."
                    )
            );
        }

        valueRows.add(copy);

        if (valueRows.size() == 1) {
            values.clear();
            values.addAll(copy);
        }

        return this;
    }


    public Builder valueRows(List<List<String>> rows) {

        if (rows == null) {
            throw new IllegalArgumentException(
                    "INSERT value rows cannot be null."
            );
        }

        valueRows.clear();
        values.clear();

        for (List<String> row : rows) {
            addValueRow(row);
        }

        return this;
    }


        public Builder addColumnDefinition(String definition) {

            this.columnDefinitions.add(
                    Objects.requireNonNull(definition)
            );

            return this;
        }


        public Builder addColumnDefinitions(
                List<String> definitions
        ) {

            if (definitions == null) {
                throw new IllegalArgumentException(
                        "Column definitions cannot be null."
                );
            }

            for (String definition : definitions) {
                addColumnDefinition(definition);
            }

            return this;
        }


        public Builder assignment(
                String column,
                String value
        ) {

            if (column == null || column.isBlank()) {
                throw new IllegalArgumentException(
                        "Assignment column cannot be empty."
                );
            }

            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(
                        "Assignment value cannot be empty."
                );
            }

            if (assignments.containsKey(column)) {
                throw new IllegalArgumentException(
                        "Duplicate assignment: " + column
                );
            }

            assignments.put(column, value);

            return this;
        }


        public Builder additionalClause(
                String name,
                String value
        ) {

            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(
                        "Additional clause name cannot be empty."
                );
            }

            additionalClauses.put(
                    name,
                    Objects.requireNonNull(value)
            );

            return this;
        }


        public Builder additionalClauses(
                Map<String, String> clauses
        ) {

            if (clauses == null) {
                throw new IllegalArgumentException(
                        "Additional clauses cannot be null."
                );
            }

            clauses.forEach(this::additionalClause);

            return this;
        }


        public Builder where(
                String condition,
                SqlExpressionParser.Expression expression
        ) {

            this.whereCondition = condition;
            this.whereExpression = expression;

            return this;
        }


        public Builder alterOperation(
                SqlStatementParser.AlterOperation operation
        ) {

            this.alterOperation = operation;

            return this;
        }


        public Builder columnDefinition(String definition) {

            this.columnDefinition = definition;

            return this;
        }


        // -----------------------------------------------------
        // SELECT BUILDER METHODS
        // -----------------------------------------------------

        public Builder addProjection(String projection) {

            if (projection == null || projection.isBlank()) {
                throw new IllegalArgumentException(
                        "SELECT projection cannot be empty."
                );
            }

            projections.add(projection);

            return this;
        }


        public Builder projections(List<String> projections) {

            if (projections == null) {
                throw new IllegalArgumentException(
                        "SELECT projections cannot be null."
                );
            }

            for (String projection : projections) {
                addProjection(projection);
            }

            return this;
        }


        public Builder baseTable(SelectTableReference baseTable) {

            this.baseTable = Objects.requireNonNull(baseTable);

            return this;
        }


        public Builder addJoin(SelectJoinClause join) {

            joins.add(Objects.requireNonNull(join));

            return this;
        }


        public Builder joins(List<SelectJoinClause> joins) {

            if (joins == null) {
                throw new IllegalArgumentException(
                        "JOIN clauses cannot be null."
                );
            }

            for (SelectJoinClause join : joins) {
                addJoin(join);
            }

            return this;
        }


        public Builder selectClause(
                String name,
                String value
        ) {

            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(
                        "SELECT clause name cannot be empty."
                );
            }

            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(
                        "SELECT clause value cannot be empty."
                );
            }

            String normalizedName = name.toLowerCase(
                    java.util.Locale.ROOT
            );

            if (selectClauses.containsKey(normalizedName)) {
                throw new IllegalArgumentException(
                        "Duplicate SELECT clause: " + normalizedName
                );
            }

            selectClauses.put(normalizedName, value);

            return this;
        }


        public Builder selectClauses(
                Map<String, String> clauses
        ) {

            if (clauses == null) {
                throw new IllegalArgumentException(
                        "SELECT clauses cannot be null."
                );
            }

            clauses.forEach(this::selectClause);

            return this;
        }


        // -----------------------------------------------------
        // BUILD
        // -----------------------------------------------------

        public ParsedStatement build() {

            return new ParsedStatement(this);
        }
    }
}