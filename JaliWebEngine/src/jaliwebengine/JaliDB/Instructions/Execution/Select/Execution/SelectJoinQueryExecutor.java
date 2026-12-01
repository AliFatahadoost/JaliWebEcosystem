package jaliwebengine.JaliDB.Instructions.Execution.Select.Execution;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectWhereEvaluator;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinDefinition;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinType;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSchema;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinProjectionResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectMetadataReader;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectRecordReader;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Evaluation.SelectValueNormalizer;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectJoinResultProjector;

import java.math.BigDecimal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class SelectJoinQueryExecutor {

    private static final int MAX_JOIN_COUNT = 100;

    private final SelectMetadataReader metadataReader;
    private final SelectRecordReader recordReader;

    private final SelectJoinResolver joinResolver;
    private final SelectMultiJoinExecutor multiJoinExecutor;

    private final SelectWhereEvaluator whereEvaluator;
    private final SelectValueNormalizer valueNormalizer;

    private final SelectJoinResultProjector resultProjector;

    public SelectJoinQueryExecutor(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.metadataReader = new SelectMetadataReader();
        this.recordReader = new SelectRecordReader(databaseEngine);

        this.joinResolver = new SelectJoinResolver();
        this.multiJoinExecutor = new SelectMultiJoinExecutor();

        this.whereEvaluator = new SelectWhereEvaluator();
        this.valueNormalizer = new SelectValueNormalizer();

        this.resultProjector = new SelectJoinResultProjector();
    }

    /**
     * Executes a SELECT query containing one or more JOIN clauses.
     *
     * JOIN stages are executed sequentially. Each subsequent JOIN
     * can reference every table participating in earlier stages.
     */
    public InstructionExecutionResult execute(
            DataBaseTemplates database,
            JaliInstruction instruction
    ) throws Exception {

        if (database == null) {
            throw new IllegalArgumentException(
                    "Database cannot be null."
            );
        }

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        String baseTable = instruction.getTableName();

        if (baseTable == null || baseTable.isBlank()) {
            throw new IllegalArgumentException(
                    "Base table name is required for JOIN."
            );
        }

        /*
         * Read JOIN metadata.
         */
        Map<String, String> clauses =
                metadataReader.readAdditionalClauses(instruction);

        /*
         * Determine the number of JOIN stages.
         *
         * Indexed metadata is preferred:
         * joinCount
         * join.0.type
         * join.0.table
         * join.0.alias
         * join.0.onExpression
         *
         * Legacy single-JOIN metadata remains supported.
         */
        int joinCount = resolveJoinCount(clauses);

        /*
         * Resolve the base table schema and alias.
         */
        Map<String, String> baseSchema =
                createSchema(database, baseTable);

        String baseAlias = getFirstNonBlank(
                getClause(clauses, "joinBaseAlias"),
                getClause(clauses, "baseAlias"),
                baseTable
        );

        List<TableSchema> participatingSchemas =
                new ArrayList<>();

        participatingSchemas.add(
                new TableSchema(
                        baseTable,
                        baseAlias,
                        baseSchema
                )
        );

        /*
         * Read the base table snapshot.
         */
        List<DatabaseRecord> baseRecords =
                recordReader.snapshotTableRecords(
                        database,
                        baseTable
                );

        /*
         * Convert base records into the accumulated row format
         * expected by SelectMultiJoinExecutor.
         */
        List<Map<String, String>> accumulatedRows =
                createBaseRows(
                        baseRecords,
                        participatingSchemas.get(0)
                );

        /*
         * Preserve the complete parameter list.
         *
         * Parameter references are globally numbered across
         * the complete SQL query. Every JOIN stage and WHERE
         * therefore receives the same parameter list.
         */
        List<String> parameters =
                new ArrayList<>(instruction.getParameters());

        /*
         * Execute each JOIN stage in SQL order.
         */
        for (int joinIndex = 0;
                joinIndex < joinCount;
                joinIndex++) {

            Map<String, String> joinClauses =
                    createJoinStageClauses(
                            clauses,
                            joinIndex,
                            joinCount
                    );

            String joinedTableName =
                    getClause(joinClauses, "joinTable");

            if (joinedTableName == null
                    || joinedTableName.isBlank()) {

                throw new IllegalArgumentException(
                        "JOIN table name is missing at position "
                                + joinIndex
                );
            }

            /*
             * Prevent a table from being introduced more than once.
             * Self-joins remain possible when they use distinct aliases
             * and are represented by distinct table references only
             * if the storage/query model supports them.
             */
            for (TableSchema existing : participatingSchemas) {

                if (existing.getAlias().equalsIgnoreCase(
                        getFirstNonBlank(
                                getClause(joinClauses, "joinAlias"),
                                joinedTableName
                        )
                )) {

                    throw new IllegalArgumentException(
                            "Duplicate JOIN table alias: "
                                    + existing.getAlias()
                    );
                }
            }

            /*
             * Resolve the next table schema and alias.
             */
            Map<String, String> joinedSchema =
                    createSchema(
                            database,
                            joinedTableName
                    );

            String joinedAlias =
                    getFirstNonBlank(
                            getClause(joinClauses, "joinAlias"),
                            joinedTableName
                    );

            TableSchema joinedTable =
                    new TableSchema(
                            joinedTableName,
                            joinedAlias,
                            joinedSchema
                    );

            /*
             * Resolve the JOIN against every table already
             * participating in the accumulated result.
             */
            JoinDefinition definition =
                    joinResolver.resolve(
                            joinClauses,
                            participatingSchemas,
                            joinedTable
                    );

            /*
             * Read the next table snapshot.
             */
            List<DatabaseRecord> joinedRecords =
                    recordReader.snapshotTableRecords(
                            database,
                            definition.getJoinTable()
                    );

            /*
             * Execute this JOIN stage.
             */
            accumulatedRows =
                    multiJoinExecutor.execute(
                            accumulatedRows,
                            joinedRecords,
                            definition,
                            participatingSchemas,
                            joinedTable,
                            parameters
                    );

            /*
             * The newly joined table becomes available to
             * every subsequent JOIN stage.
             */
            participatingSchemas.add(joinedTable);
        }

        /*
         * Resolve projections against every participating table.
         */
        List<SelectJoinProjectionResolver.Projection> projections =
                resolveProjections(
                        instruction,
                        participatingSchemas
                );

        /*
         * Resolve ORDER BY against every participating table.
         */
        Map<String, Boolean> orderBy =
                resolveOrderBy(
                        clauses,
                        participatingSchemas
                );

        /*
         * Apply WHERE after all JOIN stages.
         */
        boolean hasWhere =
                metadataReader.hasWhere(instruction);

        SqlExpressionParser.Expression whereExpression = null;

        if (hasWhere) {

            String whereCondition =
                    instruction.getArgument("whereCondition");

            whereExpression =
                    whereEvaluator.parse(whereCondition);
        }

        List<Map<String, String>> matchingRows =
                new ArrayList<>();

        for (Map<String, String> row : accumulatedRows) {

            if (row == null) {
                continue;
            }

            if (hasWhere) {

                boolean matches =
                        whereEvaluator.evaluate(
                                whereExpression,
                                row,
                                parameters
                        );

                if (!matches) {
                    continue;
                }
            }

            matchingRows.add(row);
        }

        /*
         * Apply ORDER BY before projection.
         */
        if (!orderBy.isEmpty()) {

            matchingRows.sort(
                    (left, right) -> {

                        for (Map.Entry<String, Boolean> order
                                : orderBy.entrySet()) {

                            String columnKey = order.getKey();

                            boolean ascending = order.getValue();

                            int comparison =
                                    compareOrderValues(
                                            left.get(columnKey),
                                            right.get(columnKey)
                                    );

                            if (comparison != 0) {

                                return ascending
                                        ? comparison
                                        : -comparison;
                            }
                        }

                        return 0;
                    }
            );
        }

        /*
         * Project the final accumulated results.
         */
        List<DatabaseRecord> resultRows =
                resultProjector.project(
                        matchingRows,
                        projections
                );

        return InstructionExecutionResult.success(
                "JOIN SELECT completed successfully. Returned rows: "
                        + resultRows.size(),
                resultRows,
                0
        );
    }

    // =========================================================
    // JOIN METADATA
    // =========================================================

    private int resolveJoinCount(
            Map<String, String> clauses
    ) {

        String countText =
                getClause(clauses, "joinCount");

        /*
         * Backward compatibility with legacy single-JOIN
         * instruction metadata.
         */
        if (countText == null) {

            if (getClause(clauses, "joinTable") != null) {
                return 1;
            }

            throw new IllegalArgumentException(
                    "JOIN metadata does not contain a JOIN count."
            );
        }

        int count;

        try {

            count = Integer.parseInt(countText.strip());

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid JOIN count: " + countText,
                    exception
            );
        }

        if (count <= 0 || count > MAX_JOIN_COUNT) {

            throw new IllegalArgumentException(
                    "JOIN count must be between 1 and "
                            + MAX_JOIN_COUNT + "."
            );
        }

        return count;
    }

    private Map<String, String> createJoinStageClauses(
            Map<String, String> clauses,
            int joinIndex,
            int joinCount
    ) {

        Map<String, String> result =
                new LinkedHashMap<>();

        /*
         * Legacy instructions use the original unindexed keys.
         */
        if (getClause(clauses, "joinCount") == null) {

            result.put(
                    "joinType",
                    getClause(clauses, "joinType")
            );

            result.put(
                    "joinTable",
                    getClause(clauses, "joinTable")
            );

            copyIfPresent(
                    result,
                    "joinAlias",
                    getClause(clauses, "joinAlias")
            );

            copyIfPresent(
                    result,
                    "baseAlias",
                    getClause(clauses, "baseAlias")
            );

            copyIfPresent(
                    result,
                    "joinOnExpression",
                    getClause(clauses, "joinOnExpression")
            );

            copyIfPresent(
                    result,
                    "joinLeftColumn",
                    getClause(clauses, "joinLeftColumn")
            );

            copyIfPresent(
                    result,
                    "joinRightColumn",
                    getClause(clauses, "joinRightColumn")
            );

            return result;
        }

        String prefix = "join." + joinIndex + ".";

        result.put(
                "joinType",
                requiredIndexedClause(
                        clauses,
                        prefix + "type",
                        joinIndex
                )
        );

        result.put(
                "joinTable",
                requiredIndexedClause(
                        clauses,
                        prefix + "table",
                        joinIndex
                )
        );

        String alias =
                getClause(clauses, prefix + "alias");

        if (alias != null && !alias.isBlank()) {
            result.put("joinAlias", alias);
        }

        String onExpression =
                getClause(clauses, prefix + "onExpression");

        if (onExpression != null && !onExpression.isBlank()) {

            result.put(
                    "joinOnExpression",
                    onExpression
            );
        }

        /*
         * Carry legacy base alias metadata when available.
         */
        String baseAlias =
                getFirstNonBlank(
                        getClause(clauses, "joinBaseAlias"),
                        getClause(clauses, "baseAlias")
                );

        copyIfPresent(
                result,
                "baseAlias",
                baseAlias
        );

        return result;
    }

    private String requiredIndexedClause(
            Map<String, String> clauses,
            String key,
            int joinIndex
    ) {

        String value = getClause(clauses, key);

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    "Missing JOIN metadata: " + key
                            + " at JOIN position " + joinIndex
            );
        }

        return value;
    }

    private void copyIfPresent(
            Map<String, String> target,
            String key,
            String value
    ) {

        if (value != null) {
            target.put(key, value);
        }
    }

    private String getClause(
            Map<String, String> clauses,
            String requestedKey
    ) {

        if (clauses == null || requestedKey == null) {
            return null;
        }

        for (Map.Entry<String, String> entry
                : clauses.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requestedKey)) {
                return entry.getValue();
            }
        }

        return null;
    }

    private String getFirstNonBlank(
            String... values
    ) {

        for (String value : values) {

            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }

        return null;
    }

    // =========================================================
    // SCHEMA AND BASE ROWS
    // =========================================================

    private Map<String, String> createSchema(
            DataBaseTemplates database,
            String tableName
    ) {

        if (database.getTable(tableName) == null) {

            throw new IllegalArgumentException(
                    "Table does not exist: " + tableName
            );
        }

        List<ColumnTemplates> columns =
                database.getTable(tableName).getColumns();

        Map<String, String> schema =
                new LinkedHashMap<>();

        for (ColumnTemplates column : columns) {

            String actualName = column.getColumnName();

            schema.put(
                    actualName.toLowerCase(Locale.ROOT),
                    actualName
            );
        }

        return schema;
    }

    private List<Map<String, String>> createBaseRows(
            List<DatabaseRecord> records,
            TableSchema baseTable
    ) {

        if (records == null) {

            throw new IllegalArgumentException(
                    "Base table records cannot be null."
            );
        }

        List<Map<String, String>> result =
                new ArrayList<>();

        for (DatabaseRecord record : records) {

            if (isInvalidRecord(record)) {
                continue;
            }

            Map<String, String> values =
                    record.getValues();

            Map<String, String> row =
                    new LinkedHashMap<>();

            for (Map.Entry<String, String> column
                    : baseTable.getColumns().entrySet()) {

                String actualName = column.getValue();

                String normalized =
                        actualName.toLowerCase(Locale.ROOT);

                String value = values.get(actualName);

                /*
                 * Table-qualified key.
                 */
                row.put(
                        baseTable.getTableName().toLowerCase(Locale.ROOT)
                                + "." + normalized,
                        value
                );

                /*
                 * Alias-qualified key.
                 */
                if (!baseTable.getAlias().equalsIgnoreCase(
                        baseTable.getTableName()
                )) {

                    row.put(
                            baseTable.getAlias().toLowerCase(Locale.ROOT)
                                    + "." + normalized,
                            value
                    );
                }

                /*
                 * Unqualified key. At the base-table stage
                 * every user column is unambiguous.
                 */
                row.put(
                        normalized,
                        value
                );
            }

            result.add(row);
        }

        return result;
    }

    private boolean isInvalidRecord(
            DatabaseRecord record
    ) {

        if (record == null) {
            return true;
        }

        Map<String, String> values =
                record.getValues();

        if (values == null) {
            return true;
        }

        String deleted =
                values.get("system_made_is_deleted");

        if (deleted == null) {
            return false;
        }

        String normalized = deleted.strip();

        return normalized.equals("1")
                || normalized.equalsIgnoreCase("true");
    }

    // =========================================================
    // SELECT PROJECTION RESOLUTION
    // =========================================================

    private List<SelectJoinProjectionResolver.Projection> resolveProjections(
            JaliInstruction instruction,
            List<TableSchema> schemas
    ) {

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

        List<SelectJoinProjectionResolver.Projection> result =
                new ArrayList<>();

        /*
         * SELECT *
         */
        if (count == 1
                && "*".equals(
                        instruction.getArgument("column.0").strip()
                )) {

            for (TableSchema table : schemas) {

                for (String actualName
                        : table.getColumns().values()) {

                    if (isSystemColumn(actualName)) {
                        continue;
                    }

                    String key =
                            buildColumnKey(
                                    table.getTableName(),
                                    actualName
                            );

                    result.add(
                            new SelectJoinProjectionResolver.Projection(
                                    key,
                                    key
                            )
                    );
                }
            }

            if (result.isEmpty()) {

                throw new IllegalArgumentException(
                        "JOIN SELECT contains no selectable columns."
                );
            }

            return result;
        }

        /*
         * Explicit SELECT columns.
         */
        for (int i = 0; i < count; i++) {

            String requested =
                    instruction.getArgument("column." + i);

            if (requested == null || requested.isBlank()) {

                throw new IllegalArgumentException(
                        "Missing SELECT column at position " + i
                );
            }

            String normalized = requested.strip();

            String resolved =
                    resolveProjectionColumn(
                            normalized,
                            schemas
                    );

            for (SelectJoinProjectionResolver.Projection existing
                    : result) {

                if (existing.getColumnKey()
                        .equalsIgnoreCase(resolved)) {

                    throw new IllegalArgumentException(
                            "Duplicate SELECT column: " + normalized
                    );
                }
            }

            result.add(
                    new SelectJoinProjectionResolver.Projection(
                            normalized,
                            resolved
                    )
            );
        }

        return result;
    }

    private String resolveProjectionColumn(
            String requested,
            List<TableSchema> schemas
    ) {

        int separator = requested.indexOf('.');

        /*
         * Qualified column reference.
         */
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

            for (TableSchema table : schemas) {

                if (qualifier.equalsIgnoreCase(table.getTableName())
                        || qualifier.equalsIgnoreCase(table.getAlias())) {

                    String actual =
                            resolveActualColumn(
                                    column,
                                    table.getColumns()
                            );

                    return buildColumnKey(
                            table.getTableName(),
                            actual
                    );
                }
            }

            throw new IllegalArgumentException(
                    "Unknown SELECT table or alias: " + qualifier
            );
        }

        /*
         * Unqualified column reference.
         * It must occur in exactly one participating schema.
         */
        TableSchema matchedTable = null;
        String actualColumn = null;

        for (TableSchema table : schemas) {

            String actual =
                    findActualColumn(
                            requested,
                            table.getColumns()
                    );

            if (actual == null) {
                continue;
            }

            if (matchedTable != null) {

                throw new IllegalArgumentException(
                        "Ambiguous SELECT column: " + requested
                                + ". Qualify it with its table or alias."
                );
            }

            matchedTable = table;
            actualColumn = actual;
        }

        if (matchedTable == null) {

            throw new IllegalArgumentException(
                    "Unknown SELECT column: " + requested
            );
        }

        if (isSystemColumn(actualColumn)) {

            throw new IllegalArgumentException(
                    "System columns cannot be selected: " + requested
            );
        }

        return buildColumnKey(
                matchedTable.getTableName(),
                actualColumn
        );
    }

    // =========================================================
    // ORDER BY RESOLUTION
    // =========================================================

    private Map<String, Boolean> resolveOrderBy(
            Map<String, String> clauses,
            List<TableSchema> schemas
    ) {

        Map<String, Boolean> result =
                new LinkedHashMap<>();

        for (Map.Entry<String, String> clause
                : clauses.entrySet()) {

            String key = clause.getKey();

            if (isJoinMetadata(key)) {
                continue;
            }

            if (!key.equalsIgnoreCase("ORDER BY")) {

                throw new UnsupportedOperationException(
                        "JOIN clause is not yet supported: " + key
                );
            }

            String orderText = clause.getValue();

            if (orderText == null || orderText.isBlank()) {

                throw new IllegalArgumentException(
                        "ORDER BY requires at least one column."
                );
            }

            /*
             * ORDER BY currently supports column references and
             * ASC/DESC directions, consistent with the existing
             * single-JOIN implementation.
             */
            String[] expressions = orderText.split(",");

            for (String expression : expressions) {

                String[] parts =
                        expression.strip().split("\\s+");

                if (parts.length < 1
                        || parts.length > 2
                        || parts[0].isBlank()) {

                    throw new IllegalArgumentException(
                            "Invalid ORDER BY expression: " + expression
                    );
                }

                String columnKey =
                        resolveOrderColumn(
                                parts[0],
                                schemas
                        );

                boolean ascending = true;

                if (parts.length == 2) {

                    if (parts[1].equalsIgnoreCase("ASC")) {
                        ascending = true;

                    } else if (parts[1].equalsIgnoreCase("DESC")) {
                        ascending = false;

                    } else {

                        throw new IllegalArgumentException(
                                "Invalid ORDER BY direction: " + parts[1]
                        );
                    }
                }

                if (result.containsKey(columnKey)) {

                    throw new IllegalArgumentException(
                            "Duplicate ORDER BY column: " + parts[0]
                    );
                }

                result.put(columnKey, ascending);
            }
        }

        return result;
    }

    private String resolveOrderColumn(
            String requested,
            List<TableSchema> schemas
    ) {

        int separator = requested.indexOf('.');

        if (separator >= 0) {

            if (separator != requested.lastIndexOf('.')
                    || separator == 0
                    || separator == requested.length() - 1) {

                throw new IllegalArgumentException(
                        "Invalid qualified ORDER BY column: " + requested
                );
            }

            String qualifier =
                    requested.substring(0, separator).strip();

            String column =
                    requested.substring(separator + 1).strip();

            for (TableSchema table : schemas) {

                if (qualifier.equalsIgnoreCase(table.getTableName())
                        || qualifier.equalsIgnoreCase(table.getAlias())) {

                    String actual =
                            resolveActualColumn(
                                    column,
                                    table.getColumns()
                            );

                    if (isSystemColumn(actual)) {

                        throw new IllegalArgumentException(
                                "System columns cannot be used in ORDER BY."
                        );
                    }

                    return buildColumnKey(
                            table.getTableName(),
                            actual
                    );
                }
            }

            throw new IllegalArgumentException(
                    "Unknown ORDER BY table or alias: " + qualifier
            );
        }

        TableSchema matchedTable = null;
        String actualColumn = null;

        for (TableSchema table : schemas) {

            String actual =
                    findActualColumn(
                            requested,
                            table.getColumns()
                    );

            if (actual == null) {
                continue;
            }

            if (matchedTable != null) {

                throw new IllegalArgumentException(
                        "Ambiguous ORDER BY column: " + requested
                                + ". Qualify it with its table or alias."
                );
            }

            matchedTable = table;
            actualColumn = actual;
        }

        if (matchedTable == null) {

            throw new IllegalArgumentException(
                    "Unknown ORDER BY column: " + requested
            );
        }

        if (isSystemColumn(actualColumn)) {

            throw new IllegalArgumentException(
                    "System columns cannot be used in ORDER BY."
            );
        }

        return buildColumnKey(
                matchedTable.getTableName(),
                actualColumn
        );
    }

    private boolean isJoinMetadata(
            String key
    ) {

        if (key == null) {
            return false;
        }

        String normalized =
                key.toLowerCase(Locale.ROOT);

        if (normalized.equals("jointype")
                || normalized.equals("jointable")
                || normalized.equals("joinleftcolumn")
                || normalized.equals("joinrightcolumn")
                || normalized.equals("basealias")
                || normalized.equals("joinalias")
                || normalized.equals("joinonexpression")
                || normalized.equals("joincount")
                || normalized.equals("joinbasetable")
                || normalized.equals("joinbasealias")) {

            return true;
        }

        return Pattern.matches(
                "join\\.\\d+\\.(type|table|alias|onexpression)",
                normalized
        );
    }

    // =========================================================
    // SCHEMA HELPERS
    // =========================================================

    private String resolveActualColumn(
            String requested,
            Map<String, String> schema
    ) {

        String actual =
                findActualColumn(requested, schema);

        if (actual == null) {

            throw new IllegalArgumentException(
                    "Unknown column: " + requested
            );
        }

        if (isSystemColumn(actual)) {

            throw new IllegalArgumentException(
                    "System columns cannot be selected: " + requested
            );
        }

        return actual;
    }

    private String findActualColumn(
            String requested,
            Map<String, String> schema
    ) {

        if (requested == null || schema == null) {
            return null;
        }

        for (Map.Entry<String, String> entry
                : schema.entrySet()) {

            if (entry.getKey().equalsIgnoreCase(requested)
                    || entry.getValue().equalsIgnoreCase(requested)) {

                return entry.getValue();
            }
        }

        return null;
    }

    private String buildColumnKey(
            String tableName,
            String columnName
    ) {

        return tableName.toLowerCase(Locale.ROOT)
                + "."
                + columnName.toLowerCase(Locale.ROOT);
    }

    private boolean isSystemColumn(
            String columnName
    ) {

        return columnName.toLowerCase(Locale.ROOT)
                .startsWith("system_made_");
    }

    // =========================================================
    // ORDERING
    // =========================================================

    private int compareOrderValues(
            String left,
            String right
    ) {

        if (left == null && right == null) {
            return 0;
        }

        if (left == null) {
            return -1;
        }

        if (right == null) {
            return 1;
        }

        String normalizedLeft =
                valueNormalizer.normalizeSqlStringValue(left);

        String normalizedRight =
                valueNormalizer.normalizeSqlStringValue(right);

        try {

            BigDecimal leftNumber =
                    new BigDecimal(normalizedLeft.strip());

            BigDecimal rightNumber =
                    new BigDecimal(normalizedRight.strip());

            return leftNumber.compareTo(rightNumber);

        } catch (NumberFormatException ignored) {

            return normalizedLeft.compareToIgnoreCase(
                    normalizedRight
            );
        }
    }
}