package io.jali.database;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.projects.Projects;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * ProjectDatabaseExplorer
 *
 * Read-only metadata explorer for project Stage and Production databases.
 *
 * SECURITY BOUNDARY:
 *
 * - This class uses Database.queryProject() exclusively.
 * - It never calls querySystem(), updateSystem(), executeSystem(), or
 *   transactionSystem().
 * - A request selects a project code and an explicit project environment;
 *   it cannot provide a JDBC URL or database name.
 * - Every request requires an authenticated session and the project's
 *   db:read permission. Authorization also verifies project membership.
 * - SQL Server system schemas and Microsoft-shipped objects are excluded.
 * - All user-provided metadata filters are passed as SQL parameters.
 * - This class does not accept or execute arbitrary SQL.
 *
 * JaliSystemDB is therefore not a selectable source for this explorer.
 * Its internal schemas are not enumerated or returned by these endpoints.
 *
 * ROUTES:
 *
 * GET /api/projects/{projectCode}/database/{environment}/schemas
 * GET /api/projects/{projectCode}/database/{environment}/objects?schema=dbo&type=ALL
 * GET /api/projects/{projectCode}/database/{environment}/objects/{schema}/{objectName}/columns
 *
 * environment must be STAGE or PRODUCTION.
 * type may be ALL, TABLE, VIEW, PROCEDURE, or FUNCTION.
 */
