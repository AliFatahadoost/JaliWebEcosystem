package jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;
import jaliwebengine.JaliDB.Instructions.SqlWhereParser;

import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public final class SelectJoinResolver {

    public enum JoinType {
        INNER,
        LEFT,
        RIGHT,
        FULL
    }

    public enum TableSide {
        BASE,
        JOINED
    }
    
    /**
    * Describes one table participating in a JOIN sequence.
    *
    * The schema maps lowercase column names to their
    * actual database column names.
    */
   public static final class TableSchema {

       private final String tableName;
       private final String alias;
       private final Map<String, String> columns;

       public TableSchema(
               String tableName,
               String alias,
               Map<String, String> columns
       ) {

           if (tableName == null || tableName.isBlank()) {
               throw new IllegalArgumentException(
                       "Table name cannot be empty."
               );
           }

           if (columns == null) {
               throw new IllegalArgumentException(
                       "Table schema cannot be null."
               );
           }

           this.tableName = tableName.strip();

           this.alias = alias == null || alias.isBlank()
                   ? this.tableName
                   : alias.strip();

           this.columns = new LinkedHashMap<>(columns);
       }

       public String getTableName() {
           return tableName;
       }

       public String getAlias() {
           return alias;
       }

       public Map<String, String> getColumns() {
           return new LinkedHashMap<>(columns);
       }
   }

    public static final class ResolvedColumn {

        private final TableSide side;
        private final String columnName;

        /*
         * New table-aware identity.
         * These fields are null for legacy resolutions.
         */
        private final String tableName;
        private final String tableAlias;

        /**
         * Backward-compatible constructor.
         */
        public ResolvedColumn(
                TableSide side,
                String columnName
        ) {

            this(side, columnName, null, null);
        }

        /**
         * Table-aware constructor.
         */
        public ResolvedColumn(
                TableSide side,
                String columnName,
                String tableName,
                String tableAlias
        ) {

            if (side == null) {
                throw new IllegalArgumentException(
                        "Column table side cannot be null."
                );
            }

            if (columnName == null || columnName.isBlank()) {
                throw new IllegalArgumentException(
                        "Column name cannot be empty."
                );
            }

            this.side = side;
            this.columnName = columnName;
            this.tableName = tableName;
            this.tableAlias = tableAlias;
        }

        public TableSide getSide() {
            return side;
        }

        public String getColumnName() {
            return columnName;
        }

        public String getTableName() {
            return tableName;
        }

        public String getTableAlias() {
            return tableAlias;
        }
    }

    public static final class JoinDefinition {

        private final JoinType joinType;
        private final String joinTable;
        private final String baseAlias;
        private final String joinAlias;

        private final ResolvedColumn leftColumn;
        private final ResolvedColumn rightColumn;

        private final SqlExpressionParser.Expression onExpression;

        private JoinDefinition(
                JoinType joinType,
                String joinTable,
                String baseAlias,
                String joinAlias,
                ResolvedColumn leftColumn,
                ResolvedColumn rightColumn,
                SqlExpressionParser.Expression onExpression
        ) {
            this.joinType = joinType;
            this.joinTable = joinTable;
            this.baseAlias = baseAlias;
            this.joinAlias = joinAlias;
            this.leftColumn = leftColumn;
            this.rightColumn = rightColumn;
            this.onExpression = onExpression;
        }

        public JoinType getJoinType() {
            return joinType;
        }

        public String getJoinTable() {
            return joinTable;
        }

        public String getBaseAlias() {
            return baseAlias;
        }

        public String getJoinAlias() {
            return joinAlias;
        }

        public ResolvedColumn getLeftColumn() {
            return leftColumn;
        }

        public ResolvedColumn getRightColumn() {
            return rightColumn;
        }

        public SqlExpressionParser.Expression getOnExpression() {
            return onExpression;
        }

        public boolean hasOnExpression() {
            return onExpression != null;
        }
    }

    private final SqlWhereParser expressionParser;

    public SelectJoinResolver() {
        this.expressionParser = new SqlWhereParser();
    }

    public JoinDefinition resolve(
            Map<String, String> clauses,
            String baseTableName,
            Map<String, String> baseColumns,
            Map<String, String> joinedColumns
    ) {

        if (clauses == null
                || baseColumns == null
                || joinedColumns == null) {

            throw new IllegalArgumentException(
                    "JOIN metadata and schemas cannot be null."
            );
        }

        if (baseTableName == null || baseTableName.isBlank()) {

            throw new IllegalArgumentException(
                    "Base table name cannot be empty."
            );
        }

        String joinTypeText =
                required(clauses, "joinType");

        String joinTable =
                required(clauses, "joinTable");

        String baseAlias = optional(
                clauses.get("baseAlias"),
                baseTableName
        );

        String joinAlias = optional(
                clauses.get("joinAlias"),
                joinTable
        );

        JoinType joinType =
                resolveJoinType(joinTypeText);

        /*
         * New expression-based JOIN path.
         *
         * The complete ON expression is parsed into
         * the existing SQL expression tree.
         */
        String onExpressionText =
                clauses.get("joinOnExpression");

        if (onExpressionText != null
                && !onExpressionText.isBlank()) {

            SqlExpressionParser.Expression expression;

            try {

                expression = expressionParser.parseCondition(
                        onExpressionText
                );

            } catch (Exception exception) {

                throw new IllegalArgumentException(
                        "Invalid JOIN ON expression: "
                                + exception.getMessage(),
                        exception
                );
            }

            validateExpressionColumns(
                    expression,
                    baseTableName,
                    joinTable,
                    baseAlias,
                    joinAlias,
                    baseColumns,
                    joinedColumns
            );

            return new JoinDefinition(
                    joinType,
                    joinTable,
                    baseAlias,
                    joinAlias,
                    null,
                    null,
                    expression
            );
        }

        /*
         * Backward-compatible simple equality path.
         *
         * Existing instructions without joinOnExpression
         * continue to use the original metadata.
         */
        String leftReference =
                required(clauses, "joinLeftColumn");

        String rightReference =
                required(clauses, "joinRightColumn");

        ResolvedColumn leftColumn = resolveColumn(
                leftReference,
                baseTableName,
                joinTable,
                baseAlias,
                joinAlias,
                baseColumns,
                joinedColumns
        );

        ResolvedColumn rightColumn = resolveColumn(
                rightReference,
                baseTableName,
                joinTable,
                baseAlias,
                joinAlias,
                baseColumns,
                joinedColumns
        );

        if (leftColumn.getSide() == rightColumn.getSide()) {

            throw new IllegalArgumentException(
                    "JOIN condition must compare columns "
                            + "from both tables."
            );
        }

        return new JoinDefinition(
                joinType,
                joinTable,
                baseAlias,
                joinAlias,
                leftColumn,
                rightColumn,
                null
        );
    }

    /*
     * Validates every column reference inside the
     * expression tree against the two JOIN schemas.
     */
    private void validateExpressionColumns(
            SqlExpressionParser.Expression expression,
            String baseTableName,
            String joinTableName,
            String baseAlias,
            String joinAlias,
            Map<String, String> baseColumns,
            Map<String, String> joinedColumns
    ) {

        if (expression instanceof SqlExpressionParser.LogicalExpression) {

            SqlExpressionParser.LogicalExpression logical =
                    (SqlExpressionParser.LogicalExpression) expression;

            validateExpressionColumns(
                    logical.getLeft(),
                    baseTableName,
                    joinTableName,
                    baseAlias,
                    joinAlias,
                    baseColumns,
                    joinedColumns
            );

            validateExpressionColumns(
                    logical.getRight(),
                    baseTableName,
                    joinTableName,
                    baseAlias,
                    joinAlias,
                    baseColumns,
                    joinedColumns
            );

            return;
        }

        if (expression instanceof SqlExpressionParser.ComparisonExpression) {

            SqlExpressionParser.ComparisonExpression comparison =
                    (SqlExpressionParser.ComparisonExpression) expression;

            validateOperand(
                    comparison.getLeft(),
                    baseTableName,
                    joinTableName,
                    baseAlias,
                    joinAlias,
                    baseColumns,
                    joinedColumns
            );

            validateOperand(
                    comparison.getRight(),
                    baseTableName,
                    joinTableName,
                    baseAlias,
                    joinAlias,
                    baseColumns,
                    joinedColumns
            );

            return;
        }

        throw new IllegalArgumentException(
                "Unsupported JOIN expression type."
        );
    }

    private void validateOperand(
            SqlExpressionParser.Operand operand,
            String baseTableName,
            String joinTableName,
            String baseAlias,
            String joinAlias,
            Map<String, String> baseColumns,
            Map<String, String> joinedColumns
    ) {

        if (operand == null) {

            throw new IllegalArgumentException(
                    "JOIN expression contains a null operand."
            );
        }

        if (operand.getType()
                != SqlExpressionParser.OperandType.COLUMN) {

            return;
        }

        resolveColumn(
                operand.getValue(),
                baseTableName,
                joinTableName,
                baseAlias,
                joinAlias,
                baseColumns,
                joinedColumns
        );
    }

    private JoinType resolveJoinType(String value) {

        String normalized = value.strip()
                .toUpperCase(Locale.ROOT)
                .replaceAll("\\s+OUTER$", "")
                .strip();

        try {

            return JoinType.valueOf(normalized);

        } catch (IllegalArgumentException exception) {

            throw new UnsupportedOperationException(
                    "Unsupported JOIN type: " + value,
                    exception
            );
        }
    }

    private ResolvedColumn resolveColumn(
            String reference,
            String baseTableName,
            String joinTableName,
            String baseAlias,
            String joinAlias,
            Map<String, String> baseColumns,
            Map<String, String> joinedColumns
    ) {

        if (reference == null || reference.isBlank()) {

            throw new IllegalArgumentException(
                    "JOIN column reference cannot be empty."
            );
        }

        String normalized = reference.strip();

        int separator = normalized.lastIndexOf('.');

        if (separator >= 0) {

            String qualifier =
                    normalized.substring(0, separator);

            String column =
                    normalized.substring(separator + 1);

            if (column.isBlank()) {

                throw new IllegalArgumentException(
                        "Invalid qualified JOIN column: " + reference
                );
            }

            if (qualifier.equalsIgnoreCase(baseAlias)
                    || qualifier.equalsIgnoreCase(baseTableName)) {

                return new ResolvedColumn(
                        TableSide.BASE,
                        resolveActualColumn(
                                column,
                                baseColumns
                        )
                );
            }

            if (qualifier.equalsIgnoreCase(joinAlias)
                    || qualifier.equalsIgnoreCase(joinTableName)) {

                return new ResolvedColumn(
                        TableSide.JOINED,
                        resolveActualColumn(
                                column,
                                joinedColumns
                        )
                );
            }

            throw new IllegalArgumentException(
                    "Unknown JOIN table qualifier: " + qualifier
            );
        }

        boolean inBase =
                containsColumn(normalized, baseColumns);

        boolean inJoined =
                containsColumn(normalized, joinedColumns);

        if (inBase && inJoined) {

            throw new IllegalArgumentException(
                    "Ambiguous JOIN column reference: " + normalized
            );
        }

        if (inBase) {

            return new ResolvedColumn(
                    TableSide.BASE,
                    resolveActualColumn(
                            normalized,
                            baseColumns
                    )
            );
        }

        if (inJoined) {

            return new ResolvedColumn(
                    TableSide.JOINED,
                    resolveActualColumn(
                            normalized,
                            joinedColumns
                    )
            );
        }

        throw new IllegalArgumentException(
                "Unknown JOIN column: " + normalized
        );
    }

    private String resolveActualColumn(
            String requested,
            Map<String, String> columns
    ) {

        for (Map.Entry<String, String> entry : columns.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {

                return entry.getValue();
            }
        }

        throw new IllegalArgumentException(
                "Unknown column: " + requested
        );
    }

    private boolean containsColumn(
            String requested,
            Map<String, String> columns
    ) {

        for (Map.Entry<String, String> entry : columns.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {

                return true;
            }
        }

        return false;
    }

    private String required(
            Map<String, String> clauses,
            String key
    ) {

        String value = clauses.get(key);

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    "Missing JOIN metadata: " + key
            );
        }

        return value.strip();
    }

    private String optional(
            String value,
            String fallback
    ) {

        if (value == null || value.isBlank()) {
            return fallback;
        }

        return value.strip();
    }
    
    /**
    * Resolves a JOIN against an accumulated set of
    * previously participating tables and one new table.
    *
    * The ON expression may reference any previously
    * participating table and the newly joined table.
    */
   public JoinDefinition resolve(
           Map<String, String> clauses,
           List<TableSchema> existingTables,
           TableSchema joinedTable
   ) {

       if (clauses == null) {
           throw new IllegalArgumentException(
                   "JOIN metadata cannot be null."
           );
       }

       if (existingTables == null || existingTables.isEmpty()) {
           throw new IllegalArgumentException(
                   "At least one existing table is required."
           );
       }

       if (joinedTable == null) {
           throw new IllegalArgumentException(
                   "New JOIN table cannot be null."
           );
       }

       Set<String> aliases = new HashSet<>();

       for (TableSchema table : existingTables) {

           if (table == null) {
               throw new IllegalArgumentException(
                       "Existing JOIN table cannot be null."
               );
           }

           if (!aliases.add(
                   table.getAlias().toLowerCase(Locale.ROOT)
           )) {
               throw new IllegalArgumentException(
                       "Duplicate JOIN table alias: "
                               + table.getAlias()
               );
           }
       }

       if (!aliases.add(
               joinedTable.getAlias().toLowerCase(Locale.ROOT)
       )) {
           throw new IllegalArgumentException(
                   "Duplicate JOIN table alias: "
                           + joinedTable.getAlias()
           );
       }

       String joinTypeText =
               required(clauses, "joinType");

       String joinTableName =
               required(clauses, "joinTable");

       if (!joinTableName.equalsIgnoreCase(
               joinedTable.getTableName()
       )) {
           throw new IllegalArgumentException(
                   "JOIN metadata table does not match "
                           + "the supplied table schema."
           );
       }

       String baseAlias =
               existingTables.get(0).getAlias();

       String joinAlias =
               optional(
                       clauses.get("joinAlias"),
                       joinedTable.getAlias()
               );

       if (!joinAlias.equalsIgnoreCase(joinedTable.getAlias())) {
           throw new IllegalArgumentException(
                   "JOIN alias does not match the supplied "
                           + "table schema."
           );
       }

       JoinType joinType =
               resolveJoinType(joinTypeText);

       String onExpressionText =
               clauses.get("joinOnExpression");

       if (onExpressionText != null
               && !onExpressionText.isBlank()) {

           SqlExpressionParser.Expression expression;

           try {

               expression = expressionParser.parseCondition(
                       onExpressionText
               );

           } catch (Exception exception) {

               throw new IllegalArgumentException(
                       "Invalid JOIN ON expression: "
                               + exception.getMessage(),
                       exception
               );
           }

           validateExpressionAcrossTables(
                   expression,
                   existingTables,
                   joinedTable
           );

           return new JoinDefinition(
                   joinType,
                   joinTableName,
                   baseAlias,
                   joinAlias,
                   null,
                   null,
                   expression
           );
       }

       /*
        * Backward-compatible simple equality metadata.
        */
       String leftReference =
               required(clauses, "joinLeftColumn");

       String rightReference =
               required(clauses, "joinRightColumn");

       ResolvedColumn leftColumn =
               resolveColumnAcrossTables(
                       leftReference,
                       existingTables,
                       joinedTable
               );

       ResolvedColumn rightColumn =
               resolveColumnAcrossTables(
                       rightReference,
                       existingTables,
                       joinedTable
               );

       boolean leftIsNewTable =
               leftColumn.getTableName().equalsIgnoreCase(
                       joinedTable.getTableName()
               )
               && leftColumn.getTableAlias().equalsIgnoreCase(
                       joinedTable.getAlias()
               );

       boolean rightIsNewTable =
               rightColumn.getTableName().equalsIgnoreCase(
                       joinedTable.getTableName()
               )
               && rightColumn.getTableAlias().equalsIgnoreCase(
                       joinedTable.getAlias()
               );

       if (leftIsNewTable == rightIsNewTable) {
           throw new IllegalArgumentException(
                   "JOIN condition must compare a column "
                           + "from the new table with a column "
                           + "from an existing table."
           );
       }

       return new JoinDefinition(
               joinType,
               joinTableName,
               baseAlias,
               joinAlias,
               leftColumn,
               rightColumn,
               null
       );
   }
   
   private void validateExpressionAcrossTables(
            SqlExpressionParser.Expression expression,
            List<TableSchema> existingTables,
            TableSchema joinedTable
    ) {

        if (expression instanceof SqlExpressionParser.LogicalExpression) {

            SqlExpressionParser.LogicalExpression logical =
                    (SqlExpressionParser.LogicalExpression) expression;

            validateExpressionAcrossTables(
                    logical.getLeft(),
                    existingTables,
                    joinedTable
            );

            validateExpressionAcrossTables(
                    logical.getRight(),
                    existingTables,
                    joinedTable
            );

            return;
        }

        if (expression instanceof SqlExpressionParser.ComparisonExpression) {

            SqlExpressionParser.ComparisonExpression comparison =
                    (SqlExpressionParser.ComparisonExpression) expression;

            validateOperandAcrossTables(
                    comparison.getLeft(),
                    existingTables,
                    joinedTable
            );

            validateOperandAcrossTables(
                    comparison.getRight(),
                    existingTables,
                    joinedTable
            );

            return;
        }

        throw new IllegalArgumentException(
                "Unsupported JOIN expression type."
        );
    }

    private void validateOperandAcrossTables(
            SqlExpressionParser.Operand operand,
            List<TableSchema> existingTables,
            TableSchema joinedTable
    ) {

        if (operand == null) {
            throw new IllegalArgumentException(
                    "JOIN expression contains a null operand."
            );
        }

        if (operand.getType()
                != SqlExpressionParser.OperandType.COLUMN) {
            return;
        }

        resolveColumnAcrossTables(
                operand.getValue(),
                existingTables,
                joinedTable
        );
    }
    
        private ResolvedColumn resolveColumnAcrossTables(
            String reference,
            List<TableSchema> existingTables,
            TableSchema joinedTable
    ) {

        if (reference == null || reference.isBlank()) {
            throw new IllegalArgumentException(
                    "JOIN column reference cannot be empty."
            );
        }

        String normalized = reference.strip();

        int separator = normalized.lastIndexOf('.');

        /*
         * Qualified column reference.
         */
        if (separator >= 0) {

            String qualifier =
                    normalized.substring(0, separator).strip();

            String column =
                    normalized.substring(separator + 1).strip();

            if (qualifier.isBlank() || column.isBlank()) {
                throw new IllegalArgumentException(
                        "Invalid qualified JOIN column: "
                                + reference
                );
            }

            TableSchema matchedTable = null;

            for (TableSchema table : existingTables) {

                if (qualifier.equalsIgnoreCase(table.getAlias())
                        || qualifier.equalsIgnoreCase(
                                table.getTableName()
                        )) {

                    if (matchedTable != null) {
                        throw new IllegalArgumentException(
                                "Ambiguous JOIN table qualifier: "
                                        + qualifier
                                        + ". Use a unique table alias."
                        );
                    }

                    matchedTable = table;
                }
            }

            if (qualifier.equalsIgnoreCase(joinedTable.getAlias())
                    || qualifier.equalsIgnoreCase(
                            joinedTable.getTableName()
                    )) {

                if (matchedTable != null) {
                    throw new IllegalArgumentException(
                            "Ambiguous JOIN table qualifier: "
                                    + qualifier
                    );
                }

                matchedTable = joinedTable;
            }

            if (matchedTable == null) {
                throw new IllegalArgumentException(
                        "Unknown JOIN table qualifier: "
                                + qualifier
                );
            }

            String actualColumn = resolveActualColumn(
                    column,
                    matchedTable.getColumns()
            );

            TableSide side =
                    matchedTable == joinedTable
                            ? TableSide.JOINED
                            : TableSide.BASE;

            return new ResolvedColumn(
                    side,
                    actualColumn,
                    matchedTable.getTableName(),
                    matchedTable.getAlias()
            );
        }

        /*
         * Unqualified column reference.
         * It must exist in exactly one participating table.
         */
        TableSchema matchedTable = null;
        String actualColumn = null;

        for (TableSchema table : existingTables) {

            if (containsColumn(normalized, table.getColumns())) {

                if (matchedTable != null) {
                    throw new IllegalArgumentException(
                            "Ambiguous JOIN column reference: "
                                    + normalized
                                    + ". Qualify it with a table alias."
                    );
                }

                matchedTable = table;

                actualColumn = resolveActualColumn(
                        normalized,
                        table.getColumns()
                );
            }
        }

        if (containsColumn(
                normalized,
                joinedTable.getColumns()
        )) {

            if (matchedTable != null) {
                throw new IllegalArgumentException(
                        "Ambiguous JOIN column reference: "
                                + normalized
                                + ". Qualify it with a table alias."
                );
            }

            matchedTable = joinedTable;

            actualColumn = resolveActualColumn(
                    normalized,
                    joinedTable.getColumns()
            );
        }

        if (matchedTable == null) {
            throw new IllegalArgumentException(
                    "Unknown JOIN column: " + normalized
            );
        }

        TableSide side =
                matchedTable == joinedTable
                        ? TableSide.JOINED
                        : TableSide.BASE;

        return new ResolvedColumn(
                side,
                actualColumn,
                matchedTable.getTableName(),
                matchedTable.getAlias()
        );
    }
    
}