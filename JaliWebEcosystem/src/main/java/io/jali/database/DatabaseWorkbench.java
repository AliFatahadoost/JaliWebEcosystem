package io.jali.database;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;
import io.jali.logging.AuditLog.Severity;
import io.jali.projects.Projects;

import java.net.InetAddress;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLXML;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.TemporalAccessor;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DatabaseWorkbench
 *
 * First operational slice of Jali's Database Manager.
 *
 * Implemented in this milestone:
 * - Read-only SQL query execution against an explicitly selected project DB.
 * - Query execution is bounded by a result row cap and uses the existing
 *   Database query timeout.
 * - Object definition retrieval for views, procedures and functions.
 * - Paginated, read-only Stage/Production table data browsing.
 * - Auditing of database queries, including success/failure, actor and IP.
 *
 * Security invariants:
 * - No client-provided JDBC URL, database name, or connection string is used.
 * - All operations resolve a registered project pool from projectCode and
 *   an explicit STAGE/PRODUCTION environment.
 * - The query editor accepts a single read-only SELECT/CTE statement only.
 * - Production is always read-only in this service.
 * - No query can change database context or use three/four-part names to
 *   cross into another database/server.
 * - Table identifiers are resolved against SQL Server metadata and quoted
 *   as identifiers; values are always bound as PreparedStatement parameters.
 * - This service never uses JaliSystemDB for project browsing/querying.
 *
 * Next database milestones will add controlled Stage row mutation and
 *   schema/table/procedure authoring with versioned ArtifactStore commits.
 */