public final class ProjectDatabaseExplorer implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(ProjectDatabaseExplorer.class.getName());

    private static final String SCHEMAS_ROUTE =
            "/api/projects/{projectCode}/database/{environment}/schemas";

    private static final String OBJECTS_ROUTE =
            "/api/projects/{projectCode}/database/{environment}/objects";

    private static final String COLUMNS_ROUTE =
            "/api/projects/{projectCode}/database/{environment}/objects/{schema}/{objectName}/columns";

    private static final int MAX_SCHEMA_ROWS = 500;
    private static final int MAX_OBJECT_ROWS = 5000;
    private static final int MAX_COLUMN_ROWS = 2000;

    private static final String SCHEMA_QUERY = """
            SELECT
                s.name AS SchemaName,
                COALESCE(SUM(CASE WHEN o.type = 'U' THEN 1 ELSE 0 END), 0) AS TableCount,
                COALESCE(SUM(CASE WHEN o.type = 'V' THEN 1 ELSE 0 END), 0) AS ViewCount,
                COALESCE(SUM(CASE WHEN o.type = 'P' THEN 1 ELSE 0 END), 0) AS ProcedureCount,
                COALESCE(SUM(CASE WHEN o.type IN ('FN', 'IF', 'TF', 'FS', 'FT')
                                  THEN 1 ELSE 0 END), 0) AS FunctionCount
            FROM sys.schemas s
            LEFT JOIN sys.objects o
                ON o.schema_id = s.schema_id
               AND o.is_ms_shipped = 0
               AND o.type IN ('U', 'V', 'P', 'FN', 'IF', 'TF', 'FS', 'FT')
            WHERE s.name NOT IN (N'sys', N'INFORMATION_SCHEMA', N'guest')
              AND NOT EXISTS (
                    SELECT 1
                    FROM sys.database_principals dp
                    WHERE dp.principal_id = s.principal_id
                      AND dp.type = 'R'
                      AND dp.name LIKE N'db[_]%'
              )
            GROUP BY s.schema_id, s.name
            ORDER BY CASE WHEN s.name = N'dbo' THEN 0 ELSE 1 END, s.name
            """;

    private static final String OBJECT_QUERY = """
            SELECT TOP (5000)
                s.name AS SchemaName,
                o.name AS ObjectName,
                CASE
                    WHEN o.type = 'U' THEN N'TABLE'
                    WHEN o.type = 'V' THEN N'VIEW'
                    WHEN o.type = 'P' THEN N'PROCEDURE'
                    WHEN o.type IN ('FN', 'FS') THEN N'SCALAR_FUNCTION'
                    WHEN o.type IN ('IF', 'TF', 'FT') THEN N'TABLE_FUNCTION'
                    ELSE N'OTHER'
                END AS ObjectType,
                o.create_date AS CreatedAt,
                o.modify_date AS ModifiedAt
            FROM sys.objects o
            INNER JOIN sys.schemas s
                ON s.schema_id = o.schema_id
            WHERE s.name = ?
              AND s.name NOT IN (N'sys', N'INFORMATION_SCHEMA', N'guest')
              AND NOT EXISTS (
                    SELECT 1
                    FROM sys.database_principals dp
                    WHERE dp.principal_id = s.principal_id
                      AND dp.type = 'R'
                      AND dp.name LIKE N'db[_]%'
              )
              AND o.is_ms_shipped = 0
              AND (
                    ? = N'ALL'
                    OR (? = N'TABLE' AND o.type = 'U')
                    OR (? = N'VIEW' AND o.type = 'V')
                    OR (? = N'PROCEDURE' AND o.type = 'P')
                    OR (? = N'FUNCTION' AND o.type IN ('FN', 'IF', 'TF', 'FS', 'FT'))
              )
            ORDER BY o.type, o.name
            """;

    private static final String COLUMN_QUERY = """
            SELECT TOP (2000)
                c.column_id AS OrdinalPosition,
                c.name AS ColumnName,
                ty.name AS DataType,
                c.max_length AS MaxLengthBytes,
                c.precision AS NumericPrecision,
                c.scale AS NumericScale,
                c.is_nullable AS IsNullable,
                c.is_identity AS IsIdentity,
                c.is_computed AS IsComputed,
                CASE WHEN EXISTS (
                    SELECT 1
                    FROM sys.indexes pk
                    INNER JOIN sys.index_columns pkc
                        ON pkc.object_id = pk.object_id
                       AND pkc.index_id = pk.index_id
                    WHERE pk.object_id = c.object_id
                      AND pk.is_primary_key = 1
                      AND pkc.column_id = c.column_id
                ) THEN CAST(1 AS bit) ELSE CAST(0 AS bit) END AS IsPrimaryKey,
                dc.definition AS DefaultDefinition
            FROM sys.columns c
            INNER JOIN sys.objects o
                ON o.object_id = c.object_id
            INNER JOIN sys.schemas s
                ON s.schema_id = o.schema_id
            INNER JOIN sys.types ty
                ON ty.user_type_id = c.user_type_id
            LEFT JOIN sys.default_constraints dc
                ON dc.object_id = c.default_object_id
            WHERE s.name = ?
              AND o.name = ?
              AND o.type IN ('U', 'V')
              AND o.is_ms_shipped = 0
              AND s.name NOT IN (N'sys', N'INFORMATION_SCHEMA', N'guest')
              AND NOT EXISTS (
                    SELECT 1
                    FROM sys.database_principals dp
                    WHERE dp.principal_id = s.principal_id
                      AND dp.type = 'R'
                      AND dp.name LIKE N'db[_]%'
              )
            ORDER BY c.column_id
            """;

    private final Database database;
    private final Authentication authentication;
    private final Authorization authorization;
    private final Projects projects;

    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile HTTP http;

    /**
     * Creates the project database metadata explorer.
     */
    public ProjectDatabaseExplorer(
            Database database,
            Authentication authentication,
            Authorization authorization,
            Projects projects
    ) {
        this.database = Objects.requireNonNull(database);
        this.authentication = Objects.requireNonNull(authentication);
        this.authorization = Objects.requireNonNull(authorization);
        this.projects = Objects.requireNonNull(projects);
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        HTTP sharedHttp = core.http();
        this.http = sharedHttp;

        try {
            sharedHttp.get(SCHEMAS_ROUTE, this::handleSchemas);
            sharedHttp.get(OBJECTS_ROUTE, this::handleObjects);
            sharedHttp.get(COLUMNS_ROUTE, this::handleColumns);

            LOGGER.info("Project database explorer initialized.");
        } catch (RuntimeException exception) {
            sharedHttp.removeRoute("GET", SCHEMAS_ROUTE);
            sharedHttp.removeRoute("GET", OBJECTS_ROUTE);
            sharedHttp.removeRoute("GET", COLUMNS_ROUTE);
            this.http = null;
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            sharedHttp.removeRoute("GET", SCHEMAS_ROUTE);
            sharedHttp.removeRoute("GET", OBJECTS_ROUTE);
            sharedHttp.removeRoute("GET", COLUMNS_ROUTE);
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    private HTTP.Response handleSchemas(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) {
            return access.error();
        }

        try {
            List<Map<String, Object>> rows = database.queryProject(
                    access.projectCode(),
                    access.environment(),
                    MAX_SCHEMA_ROWS,
                    SCHEMA_QUERY
            );

            List<Map<String, Object>> databaseInfo = database.queryProject(
                    access.projectCode(), access.environment(), 1,
                    "SELECT DB_NAME() AS DatabaseName"
            );
            String databaseName = databaseInfo.isEmpty()
                    ? ""
                    : String.valueOf(databaseInfo.get(0).getOrDefault("DatabaseName", ""));
            Map<String, Object> response = new java.util.LinkedHashMap<>();
            response.put("success", true);
            response.put("projectCode", access.projectCode());
            response.put("environment", access.environment().name());
            response.put("databaseName", databaseName);
            response.put("schemas", rows);
            return HTTP.Response.json(200, response);
        } catch (RuntimeException exception) {
            return databaseUnavailable("schema_listing_failed", exception);
        }
    }

    private HTTP.Response handleObjects(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) {
            return access.error();
        }

        String schema = request.queryParam("schema");
        if (!isValidMetadataName(schema)) {
            return badRequest("invalid_schema", "A valid schema query parameter is required.");
        }

        String type = request.queryParam("type", "ALL").trim().toUpperCase();
        if (!List.of("ALL", "TABLE", "VIEW", "PROCEDURE", "FUNCTION").contains(type)) {
            return badRequest(
                    "invalid_object_type",
                    "type must be ALL, TABLE, VIEW, PROCEDURE, or FUNCTION."
            );
        }

        try {
            List<Map<String, Object>> rows = database.queryProject(
                    access.projectCode(),
                    access.environment(),
                    MAX_OBJECT_ROWS,
                    OBJECT_QUERY,
                    schema,
                    type,
                    type,
                    type,
                    type,
                    type
            );

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "environment", access.environment().name(),
                    "schema", schema,
                    "type", type,
                    "objects", rows
            ));
        } catch (RuntimeException exception) {
            return databaseUnavailable("object_listing_failed", exception);
        }
    }

    private HTTP.Response handleColumns(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) {
            return access.error();
        }

        String schema = request.pathParam("schema");
        String objectName = request.pathParam("objectName");

        if (!isValidMetadataName(schema) || !isValidMetadataName(objectName)) {
            return badRequest("invalid_object", "Schema and object names must be valid SQL identifiers.");
        }

        try {
            List<Map<String, Object>> rows = database.queryProject(
                    access.projectCode(),
                    access.environment(),
                    MAX_COLUMN_ROWS,
                    COLUMN_QUERY,
                    schema,
                    objectName
            );

            if (rows.isEmpty()) {
                return HTTP.Response.json(404, Map.of(
                        "success", false,
                        "error", "table_or_view_not_found"
                ));
            }

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "environment", access.environment().name(),
                    "schema", schema,
                    "object", objectName,
                    "columns", rows
            ));
        } catch (RuntimeException exception) {
            return databaseUnavailable("column_listing_failed", exception);
        }
    }

    /**
     * Resolves the session, project, environment and permission for a
     * metadata request. No client-supplied database name is accepted.
     */
    private Access authorize(HTTP.Request request) {
        if (!running.get()) {
            return Access.failure(HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "database_explorer_unavailable"
            )));
        }

        Session session = authentication.currentSession(request);
        if (session == null) {
            return Access.failure(HTTP.Response.json(401, Map.of(
                    "success", false,
                    "error", "authentication_required"
            )));
        }

        if (session.mustChangePassword()) {
            return Access.failure(HTTP.Response.json(403, Map.of(
                    "success", false,
                    "error", "password_change_required"
            )));
        }

        String projectCode = request.pathParam("projectCode");
        if (projectCode == null || !projectCode.trim().matches("[A-Za-z][A-Za-z0-9_]{2,30}")) {
            return Access.failure(badRequest("invalid_project_code", "Invalid project code."));
        }
        projectCode = projectCode.trim().toUpperCase();

        if (!authorization.hasPermission(session, projectCode, "db:read")) {
            return Access.failure(HTTP.Response.json(403, Map.of(
                    "success", false,
                    "error", "project_database_read_forbidden"
            )));
        }

        Optional<Projects.ProjectInfo> project;
        try {
            project = projects.getProject(projectCode);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to resolve project for database explorer.", exception);
            return Access.failure(HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "project_registry_unavailable"
            )));
        }

        if (project.isEmpty()) {
            return Access.failure(HTTP.Response.json(404, Map.of(
                    "success", false,
                    "error", "project_not_found"
            )));
        }

        String environmentText = request.pathParam("environment");
        Database.Environment environment;
        try {
            environment = Database.Environment.valueOf(
                    environmentText == null ? "" : environmentText.trim().toUpperCase()
            );
        } catch (IllegalArgumentException exception) {
            return Access.failure(badRequest(
                    "invalid_environment",
                    "Environment must be STAGE or PRODUCTION."
            ));
        }

        if (!database.isProjectRegistered(projectCode)) {
            return Access.failure(HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "project_database_not_registered"
            )));
        }

        return Access.success(projectCode, environment);
    }

    private HTTP.Response databaseUnavailable(String code, RuntimeException exception) {
        LOGGER.log(Level.WARNING, "Project database metadata request failed: " + code, exception);
        return HTTP.Response.json(503, Map.of(
                "success", false,
                "error", code
        ));
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of(
                "success", false,
                "error", code,
                "message", message
        ));
    }

    private static boolean isValidMetadataName(String value) {
        if (value == null || value.isBlank() || value.length() > 128) {
            return false;
        }

        // Metadata names are always passed as PreparedStatement parameters.
        // Permit Unicode/Farsi and SQL identifiers containing spaces while
        // rejecting control characters and path-breaking empty values.
        return value.chars().noneMatch(Character::isISOControl);
    }

    private record Access(
            String projectCode,
            Database.Environment environment,
            HTTP.Response error
    ) {
        private static Access success(
                String projectCode,
                Database.Environment environment
        ) {
            return new Access(projectCode, environment, null);
        }

        private static Access failure(HTTP.Response error) {
            return new Access(null, null, error);
        }
    }
}