public final class DatabaseWorkbench implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(DatabaseWorkbench.class.getName());

    private static final String QUERY_ROUTE =
            "/api/projects/{projectCode}/database/{environment}/query";

    private static final String DEFINITION_ROUTE =
            "/api/projects/{projectCode}/database/{environment}/objects/{schema}/{objectName}/definition";

    private static final String TABLE_ROWS_ROUTE =
            "/api/projects/{projectCode}/database/{environment}/tables/{schema}/{tableName}/rows";

    private static final int DEFAULT_QUERY_ROWS = 250;
    private static final int MAX_QUERY_ROWS = 500;
    private static final int MAX_SQL_LENGTH = 100_000;
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 200;
    private static final int MAX_PAGE_OFFSET = 5_000_000;

    private static final Set<String> BLOCKED_SQL_WORDS = Set.of(
            "INSERT", "UPDATE", "DELETE", "MERGE", "CREATE", "ALTER",
            "DROP", "TRUNCATE", "USE", "EXEC", "EXECUTE", "INTO",
            "GRANT", "REVOKE", "DENY", "BACKUP", "RESTORE", "DBCC",
            "WAITFOR", "BULK", "KILL", "SHUTDOWN", "RECONFIGURE",
            "DECLARE", "SET", "BEGIN", "COMMIT", "ROLLBACK", "TRANSACTION",
            "OPENROWSET", "OPENDATASOURCE", "OPENQUERY", "OPENXML", "GO"
    );

    private static final Pattern WORD_PATTERN =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /**
     * Matches three-part or four-part unquoted identifiers in the neutralized
     * SQL text. Bracketed identifiers are represented by a stable marker by
     * the scanner, so this also catches [OtherDb].[dbo].[Users].
     */
    private static final Pattern CROSS_DATABASE_PATTERN = Pattern.compile(
            "(?i)\\b(?:FROM|JOIN|APPLY)\\s+"
                    + "(?:[A-Za-z_][A-Za-z0-9_]*|Q)\\s*\\.\\s*"
                    + "(?:[A-Za-z_][A-Za-z0-9_]*|Q)?\\s*\\.\\s*"
                    + "(?:[A-Za-z_][A-Za-z0-9_]*|Q)"
    );

    private static final String OBJECT_DEFINITION_SQL = """
            SELECT
                o.type_desc AS ObjectType,
                OBJECT_DEFINITION(o.object_id) AS Definition,
                o.modify_date AS ModifiedAt
            FROM sys.objects o
            INNER JOIN sys.schemas s ON s.schema_id = o.schema_id
            WHERE s.name = ?
              AND o.name = ?
              AND o.is_ms_shipped = 0
              AND o.type IN ('V', 'P', 'FN', 'IF', 'TF', 'FS', 'FT')
            """;

    private static final String TABLE_EXISTS_SQL = """
            SELECT COUNT(*) AS ObjectCount
            FROM sys.tables t
            INNER JOIN sys.schemas s ON s.schema_id = t.schema_id
            WHERE s.name = ?
              AND t.name = ?
              AND t.is_ms_shipped = 0
            """;

    private static final String TABLE_COLUMNS_SQL = """
            SELECT
                c.column_id AS OrdinalPosition,
                c.name AS ColumnName,
                ty.name AS DataType,
                c.max_length AS MaxLengthBytes,
                c.precision AS NumericPrecision,
                c.scale AS NumericScale,
                c.is_nullable AS IsNullable,
                c.is_identity AS IsIdentity,
                c.is_computed AS IsComputed
            FROM sys.columns c
            INNER JOIN sys.tables t ON t.object_id = c.object_id
            INNER JOIN sys.schemas s ON s.schema_id = t.schema_id
            INNER JOIN sys.types ty ON ty.user_type_id = c.user_type_id
            WHERE s.name = ? AND t.name = ?
            ORDER BY c.column_id
            """;

    private static final String PRIMARY_KEY_SQL = """
            SELECT c.name AS ColumnName
            FROM sys.indexes i
            INNER JOIN sys.index_columns ic
                ON ic.object_id = i.object_id AND ic.index_id = i.index_id
            INNER JOIN sys.columns c
                ON c.object_id = ic.object_id AND c.column_id = ic.column_id
            WHERE i.object_id = OBJECT_ID(?)
              AND i.is_primary_key = 1
            ORDER BY ic.key_ordinal
            """;

    private final Database database;
    private final Authentication authentication;
    private final Authorization authorization;
    private final Projects projects;
    private final AuditLog auditLog;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile HTTP http;
    private volatile List<RouteRegistration> routes = List.of();

    public DatabaseWorkbench(
            Database database,
            Authentication authentication,
            Authorization authorization,
            Projects projects,
            AuditLog auditLog
    ) {
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.auditLog = Objects.requireNonNull(auditLog, "AuditLog is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (!database.isRunning() || !authentication.isRunning()
                || !authorization.isRunning() || !projects.isRunning()
                || !auditLog.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "Database, Authentication, Authorization, Projects and AuditLog "
                            + "must be running before DatabaseWorkbench."
            );
        }

        HTTP shared = core.http();
        List<RouteRegistration> added = new ArrayList<>();
        try {
            shared.post(QUERY_ROUTE, this::handleQuery);
            added.add(new RouteRegistration("POST", QUERY_ROUTE));
            shared.get(DEFINITION_ROUTE, this::handleDefinition);
            added.add(new RouteRegistration("GET", DEFINITION_ROUTE));
            shared.get(TABLE_ROWS_ROUTE, this::handleTableRows);
            added.add(new RouteRegistration("GET", TABLE_ROWS_ROUTE));

            http = shared;
            routes = List.copyOf(added);
            LOGGER.info("Database workbench query and browsing APIs initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(shared, added);
            http = null;
            routes = List.of();
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        HTTP shared = http;
        http = null;
        if (shared != null) {
            removeRoutes(shared, routes);
        }
        routes = List.of();
    }

    public boolean isRunning() {
        return running.get();
    }

    private HTTP.Response handleQuery(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) {
            return access.error();
        }

        QueryRequest input;
        try {
            input = request.json(QueryRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_query_request", "A JSON body containing sql is required.");
        }
        if (input == null || input.sql() == null || input.sql().isBlank()) {
            return badRequest("empty_query", "Enter a SQL SELECT query before running it.");
        }

        String validationError = validateReadOnlyQuery(input.sql());
        if (validationError != null) {
            auditQuery(access, request, input.sql(), "REJECTED", 0L, 0,
                    validationError);
            return HTTP.Response.json(400, Map.of(
                    "success", false,
                    "error", "read_only_query_required",
                    "message", validationError,
                    "allowedStatement", "SELECT or read-only WITH/CTE"
            ));
        }

        int maxRows = normalizeQueryRows(input.maxRows());
        long started = System.nanoTime();
        try {
            List<Map<String, Object>> rows = database.queryProject(
                    access.projectCode(),
                    access.environment(),
                    maxRows,
                    input.sql().trim(),
                    new Object[0]
            );
            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
            List<String> columns = rows.isEmpty()
                    ? List.of()
                    : List.copyOf(rows.get(0).keySet());
            boolean capped = rows.size() >= maxRows;

            auditQuery(access, request, input.sql(), "SUCCEEDED", elapsedMs,
                    rows.size(), capped ? "Result may be capped at the requested row limit." : null);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("projectCode", access.projectCode());
            response.put("environment", access.environment().name());
            response.put("statementType", "READ_ONLY");
            response.put("columns", columns);
            response.put("rows", jsonSafeRows(rows));
            response.put("rowCount", rows.size());
            response.put("maxRows", maxRows);
            response.put("truncated", capped);
            response.put("elapsedMs", elapsedMs);
            response.put("message", capped
                    ? "The result reached the configured row limit. Increase filters or narrow the query."
                    : "Query completed successfully.");
            return HTTP.Response.json(response);
        } catch (RuntimeException exception) {
            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
            String safe = safeError(exception);
            auditQuery(access, request, input.sql(), "FAILED", elapsedMs, 0, safe);
            LOGGER.log(Level.WARNING, "Read-only project query failed for "
                    + access.projectCode() + "/" + access.environment(), exception);
            return HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "query_execution_failed",
                    "message", safe,
                    "elapsedMs", elapsedMs
            ));
        }
    }

    private HTTP.Response handleDefinition(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) {
            return access.error();
        }
        String schema = request.pathParam("schema");
        String name = request.pathParam("objectName");
        if (!isValidIdentifier(schema) || !isValidIdentifier(name)) {
            return badRequest("invalid_object", "Schema and object names must be valid identifiers.");
        }
        try {
            List<Map<String, Object>> rows = database.queryProject(
                    access.projectCode(), access.environment(), 2,
                    OBJECT_DEFINITION_SQL, schema, name
            );
            if (rows.isEmpty()) {
                return HTTP.Response.json(404, Map.of(
                        "success", false,
                        "error", "object_definition_not_found",
                        "message", "The object does not exist or is not a supported programmable object."
                ));
            }
            Map<String, Object> row = rows.get(0);
            Object definition = column(row, "Definition");
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("projectCode", access.projectCode());
            response.put("environment", access.environment().name());
            response.put("schema", schema);
            response.put("objectName", name);
            response.put("objectType", stringValue(column(row, "ObjectType"), "UNKNOWN"));
            response.put("definitionAvailable", definition != null);
            response.put("definition", definition == null ? "" : definition.toString());
            response.put("modifiedAt", column(row, "ModifiedAt") == null
                    ? "" : column(row, "ModifiedAt").toString());
            if (definition == null) {
                response.put("message", "SQL Server does not expose a stored CREATE definition for this object type. Use the Columns view for table metadata.");
            }
            return HTTP.Response.json(response);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Database object definition could not be loaded.", exception);
            return HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "object_definition_failed",
                    "message", safeError(exception)
            ));
        }
    }

    private HTTP.Response handleTableRows(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) {
            return access.error();
        }
        String schema = request.pathParam("schema");
        String table = request.pathParam("tableName");
        if (!isValidIdentifier(schema) || !isValidIdentifier(table)) {
            return badRequest("invalid_table", "Schema and table names must be valid identifiers.");
        }

        int offset;
        int limit;
        try {
            offset = parseBoundedInteger(request.queryParam("offset", "0"),
                    0, MAX_PAGE_OFFSET, "offset");
            limit = parseBoundedInteger(request.queryParam("limit",
                    Integer.toString(DEFAULT_PAGE_SIZE)), 1, MAX_PAGE_SIZE, "limit");
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_paging", exception.getMessage());
        }

        try {
            List<Map<String, Object>> exists = database.queryProject(
                    access.projectCode(), access.environment(), 1,
                    TABLE_EXISTS_SQL, schema, table
            );
            if (exists.isEmpty() || toLong(column(exists.get(0), "ObjectCount")) < 1L) {
                return HTTP.Response.json(404, Map.of(
                        "success", false,
                        "error", "table_not_found"
                ));
            }

            List<Map<String, Object>> columnRows = database.queryProject(
                    access.projectCode(), access.environment(), 500,
                    TABLE_COLUMNS_SQL, schema, table
            );
            if (columnRows.isEmpty()) {
                return HTTP.Response.json(404, Map.of(
                        "success", false,
                        "error", "table_columns_not_found"
                ));
            }

            String qualifiedName = quoteIdentifier(schema) + "." + quoteIdentifier(table);
            List<Map<String, Object>> keyRows = database.queryProject(
                    access.projectCode(), access.environment(), 32,
                    PRIMARY_KEY_SQL, "[" + schema.replace("]", "]]" ) + "].["
                            + table.replace("]", "]]" ) + "]"
            );
            List<String> primaryKey = keyRows.stream()
                    .map(row -> stringValue(column(row, "ColumnName"), ""))
                    .filter(value -> !value.isBlank())
                    .toList();

            String orderBy = primaryKey.isEmpty()
                    ? "(SELECT 0)"
                    : primaryKey.stream().map(DatabaseWorkbench::quoteIdentifier)
                            .reduce((left, right) -> left + ", " + right).orElse("(SELECT 0)");

            List<Map<String, Object>> totals = database.queryProject(
                    access.projectCode(), access.environment(), 1,
                    "SELECT COUNT_BIG(1) AS TotalRows FROM " + qualifiedName
            );
            long totalRows = totals.isEmpty() ? 0L : toLong(column(totals.get(0), "TotalRows"));

            String pageSql = "SELECT * FROM " + qualifiedName
                    + " ORDER BY " + orderBy
                    + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY";
            List<Map<String, Object>> rows = database.queryProject(
                    access.projectCode(), access.environment(), limit,
                    pageSql, offset, limit
            );
            List<String> columnNames = columnRows.stream()
                    .map(row -> stringValue(column(row, "ColumnName"), ""))
                    .filter(value -> !value.isBlank())
                    .toList();

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("projectCode", access.projectCode());
            response.put("environment", access.environment().name());
            response.put("schema", schema);
            response.put("table", table);
            response.put("columns", columnNames);
            response.put("columnMetadata", jsonSafeRows(columnRows));
            response.put("rows", jsonSafeRows(rows));
            response.put("offset", offset);
            response.put("limit", limit);
            response.put("totalRows", totalRows);
            response.put("hasPrevious", offset > 0);
            response.put("hasNext", offset + rows.size() < totalRows);
            response.put("primaryKey", primaryKey);
            response.put("stablePaging", !primaryKey.isEmpty());
            response.put("readOnly", true);
            if (primaryKey.isEmpty()) {
                response.put("notice", "This table has no primary key. SQL Server paging is available, but row order may change between requests.");
            }
            return HTTP.Response.json(response);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Table data page could not be loaded.", exception);
            return HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "table_rows_failed",
                    "message", safeError(exception)
            ));
        }
    }

    /**
     * Converts JDBC values into values that the panel JSON mapper can always
     * serialize. SQL Server's JDBC driver returns DATETIMEOFFSET as the
     * vendor-specific microsoft.sql.DateTimeOffset type; the application's
     * deliberately small Jackson setup does not install a serializer for
     * that class. Other drivers can also return JDBC temporal/LOB wrappers.
     *
     * <p>Database values are represented losslessly as their textual value
     * where JSON has no native equivalent. The conversion is applied at the
     * API boundary and does not change the query result inside the database
     * layer.</p>
     */
    private static List<Map<String, Object>> jsonSafeRows(
            List<Map<String, Object>> rows
    ) {
        List<Map<String, Object>> safeRows = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> safeRow = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                safeRow.put(entry.getKey(), jsonSafeValue(entry.getValue()));
            }
            safeRows.add(safeRow);
        }
        return List.copyOf(safeRows);
    }

    private static Object jsonSafeValue(Object value) {
        if (value == null
                || value instanceof String
                || value instanceof Boolean
                || value instanceof BigDecimal
                || value instanceof BigInteger
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Short
                || value instanceof Byte) {
            return value;
        }
        if (value instanceof Double number) {
            return Double.isFinite(number) ? number : number.toString();
        }
        if (value instanceof Float number) {
            return Float.isFinite(number) ? number : number.toString();
        }
        if (value instanceof Character character) {
            return character.toString();
        }
        if (value instanceof UUID || value instanceof Enum<?>
                || value instanceof TemporalAccessor) {
            return value.toString();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant().toString();
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate().toString();
        }
        if (value instanceof Time time) {
            return time.toLocalTime().toString();
        }
        if (value instanceof Date date) {
            return Instant.ofEpochMilli(date.getTime()).toString();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof Clob clob) {
            try {
                long length = clob.length();
                if (length > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("CLOB result exceeds the JSON size limit.");
                }
                return clob.getSubString(1L, (int) length);
            } catch (Exception exception) {
                return "[CLOB value unavailable]";
            }
        }
        if (value instanceof Blob blob) {
            try {
                long length = blob.length();
                if (length > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("BLOB result exceeds the JSON size limit.");
                }
                return Base64.getEncoder().encodeToString(blob.getBytes(1L, (int) length));
            } catch (Exception exception) {
                return "[BLOB value unavailable]";
            }
        }
        if (value instanceof SQLXML sqlxml) {
            try {
                return sqlxml.getString();
            } catch (Exception exception) {
                return "[SQLXML value unavailable]";
            }
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> safeMap = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                safeMap.put(String.valueOf(entry.getKey()), jsonSafeValue(entry.getValue()));
            }
            return safeMap;
        }
        if (value instanceof Iterable<?> values) {
            List<Object> safeValues = new ArrayList<>();
            for (Object item : values) {
                safeValues.add(jsonSafeValue(item));
            }
            return safeValues;
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<Object> safeValues = new ArrayList<>(length);
            for (int index = 0; index < length; index++) {
                safeValues.add(jsonSafeValue(Array.get(value, index)));
            }
            return safeValues;
        }

        // Includes microsoft.sql.DateTimeOffset and future JDBC vendor value
        // wrappers. Returning a string is safer than leaking an unsupported
        // implementation object into the JSON serializer.
        try {
            return value.toString();
        } catch (RuntimeException ignored) {
            return "[Unsupported database value]";
        }
    }

    private Access authorize(HTTP.Request request) {
        if (!running.get()) {
            return Access.failure(HTTP.Response.json(503, Map.of(
                    "success", false, "error", "database_workbench_unavailable")));
        }
        Session session = authentication.currentSession(request);
        if (session == null) {
            return Access.failure(HTTP.Response.json(401, Map.of(
                    "success", false, "error", "authentication_required")));
        }
        if (session.mustChangePassword()) {
            return Access.failure(HTTP.Response.json(403, Map.of(
                    "success", false, "error", "password_change_required")));
        }

        String projectCode = request.pathParam("projectCode");
        if (projectCode == null || !projectCode.trim().matches("[A-Za-z][A-Za-z0-9_]{2,30}")) {
            return Access.failure(badRequest("invalid_project_code", "Invalid project code."));
        }
        projectCode = projectCode.trim().toUpperCase();

        if (!authorization.hasPermission(session, projectCode, "db:read")) {
            return Access.failure(HTTP.Response.json(403, Map.of(
                    "success", false, "error", "project_database_read_forbidden")));
        }
        Optional<Projects.ProjectInfo> project;
        try {
            project = projects.getProject(projectCode);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Project registry lookup failed in DatabaseWorkbench.", exception);
            return Access.failure(HTTP.Response.json(503, Map.of(
                    "success", false, "error", "project_registry_unavailable")));
        }
        if (project.isEmpty() || !project.get().active()) {
            return Access.failure(HTTP.Response.json(404, Map.of(
                    "success", false, "error", "project_not_found")));
        }

        Database.Environment environment;
        try {
            environment = Database.Environment.valueOf(
                    String.valueOf(request.pathParam("environment")).trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            return Access.failure(badRequest("invalid_environment", "Environment must be STAGE or PRODUCTION."));
        }
        if (!database.isProjectRegistered(projectCode)) {
            return Access.failure(HTTP.Response.json(503, Map.of(
                    "success", false, "error", "project_database_not_registered")));
        }
        return Access.success(projectCode, environment, session);
    }

    private void auditQuery(
            Access access,
            HTTP.Request request,
            String sql,
            String outcome,
            long elapsedMs,
            int rowCount,
            String note
    ) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("environment", access.environment().name());
        details.put("sql", truncate(sql, 12_000));
        details.put("rowCount", rowCount);
        details.put("elapsedMs", elapsedMs);
        if (note != null && !note.isBlank()) {
            details.put("note", truncate(note, 1000));
        }
        String clientIp = clientIp(request);
        auditLog.record(
                outcome.equals("SUCCEEDED") ? Severity.INFO : Severity.WARNING,
                "DATABASE",
                "READ_QUERY",
                access.session().userId(),
                access.session().displayName() == null
                        ? access.session().username() : access.session().displayName(),
                access.projectCode(),
                "DATABASE_QUERY",
                access.environment().name(),
                outcome,
                clientIp,
                null,
                details
        );
    }

    /**
     * Validates that a query is a single, read-only SELECT/CTE statement.
     * The scanner ignores strings, quoted identifiers and comments when it
     * checks keywords and statement separators.
     */
    static String validateReadOnlyQuery(String sql) {
        if (sql == null || sql.isBlank()) {
            return "A SQL query is required.";
        }
        if (sql.length() > MAX_SQL_LENGTH) {
            return "The query exceeds the maximum length of 100,000 characters.";
        }
        if (sql.indexOf('\0') >= 0) {
            return "The query contains an invalid null character.";
        }

        ScanResult scan;
        try {
            scan = scanSql(sql);
        } catch (IllegalArgumentException exception) {
            return exception.getMessage();
        }
        if (scan.error() != null) {
            return scan.error();
        }
        String neutral = scan.neutralSql().trim();
        if (neutral.isBlank()) {
            return "A SQL SELECT query is required.";
        }
        Matcher words = WORD_PATTERN.matcher(neutral);
        List<String> tokens = new ArrayList<>();
        while (words.find()) {
            tokens.add(words.group().toUpperCase());
        }
        if (tokens.isEmpty() || !(tokens.get(0).equals("SELECT") || tokens.get(0).equals("WITH"))) {
            return "Only one read-only SELECT query or WITH/CTE query is allowed.";
        }
        for (String token : tokens) {
            if (BLOCKED_SQL_WORDS.contains(token)) {
                return "The query contains a statement or command that is not allowed in the read-only editor: " + token + ".";
            }
            if (token.startsWith("XP_")) {
                return "Extended stored procedures are not allowed in the query editor.";
            }
        }
        if (CROSS_DATABASE_PATTERN.matcher(neutral).find()) {
            return "Cross-database and linked-server object references are not allowed. The query is restricted to the selected project database.";
        }
        return null;
    }

    private static ScanResult scanSql(String sql) {
        StringBuilder neutral = new StringBuilder(sql.length());
        int semicolon = -1;
        boolean inSingle = false;
        boolean inDouble = false;
        boolean inBracket = false;
        boolean lineComment = false;
        int blockDepth = 0;

        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';

            if (lineComment) {
                if (c == '\n' || c == '\r') {
                    lineComment = false;
                    neutral.append(c);
                } else {
                    neutral.append(' ');
                }
                continue;
            }
            if (blockDepth > 0) {
                if (c == '/' && next == '*') {
                    blockDepth++;
                    neutral.append("  ");
                    i++;
                } else if (c == '*' && next == '/') {
                    blockDepth--;
                    neutral.append("  ");
                    i++;
                } else {
                    neutral.append(c == '\n' || c == '\r' ? c : ' ');
                }
                continue;
            }
            if (inSingle) {
                neutral.append(c == '\n' || c == '\r' ? c : ' ');
                if (c == '\'' && next == '\'') {
                    neutral.append(' ');
                    i++;
                } else if (c == '\'') {
                    inSingle = false;
                }
                continue;
            }
            if (inDouble) {
                neutral.append(' ');
                if (c == '"' && next == '"') {
                    neutral.append(' ');
                    i++;
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inBracket) {
                if (c == ']' && next == ']') {
                    neutral.append(' ');
                    i++;
                } else if (c == ']') {
                    inBracket = false;
                    neutral.append(' ');
                } else {
                    neutral.append(' ');
                }
                continue;
            }

            if (c == '-' && next == '-') {
                lineComment = true;
                neutral.append("  ");
                i++;
            } else if (c == '/' && next == '*') {
                blockDepth = 1;
                neutral.append("  ");
                i++;
            } else if (c == '\'') {
                inSingle = true;
                neutral.append(' ');
            } else if (c == '"') {
                inDouble = true;
                neutral.append(' ');
            } else if (c == '[') {
                inBracket = true;
                neutral.append('Q');
            } else if (c == ';') {
                if (semicolon >= 0) {
                    return new ScanResult("", "Multiple SQL statements are not allowed.");
                }
                semicolon = neutral.length();
                neutral.append(';');
            } else {
                neutral.append(c);
            }
        }

        if (inSingle || inDouble || inBracket || blockDepth > 0) {
            throw new IllegalArgumentException("The query contains an unterminated string, identifier, or block comment.");
        }
        if (semicolon >= 0) {
            String remainder = neutral.substring(semicolon + 1).trim();
            if (!remainder.isEmpty()) {
                throw new IllegalArgumentException("Only one SQL statement is allowed. Remove additional statements after the semicolon.");
            }
            neutral.deleteCharAt(semicolon);
        }
        return new ScanResult(neutral.toString(), null);
    }

    private static int normalizeQueryRows(Integer requested) {
        if (requested == null) {
            return DEFAULT_QUERY_ROWS;
        }
        return Math.max(1, Math.min(MAX_QUERY_ROWS, requested));
    }

    private static int parseBoundedInteger(
            String raw,
            int min,
            int max,
            String name
    ) {
        try {
            int value = Integer.parseInt(raw);
            if (value < min || value > max) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max + ".");
        }
    }

    private static boolean isValidIdentifier(String value) {
        return value != null && !value.isBlank() && value.length() <= 128
                && value.chars().noneMatch(Character::isISOControl);
    }

    private static String quoteIdentifier(String value) {
        return "[" + value.replace("]", "]]" ) + "]";
    }

    private static Object column(Map<String, Object> row, String name) {
        if (row == null) {
            return null;
        }
        if (row.containsKey(name)) {
            return row.get(name);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value != null) {
            try {
                return Long.parseLong(value.toString());
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        return 0L;
    }

    private static String stringValue(Object value, String fallback) {
        return value == null ? fallback : value.toString();
    }

    private static String clientIp(HTTP.Request request) {
        if (request.remoteAddress() == null) {
            return null;
        }
        InetAddress address = request.remoteAddress().getAddress();
        return address == null ? null : address.getHostAddress();
    }

    private static String safeError(Throwable throwable) {
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) {
            return "The database operation failed.";
        }
        return truncate(message.replaceAll("(?i)(password|pwd)=([^;\\s]+)", "$1=[redacted]"), 1200);
    }

    private static String truncate(String value, int limit) {
        if (value == null) {
            return "";
        }
        return value.length() <= limit ? value : value.substring(0, limit) + "…";
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of(
                "success", false,
                "error", code,
                "message", message
        ));
    }

    private static void removeRoutes(HTTP shared, List<RouteRegistration> registrations) {
        for (int i = registrations.size() - 1; i >= 0; i--) {
            RouteRegistration route = registrations.get(i);
            shared.removeRoute(route.method(), route.path());
        }
    }

    public record QueryRequest(String sql, Integer maxRows) {
    }

    private record Access(
            String projectCode,
            Database.Environment environment,
            Session session,
            HTTP.Response error
    ) {
        static Access success(String projectCode, Database.Environment environment, Session session) {
            return new Access(projectCode, environment, session, null);
        }

        static Access failure(HTTP.Response error) {
            return new Access(null, null, null, error);
        }
    }

    private record ScanResult(String neutralSql, String error) {
    }

    private record RouteRegistration(String method, String path) {
    }
}
