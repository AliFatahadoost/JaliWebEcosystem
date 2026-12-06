package io.jali.database;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jali.artifacts.ArtifactStore;
import io.jali.artifacts.ArtifactIndex;
import io.jali.artifacts.ArtifactStore.ArtifactKind;
import io.jali.artifacts.ArtifactStore.ArtifactVersion;
import io.jali.artifacts.ArtifactStore.CommitRequest;
import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;
import io.jali.logging.AuditLog.Severity;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage-only database authoring service.
 *
 * <p>Database schema/object definitions are versioned through ArtifactStore.
 * The SQL Server Stage database is the executable working copy; filesystem
 * artifact versions are the immutable source history. Production has no
 * write route in this subsystem.</p>
 *
 * <p>Data-row edits are audited operations rather than schema artifact
 * versions. Tables, procedures, views and functions receive a new immutable
 * version whenever their definition changes.</p>
 */
public final class DatabaseStageDesigner implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(DatabaseStageDesigner.class.getName());

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_COLUMNS = 256;
    private static final int MAX_ROW_FIELDS = 256;
    private static final int MAX_DEFINITION_LENGTH = 250_000;

    private static final String BASE = "/api/projects/{projectCode}/database/{environment}";
    private static final String SCHEMAS = BASE + "/schemas";
    private static final String TABLES = BASE + "/tables";
    private static final String TABLE_DESIGN = TABLES + "/{schema}/{tableName}/design";
    private static final String TABLE_ROWS = TABLES + "/{schema}/{tableName}/rows";
    private static final String OBJECTS = BASE + "/objects/{objectKind}/{schema}/{objectName}";
    private static final String OBJECT_VERSIONS = OBJECTS + "/versions";
    private static final String OBJECT_VERSION_SOURCE = OBJECT_VERSIONS + "/{version}";
    private static final String SUGGESTIONS = BASE + "/suggestions";
    private static final String VALIDATE = BASE + "/validate";
    private static final String SCRIPT = BASE + "/script";
    private static final String DATABASE_HISTORY = BASE + "/history";
    private static final String DATABASE_HISTORY_SOURCE = DATABASE_HISTORY + "/{kind}/{artifactName}/{version}";

    private static final Pattern IDENTIFIER_PATTERN =
            Pattern.compile("^[A-Za-z_][A-Za-z0-9_ $#@-]{0,127}$");
    private static final Pattern OBJECT_HEADER = Pattern.compile(
            "(?is)^\\s*(?:/\\*.*?\\*/\\s*)*(?:--[^\\r\\n]*(?:\\r?\\n|$)\\s*)*"
                    + "CREATE\\s+(?:OR\\s+ALTER\\s+)?(PROCEDURE|PROC|VIEW|FUNCTION)\\s+"
                    + "(?:\\[([^\\]]+)\\]|([A-Za-z_][A-Za-z0-9_$#@]*))\\s*\\.\\s*"
                    + "(?:\\[([^\\]]+)\\]|([A-Za-z_][A-Za-z0-9_$#@]*))(?![A-Za-z0-9_$#@])"
    );
    private static final Pattern SCRIPT_OBJECT_HEADER = Pattern.compile(
            "(?is)^\\s*(?:(?:/\\*.*?\\*/|--[^\\r\\n]*(?:\\r?\\n|$))\\s*)*"
                    + "(CREATE\\s+(?:OR\\s+ALTER\\s+)?|ALTER\\s+|DROP\\s+)"
                    + "(TABLE|PROCEDURE|PROC|VIEW|FUNCTION)\\s+(?:IF\\s+EXISTS\\s+)?"
                    + "(?:(?:\\[([^\\]]+)\\]|([A-Za-z_][A-Za-z0-9_$#@]*))\\s*\\.\\s*)?"
                    + "(?:\\[([^\\]]+)\\]|([A-Za-z_][A-Za-z0-9_$#@]*))(?=\\s|\\(|$)"
    );
    private static final Pattern GO_LINE = Pattern.compile("(?im)^[ \\t]*GO[ \\t]*(?:--.*)?$");
    private static final Pattern UNSAFE_DATABASE_COMMAND = Pattern.compile(
            "(?i)\\b(?:USE\\s+[^;\\r\\n]+|CREATE\\s+DATABASE\\b|ALTER\\s+DATABASE\\b|DROP\\s+DATABASE\\b|"
                    + "BACKUP\\s+(?:DATABASE|LOG)\\b|RESTORE\\s+(?:DATABASE|LOG)\\b|ALTER\\s+AUTHORIZATION\\s+ON\\s+DATABASE\\b|SHUTDOWN\\b|RECONFIGURE\\b|"
                    + "SP_CONFIGURE\\b|XP_CMDSHELL\\b|OPENROWSET\\b|OPENDATASOURCE\\b|OPENQUERY\\b|BULK\\s+INSERT\\b|OPENXML\\b|"
                    + "CREATE\\s+(?:LOGIN|SERVER|ENDPOINT|LINKED\\s+SERVER|AVAILABILITY\\s+GROUP|SERVER\\s+ROLE|CREDENTIAL|SERVER\\s+AUDIT)\\b|"
                    + "ALTER\\s+(?:LOGIN|SERVER|ENDPOINT|LINKED\\s+SERVER|AVAILABILITY\\s+GROUP|SERVER\\s+ROLE|CREDENTIAL|SERVER\\s+AUDIT)\\b|"
                    + "DROP\\s+(?:LOGIN|SERVER|ENDPOINT|LINKED\\s+SERVER|AVAILABILITY\\s+GROUP|SERVER\\s+ROLE|CREDENTIAL|SERVER\\s+AUDIT)\\b|"
                    + "CREATE\\s+(?:DATABASE\\s+SCOPED\\s+CREDENTIAL|EXTERNAL\\s+(?:DATA\\s+SOURCE|FILE\\s+FORMAT|LIBRARY|TABLE))\\b|"
                    + "ALTER\\s+(?:DATABASE\\s+SCOPED\\s+CREDENTIAL|EXTERNAL\\s+(?:DATA\\s+SOURCE|FILE\\s+FORMAT|LIBRARY|TABLE))\\b|"
                    + "DROP\\s+(?:DATABASE\\s+SCOPED\\s+CREDENTIAL|EXTERNAL\\s+(?:DATA\\s+SOURCE|FILE\\s+FORMAT|LIBRARY|TABLE))\\b|"
                    + "SET\\s+(?:PARSEONLY|NOEXEC|FMTONLY)\\b)"
    );
    private static final Pattern CROSS_DATABASE_REFERENCE = Pattern.compile(
            "(?i)(?:(?:FROM|JOIN|APPLY|UPDATE|INTO|REFERENCES|FOR|EXEC(?:UTE)?)\\s+(?:"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)\\s*\\.\\s*"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)\\s*\\.\\s*"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)"
                    + "|(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)\\s*\\.\\s*\\.\\s*"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)"
                    + ")|(?:CREATE|ALTER|DROP)\\s+(?:(?:OR\\s+ALTER)\\s+)?"
                    + "(?:TABLE|VIEW|PROCEDURE|PROC|FUNCTION|TRIGGER|INDEX)\\s+(?:IF\\s+EXISTS\\s+)?"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)\\s*\\.\\s*"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)\\s*\\.\\s*"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)"
                    + "|(?:CREATE|ALTER|DROP)\\s+(?:(?:OR\\s+ALTER)\\s+)?"
                    + "(?:TABLE|VIEW|PROCEDURE|PROC|FUNCTION|TRIGGER|INDEX)\\s+(?:IF\\s+EXISTS\\s+)?"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*)\\s*\\.\\s*\\.\\s*"
                    + "(?:\\[[^\\]]+\\]|[A-Za-z_][A-Za-z0-9_$#@]*))"
    );

    private static final String TABLE_DESIGN_SQL = """
            SELECT
                c.column_id AS OrdinalPosition,
                c.name AS ColumnName,
                ty.name AS DataType,
                c.max_length AS MaxLengthBytes,
                c.precision AS NumericPrecision,
                c.scale AS NumericScale,
                c.is_nullable AS IsNullable,
                c.is_identity AS IsIdentity,
                c.is_computed AS IsComputed,
                dc.name AS DefaultConstraintName,
                dc.definition AS DefaultExpression
            FROM sys.columns c
            INNER JOIN sys.tables t ON t.object_id = c.object_id
            INNER JOIN sys.schemas s ON s.schema_id = t.schema_id
            INNER JOIN sys.types ty ON ty.user_type_id = c.user_type_id
            LEFT JOIN sys.default_constraints dc
                ON dc.parent_object_id = c.object_id
               AND dc.parent_column_id = c.column_id
            WHERE s.name = ? AND t.name = ? AND t.is_ms_shipped = 0
            ORDER BY c.column_id
            """;

    private static final String TABLE_PRIMARY_KEY_SQL = """
            SELECT kc.name AS ConstraintName, c.name AS ColumnName,
                   ic.key_ordinal AS KeyOrdinal
            FROM sys.key_constraints kc
            INNER JOIN sys.index_columns ic
                ON ic.object_id = kc.parent_object_id
               AND ic.index_id = kc.unique_index_id
            INNER JOIN sys.columns c
                ON c.object_id = ic.object_id
               AND c.column_id = ic.column_id
            WHERE kc.type = 'PK' AND kc.parent_object_id = OBJECT_ID(?)
            ORDER BY ic.key_ordinal
            """;

    private static final String TABLE_EXISTS_SQL = """
            SELECT COUNT_BIG(1) AS ObjectCount
            FROM sys.tables t
            INNER JOIN sys.schemas s ON s.schema_id = t.schema_id
            WHERE s.name = ? AND t.name = ? AND t.is_ms_shipped = 0
            """;

    private static final String TABLE_CHECK_CONSTRAINT_SQL = """
            SELECT cc.name AS ConstraintName, cc.definition AS Definition
            FROM sys.check_constraints cc
            INNER JOIN sys.tables t ON t.object_id = cc.parent_object_id
            INNER JOIN sys.schemas s ON s.schema_id = t.schema_id
            WHERE s.name = ? AND t.name = ? AND cc.is_ms_shipped = 0
            ORDER BY cc.name
            """;

    private static final String TABLE_UNIQUE_CONSTRAINT_SQL = """
            SELECT kc.name AS ConstraintName, c.name AS ColumnName,
                   ic.key_ordinal AS KeyOrdinal
            FROM sys.key_constraints kc
            INNER JOIN sys.index_columns ic
                ON ic.object_id = kc.parent_object_id AND ic.index_id = kc.unique_index_id
            INNER JOIN sys.columns c
                ON c.object_id = ic.object_id AND c.column_id = ic.column_id
            WHERE kc.type = 'U' AND kc.parent_object_id = OBJECT_ID(?)
            ORDER BY kc.name, ic.key_ordinal
            """;

    private static final String TABLE_FOREIGN_KEY_SQL = """
            SELECT fk.name AS ConstraintName,
                   pc.name AS ParentColumnName,
                   rs.name AS ReferencedSchema,
                   rt.name AS ReferencedTable,
                   rc.name AS ReferencedColumnName,
                   fkc.constraint_column_id AS ConstraintColumnId,
                   fk.delete_referential_action_desc AS DeleteAction,
                   fk.update_referential_action_desc AS UpdateAction
            FROM sys.foreign_keys fk
            INNER JOIN sys.foreign_key_columns fkc ON fkc.constraint_object_id = fk.object_id
            INNER JOIN sys.tables pt ON pt.object_id = fk.parent_object_id
            INNER JOIN sys.schemas ps ON ps.schema_id = pt.schema_id
            INNER JOIN sys.columns pc ON pc.object_id = pt.object_id AND pc.column_id = fkc.parent_column_id
            INNER JOIN sys.tables rt ON rt.object_id = fk.referenced_object_id
            INNER JOIN sys.schemas rs ON rs.schema_id = rt.schema_id
            INNER JOIN sys.columns rc ON rc.object_id = rt.object_id AND rc.column_id = fkc.referenced_column_id
            WHERE ps.name = ? AND pt.name = ?
            ORDER BY fk.name, fkc.constraint_column_id
            """;

    private static final String COLUMN_EXISTS_SQL = """
            SELECT COUNT_BIG(1) AS ObjectCount
            FROM sys.columns c
            INNER JOIN sys.tables t ON t.object_id = c.object_id
            INNER JOIN sys.schemas s ON s.schema_id = t.schema_id
            WHERE s.name = ? AND t.name = ? AND c.name = ?
            """;

    private final Database database;
    private final ArtifactStore artifactStore;
    private final ArtifactIndex artifactIndex;
    private final Authentication authentication;
    private final Authorization authorization;
    private final AuditLog auditLog;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile HTTP http;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    public DatabaseStageDesigner(
            Database database,
            ArtifactStore artifactStore,
            ArtifactIndex artifactIndex,
            Authentication authentication,
            Authorization authorization,
            AuditLog auditLog
    ) {
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.artifactStore = Objects.requireNonNull(artifactStore, "ArtifactStore is required.");
        this.artifactIndex = Objects.requireNonNull(artifactIndex, "ArtifactIndex is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
        this.auditLog = Objects.requireNonNull(auditLog, "AuditLog is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (!database.isRunning() || !artifactStore.isRunning()
                || !artifactIndex.isRunning() || !authentication.isRunning() || !authorization.isRunning()
                || !auditLog.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "Database, ArtifactStore, ArtifactIndex, Authentication, Authorization and AuditLog "
                            + "must be running before DatabaseStageDesigner."
            );
        }

        HTTP shared = core.http();
        List<RouteRegistration> added = new ArrayList<>();
        try {
            // Database authoring is SQL-editor-only. DDL endpoints for visual
            // table/object designers are deliberately not registered.
            register(shared, added, "GET", SUGGESTIONS, this::handleSuggestions);
            register(shared, added, "POST", VALIDATE, this::handleValidate);
            register(shared, added, "POST", SCRIPT, this::handleExecuteScript);
            register(shared, added, "GET", DATABASE_HISTORY, this::handleDatabaseHistory);
            register(shared, added, "GET", DATABASE_HISTORY_SOURCE, this::handleDatabaseHistorySource);

            // The spreadsheet-like grid edits rows only; it cannot change schema.
            register(shared, added, "POST", TABLE_ROWS, this::handleInsertRow);
            register(shared, added, "PATCH", TABLE_ROWS, this::handleUpdateRow);
            register(shared, added, "DELETE", TABLE_ROWS, this::handleDeleteRow);

            // Database object version histories remain visible and read-only.
            register(shared, added, "GET", OBJECT_VERSIONS, this::handleObjectVersions);
            register(shared, added, "GET", OBJECT_VERSION_SOURCE, this::handleObjectVersionSource);

            http = shared;
            registeredRoutes = List.copyOf(added);
            LOGGER.info("Stage database designer and DB artifact versioning initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(shared, added);
            http = null;
            registeredRoutes = List.of();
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
            removeRoutes(shared, registeredRoutes);
        }
        registeredRoutes = List.of();
    }

    public boolean isRunning() {
        return running.get();
    }

    /** SQL Server parse-only validation for live editor diagnostics. */
    private HTTP.Response handleValidate(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        ValidateInput input;
        try {
            input = request.json(ValidateInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_validation_request", "A JSON object containing sql is required.");
        }
        String sql = input == null ? null : input.sql();
        if (sql == null || sql.isBlank() || sql.length() > MAX_DEFINITION_LENGTH) {
            return badRequest("invalid_sql", "Enter SQL between 1 and " + MAX_DEFINITION_LENGTH + " characters.");
        }
        if (access.environment() == Database.Environment.PRODUCTION) {
            String readOnlyError = DatabaseWorkbench.validateReadOnlyQuery(sql);
            if (readOnlyError != null) {
                return badRequest("production_read_only", "Production syntax validation accepts read-only SELECT/CTE statements only.");
            }
        } else if (DatabaseWorkbench.validateReadOnlyQuery(sql) != null
                && !authorization.hasPermission(access.session(), access.projectCode(), "db:execute")) {
            return forbidden("db:execute");
        }
        String safetyError = validateDatabaseScriptSafety(sql);
        if (access.environment() == Database.Environment.STAGE && safetyError != null) {
            return badRequest("database_scope_restriction", safetyError);
        }
        List<String> batches;
        try {
            batches = splitSqlBatches(sql);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_sql_batch", exception.getMessage());
        }
        int lineOffset = 0;
        for (String batch : batches) {
            if (batch.isBlank()) continue;
            Database.SqlValidationResult result = database.validateProjectSql(
                    access.projectCode(), access.environment(), batch);
            if (!result.valid()) {
                Map<String, Object> diagnostic = new LinkedHashMap<>();
                diagnostic.put("success", false);
                diagnostic.put("valid", false);
                diagnostic.put("message", result.message());
                diagnostic.put("line", result.line() == null ? 1 : result.line() + lineOffset);
                diagnostic.put("column", result.column() == null ? 1 : result.column());
                return HTTP.Response.json(422, diagnostic);
            }
            lineOffset += batch.split("\\R", -1).length;
        }
        return HTTP.Response.json(200, Map.of("success", true, "valid", true,
                "message", "SQL syntax is valid.", "line", 0, "column", 0));
    }

    /**
     * Executes a Stage SQL script. Data/query operations are audited but are
     * not source commits. Persistent database structure changes are versioned
     * only after SQL Server executes them successfully. Database/server
     * administration and connection-context switching remain blocked.
     */
    private HTTP.Response handleExecuteScript(HTTP.Request request) {
        Access access = authorizeStageWrite(request, true);
        if (access.error() != null) return access.error();

        ScriptInput input;
        try {
            input = request.json(ScriptInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_script_request", "A SQL script is required.");
        }
        if (input == null || input.sql() == null || input.sql().isBlank()
                || input.sql().length() > MAX_DEFINITION_LENGTH) {
            return badRequest("invalid_script", "Enter a Stage SQL script between 1 and " + MAX_DEFINITION_LENGTH + " characters.");
        }

        try {
            String sql = input.sql().trim();
            if (sql.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("The SQL script contains an invalid null character.");
            }
            String safetyError = validateDatabaseScriptSafety(sql);
            if (safetyError != null) throw new IllegalArgumentException(safetyError);

            List<String> batches = splitSqlBatches(sql);
            if (batches.isEmpty()) throw new IllegalArgumentException("Enter at least one SQL statement.");

            int lineOffset = 0;
            for (String batch : batches) {
                if (batch.isBlank()) continue;
                Database.SqlValidationResult syntax = database.validateProjectSql(
                        access.projectCode(), Database.Environment.STAGE, batch);
                if (!syntax.valid()) {
                    Map<String, Object> diagnostic = new LinkedHashMap<>();
                    diagnostic.put("success", false);
                    diagnostic.put("error", "sql_syntax_error");
                    diagnostic.put("message", syntax.message());
                    diagnostic.put("line", syntax.line() == null ? 1 : syntax.line() + lineOffset);
                    diagnostic.put("column", syntax.column() == null ? 1 : syntax.column());
                    return HTTP.Response.json(422, diagnostic);
                }
                lineOffset += batch.split("\\R", -1).length;
            }

            String defaultSchema = resolveDefaultSchema(access.projectCode());
            List<ScriptTarget> targets = identifyScriptTargets(batches, defaultSchema);
            boolean structureChange = isDatabaseStructureChange(batches, targets);
            boolean versionRequired = structureChange;

            if (versionRequired) {
                validateCommitText(input.message(), input.purpose());
            }

            long startedAt = System.nanoTime();
            ScriptCommitResult execution = versionRequired
                    ? executeScriptAndVersion(access, sql, batches, targets,
                            input.message(), input.purpose())
                    : executeScriptWithoutVersion(access, batches);

            long elapsedMs = Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
            List<Map<String, Object>> versionRows = new ArrayList<>();
            for (int i = 0; i < execution.versions().size(); i++) {
                ArtifactVersion version = execution.versions().get(i);
                VersionPlan plan = execution.plans().get(i);
                Map<String, Object> row = versionResponseMap(version,
                        "SQL Server accepted the database change and Jali saved its immutable history.");
                row.put("kind", plan.kind().id());
                row.put("schema", plan.schema());
                row.put("objectName", plan.objectName());
                row.put("operation", plan.operation());
                row.put("deleted", plan.deleted());
                row.put("artifactName", plan.artifactName());
                versionRows.add(row);
            }

            String operation = versionRequired
                    ? (targets.isEmpty() ? "DATABASE_DDL" : targets.size() == 1 ? targets.get(0).operation() : "DATABASE_OBJECT_BATCH")
                    : "EXECUTE_SQL";
            String resource = versionRequired && targets.size() == 1
                    ? targets.get(0).schema() + "." + targets.get(0).name()
                    : "SQL-EDITOR";
            Map<String, Object> auditDetails = new LinkedHashMap<>();
            auditDetails.put("versioned", versionRequired);
            auditDetails.put("versionCount", execution.versions().size());
            auditDetails.put("batchCount", batches.size());
            auditDetails.put("resultSetCount", execution.resultSets().size());
            auditDetails.put("updateCountEntries", execution.updateCounts().size());
            auditDetails.put("elapsedMs", elapsedMs);
            audit(access, request, operation, resource, "SUCCEEDED", auditDetails);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("versioned", versionRequired);
            response.put("versions", versionRows);
            response.put("version", execution.versions().size() == 1
                    ? execution.versions().get(0).version() : null);
            response.put("kind", versionRows.size() == 1
                    ? versionRows.get(0).get("kind")
                    : versionedKindForResponse(versionRequired, targets));
            response.put("schema", targets.size() == 1 ? targets.get(0).schema() : "");
            response.put("objectName", targets.size() == 1 ? targets.get(0).name() : "");
            response.put("operation", operation);
            response.put("batchCount", batches.size());
            response.put("resultSets", execution.resultSets().stream().map(resultSet -> Map.of(
                    "columns", resultSet.columns(),
                    "rows", resultSet.rows(),
                    "rowCount", resultSet.rows().size(),
                    "truncated", resultSet.truncated()
            )).toList());
            response.put("updateCounts", execution.updateCounts());
            response.put("elapsedMs", elapsedMs);
            response.put("message", versionRequired
                    ? "SQL executed successfully. Database structure changes were saved to immutable version history."
                    : "SQL executed successfully. Data/query operations do not require a Jali commit.");
            return HTTP.Response.json(200, response);

        } catch (IllegalArgumentException exception) {
            audit(access, request, "SQL_EDITOR_SCRIPT", "unresolved", "REJECTED",
                    Map.of("error", safeError(exception)));
            return badRequest("invalid_or_disallowed_stage_script", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Stage SQL script failed.", exception);
            audit(access, request, "SQL_EDITOR_SCRIPT", "unresolved", "FAILED",
                    Map.of("error", safeError(exception)));
            return serverError("stage_script_failed", safeError(exception));
        }
    }

    private static Object versionedKindForResponse(boolean versioned, List<ScriptTarget> targets) {
        if (!versioned) return "sql.execution";
        if (targets.isEmpty()) return ArtifactKind.DATABASE_SCRIPT.id();
        return targets.size() == 1 ? targets.get(0).kind().id() : "db.batch";
    }

    private HTTP.Response handleCreateSchema(HTTP.Request request) {
        Access access = authorizeStageWrite(request, true);
        if (access.error() != null) return access.error();
        SchemaInput input;
        try {
            input = request.json(SchemaInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_schema_request", "Schema name, commit message and purpose are required.");
        }
        if (input == null || !validIdentifier(input.schema()) || !validProjectSchemaName(input.schema())) {
            return badRequest("invalid_schema_request", "Enter a valid user-defined schema name.");
        }
        try {
            validateCommitText(input.message(), input.purpose());
            List<Map<String, Object>> exists = database.queryProject(access.projectCode(), Database.Environment.STAGE, 1,
                    "SELECT COUNT_BIG(1) AS SchemaCount FROM sys.schemas WHERE name = ?", input.schema());
            if (!exists.isEmpty() && number(column(exists.get(0), "SchemaCount")) > 0) {
                return conflict("schema_already_exists", "The Stage schema already exists.");
            }
            String ddl = "CREATE SCHEMA " + quoteIdentifier(input.schema()) + " AUTHORIZATION [dbo];";
            Database.SqlValidationResult syntax = database.validateProjectSql(
                    access.projectCode(), Database.Environment.STAGE, ddl);
            if (!syntax.valid()) return HTTP.Response.json(422, Map.of("success", false, "error", "sql_syntax_error",
                    "message", syntax.message(), "line", syntax.line() == null ? 1 : syntax.line()));
            Map<String,Object> metadata = Map.of("objectType", "SCHEMA", "schema", input.schema(),
                    "objectName", input.schema(), "operation", "CREATE_SCHEMA", "source", "DATABASE_SCHEMA_DESIGNER");
            Map<String,byte[]> files = new LinkedHashMap<>();
            files.put("script.sql", ddl.getBytes(StandardCharsets.UTF_8));
            try {
                files.put("execution.json", JSON.writeValueAsBytes(metadata));
            } catch (IOException exception) {
                throw new IllegalStateException("Could not serialize schema execution metadata.", exception);
            }
            ArtifactVersion version = executeAndVersion(access, ArtifactKind.DATABASE_SCRIPT, "SQL-EDITOR",
                    List.of(ddl), "CREATE_SCHEMA", input.message(), input.purpose(), files);
            audit(access, request, "CREATE_SCHEMA", input.schema(), "SUCCEEDED", Map.of("version", version.version()));
            Map<String,Object> response = new LinkedHashMap<>(versionResponseMap(version, "Stage schema created and versioned."));
            response.put("schema", input.schema());
            response.put("kind", "schema");
            return HTTP.Response.json(200, response);
        } catch (IllegalArgumentException exception) {
            audit(access, request, "CREATE_SCHEMA", input.schema(), "REJECTED", Map.of("error", safeError(exception)));
            return badRequest("invalid_schema_request", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Stage schema creation failed.", exception);
            audit(access, request, "CREATE_SCHEMA", input.schema(), "FAILED", Map.of("error", safeError(exception)));
            return serverError("schema_create_failed", safeError(exception));
        }
    }

    private static boolean validProjectSchemaName(String schema) {
        return schema != null && validIdentifier(schema)
                && !Set.of("sys", "information_schema", "guest", "dbo")
                    .contains(schema.toLowerCase(java.util.Locale.ROOT));
    }

    private static String validateDatabaseScriptSafety(String sql) {
        return validateDatabaseScriptSafety(sql, 0);
    }

    /**
     * Enforces the project-database boundary. Constant dynamic SQL is allowed
     * only when its literal statement text can be recursively inspected.
     * Opaque variable-built SQL is rejected because its final target cannot
     * be checked before execution.
     */
    private static String validateDatabaseScriptSafety(String sql, int dynamicDepth) {
        if (sql == null || sql.isBlank()) return "A SQL script is required.";
        if (sql.length() > MAX_DEFINITION_LENGTH) return "The SQL script exceeds the maximum length.";
        if (dynamicDepth > 4) return "Nested dynamic SQL exceeds the allowed inspection depth.";
        List<String> batches = splitSqlBatches(sql);
        for (String batch : batches) {
            String neutral = neutralizeSqlForSafety(batch);
            if (UNSAFE_DATABASE_COMMAND.matcher(neutral).find()) {
                return "This editor is scoped to the selected project database. Database creation/change/deletion, database-context switching and server-level administration are reserved by Jali. SQL Server transaction statements are allowed when they leave Jali’s outer transaction active and committable.";
            }
            String dbccError = validateDbccScope(batch, neutral);
            if (dbccError != null) return dbccError;
            String dynamicError = validateDynamicSqlInvocation(batch, neutral, dynamicDepth);
            if (dynamicError != null) return dynamicError;
            String qualifiedReferenceSql = preserveBracketedIdentifiersForReferenceCheck(batch);
            if (CROSS_DATABASE_REFERENCE.matcher(qualifiedReferenceSql).find()) {
                return "Cross-database, linked-server and JaliSystemDB references are not permitted. This editor is scoped to the selected project database.";
            }
        }
        return null;
    }

    /**
     * Allows common DBCC operations that are explicitly scoped to the current
     * project database. Instance/session DBCC commands are never forwarded.
     */
    private static String validateDbccScope(String raw, String neutral) {
        Matcher commands = Pattern.compile("(?i)\\bDBCC\\s+([A-Z_]+)\\b").matcher(neutral);
        while (commands.find()) {
            String command = commands.group(1).toUpperCase(java.util.Locale.ROOT);
            if (!Set.of("CHECKDB", "CHECKALLOC", "CHECKCATALOG", "CHECKIDENT", "OPENTRAN").contains(command)) {
                return "This DBCC command is not allowed from a project-scoped editor because it can inspect or modify SQL Server instance state.";
            }
            String tail = raw.substring(commands.end());
            Matcher argument = Pattern.compile("(?is)^\\s*\\((.*?)\\)").matcher(tail);
            if (command.equals("CHECKIDENT")) {
                if (!argument.find()) {
                    return "DBCC CHECKIDENT must name a table in the selected project database.";
                }
                String target = argument.group(1).split(",", 2)[0].trim();
                target = target.replaceFirst("(?i)^N", "");
                if ((target.startsWith("'") && target.endsWith("'"))
                        || (target.startsWith("\\\"") && target.endsWith("\\\""))) {
                    target = target.substring(1, target.length() - 1).replace("''", "'");
                }
                long parts = target.chars().filter(ch -> ch == '.').count();
                if (parts > 1 || target.contains("/") || target.contains("\\\\")) {
                    return "DBCC CHECKIDENT may target only a table name or schema.table in the selected project database.";
                }
            } else if (argument.find()) {
                String target = argument.group(1).trim();
                // SQL Server's 0 means the current database; named database
                // arguments would allow the caller to escape project scope.
                if (!target.isEmpty() && !target.equals("0")) {
                    return "This DBCC command may only run against the current project database (omit the database argument or use 0).";
                }
            }
        }
        return null;
    }

    /**
     * Finds EXEC(expression) and sp_executesql. A single literal string is
     * inspected recursively; expressions, variables and concatenation are
     * rejected because they could conceal a database escape command.
     */
    private static String validateDynamicSqlInvocation(String raw, String neutral, int depth) {
        Pattern dynamicCall = Pattern.compile(
                "(?i)\\bEXEC(?:UTE)?\\s*(?:\\(|(?:(?:SYS|DBO)\\.)?SP_EXECUTESQL\\b|@[A-Za-z_][A-Za-z0-9_]*\\b(?!\\s*=))"
        );
        Matcher calls = dynamicCall.matcher(neutral);
        while (calls.find()) {
            String tail = raw.substring(calls.start());
            Matcher literalExec = Pattern.compile(
                    "(?is)^\\bEXEC(?:UTE)?\\s*\\(\\s*N?'((?:''|[^'])*)'\\s*\\)"
            ).matcher(tail);
            Matcher literalSpExecute = Pattern.compile(
                    "(?is)^\\bEXEC(?:UTE)?\\s+(?:(?:SYS|DBO)\\.)?SP_EXECUTESQL\\s+N?'((?:''|[^'])*)'"
            ).matcher(tail);
            String nestedSql;
            if (literalExec.find()) {
                nestedSql = literalExec.group(1).replace("''", "'");
            } else if (literalSpExecute.find()) {
                nestedSql = literalSpExecute.group(1).replace("''", "'");
            } else {
                return "Opaque dynamic SQL (EXEC with a variable/expression or sp_executesql with a variable) is not allowed because Jali cannot verify that it stays inside the selected project database. Use a constant SQL string or a normal project-local stored procedure call.";
            }
            String nestedError = validateDatabaseScriptSafety(nestedSql, depth + 1);
            if (nestedError != null) {
                return "Dynamic SQL was rejected by the project-database safety check: " + nestedError;
            }
        }
        return null;
    }

    /**
     * Removes comments and string literals while preserving bracketed SQL
     * identifiers. The cross-database detector needs quoted names such as
     * [OtherDb].[dbo].[Table] to remain visible, while the general keyword
     * scanner intentionally removes quoted identifiers (for example [USE]).
     */
    private static String preserveBracketedIdentifiersForReferenceCheck(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        boolean single = false;
        boolean doubleQuoted = false;
        boolean lineComment = false;
        int blockDepth = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (lineComment) {
                out.append(c == '\n' || c == '\r' ? c : ' ');
                if (c == '\n' || c == '\r') lineComment = false;
                continue;
            }
            if (blockDepth > 0) {
                if (c == '/' && next == '*') { out.append("  "); i++; blockDepth++; }
                else if (c == '*' && next == '/') { out.append("  "); i++; blockDepth--; }
                else out.append(c == '\n' || c == '\r' ? c : ' ');
                continue;
            }
            if (single) {
                out.append(c == '\n' || c == '\r' ? c : ' ');
                if (c == '\'' && next == '\'') { out.append(' '); i++; }
                else if (c == '\'') single = false;
                continue;
            }
            if (doubleQuoted) {
                out.append(c == '\n' || c == '\r' ? c : ' ');
                if (c == '"' && next == '"') { out.append(' '); i++; }
                else if (c == '"') doubleQuoted = false;
                continue;
            }
            if (c == '-' && next == '-') { out.append("  "); i++; lineComment = true; continue; }
            if (c == '/' && next == '*') { out.append("  "); i++; blockDepth = 1; continue; }
            if (c == '\'') { out.append(' '); single = true; continue; }
            if (c == '"') { out.append(' '); doubleQuoted = true; continue; }
            out.append(c);
        }
        return out.toString();
    }

    private static String neutralizeSqlForSafety(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        boolean single=false, dbl=false, bracket=false, line=false; int block=0;
        for (int i=0;i<sql.length();i++) {
            char c=sql.charAt(i), n=i+1<sql.length()?sql.charAt(i+1):'\0';
            if (line) { out.append(c=='\n'||c=='\r'?c:' '); if(c=='\n'||c=='\r')line=false; continue; }
            if (block>0) { if(c=='/'&&n=='*'){block++;out.append("  ");i++;} else if(c=='*'&&n=='/'){block--;out.append("  ");i++;} else out.append(c=='\n'||c=='\r'?c:' '); continue; }
            if(single){out.append(c=='\n'||c=='\r'?c:' ');if(c=='\''&&n=='\''){out.append(' ');i++;}else if(c=='\'')single=false;continue;}
            if(dbl){out.append(' ');if(c=='"'&&n=='"'){out.append(' ');i++;}else if(c=='"')dbl=false;continue;}
            if(bracket){out.append(' ');if(c==']'&&n==']'){out.append(' ');i++;}else if(c==']')bracket=false;continue;}
            if(c=='-'&&n=='-'){line=true;out.append("  ");i++;continue;}
            if(c=='/'&&n=='*'){block=1;out.append("  ");i++;continue;}
            if(c=='\''){single=true;out.append(' ');continue;}
            if(c=='"'){dbl=true;out.append(' ');continue;}
            if(c=='['){bracket=true;out.append(' ');continue;}
            out.append(c);
        }
        return out.toString();
    }

    private static List<String> splitSqlBatches(String sql) {
        List<String> batches = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean single=false, dbl=false, bracket=false, line=false; int block=0;
        for (String lineText : sql.split("\\R", -1)) {
            boolean go = !single && !dbl && !bracket && block==0
                    && Pattern.compile("(?i)^[ \\t]*GO(?:[ \\t]+([1-9][0-9]?))?[ \\t]*(?:--.*)?$").matcher(lineText).matches();
            if (go) {
                Matcher goMatcher = Pattern.compile("(?i)^[ \t]*GO(?:[ \t]+([1-9][0-9]?))?[ \t]*(?:--.*)?$").matcher(lineText);
                int repeat = 1;
                if (goMatcher.matches() && goMatcher.group(1) != null) {
                    repeat = Integer.parseInt(goMatcher.group(1));
                }
                if (repeat > 20) {
                    throw new IllegalArgumentException("GO repeat count is limited to 20 executions per batch.");
                }
                String batch=current.toString().trim();
                if(!batch.isBlank()) {
                    for (int repeatIndex = 0; repeatIndex < repeat; repeatIndex++) {
                        batches.add(batch);
                    }
                }
                current.setLength(0);
                continue;
            }
            current.append(lineText).append('\n');
            for(int i=0;i<lineText.length();i++) {
                char c=lineText.charAt(i), n=i+1<lineText.length()?lineText.charAt(i+1):'\0';
                if(line){line=false;continue;}
                if(block>0){if(c=='/'&&n=='*'){block++;i++;}else if(c=='*'&&n=='/'){block--;i++;}continue;}
                if(single){if(c=='\''&&n=='\''){i++;}else if(c=='\'')single=false;continue;}
                if(dbl){if(c=='"'&&n=='"'){i++;}else if(c=='"')dbl=false;continue;}
                if(bracket){if(c==']'&&n==']'){i++;}else if(c==']')bracket=false;continue;}
                if(c=='-'&&n=='-'){line=true;i++;continue;}
                if(c=='/'&&n=='*'){block=1;i++;continue;}
                if(c=='\''){single=true;continue;} if(c=='"'){dbl=true;continue;} if(c=='['){bracket=true;}
            }
            line=false;
        }
        String last=current.toString().trim(); if(!last.isBlank())batches.add(last);
        if(batches.size()>64)throw new IllegalArgumentException("A single execution may contain at most 64 GO-separated SQL batches.");
        return List.copyOf(batches);
    }

    private List<ScriptTarget> identifyScriptTargets(List<String> batches, String defaultSchema) {
        Map<String, ScriptTarget> identified = new LinkedHashMap<>();
        for (String rawBatch : batches) {
            if (rawBatch == null || rawBatch.isBlank()) continue;

            // SQL Server requires CREATE/ALTER module definitions to start a batch.
            // Treat the complete procedure/view/function body as one object source;
            // DDL-looking text inside the module body is not executed at definition time.
            Matcher module = SCRIPT_OBJECT_HEADER.matcher(rawBatch.trim());
            if (module.find() && isProgrammableObjectType(module.group(2))) {
                addScriptTarget(identified, module, rawBatch.trim(), defaultSchema);
                continue;
            }

            // Tables can have several CREATE/ALTER/DROP statements in one batch.
            // Split only at real statement terminators (not inside strings/comments/
            // bracketed identifiers), so each changed table receives its own version.
            for (String statement : splitSqlStatements(rawBatch)) {
                if (statement == null || statement.isBlank()) continue;
                Matcher match = SCRIPT_OBJECT_HEADER.matcher(statement.trim());
                if (match.find()) {
                    addScriptTarget(identified, match, statement.trim(), defaultSchema);
                }
            }
        }
        return List.copyOf(identified.values());
    }

    private static boolean isProgrammableObjectType(String rawType) {
        if (rawType == null) return false;
        return switch (rawType.toUpperCase(java.util.Locale.ROOT)) {
            case "PROCEDURE", "PROC", "VIEW", "FUNCTION" -> true;
            default -> false;
        };
    }

    private static void addScriptTarget(
            Map<String, ScriptTarget> identified,
            Matcher match,
            String sourceSql,
            String defaultSchema
    ) {
        String action = match.group(1).trim().toUpperCase(java.util.Locale.ROOT);
        String type = match.group(2).toUpperCase(java.util.Locale.ROOT);
        String schema = firstNonBlank(match.group(3), match.group(4));
        if (schema == null || schema.isBlank()) schema = defaultSchema;
        String name = firstNonBlank(match.group(5), match.group(6));
        if (!validIdentifier(schema) || !validIdentifier(name)) return;

        ArtifactKind kind = switch (type) {
            case "TABLE" -> ArtifactKind.TABLE;
            case "PROCEDURE", "PROC" -> ArtifactKind.PROCEDURE;
            case "VIEW" -> ArtifactKind.VIEW;
            case "FUNCTION" -> ArtifactKind.FUNCTION;
            default -> null;
        };
        if (kind == null) return;

        boolean deleted = action.startsWith("DROP");
        String operation;
        if (deleted) operation = "DROP_" + type;
        else if (action.startsWith("ALTER")) operation = "ALTER_" + type;
        else if (action.contains("OR ALTER")) operation = "CREATE_OR_ALTER_" + type;
        else operation = "CREATE_" + type;

        String artifactName = artifactKey(schema, name);
        String key = kind.id() + "|" + artifactName;
        ScriptTarget previous = identified.get(key);
        String combinedSource = sourceSql;
        if (previous != null) {
            combinedSource = previous.sourceSql() + "\n" + sourceSql;
            operation = previous.operation() + "; " + operation;
        }
        // deleted describes the final state after the last statement for this object,
        // not whether any earlier statement in the batch happened to DROP it.
        identified.put(key, new ScriptTarget(kind, schema, name, operation, deleted, combinedSource));
    }

    /**
     * Splits ordinary SQL statements on semicolons while preserving delimiters
     * inside literals, quoted identifiers, bracketed identifiers and comments.
     * This is used only to discover top-level TABLE DDL targets; GO still defines
     * the SQL Server batch boundary for execution.
     */
    private static List<String> splitSqlStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean single = false;
        boolean doubled = false;
        boolean bracket = false;
        boolean lineComment = false;
        int blockDepth = 0;

        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            current.append(c);

            if (lineComment) {
                if (c == '\n' || c == '\r') lineComment = false;
                continue;
            }
            if (blockDepth > 0) {
                if (c == '/' && next == '*') {
                    current.append(next); i++; blockDepth++;
                } else if (c == '*' && next == '/') {
                    current.append(next); i++; blockDepth--;
                }
                continue;
            }
            if (single) {
                if (c == '\'' && next == '\'') {
                    current.append(next); i++;
                } else if (c == '\'') single = false;
                continue;
            }
            if (doubled) {
                if (c == '"' && next == '"') {
                    current.append(next); i++;
                } else if (c == '"') doubled = false;
                continue;
            }
            if (bracket) {
                if (c == ']' && next == ']') {
                    current.append(next); i++;
                } else if (c == ']') bracket = false;
                continue;
            }
            if (c == '-' && next == '-') {
                current.append(next); i++; lineComment = true; continue;
            }
            if (c == '/' && next == '*') {
                current.append(next); i++; blockDepth = 1; continue;
            }
            if (c == '\'') { single = true; continue; }
            if (c == '"') { doubled = true; continue; }
            if (c == '[') { bracket = true; continue; }
            if (c == ';') {
                String value = current.toString().trim();
                if (!value.isBlank()) statements.add(value);
                current.setLength(0);
                if (statements.size() > 512) {
                    throw new IllegalArgumentException("A single Stage script may contain at most 512 SQL statements.");
                }
            }
        }
        String last = current.toString().trim();
        if (!last.isBlank()) statements.add(last);
        if (statements.size() > 512) {
            throw new IllegalArgumentException("A single Stage script may contain at most 512 SQL statements.");
        }
        return List.copyOf(statements);
    }

    /**
     * Database structure changes are versioned; row/data operations are not.
     * Local temporary tables are session-scoped and deliberately excluded.
     */
    private static boolean isDatabaseStructureChange(List<String> batches, List<ScriptTarget> targets) {
        if (targets != null && !targets.isEmpty()) return true;
        Pattern structure = databaseStructurePattern();
        Pattern temporaryTable = Pattern.compile("(?i)\\b(?:CREATE|ALTER|DROP)\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?##?[A-Za-z0-9_#$@]+\\b");
        for (String batch : batches) {
            if (batch == null || batch.isBlank()) continue;
            String neutral = neutralizeSqlForSafety(batch);
            String withoutTemporaryTables = temporaryTable.matcher(neutral).replaceAll(" ");
            if (structure.matcher(withoutTemporaryTables).find()) return true;
            if (Pattern.compile("(?i)\\bSELECT\\b[\\s\\S]*?\\bINTO\\s+(?!#)").matcher(withoutTemporaryTables).find()) return true;
            if (Pattern.compile("(?i)\\b(?:GRANT|REVOKE|DENY)\\b").matcher(withoutTemporaryTables).find()) return true;
            if (containsConstantDynamicStructureChange(batch, 0)) return true;
        }
        return false;
    }

    private static Pattern databaseStructurePattern() {
        return Pattern.compile(
                "(?i)\\b(?:CREATE|ALTER|DROP)\\s+(?:(?:OR\\s+ALTER)\\s+)?"
                        + "(?:TABLE|PROCEDURE|PROC|VIEW|FUNCTION|SCHEMA|"
                        + "(?:(?:UNIQUE\\s+)?(?:CLUSTERED|NONCLUSTERED)\\s+|UNIQUE\\s+)?INDEX|"
                        + "TRIGGER|TYPE|SEQUENCE|SYNONYM|USER|ROLE|"
                        + "XML\\s+SCHEMA\\s+COLLECTION|PARTITION\\s+(?:FUNCTION|SCHEME)|"
                        + "ASSEMBLY|AGGREGATE|APPLICATION\\s+ROLE|CERTIFICATE|CONTRACT|MESSAGE\\s+TYPE|"
                        + "QUEUE|ROUTE|REMOTE\\s+SERVICE\\s+BINDING|SERVICE|SYMMETRIC\\s+KEY|"
                        + "ASYMMETRIC\\s+KEY|MASTER\\s+KEY|DEFAULT|RULE|SECURITY\\s+POLICY|"
                        + "FULLTEXT\\s+(?:CATALOG|INDEX|STOPLIST)|SEARCH\\s+PROPERTY\\s+LIST|STATISTICS)\\b"
        );
    }

    private static boolean containsGenericStructureChange(List<String> batches) {
        Pattern generic = Pattern.compile(
                "(?i)\\b(?:CREATE|ALTER|DROP)\\s+(?:(?:OR\\s+ALTER)\\s+)?"
                        + "(?:SCHEMA|(?:(?:UNIQUE\\s+)?(?:CLUSTERED|NONCLUSTERED)\\s+|UNIQUE\\s+)?INDEX|"
                        + "TRIGGER|TYPE|SEQUENCE|SYNONYM|USER|ROLE|XML\\s+SCHEMA\\s+COLLECTION|"
                        + "PARTITION\\s+(?:FUNCTION|SCHEME)|ASSEMBLY|AGGREGATE|APPLICATION\\s+ROLE|CERTIFICATE|"
                        + "CONTRACT|MESSAGE\\s+TYPE|QUEUE|ROUTE|REMOTE\\s+SERVICE\\s+BINDING|SERVICE|"
                        + "SYMMETRIC\\s+KEY|ASYMMETRIC\\s+KEY|MASTER\\s+KEY|DEFAULT|RULE|SECURITY\\s+POLICY|"
                        + "FULLTEXT\\s+(?:CATALOG|INDEX|STOPLIST)|SEARCH\\s+PROPERTY\\s+LIST|STATISTICS)\\b"
        );
        Pattern temporaryTable = Pattern.compile("(?i)\\b(?:CREATE|ALTER|DROP)\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?##?[A-Za-z0-9_#$@]+\\b");
        for (String batch : batches) {
            if (batch == null || batch.isBlank()) continue;
            String neutral = temporaryTable.matcher(neutralizeSqlForSafety(batch)).replaceAll(" ");
            if (generic.matcher(neutral).find()
                    || Pattern.compile("(?i)\\b(?:GRANT|REVOKE|DENY)\\b").matcher(neutral).find()
                    || Pattern.compile("(?i)\\bSELECT\\b[\\s\\S]*?\\bINTO\\s+(?!#)").matcher(neutral).find()
                    || containsConstantDynamicStructureChange(batch, 0)) return true;
        }
        return false;
    }

    /**
     * Constant dynamic SQL remains allowed after the same scope validation as
     * ordinary SQL. If its literal changes persistent structure, version the
     * outer script as a generic Database Script so that the change is never
     * silently omitted from history. Opaque variable-built SQL is rejected by
     * validateDatabaseScriptSafety before this classification is reached.
     */
    private static boolean containsConstantDynamicStructureChange(String rawSql, int depth) {
        if (rawSql == null || rawSql.isBlank() || depth >= 4) return false;
        List<String> literals = new ArrayList<>();
        Pattern execLiteral = Pattern.compile(
                "(?is)\\bEXEC(?:UTE)?\\s*\\(\\s*N?'((?:''|[^'])*)'\\s*\\)"
        );
        Pattern spExecuteLiteral = Pattern.compile(
                "(?is)\\bEXEC(?:UTE)?\\s+(?:(?:SYS|DBO)\\.)?SP_EXECUTESQL\\s+N?'((?:''|[^'])*)'"
        );
        Matcher exec = execLiteral.matcher(rawSql);
        while (exec.find()) literals.add(exec.group(1).replace("''", "'"));
        Matcher sp = spExecuteLiteral.matcher(rawSql);
        while (sp.find()) literals.add(sp.group(1).replace("''", "'"));

        for (String nestedSql : literals) {
            List<String> nestedBatches = splitSqlBatches(nestedSql);
            Pattern structure = databaseStructurePattern();
            for (String nestedBatch : nestedBatches) {
                String neutral = neutralizeSqlForSafety(nestedBatch);
                Pattern temporaryTable = Pattern.compile("(?i)\\b(?:CREATE|ALTER|DROP)\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?##?[A-Za-z0-9_#$@]+\\b");
                String withoutTemporaryTables = temporaryTable.matcher(neutral).replaceAll(" ");
                if (structure.matcher(withoutTemporaryTables).find()
                        || Pattern.compile("(?i)\\b(?:GRANT|REVOKE|DENY)\\b").matcher(withoutTemporaryTables).find()
                        || Pattern.compile("(?i)\\bSELECT\\b[\\s\\S]*?\\bINTO\\s+(?!#)").matcher(withoutTemporaryTables).find()
                        || containsConstantDynamicStructureChange(nestedBatch, depth + 1)) return true;
            }
        }
        return false;
    }

    private String resolveDefaultSchema(String projectCode) {
        List<Map<String, Object>> rows = database.queryProject(
                projectCode, Database.Environment.STAGE, 1,
                "SELECT COALESCE(SCHEMA_NAME(), N'dbo') AS DefaultSchema");
        if (rows.isEmpty()) return "dbo";
        String schema = string(column(rows.get(0), "DefaultSchema"));
        return validIdentifier(schema) ? schema : "dbo";
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private boolean isProjectSchema(String projectCode, Database.Environment environment, String schema) {
        if (!validIdentifier(schema)) return false;
        List<Map<String,Object>> rows = database.queryProject(projectCode, environment, 1,
                "SELECT COUNT_BIG(1) AS SchemaCount FROM sys.schemas s WHERE s.name=? "
                        + "AND s.name NOT IN (N'sys',N'INFORMATION_SCHEMA',N'guest') "
                        + "AND NOT EXISTS (SELECT 1 FROM sys.database_principals dp "
                        + "WHERE dp.principal_id=s.principal_id AND dp.type='R' AND dp.name LIKE N'db[_]%')",
                schema);
        return !rows.isEmpty() && number(column(rows.get(0), "SchemaCount")) > 0;
    }

    /** Project-scoped SQL Server IntelliSense suggestions. */
    private HTTP.Response handleSuggestions(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        String term = request.queryParam("term", "").trim();
        String schema = request.queryParam("schema", "dbo").trim();
        String table = request.queryParam("table", "").trim();
        String prefix = term.length() > 80 ? term.substring(0, 80) : term;
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> objects = database.queryProject(
                access.projectCode(), access.environment(), 100,
                """
                SELECT TOP (100) s.name AS SchemaName, o.name AS ObjectName,
                       CASE o.type WHEN 'U' THEN 'TABLE' WHEN 'V' THEN 'VIEW'
                            WHEN 'P' THEN 'PROCEDURE' WHEN 'FN' THEN 'FUNCTION'
                            WHEN 'IF' THEN 'FUNCTION' WHEN 'TF' THEN 'FUNCTION'
                            ELSE o.type_desc END AS ObjectType
                FROM sys.objects o
                INNER JOIN sys.schemas s ON s.schema_id = o.schema_id
                WHERE o.is_ms_shipped = 0
                  AND s.name NOT IN (N'sys',N'INFORMATION_SCHEMA',N'guest')
                  AND NOT EXISTS (SELECT 1 FROM sys.database_principals dp WHERE dp.principal_id=s.principal_id AND dp.type='R' AND dp.name LIKE N'db[_]%')
                  AND o.type IN ('U','V','P','FN','IF','TF')
                  AND (? = N'' OR s.name = ?)
                  AND (? = N'' OR o.name LIKE ? OR s.name LIKE ?)
                ORDER BY s.name, o.name
                """,
                schema, schema, prefix, "%" + prefix + "%", "%" + prefix + "%");
        for (Map<String, Object> row : objects) {
            String objectName = string(column(row, "ObjectName"));
            if (objectName == null) continue;
            String objectSchema = string(column(row, "SchemaName"));
            String qualifiedName = quoteIdentifier(objectSchema) + "." + quoteIdentifier(objectName);
            items.add(Map.of("label", objectSchema + "." + objectName,
                    "detail", string(column(row, "ObjectType")),
                    "kind", "object", "insertText", qualifiedName));
        }
        if (validIdentifier(schema) && validIdentifier(table)) {
            List<Map<String, Object>> columns = database.queryProject(
                    access.projectCode(), access.environment(), 150,
                    """
                    SELECT TOP (150) c.name AS ColumnName, ty.name AS DataType
                    FROM sys.columns c
                    INNER JOIN sys.objects o ON o.object_id = c.object_id
                    INNER JOIN sys.schemas s ON s.schema_id = o.schema_id
                    INNER JOIN sys.types ty ON ty.user_type_id = c.user_type_id
                    WHERE s.name = ? AND o.name = ? AND (? = N'' OR c.name LIKE ?)
                      AND o.is_ms_shipped = 0
                      AND s.name NOT IN (N'sys',N'INFORMATION_SCHEMA',N'guest',N'db_accessadmin',N'db_backupoperator',N'db_datareader',N'db_datawriter',N'db_ddladmin',N'db_denydatareader',N'db_denydatawriter',N'db_owner',N'db_securityadmin')
                    ORDER BY c.column_id
                    """,
                    schema, table, prefix, "%" + prefix + "%");
            for (Map<String, Object> row : columns) {
                String columnName = string(column(row, "ColumnName"));
                if (columnName == null) continue;
                items.add(Map.of("label", columnName, "detail", string(column(row, "DataType")),
                        "kind", "column", "insertText", quoteIdentifier(columnName)));
            }
        }
        List<String> keywords = List.of("SELECT", "FROM", "WHERE", "JOIN", "INNER JOIN", "LEFT JOIN",
                "RIGHT JOIN", "FULL OUTER JOIN", "GROUP BY", "ORDER BY", "HAVING", "TOP", "DISTINCT",
                "AS", "ON", "AND", "OR", "NOT", "IS NULL", "IS NOT NULL", "BETWEEN", "LIKE", "WITH",
                "COUNT", "COUNT_BIG", "SUM", "AVG", "MIN", "MAX", "COALESCE", "ISNULL", "CONVERT",
                "CAST", "ROW_NUMBER", "OVER", "PARTITION BY", "CREATE OR ALTER PROCEDURE",
                "CREATE OR ALTER VIEW", "CREATE OR ALTER FUNCTION", "BEGIN", "END");
        for (String keyword : keywords) {
            if (prefix.isBlank() || keyword.toLowerCase(java.util.Locale.ROOT)
                    .startsWith(prefix.toLowerCase(java.util.Locale.ROOT))) {
                items.add(Map.of("label", keyword, "detail", "SQL keyword / function",
                        "kind", "keyword", "insertText", keyword));
            }
        }
        return HTTP.Response.json(200, Map.of("success", true, "items", items,
                "environment", access.environment().name()));
    }

    private HTTP.Response handleGetTableDesign(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        String schema = request.pathParam("schema");
        String table = request.pathParam("tableName");
        if (!validIdentifier(schema) || !validIdentifier(table)) {
            return badRequest("invalid_table", "A valid schema and table name are required.");
        }
        if (!isProjectSchema(access.projectCode(), access.environment(), schema)) {
            return badRequest("database_schema_not_available", "System and built-in role schemas are not available in the project designer.");
        }
        try {
            List<Map<String, Object>> exists = database.queryProject(
                    access.projectCode(), access.environment(), 1,
                    TABLE_EXISTS_SQL, schema, table);
            if (exists.isEmpty() || number(column(exists.get(0), "ObjectCount")) == 0) {
                return notFound("table_not_found", "The requested table does not exist.");
            }
            List<Map<String, Object>> columns = database.queryProject(
                    access.projectCode(), access.environment(), 500,
                    TABLE_DESIGN_SQL, schema, table);
            List<Map<String, Object>> keys = database.queryProject(
                    access.projectCode(), access.environment(), 256,
                    TABLE_PRIMARY_KEY_SQL, quoteIdentifier(schema) + "." + quoteIdentifier(table));
            List<String> primaryKey = keys.stream()
                    .map(row -> string(column(row, "ColumnName")))
                    .filter(Objects::nonNull).toList();
            List<Map<String, Object>> safeColumns = new ArrayList<>();
            for (Map<String, Object> row : columns) {
                Map<String, Object> col = new LinkedHashMap<>();
                col.put("ordinal", number(column(row, "OrdinalPosition")));
                col.put("name", string(column(row, "ColumnName")));
                col.put("type", string(column(row, "DataType")));
                col.put("lengthBytes", number(column(row, "MaxLengthBytes")));
                col.put("precision", number(column(row, "NumericPrecision")));
                col.put("scale", number(column(row, "NumericScale")));
                col.put("nullable", truth(column(row, "IsNullable")));
                col.put("identity", truth(column(row, "IsIdentity")));
                col.put("computed", truth(column(row, "IsComputed")));
                col.put("defaultConstraint", string(column(row, "DefaultConstraintName")));
                col.put("defaultExpression", string(column(row, "DefaultExpression")));
                col.put("primaryKey", primaryKey.contains(string(column(row, "ColumnName"))));
                safeColumns.add(col);
            }
            String key = artifactKey(schema, table);
            String active = artifactStore.getActiveVersion(
                    access.projectCode(), ArtifactKind.TABLE, key).orElse(null);
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "environment", access.environment().name(),
                    "schema", schema,
                    "table", table,
                    "columns", safeColumns,
                    "primaryKey", primaryKey,
                    "constraints", loadTableConstraints(access.projectCode(), access.environment(), schema, table),
                    "activeVersion", active == null ? "" : active,
                    "readOnly", access.environment() != Database.Environment.STAGE
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to read table design.", exception);
            return serverError("table_design_failed", safeError(exception));
        }
    }

    private HTTP.Response handleCreateTable(HTTP.Request request) {
        Access access = authorizeStageWrite(request, true);
        if (access.error() != null) return access.error();
        TableDesignInput input;
        try {
            input = request.json(TableDesignInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_table_design", "A table design JSON body is required.");
        }
        if (input == null || !validIdentifier(input.schema()) || !validIdentifier(input.table())) {
            return badRequest("invalid_table_design", "Schema and table names must be valid SQL identifiers.");
        }
        if (!isProjectSchema(access.projectCode(), Database.Environment.STAGE, input.schema())) {
            return badRequest("database_schema_not_available", "System and built-in role schemas are not available in the project designer.");
        }
        try {
            validateCommitText(input.message(), input.purpose());
            List<NormalizedColumn> columns = normalizeColumns(input.columns());
            List<String> primaryKey = validatePrimaryKey(input.primaryKey(), columns);
            List<String> constraints = normalizeConstraints(input.constraints());
            List<Map<String, Object>> exists = database.queryProject(
                    access.projectCode(), Database.Environment.STAGE, 1,
                    TABLE_EXISTS_SQL, input.schema(), input.table());
            if (!exists.isEmpty() && number(column(exists.get(0), "ObjectCount")) > 0) {
                return conflict("table_already_exists", "The table already exists. Open its design to modify it.");
            }
            String definition = buildCreateTable(input.schema(), input.table(), columns, primaryKey, constraints);
            Map<String, Object> objectMetadata = tableMetadata(input.schema(), input.table(), columns, primaryKey, constraints, false);
            ArtifactVersion version = executeAndVersion(
                    access,
                    ArtifactKind.TABLE,
                    artifactKey(input.schema(), input.table()),
                    List.of(definition),
                    "CREATE_TABLE",
                    input.message(),
                    input.purpose(),
                    versionFiles(definition, objectMetadata)
            );
            audit(access, request, "CREATE_TABLE", input.schema() + "." + input.table(), "SUCCEEDED",
                    Map.of("version", version.version(), "columnCount", columns.size()));
            return versionResponse(version, "Table created in Stage and committed to database version history.");
        } catch (IllegalArgumentException exception) {
            audit(access, request, "CREATE_TABLE", input.schema() + "." + input.table(), "REJECTED",
                    Map.of("error", safeError(exception)));
            return badRequest("invalid_table_design", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Stage table creation failed.", exception);
            audit(access, request, "CREATE_TABLE", input.schema() + "." + input.table(), "FAILED",
                    Map.of("error", safeError(exception)));
            return serverError("table_create_failed", safeError(exception));
        }
    }

    private HTTP.Response handleUpdateTable(HTTP.Request request) {
        Access access = authorizeStageWrite(request, true);
        if (access.error() != null) return access.error();
        String schema = request.pathParam("schema");
        String table = request.pathParam("tableName");
        if (!validIdentifier(schema) || !validIdentifier(table)) {
            return badRequest("invalid_table", "Schema and table names must be valid SQL identifiers.");
        }
        if (!isProjectSchema(access.projectCode(), access.environment(), schema)) {
            return badRequest("database_schema_not_available", "System and built-in role schemas are not available in the project designer.");
        }
        TableDesignInput input;
        try {
            input = request.json(TableDesignInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_table_design", "A complete table design JSON body is required.");
        }
        if (input == null) return badRequest("invalid_table_design", "A table design is required.");
        try {
            validateCommitText(input.message(), input.purpose());
            List<NormalizedColumn> desired = normalizeColumns(input.columns());
            List<String> desiredPk = validatePrimaryKey(input.primaryKey(), desired);
            List<String> desiredConstraints = normalizeConstraints(input.constraints());
            List<Map<String, Object>> currentRows = database.queryProject(
                    access.projectCode(), Database.Environment.STAGE, 500,
                    TABLE_DESIGN_SQL, schema, table);
            if (currentRows.isEmpty()) return notFound("table_not_found", "The table does not exist in Stage.");
            List<Map<String, Object>> currentPkRows = database.queryProject(
                    access.projectCode(), Database.Environment.STAGE, 256,
                    TABLE_PRIMARY_KEY_SQL, quoteIdentifier(schema) + "." + quoteIdentifier(table));
            List<String> currentPk = currentPkRows.stream()
                    .map(row -> string(column(row, "ColumnName"))).filter(Objects::nonNull).toList();
            String currentPkConstraint = currentPkRows.isEmpty() ? null : string(column(currentPkRows.get(0), "ConstraintName"));
            List<String> currentConstraints = loadTableConstraints(access.projectCode(), Database.Environment.STAGE, schema, table);
            List<String> ddl = buildAlterTable(schema, table, currentRows, desired, currentPk, currentPkConstraint, desiredPk, currentConstraints, desiredConstraints);
            String createDefinition = buildCreateTable(schema, table, desired, desiredPk, desiredConstraints);
            Map<String, Object> metadata = tableMetadata(schema, table, desired, desiredPk, desiredConstraints, false);
            ArtifactVersion version = executeAndVersion(
                    access,
                    ArtifactKind.TABLE,
                    artifactKey(schema, table),
                    ddl,
                    "ALTER_TABLE",
                    input.message(),
                    input.purpose(),
                    versionFiles(createDefinition, metadata)
            );
            audit(access, request, "ALTER_TABLE", schema + "." + table, "SUCCEEDED",
                    Map.of("version", version.version(), "columnCount", desired.size(), "ddlOperations", ddl.size()));
            return versionResponse(version, "Stage table structure updated and committed as a new immutable version.");
        } catch (IllegalArgumentException exception) {
            audit(access, request, "ALTER_TABLE", schema + "." + table, "REJECTED",
                    Map.of("error", safeError(exception)));
            return badRequest("invalid_table_design", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Stage table alteration failed.", exception);
            audit(access, request, "ALTER_TABLE", schema + "." + table, "FAILED",
                    Map.of("error", safeError(exception)));
            return serverError("table_alter_failed", safeError(exception));
        }
    }

    private HTTP.Response handleDeleteTable(HTTP.Request request) {
        Access access = authorizeStageWrite(request, true);
        if (access.error() != null) return access.error();
        String schema = request.pathParam("schema");
        String table = request.pathParam("tableName");
        if (!validIdentifier(schema) || !validIdentifier(table)) {
            return badRequest("invalid_table", "Schema and table names must be valid SQL identifiers.");
        }
        if (!isProjectSchema(access.projectCode(), access.environment(), schema)) {
            return badRequest("database_schema_not_available", "System and built-in role schemas are not available in the project designer.");
        }
        DeleteInput input;
        try {
            input = request.json(DeleteInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("delete_confirmation_required", "A confirmation body with message and purpose is required.");
        }
        try {
            if (input == null) return badRequest("delete_confirmation_required", "A confirmation body is required.");
            validateCommitText(input.message(), input.purpose());
            if (input.confirmName() == null || !input.confirmName().equals(schema + "." + table)) {
                return badRequest("delete_confirmation_mismatch", "confirmName must exactly match schema.table.");
            }
            List<Map<String, Object>> exists = database.queryProject(
                    access.projectCode(), Database.Environment.STAGE, 1,
                    TABLE_EXISTS_SQL, schema, table);
            if (exists.isEmpty() || number(column(exists.get(0), "ObjectCount")) == 0) {
                return notFound("table_not_found", "The table does not exist in Stage.");
            }
            String tombstone = "-- JALI DATABASE OBJECT TOMBSTONE\n-- Object: TABLE "
                    + quoteIdentifier(schema) + "." + quoteIdentifier(table)
                    + "\n-- This immutable version records the deletion. Restore from an earlier version to recreate it.\n";
            Map<String, Object> metadata = Map.of(
                    "schema", schema, "objectName", table, "objectType", "TABLE",
                    "deleted", true, "operation", "DROP_TABLE");
            ArtifactVersion version = executeAndVersion(
                    access, ArtifactKind.TABLE, artifactKey(schema, table),
                    List.of("DROP TABLE " + quoteIdentifier(schema) + "." + quoteIdentifier(table)),
                    "DROP_TABLE", input.message(), input.purpose(), versionFiles(tombstone, metadata));
            audit(access, request, "DROP_TABLE", schema + "." + table, "SUCCEEDED",
                    Map.of("version", version.version()));
            return versionResponse(version, "Stage table deleted. Its history remains available in Jali version control.");
        } catch (IllegalArgumentException exception) {
            audit(access, request, "DROP_TABLE", schema + "." + table, "REJECTED",
                    Map.of("error", safeError(exception)));
            return badRequest("invalid_delete_request", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Stage table deletion failed.", exception);
            audit(access, request, "DROP_TABLE", schema + "." + table, "FAILED",
                    Map.of("error", safeError(exception)));
            return serverError("table_delete_failed", safeError(exception));
        }
    }

    private HTTP.Response handleInsertRow(HTTP.Request request) {
        return mutateRow(request, "INSERT");
    }

    private HTTP.Response handleUpdateRow(HTTP.Request request) {
        return mutateRow(request, "UPDATE");
    }

    private HTTP.Response handleDeleteRow(HTTP.Request request) {
        return mutateRow(request, "DELETE");
    }

    private HTTP.Response mutateRow(HTTP.Request request, String operation) {
        Access access = authorizeStageWrite(request, false);
        if (access.error() != null) return access.error();
        String schema = request.pathParam("schema");
        String table = request.pathParam("tableName");
        if (!validIdentifier(schema) || !validIdentifier(table)) {
            return badRequest("invalid_table", "A valid Stage table is required.");
        }
        RowMutationInput input;
        try {
            input = request.json(RowMutationInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_row", "A JSON row payload is required.");
        }
        if (input == null) return badRequest("invalid_row", "A JSON row payload is required.");
        try {
            TableMetadata tableMetadata = loadTableMetadata(access.projectCode(), schema, table);
            int affected;
            if ("INSERT".equals(operation)) {
                Map<String, Object> values = validateValues(input.values(), tableMetadata, false);
                if (values.isEmpty()) {
                    affected = database.updateProject(access.projectCode(), Database.Environment.STAGE,
                            "INSERT INTO " + qualified(schema, table) + " DEFAULT VALUES");
                } else {
                    List<String> names = new ArrayList<>(values.keySet());
                    String sql = "INSERT INTO " + qualified(schema, table) + " ("
                            + names.stream().map(DatabaseStageDesigner::quoteIdentifier).reduce((a,b)->a+", "+b).orElseThrow()
                            + ") VALUES (" + String.join(", ", Collections.nCopies(names.size(), "?")) + ")";
                    affected = database.updateProject(access.projectCode(), Database.Environment.STAGE,
                            sql, names.stream().map(values::get).toArray());
                }
            } else {
                Map<String, Object> key = validateKey(input.key(), tableMetadata.primaryKey());
                if ("DELETE".equals(operation)) {
                    String where = key.keySet().stream().map(k -> quoteIdentifier(k) + " = ?")
                            .reduce((a,b)->a+" AND "+b).orElseThrow();
                    String sql = "DELETE FROM " + qualified(schema, table) + " WHERE " + where;
                    affected = database.updateProject(access.projectCode(), Database.Environment.STAGE,
                            sql, key.values().toArray());
                } else {
                    Map<String, Object> values = validateValues(input.values(), tableMetadata, true);
                    if (values.isEmpty()) return badRequest("empty_update", "Select at least one editable column to update.");
                    Set<String> keyNames = new LinkedHashSet<>(tableMetadata.primaryKey());
                    if (values.keySet().stream().anyMatch(keyNames::contains)) {
                        return badRequest("primary_key_update_not_supported", "Primary-key changes are not supported in this grid. Delete and insert a new row instead.");
                    }
                    String set = values.keySet().stream().map(k -> quoteIdentifier(k) + " = ?")
                            .reduce((a,b)->a+", "+b).orElseThrow();
                    String where = key.keySet().stream().map(k -> quoteIdentifier(k) + " = ?")
                            .reduce((a,b)->a+" AND "+b).orElseThrow();
                    List<Object> parameters = new ArrayList<>(values.values());
                    parameters.addAll(key.values());
                    affected = database.updateProject(access.projectCode(), Database.Environment.STAGE,
                            "UPDATE " + qualified(schema, table) + " SET " + set + " WHERE " + where,
                            parameters.toArray());
                }
            }
            audit(access, request, operation + "_ROW", schema + "." + table, "SUCCEEDED",
                    Map.of("affectedRows", affected));
            return HTTP.Response.json(200, Map.of("success", true, "operation", operation,
                    "affectedRows", affected, "message", affected == 0 ? "No matching row was changed." : "Stage table data updated."));
        } catch (IllegalArgumentException exception) {
            audit(access, request, operation + "_ROW", schema + "." + table, "REJECTED",
                    Map.of("error", safeError(exception)));
            return badRequest("invalid_row_mutation", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Stage row mutation failed.", exception);
            audit(access, request, operation + "_ROW", schema + "." + table, "FAILED",
                    Map.of("error", safeError(exception)));
            return serverError("row_mutation_failed", safeError(exception));
        }
    }

    private HTTP.Response handleDatabaseHistory(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        int limit = (int) Math.max(1, Math.min(500, number(request.queryParam("limit", "200"))));

        try {
            List<HistoryCandidate> candidates = new ArrayList<>();
            List<ArtifactKind> kinds = List.of(ArtifactKind.TABLE, ArtifactKind.PROCEDURE,
                    ArtifactKind.VIEW, ArtifactKind.FUNCTION, ArtifactKind.DATABASE_SCRIPT);
            for (ArtifactKind kind : kinds) {
                for (String artifactName : artifactStore.listArtifacts(access.projectCode(), kind)) {
                    for (ArtifactVersion version : artifactStore.listVersions(access.projectCode(), kind, artifactName)) {
                        candidates.add(new HistoryCandidate(kind, artifactName, version));
                    }
                }
            }
            candidates.sort(Comparator.comparing(
                    (HistoryCandidate item) -> item.version().createdAt() == null ? "" : item.version().createdAt()
            ).reversed());

            List<Map<String, Object>> rows = new ArrayList<>();
            for (HistoryCandidate candidate : candidates.stream().limit(limit).toList()) {
                Map<String, Object> metadata = readDatabaseArtifactMetadata(
                        access.projectCode(), candidate.kind(), candidate.artifactName(), candidate.version().version());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("kind", candidate.kind().id());
                row.put("artifactName", candidate.artifactName());
                row.put("version", candidate.version().version());
                row.put("parentVersion", candidate.version().parentVersion());
                row.put("active", candidate.version().active());
                row.put("authorId", candidate.version().authorId());
                row.put("authorName", candidate.version().authorName());
                row.put("message", candidate.version().message());
                row.put("purpose", candidate.version().purpose());
                row.put("createdAt", candidate.version().createdAt());
                row.put("schema", string(metadata.get("schema")) == null ? "" : string(metadata.get("schema")));
                row.put("objectName", string(metadata.get("objectName")) == null ? candidate.artifactName() : string(metadata.get("objectName")));
                row.put("operation", string(metadata.get("operation")) == null ? "" : string(metadata.get("operation")));
                row.put("deleted", truth(metadata.get("deleted")));
                row.put("files", candidate.version().files());
                rows.add(row);
            }
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "environment", "STAGE",
                    "items", rows,
                    "returned", rows.size(),
                    "truncated", candidates.size() > rows.size()
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Database SQL history listing failed.", exception);
            return serverError("database_history_failed", safeError(exception));
        }
    }

    private HTTP.Response handleDatabaseHistorySource(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        String kindText = request.pathParam("kind");
        String artifactName = request.pathParam("artifactName");
        String version = request.pathParam("version");
        try {
            ArtifactKind kind = databaseArtifactKind(kindText);
            Map<String, byte[]> files = artifactStore.readFiles(
                    access.projectCode(), kind, artifactName, version);
            byte[] source = files.get("definition.sql");
            if (source == null) source = files.get("script.sql");
            if (source == null) source = files.get("execution.sql");
            String text = source == null ? "" : new String(source, StandardCharsets.UTF_8);
            Map<String, Object> metadata = new LinkedHashMap<>(readDatabaseArtifactMetadata(
                    access.projectCode(), kind, artifactName, version));
            ArtifactVersion versionDetails = findDatabaseArtifactVersion(
                    access.projectCode(), kind, artifactName, version);
            if (versionDetails != null) {
                metadata.put("message", versionDetails.message());
                metadata.put("purpose", versionDetails.purpose());
                metadata.put("authorId", versionDetails.authorId());
                metadata.put("authorName", versionDetails.authorName());
                metadata.put("createdAt", versionDetails.createdAt());
                metadata.put("parentVersion", versionDetails.parentVersion());
                metadata.put("version", versionDetails.version());
                metadata.put("active", versionDetails.active());
            }
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "kind", kind.id(),
                    "artifactName", artifactName,
                    "version", version,
                    "metadata", metadata,
                    "source", text
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_database_history_source", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Database SQL history source read failed.", exception);
            return serverError("database_history_source_failed", safeError(exception));
        }
    }

    private ArtifactVersion findDatabaseArtifactVersion(
            String projectCode, ArtifactKind kind, String artifactName, String version) {
        return artifactStore.listVersions(projectCode, kind, artifactName).stream()
                .filter(item -> item.version().equals(version))
                .findFirst()
                .orElse(null);
    }

    private Map<String, Object> readDatabaseArtifactMetadata(
            String projectCode, ArtifactKind kind, String artifactName, String version) {
        Map<String, byte[]> files = artifactStore.readFiles(projectCode, kind, artifactName, version);
        byte[] source = files.get("object.json");
        if (source == null) source = files.get("execution.json");
        if (source == null) return Map.of();
        try {
            return JSON.readValue(source, new TypeReference<Map<String, Object>>() { });
        } catch (IOException exception) {
            LOGGER.log(Level.FINE, "Ignoring malformed legacy database version metadata.", exception);
            return Map.of();
        }
    }

    private static ArtifactKind databaseArtifactKind(String kind) {
        if (kind == null) throw new IllegalArgumentException("Database artifact kind is required.");
        return switch (kind.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "table" -> ArtifactKind.TABLE;
            case "procedure", "proc" -> ArtifactKind.PROCEDURE;
            case "view" -> ArtifactKind.VIEW;
            case "function" -> ArtifactKind.FUNCTION;
            case "db.script", "database_script", "script" -> ArtifactKind.DATABASE_SCRIPT;
            default -> throw new IllegalArgumentException("Unsupported database history kind.");
        };
    }

    private HTTP.Response handleObjectVersions(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        String schema = request.pathParam("schema");
        String name = request.pathParam("objectName");
        String kindText = request.pathParam("objectKind");
        try {
            if (!validIdentifier(schema) || !validIdentifier(name)) {
                return badRequest("invalid_object", "Schema and object names must be valid SQL identifiers.");
            }
            ArtifactKind kind = "table".equalsIgnoreCase(kindText)
                    ? ArtifactKind.TABLE : programmableKind(kindText);
            List<Map<String, Object>> versions = new ArrayList<>();
            for (ArtifactVersion item : artifactStore.listVersions(
                    access.projectCode(), kind, artifactKey(schema, name))) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("version", item.version());
                row.put("active", item.active());
                row.put("authorId", item.authorId());
                row.put("authorName", item.authorName());
                row.put("message", item.message());
                row.put("purpose", item.purpose());
                row.put("createdAt", item.createdAt());
                row.put("parentVersion", item.parentVersion());
                row.put("files", item.files());
                versions.add(row);
            }
            return HTTP.Response.json(200, Map.of("success", true, "projectCode", access.projectCode(),
                    "schema", schema, "objectName", name, "kind", kind.id(), "versions", versions));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_object_kind", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Database object version history failed.", exception);
            return serverError("database_object_history_failed", safeError(exception));
        }
    }

    private HTTP.Response handleObjectVersionSource(HTTP.Request request) {
        Access access = authorize(request);
        if (access.error() != null) return access.error();
        String schema = request.pathParam("schema");
        String name = request.pathParam("objectName");
        String kindText = request.pathParam("objectKind");
        String version = request.pathParam("version");
        try {
            if (!validIdentifier(schema) || !validIdentifier(name)) {
                return badRequest("invalid_object", "Valid schema and object names are required.");
            }
            ArtifactKind kind = "table".equalsIgnoreCase(kindText)
                    ? ArtifactKind.TABLE : programmableKind(kindText);
            String artifactName = artifactKey(schema, name);
            Map<String, byte[]> files = artifactStore.readFiles(
                    access.projectCode(), kind, artifactName, version);
            byte[] definition = files.get("definition.sql");
            if (definition == null) definition = files.get("script.sql");
            if (definition == null) definition = files.get("execution.sql");
            if (definition == null) definition = files.get("definition.sql.txt");
            String source = definition == null ? "" : new String(definition, StandardCharsets.UTF_8);
            ArtifactVersion versionMetadata = findDatabaseArtifactVersion(
                    access.projectCode(), kind, artifactKey(schema, name), version);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("version", version);
            response.put("schema", schema);
            response.put("objectName", name);
            response.put("kind", kind.id());
            response.put("definition", source);
            response.put("files", files.keySet());
            response.put("message", versionMetadata == null || versionMetadata.message() == null ? "" : versionMetadata.message());
            response.put("purpose", versionMetadata == null || versionMetadata.purpose() == null ? "" : versionMetadata.purpose());
            response.put("authorName", versionMetadata == null || versionMetadata.authorName() == null ? "" : versionMetadata.authorName());
            response.put("createdAt", versionMetadata == null || versionMetadata.createdAt() == null ? "" : versionMetadata.createdAt());
            return HTTP.Response.json(200, response);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_object_version", safeError(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to read database object version source.", exception);
            return serverError("database_object_version_read_failed", safeError(exception));
        }
    }

    private static ArtifactKind programmableKind(String raw) {
        return switch (normalizeObjectKind(raw)) {
            case "PROCEDURE" -> ArtifactKind.PROCEDURE;
            case "VIEW" -> ArtifactKind.VIEW;
            case "FUNCTION" -> ArtifactKind.FUNCTION;
            default -> throw new IllegalArgumentException("Object kind must be procedure, view or function.");
        };
    }

    private static String normalizeObjectKind(String raw) {
        if (raw == null) throw new IllegalArgumentException("Object kind is required.");
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "procedure", "proc" -> "PROCEDURE";
            case "view" -> "VIEW";
            case "function", "fn" -> "FUNCTION";
            default -> throw new IllegalArgumentException("Object kind must be procedure, view or function.");
        };
    }

    private ScriptCommitResult executeScriptWithoutVersion(
            Access access,
            List<String> sqlBatches
    ) {
        return database.transactionProject(
                access.projectCode(), Database.Environment.STAGE,
                transaction -> {
                    List<Database.ScriptResultSet> resultSets = new ArrayList<>();
                    List<Integer> updateCounts = new ArrayList<>();
                    for (String batch : sqlBatches) {
                        if (batch == null || batch.isBlank()) continue;
                        Database.ScriptExecutionResult execution = transaction.executeScriptBatch(batch, 500);
                        resultSets.addAll(execution.resultSets());
                        updateCounts.addAll(execution.updateCounts());
                    }
                    transaction.verifyManagedTransaction();
                    return new ScriptCommitResult(List.of(), List.of(), resultSets, updateCounts);
                }
        );
    }

    private ScriptCommitResult executeScriptAndVersion(
            Access access,
            String completeSql,
            List<String> sqlBatches,
            List<ScriptTarget> targets,
            String message,
            String purpose
    ) {
        List<VersionPlan> plans = new ArrayList<>();
        for (ScriptTarget target : targets) {
            plans.add(new VersionPlan(target.kind(), artifactKey(target.schema(), target.name()),
                    target.schema(), target.name(), target.operation(), target.deleted(), target.sourceSql(), false));
        }
        if (plans.isEmpty() || containsGenericStructureChange(sqlBatches)) {
            plans.add(new VersionPlan(ArtifactKind.DATABASE_SCRIPT, "SQL-EDITOR", "", "SQL-EDITOR",
                    "DATABASE_DDL", false, completeSql, true));
        }

        Map<String, Optional<String>> previousVersions = new LinkedHashMap<>();
        for (VersionPlan plan : plans) {
            String key = plan.kind().id() + "|" + plan.artifactName();
            previousVersions.computeIfAbsent(key, ignored ->
                    artifactStore.getActiveVersion(access.projectCode(), plan.kind(), plan.artifactName()));
        }
        List<PublishedVersion> published = new ArrayList<>();

        try {
            ScriptCommitResult result = database.transactionProject(
                    access.projectCode(), Database.Environment.STAGE,
                    transaction -> {
                        List<Database.ScriptResultSet> resultSets = new ArrayList<>();
                        List<Integer> updateCounts = new ArrayList<>();
                        for (String batch : sqlBatches) {
                            if (batch == null || batch.isBlank()) continue;
                            Database.ScriptExecutionResult execution = transaction.executeScriptBatch(batch, 500);
                            resultSets.addAll(execution.resultSets());
                            updateCounts.addAll(execution.updateCounts());
                        }
                        transaction.verifyManagedTransaction();

                        List<ArtifactVersion> versions = new ArrayList<>();
                        for (VersionPlan plan : plans) {
                            Map<String, Object> metadata = new LinkedHashMap<>();
                            metadata.put("objectType", plan.kind().id());
                            metadata.put("schema", plan.schema());
                            metadata.put("objectName", plan.objectName());
                            metadata.put("operation", plan.operation());
                            metadata.put("source", "DATABASE_QUERY_EDITOR");
                            metadata.put("environment", "STAGE");
                            metadata.put("deleted", plan.deleted());
                            metadata.put("scriptKind", plan.genericScript() ? "DATABASE_SCRIPT" : "DATABASE_OBJECT");
                            metadata.put("executionScriptSha256", sha256(completeSql));

                            Map<String, byte[]> files = new LinkedHashMap<>();
                            files.put(plan.genericScript() ? "script.sql" : "definition.sql",
                                    (plan.genericScript() ? completeSql : plan.sourceSql()).getBytes(StandardCharsets.UTF_8));
                            files.put("execution.sql", completeSql.getBytes(StandardCharsets.UTF_8));
                            files.put("object.json", JSON.writeValueAsBytes(metadata));

                            ArtifactVersion version = artifactStore.commit(
                                    access.projectCode(), plan.kind(), plan.artifactName(),
                                    new CommitRequest(message, purpose,
                                            access.session().userId(), actorName(access.session()), files, List.of()));
                            String key = plan.kind().id() + "|" + plan.artifactName();
                            published.add(new PublishedVersion(plan.kind(), plan.artifactName(),
                                    previousVersions.getOrDefault(key, Optional.empty()), version.version()));
                            versions.add(version);
                        }
                        return new ScriptCommitResult(List.copyOf(versions), List.copyOf(plans), resultSets, updateCounts);
                    }
            );

            try {
                artifactIndex.rebuildProjectIndex(access.projectCode());
            } catch (RuntimeException indexFailure) {
                LOGGER.log(Level.WARNING, "SQL objects were versioned but the rebuildable artifact index refresh failed for "
                        + access.projectCode() + ". Rebuild the index before deployment.", indexFailure);
            }
            return result;
        } catch (RuntimeException exception) {
            for (int i = published.size() - 1; i >= 0; i--) {
                PublishedVersion item = published.get(i);
                try {
                    if (item.previous().isPresent()) {
                        artifactStore.activateVersion(access.projectCode(), item.kind(), item.artifactName(), item.previous().get());
                    } else {
                        artifactStore.clearActiveVersion(access.projectCode(), item.kind(), item.artifactName(), item.publishedVersion());
                    }
                } catch (RuntimeException restoreFailure) {
                    exception.addSuppressed(restoreFailure);
                    LOGGER.log(Level.SEVERE, "Could not restore a SQL artifact ACTIVE pointer after transaction failure.", restoreFailure);
                }
            }
            throw exception;
        }
    }

    private ArtifactVersion executeAndVersion(
            Access access,
            ArtifactKind kind,
            String artifactName,
            List<String> ddlStatements,
            String action,
            String message,
            String purpose,
            Map<String, byte[]> files
    ) {
        Optional<String> previous = artifactStore.getActiveVersion(access.projectCode(), kind, artifactName);
        AtomicReference<ArtifactVersion> published = new AtomicReference<>();
        try {
            ArtifactVersion version = database.transactionProject(
                    access.projectCode(), Database.Environment.STAGE,
                    transaction -> {
                        for (String ddl : ddlStatements) {
                            transaction.execute(ddl);
                        }
                        ArtifactVersion committed = artifactStore.commit(
                                access.projectCode(), kind, artifactName,
                                new CommitRequest(message, purpose,
                                        access.session().userId(), actorName(access.session()),
                                        files, List.of()));
                        published.set(committed);
                        return committed;
                    });
            try {
                artifactIndex.rebuildProjectIndex(access.projectCode());
            } catch (RuntimeException indexFailure) {
                // The filesystem remains authoritative. Never report the already-committed
                // SQL/ArtifactStore transaction as failed solely because the rebuildable
                // SQL metadata index could not refresh.
                LOGGER.log(Level.WARNING, "Database artifact was committed but the SQL artifact index refresh failed for "
                        + access.projectCode() + ". Rebuild the project index before deployment.", indexFailure);
            }
            return version;
        } catch (RuntimeException exception) {
            ArtifactVersion version = published.get();
            if (version != null) {
                try {
                    if (previous.isPresent()) {
                        artifactStore.activateVersion(access.projectCode(), kind, artifactName, previous.get());
                    } else {
                        artifactStore.clearActiveVersion(access.projectCode(), kind, artifactName, version.version());
                    }
                } catch (RuntimeException restoreFailure) {
                    exception.addSuppressed(restoreFailure);
                    LOGGER.log(Level.SEVERE, "Could not restore the previous DB artifact ACTIVE pointer after transaction failure.", restoreFailure);
                }
            }
            throw exception;
        }
    }

    private TableMetadata loadTableMetadata(String projectCode, String schema, String table) {
        List<Map<String, Object>> rows = database.queryProject(projectCode, Database.Environment.STAGE,
                500, TABLE_DESIGN_SQL, schema, table);
        if (rows.isEmpty()) throw new IllegalArgumentException("The Stage table does not exist.");
        List<Map<String, Object>> keyRows = database.queryProject(projectCode, Database.Environment.STAGE,
                256, TABLE_PRIMARY_KEY_SQL, qualified(schema, table));
        List<String> keys = keyRows.stream().map(row -> string(column(row, "ColumnName")))
                .filter(Objects::nonNull).toList();
        List<ColumnInfo> columns = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            columns.add(new ColumnInfo(
                    string(column(row, "ColumnName")),
                    string(column(row, "DataType")),
                    number(column(row, "MaxLengthBytes")),
                    number(column(row, "NumericPrecision")),
                    number(column(row, "NumericScale")),
                    truth(column(row, "IsNullable")),
                    truth(column(row, "IsIdentity")),
                    truth(column(row, "IsComputed"))
            ));
        }
        return new TableMetadata(columns, keys);
    }

    private Map<String, Object> validateValues(Map<String, Object> input, TableMetadata metadata, boolean update) {
        if (input == null) throw new IllegalArgumentException("Row values are required.");
        if (input.size() > MAX_ROW_FIELDS) throw new IllegalArgumentException("Too many row fields were supplied.");
        Map<String, ColumnInfo> columns = new LinkedHashMap<>();
        metadata.columns().forEach(col -> columns.put(col.name().toLowerCase(java.util.Locale.ROOT), col));
        Map<String, Object> result = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map.Entry<String, Object> entry : input.entrySet()) {
            String name = entry.getKey();
            String normalized = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
            if (!seen.add(normalized)) throw new IllegalArgumentException("Duplicate column in row payload: " + name);
            ColumnInfo col = columns.get(normalized);
            if (col == null) throw new IllegalArgumentException("Unknown table column: " + name);
            if (col.identity() || col.computed()) {
                throw new IllegalArgumentException("Identity/computed column cannot be changed: " + name);
            }
            if (entry.getValue() == null && !col.nullable()) {
                throw new IllegalArgumentException("Column " + name + " cannot be NULL.");
            }
            result.put(col.name(), entry.getValue());
        }
        return result;
    }

    private static Map<String, Object> validateKey(Map<String, Object> input, List<String> primaryKey) {
        if (primaryKey == null || primaryKey.isEmpty()) {
            throw new IllegalArgumentException("This table has no primary key. Row update and delete require a primary key so only one row can be targeted safely.");
        }
        if (input == null || input.size() != primaryKey.size()) {
            throw new IllegalArgumentException("The row key must contain every primary-key column.");
        }
        Map<String, Object> key = new LinkedHashMap<>();
        Map<String, Object> supplied = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : input.entrySet()) {
            String normalized = entry.getKey() == null ? "" : entry.getKey().toLowerCase(java.util.Locale.ROOT);
            if (supplied.containsKey(normalized)) {
                throw new IllegalArgumentException("Duplicate primary-key field: " + entry.getKey());
            }
            supplied.put(normalized, entry.getValue());
        }
        for (String column : primaryKey) {
            String normalized = column.toLowerCase(java.util.Locale.ROOT);
            if (!supplied.containsKey(normalized) || supplied.get(normalized) == null) {
                throw new IllegalArgumentException("A non-NULL primary-key value is required for " + column + ".");
            }
            key.put(column, supplied.get(normalized));
        }
        if (supplied.size() != primaryKey.size()) throw new IllegalArgumentException("The row key contains unexpected fields.");
        return key;
    }

    private static List<NormalizedColumn> normalizeColumns(List<ColumnInput> input) {
        if (input == null || input.isEmpty() || input.size() > MAX_COLUMNS) {
            throw new IllegalArgumentException("A table must contain between 1 and " + MAX_COLUMNS + " columns.");
        }
        Set<String> names = new LinkedHashSet<>();
        List<NormalizedColumn> result = new ArrayList<>();
        for (ColumnInput col : input) {
            if (col == null || !validIdentifier(col.name())) {
                throw new IllegalArgumentException("Every column needs a valid SQL identifier.");
            }
            if (!names.add(col.name().toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate column name: " + col.name());
            }
            String type = normalizeType(col.type(), col.length(), col.precision(), col.scale());
            boolean identity = Boolean.TRUE.equals(col.identity());
            boolean numericIdentity = Pattern.compile("(?i)^(NUMERIC|DECIMAL)(?:\\(\\d+,0\\))?$").matcher(type).matches();
            if (identity && !Set.of("INT", "BIGINT", "SMALLINT", "TINYINT").contains(type) && !numericIdentity) {
                throw new IllegalArgumentException("IDENTITY is supported on integer types and NUMERIC/DECIMAL(p,0) columns.");
            }
            String defaultExpression = validateDefaultExpression(col.defaultExpression());
            if (identity && defaultExpression != null) {
                throw new IllegalArgumentException("IDENTITY columns cannot also declare a DEFAULT constraint.");
            }
            // SQL Server identity columns are not nullable; normalize the model
            // so the DDL cannot contain the invalid IDENTITY NULL combination.
            boolean nullable = !Boolean.FALSE.equals(col.nullable()) && !identity;
            result.add(new NormalizedColumn(col.name(), type, nullable, identity, defaultExpression));
        }
        return List.copyOf(result);
    }

    private static String normalizeType(String type, Integer length, Integer precision, Integer scale) {
        if (type == null || type.isBlank()) throw new IllegalArgumentException("Column data type is required.");
        String value = type.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        if (value.length() > 128 || !value.matches("[A-Z_][A-Z0-9_]*(?:\\s*\\(\\s*(?:MAX|[0-9]+(?:\\s*,\\s*[0-9]+)?)\\s*\\))?")) {
            throw new IllegalArgumentException("Enter a SQL Server data type such as INT, NUMERIC(18,0), NVARCHAR(50), or VARCHAR(MAX). Do not include column constraints in the data type field.");
        }
        value = value.replaceAll("\\s*\\(\\s*", "(").replaceAll("\\s*,\\s*", ",").replaceAll("\\s*\\)", ")");
        Matcher numeric = Pattern.compile("(?i)^(DECIMAL|NUMERIC)\\((\\d+),(\\d+)\\)$").matcher(value);
        if (numeric.matches()) {
            int p = Integer.parseInt(numeric.group(2));
            int sc = Integer.parseInt(numeric.group(3));
            if (p < 1 || p > 38 || sc < 0 || sc > p) {
                throw new IllegalArgumentException("NUMERIC/DECIMAL precision must be 1–38 and scale must be 0–precision.");
            }
        }
        Matcher sized = Pattern.compile("(?i)^(N?VARCHAR|N?CHAR|VARBINARY|BINARY)\\((MAX|\\d+)\\)$").matcher(value);
        if (sized.matches()) {
            String base = sized.group(1).toUpperCase(java.util.Locale.ROOT);
            String size = sized.group(2).toUpperCase(java.util.Locale.ROOT);
            if ("MAX".equals(size) && !Set.of("NVARCHAR", "VARCHAR", "VARBINARY").contains(base)) {
                throw new IllegalArgumentException(base + " does not support MAX.");
            }
            if (!"MAX".equals(size)) {
                int n = Integer.parseInt(size);
                int max = base.startsWith("N") ? 4000 : 8000;
                if (n < 1 || n > max) throw new IllegalArgumentException(base + " length must be 1–" + max + ".");
            }
        }
        if (value.matches("(?i)^(DATETIME2|DATETIMEOFFSET|TIME)\\(\\d+\\)$")) {
            int sc = Integer.parseInt(value.substring(value.indexOf('(') + 1, value.length() - 1));
            if (sc < 0 || sc > 7) throw new IllegalArgumentException("DATETIME2, DATETIMEOFFSET and TIME scale must be between 0 and 7.");
        }
        return value;
    }

    private static List<String> normalizeConstraints(List<String> input) {
        if (input == null || input.isEmpty()) return List.of();
        if (input.size() > 64) throw new IllegalArgumentException("A table can contain at most 64 custom constraints in this designer.");
        List<String> result = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        Pattern named = Pattern.compile("(?is)^CONSTRAINT\\s+(?:\\[([^\\]]+)\\]|([A-Za-z_][A-Za-z0-9_$#@]*))\\s+(CHECK\\s*\\(|UNIQUE\\s*\\(|FOREIGN\\s+KEY\\s*\\()");
        for (String raw : input) {
            if (raw == null || raw.isBlank()) continue;
            String sql = raw.trim();
            if (sql.length() > 4000 || sql.indexOf(';') >= 0 || sql.indexOf('\0') >= 0
                    || sql.contains("--") || sql.contains("/*") || sql.contains("*/")
                    || !named.matcher(sql).find()) {
                throw new IllegalArgumentException("Each table constraint must be a named CHECK, UNIQUE or FOREIGN KEY clause, for example: CONSTRAINT CK_Order_Total CHECK ([Total] >= 0).");
            }
            Matcher match = named.matcher(sql);
            if (!match.find()) throw new IllegalArgumentException("Constraint name and type are required.");
            String name = firstNonBlank(match.group(1), match.group(2));
            if (!validIdentifier(name)) throw new IllegalArgumentException("Invalid constraint name: " + name);
            if (!names.add(name.toLowerCase(java.util.Locale.ROOT))) throw new IllegalArgumentException("Duplicate constraint name: " + name);
            result.add(sql);
        }
        return List.copyOf(result);
    }

    private static String constraintName(String sql) {
        Matcher match = Pattern.compile("(?is)^\\s*CONSTRAINT\\s+(?:\\[([^\\]]+)\\]|([A-Za-z_][A-Za-z0-9_$#@]*))\\s+").matcher(sql == null ? "" : sql);
        if (!match.find()) throw new IllegalArgumentException("Every table constraint must have an explicit CONSTRAINT name.");
        return firstNonBlank(match.group(1), match.group(2));
    }

    private List<String> loadTableConstraints(String projectCode, Database.Environment environment, String schema, String table) {
        List<String> result = new ArrayList<>();
        List<Map<String,Object>> checks = database.queryProject(projectCode, environment,
                256, TABLE_CHECK_CONSTRAINT_SQL, schema, table);
        for (Map<String,Object> row : checks) {
            String name = string(column(row, "ConstraintName"));
            String definition = string(column(row, "Definition"));
            if (name != null && definition != null) result.add("CONSTRAINT " + quoteIdentifier(name) + " CHECK " + definition);
        }
        List<Map<String,Object>> uniqueRows = database.queryProject(projectCode, environment,
                256, TABLE_UNIQUE_CONSTRAINT_SQL, quoteIdentifier(schema) + "." + quoteIdentifier(table));
        Map<String,List<String>> uniqueColumns = new LinkedHashMap<>();
        for (Map<String,Object> row : uniqueRows) {
            String name = string(column(row, "ConstraintName"));
            String col = string(column(row, "ColumnName"));
            if (name != null && col != null) uniqueColumns.computeIfAbsent(name, ignored -> new ArrayList<>()).add(col);
        }
        uniqueColumns.forEach((name, cols) -> result.add("CONSTRAINT " + quoteIdentifier(name) + " UNIQUE ("
                + cols.stream().map(DatabaseStageDesigner::quoteIdentifier).reduce((a,b)->a+", "+b).orElse("") + ")"));

        List<Map<String,Object>> foreignRows = database.queryProject(projectCode, environment,
                512, TABLE_FOREIGN_KEY_SQL, schema, table);
        Map<String, ForeignKeyDefinition> foreignKeys = new LinkedHashMap<>();
        for (Map<String,Object> row : foreignRows) {
            String name = string(column(row, "ConstraintName"));
            if (name == null) continue;
            ForeignKeyDefinition fk = foreignKeys.computeIfAbsent(name, ignored -> new ForeignKeyDefinition(
                    string(column(row, "ReferencedSchema")), string(column(row, "ReferencedTable")),
                    string(column(row, "DeleteAction")), string(column(row, "UpdateAction"))));
            fk.parentColumns().add(string(column(row, "ParentColumnName")));
            fk.referencedColumns().add(string(column(row, "ReferencedColumnName")));
        }
        foreignKeys.forEach((name, fk) -> {
            StringBuilder definition = new StringBuilder("CONSTRAINT ").append(quoteIdentifier(name))
                    .append(" FOREIGN KEY (")
                    .append(fk.parentColumns().stream().map(DatabaseStageDesigner::quoteIdentifier).reduce((a,b)->a+", "+b).orElse(""))
                    .append(") REFERENCES ").append(qualified(fk.referencedSchema(), fk.referencedTable()))
                    .append(" (").append(fk.referencedColumns().stream().map(DatabaseStageDesigner::quoteIdentifier).reduce((a,b)->a+", "+b).orElse(""))
                    .append(")");
            if (fk.deleteAction() != null && !fk.deleteAction().equalsIgnoreCase("NO_ACTION")) {
                definition.append(" ON DELETE ").append(fk.deleteAction().replace('_', ' '));
            }
            if (fk.updateAction() != null && !fk.updateAction().equalsIgnoreCase("NO_ACTION")) {
                definition.append(" ON UPDATE ").append(fk.updateAction().replace('_', ' '));
            }
            result.add(definition.toString());
        });
        return List.copyOf(result);
    }

    private static String validateDefaultExpression(String expression) {
        if (expression == null || expression.isBlank()) return null;
        String value = stripBalancedOuterParentheses(expression.trim());
        if (value.length() > 256 || value.contains(";") || value.contains("--")
                || value.contains("/*") || value.contains("*/") || value.indexOf((char) 0) >= 0) {
            throw new IllegalArgumentException("Default values must be a single safe literal or approved function.");
        }
        if (value.matches("(?i)^(GETDATE|GETUTCDATE|SYSUTCDATETIME|SYSDATETIME|SYSDATETIMEOFFSET|NEWID)[(][)]$")) {
            return value.toUpperCase(java.util.Locale.ROOT);
        }
        if (value.matches("^-?[0-9]+([.][0-9]+)?$")) return value;
        if (value.matches("(?i)^0x[0-9a-f]+$")) return value.toUpperCase(java.util.Locale.ROOT);
        if (value.equalsIgnoreCase("NULL")) return "NULL";
        if (value.equalsIgnoreCase("TRUE")) return "1";
        if (value.equalsIgnoreCase("FALSE")) return "0";
        // SQL Server stores Unicode defaults as N'...' and often wraps
        // catalog definitions in parentheses. Preserve literal case/spaces.
        if (Pattern.compile("(?is)^N?'(?:''|[^'])*'$", Pattern.CASE_INSENSITIVE).matcher(value).matches()) {
            return value;
        }
        throw new IllegalArgumentException("Default expression is not in the approved literal/function list.");
    }

    /** Removes only parentheses that wrap the complete expression. */
    private static String stripBalancedOuterParentheses(String source) {
        String value = source == null ? "" : source.trim();
        boolean changed = true;
        while (changed && value.length() >= 2 && value.charAt(0) == '(' && value.charAt(value.length() - 1) == ')') {
            changed = false;
            int depth = 0;
            boolean inString = false;
            boolean wrapsAll = true;
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (ch == '\'') {
                    if (inString && i + 1 < value.length() && value.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inString = !inString;
                    continue;
                }
                if (inString) continue;
                if (ch == '(') depth++;
                else if (ch == ')') {
                    depth--;
                    if (depth < 0) { wrapsAll = false; break; }
                    if (depth == 0 && i < value.length() - 1) { wrapsAll = false; break; }
                }
            }
            if (wrapsAll && depth == 0 && !inString) {
                value = value.substring(1, value.length() - 1).trim();
                changed = true;
            }
        }
        return value;
    }

    private static List<String> validatePrimaryKey(List<String> requested, List<NormalizedColumn> columns) {
        if (requested == null || requested.isEmpty()) return List.of();
        if (requested.size() > 16) {
            throw new IllegalArgumentException("SQL Server primary keys support at most 16 columns.");
        }
        Map<String, String> known = new LinkedHashMap<>();
        columns.forEach(col -> known.put(col.name().toLowerCase(java.util.Locale.ROOT), col.name()));
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String name : requested) {
            String canonical = known.get(name == null ? "" : name.toLowerCase(java.util.Locale.ROOT));
            if (canonical == null) throw new IllegalArgumentException("Primary-key column does not exist: " + name);
            if (!seen.add(canonical.toLowerCase(java.util.Locale.ROOT))) throw new IllegalArgumentException("Duplicate primary-key column: " + name);
            NormalizedColumn column = columns.stream().filter(c -> c.name().equals(canonical)).findFirst().orElseThrow();
            if (column.nullable()) throw new IllegalArgumentException("Primary-key column must be NOT NULL: " + name);
            result.add(canonical);
        }
        return List.copyOf(result);
    }

    private static List<String> buildAlterTable(
            String schema, String table, List<Map<String, Object>> currentRows,
            List<NormalizedColumn> desired, List<String> currentPk,
            String currentPkConstraint, List<String> desiredPk,
            List<String> currentConstraints, List<String> desiredConstraints
    ) {
        List<String> ddl = new ArrayList<>();
        Map<String, Map<String, Object>> current = new LinkedHashMap<>();
        for (Map<String, Object> row : currentRows) current.put(string(column(row, "ColumnName")).toLowerCase(java.util.Locale.ROOT), row);
        Map<String, NormalizedColumn> next = new LinkedHashMap<>();
        desired.forEach(col -> next.put(col.name().toLowerCase(java.util.Locale.ROOT), col));
        String target = qualified(schema, table);
        boolean pkChanged = !currentPk.stream().map(v -> v.toLowerCase(java.util.Locale.ROOT)).toList()
                .equals(desiredPk.stream().map(v -> v.toLowerCase(java.util.Locale.ROOT)).toList());
        if (pkChanged && currentPkConstraint != null && !currentPkConstraint.isBlank()) {
            ddl.add("ALTER TABLE " + target + " DROP CONSTRAINT " + quoteIdentifier(currentPkConstraint));
        }
        for (Map.Entry<String, Map<String, Object>> entry : current.entrySet()) {
            if (!next.containsKey(entry.getKey())) {
                Map<String, Object> row = entry.getValue();
                String defaultName = string(column(row, "DefaultConstraintName"));
                if (defaultName != null && !defaultName.isBlank()) {
                    ddl.add("ALTER TABLE " + target + " DROP CONSTRAINT " + quoteIdentifier(defaultName));
                }
                if (truth(column(row, "IsIdentity")) || truth(column(row, "IsComputed"))) {
                    // Dropping is allowed; SQL Server will reject it if another constraint/index depends on it.
                }
                ddl.add("ALTER TABLE " + target + " DROP COLUMN " + quoteIdentifier(string(column(row, "ColumnName"))));
            }
        }
        for (NormalizedColumn desiredCol : desired) {
            Map<String, Object> old = current.get(desiredCol.name().toLowerCase(java.util.Locale.ROOT));
            if (old == null) {
                ddl.add("ALTER TABLE " + target + " ADD " + columnDefinition(desiredCol));
                continue;
            }
            boolean oldIdentity = truth(column(old, "IsIdentity"));
            boolean oldComputed = truth(column(old, "IsComputed"));
            if (oldComputed) throw new IllegalArgumentException("Computed columns are read-only in the visual designer: " + desiredCol.name());
            if (oldIdentity != desiredCol.identity()) {
                throw new IllegalArgumentException("IDENTITY cannot be added or removed with ALTER COLUMN. Recreate the column in a separate migration.");
            }
            String oldType = liveColumnType(old);
            String oldNull = truth(column(old, "IsNullable")) ? " NULL" : " NOT NULL";
            String newNull = desiredCol.nullable() ? " NULL" : " NOT NULL";
            if (!oldType.equalsIgnoreCase(desiredCol.type()) || !oldNull.equals(newNull)) {
                if (oldIdentity) throw new IllegalArgumentException("IDENTITY columns cannot be altered by the visual designer.");
                ddl.add("ALTER TABLE " + target + " ALTER COLUMN " + quoteIdentifier(desiredCol.name())
                        + " " + desiredCol.type() + newNull);
            }
            String oldDefaultName = string(column(old, "DefaultConstraintName"));
            String oldDefault = string(column(old, "DefaultExpression"));
            boolean defaultChanged = !normalizeDefault(oldDefault).equals(normalizeDefault(desiredCol.defaultExpression()));
            if (defaultChanged && oldDefaultName != null && !oldDefaultName.isBlank()) {
                ddl.add("ALTER TABLE " + target + " DROP CONSTRAINT " + quoteIdentifier(oldDefaultName));
            }
            if (defaultChanged && desiredCol.defaultExpression() != null) {
                ddl.add("ALTER TABLE " + target + " ADD CONSTRAINT "
                        + quoteIdentifier(defaultConstraintName(table, desiredCol.name()))
                        + " DEFAULT " + desiredCol.defaultExpression() + " FOR " + quoteIdentifier(desiredCol.name()));
            }
        }
        if (pkChanged && !desiredPk.isEmpty()) {
            String name = primaryKeyConstraintName(table);
            ddl.add("ALTER TABLE " + target + " ADD CONSTRAINT " + quoteIdentifier(name)
                    + " PRIMARY KEY (" + desiredPk.stream().map(DatabaseStageDesigner::quoteIdentifier)
                    .reduce((a,b)->a+", "+b).orElseThrow() + ")");
        }
        Map<String,String> oldConstraintMap = new LinkedHashMap<>();
        for (String constraint : currentConstraints) oldConstraintMap.put(constraintName(constraint).toLowerCase(java.util.Locale.ROOT), constraint);
        Map<String,String> newConstraintMap = new LinkedHashMap<>();
        for (String constraint : desiredConstraints) newConstraintMap.put(constraintName(constraint).toLowerCase(java.util.Locale.ROOT), constraint);
        for (Map.Entry<String,String> existing : oldConstraintMap.entrySet()) {
            String replacement = newConstraintMap.get(existing.getKey());
            if (replacement == null || !replacement.equalsIgnoreCase(existing.getValue())) {
                ddl.add("ALTER TABLE " + target + " DROP CONSTRAINT " + quoteIdentifier(constraintName(existing.getValue())));
            }
        }
        for (Map.Entry<String,String> desiredConstraint : newConstraintMap.entrySet()) {
            String previousConstraint = oldConstraintMap.get(desiredConstraint.getKey());
            if (previousConstraint == null || !previousConstraint.equalsIgnoreCase(desiredConstraint.getValue())) {
                ddl.add("ALTER TABLE " + target + " ADD " + desiredConstraint.getValue());
            }
        }
        if (ddl.isEmpty()) throw new IllegalArgumentException("The table design is unchanged. No new database version was created.");
        return List.copyOf(ddl);
    }

    private static String buildCreateTable(String schema, String table,
                                           List<NormalizedColumn> columns, List<String> primaryKey,
                                           List<String> constraints) {
        List<String> definitions = new ArrayList<>();
        columns.forEach(col -> definitions.add(columnDefinition(col)));
        if (!primaryKey.isEmpty()) {
            definitions.add("CONSTRAINT " + quoteIdentifier(primaryKeyConstraintName(table))
                    + " PRIMARY KEY (" + primaryKey.stream().map(DatabaseStageDesigner::quoteIdentifier)
                    .reduce((a,b)->a+", "+b).orElseThrow() + ")");
        }
        definitions.addAll(constraints);
        return "CREATE TABLE " + qualified(schema, table) + " (\n    "
                + String.join(",\n    ", definitions) + "\n);";
    }

    private static String columnDefinition(NormalizedColumn col) {
        StringBuilder sql = new StringBuilder(quoteIdentifier(col.name())).append(' ').append(col.type());
        if (col.identity()) sql.append(" IDENTITY(1,1)");
        sql.append(col.nullable() ? " NULL" : " NOT NULL");
        if (col.defaultExpression() != null) sql.append(" DEFAULT ").append(col.defaultExpression());
        return sql.toString();
    }

    private static String liveColumnType(Map<String, Object> row) {
        String base = string(column(row, "DataType"));
        int bytes = (int) number(column(row, "MaxLengthBytes"));
        int precision = (int) number(column(row, "NumericPrecision"));
        int scale = (int) number(column(row, "NumericScale"));
        if (Set.of("nvarchar", "nchar").contains(base.toLowerCase())) {
            return base.toUpperCase() + "(" + (bytes < 0 ? "MAX" : bytes / 2) + ")";
        }
        if (Set.of("varchar", "char", "varbinary", "binary").contains(base.toLowerCase())) {
            return base.toUpperCase() + "(" + (bytes < 0 ? "MAX" : bytes) + ")";
        }
        if (Set.of("decimal", "numeric").contains(base.toLowerCase())) return base.toUpperCase() + "(" + precision + "," + scale + ")";
        if (Set.of("datetime2", "datetimeoffset", "time").contains(base.toLowerCase())) return base.toUpperCase() + "(" + scale + ")";
        return base.toUpperCase();
    }

    private static String normalizeDefault(String value) {
        if (value == null || value.isBlank()) return "";
        String unwrapped = stripBalancedOuterParentheses(value.trim());
        StringBuilder normalized = new StringBuilder(unwrapped.length());
        boolean inString = false;
        boolean pendingSpace = false;
        for (int i = 0; i < unwrapped.length(); i++) {
            char ch = unwrapped.charAt(i);
            if (ch == '\'') {
                if (pendingSpace && !inString && normalized.length() > 0) {
                    normalized.append(' ');
                    pendingSpace = false;
                }
                normalized.append(ch);
                if (inString && i + 1 < unwrapped.length() && unwrapped.charAt(i + 1) == '\'') {
                    normalized.append(unwrapped.charAt(++i));
                } else {
                    inString = !inString;
                }
                continue;
            }
            if (!inString && Character.isWhitespace(ch)) {
                pendingSpace = true;
                continue;
            }
            if (pendingSpace && !inString && normalized.length() > 0
                    && normalized.charAt(normalized.length() - 1) != '(') {
                normalized.append(' ');
            }
            pendingSpace = false;
            normalized.append(inString ? ch : Character.toUpperCase(ch));
        }
        return normalized.toString().trim();
    }

    private static String defaultConstraintName(String table, String column) {
        return shortConstraintName("DF", table, column);
    }

    private static String primaryKeyConstraintName(String table) {
        return shortConstraintName("PK", table, "PRIMARY");
    }

    private static String shortConstraintName(String prefix, String table, String column) {
        String seed = table + "\u0000" + column;
        String suffix = sha256(seed).substring(0, 8).toUpperCase();
        String base = (prefix + "_" + table + "_" + column).replaceAll("[^A-Za-z0-9_]", "_");
        if (base.length() > 100) base = base.substring(0, 100);
        return base + "_" + suffix;
    }

    private Map<String, byte[]> versionFiles(String definition, Map<String, Object> metadata) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("definition.sql", definition.getBytes(StandardCharsets.UTF_8));
        try {
            files.put("object.json", JSON.writeValueAsBytes(metadata));
            return files;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not serialize database object metadata.", exception);
        }
    }

    private static Map<String, Object> tableMetadata(String schema, String table,
                                                     List<NormalizedColumn> columns,
                                                     List<String> primaryKey,
                                                     List<String> constraints,
                                                     boolean deleted) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("schema", schema);
        result.put("objectName", table);
        result.put("objectType", "TABLE");
        result.put("deleted", deleted);
        result.put("primaryKey", primaryKey);
        result.put("constraints", constraints);
        List<Map<String, Object>> entries = new ArrayList<>();
        for (NormalizedColumn column : columns) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", column.name());
            row.put("type", column.type());
            row.put("nullable", column.nullable());
            row.put("identity", column.identity());
            row.put("defaultExpression", column.defaultExpression());
            entries.add(row);
        }
        result.put("columns", entries);
        return result;
    }

    private static String artifactKey(String schema, String name) {
        // DB identifiers can be 128 characters and can contain spaces. Keep
        // the physical artifact identity bounded and collision-resistant;
        // user-facing UI always uses the real schema/object name.
        String readable = (schema + "_" + name).replaceAll("[^A-Za-z0-9_-]", "_");
        String suffix = sha256(schema + "\u0000" + name).substring(0, 12);
        if (readable.length() > 48) readable = readable.substring(0, 48);
        return "db_" + readable + "_" + suffix;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder();
            for (byte b : digest) output.append(String.format("%02x", b));
            return output.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private Access authorizeStageWrite(HTTP.Request request, boolean requireExecute) {
        Access access = authorize(request);
        if (access.error() != null) return access;
        if (access.environment() != Database.Environment.STAGE) {
            return Access.failure(HTTP.Response.json(403, Map.of("success", false,
                    "error", "production_is_read_only", "message", "Database authoring is available in Stage only.")));
        }
        if (!authorization.hasPermission(access.session(), access.projectCode(), "db:write")) {
            return Access.failure(forbidden("db:write"));
        }
        if (requireExecute && !authorization.hasPermission(access.session(), access.projectCode(), "db:execute")) {
            return Access.failure(forbidden("db:execute"));
        }
        return access;
    }

    private Access authorize(HTTP.Request request) {
        if (!running.get()) return Access.failure(HTTP.Response.json(503, Map.of("success", false, "error", "database_stage_designer_unavailable")));
        Session session = authentication.currentSession(request);
        if (session == null) return Access.failure(HTTP.Response.json(401, Map.of("success", false, "error", "authentication_required")));
        if (session.mustChangePassword()) return Access.failure(HTTP.Response.json(403, Map.of("success", false, "error", "password_change_required")));
        String projectCode = request.pathParam("projectCode");
        if (projectCode == null || !projectCode.trim().matches("[A-Za-z][A-Za-z0-9_]{2,30}"))
            return Access.failure(badRequest("invalid_project_code", "Invalid project code."));
        projectCode = projectCode.trim().toUpperCase();
        if (!authorization.hasPermission(session, projectCode, "db:read")) return Access.failure(forbidden("db:read"));
        if (!database.isProjectRegistered(projectCode)) return Access.failure(HTTP.Response.json(503, Map.of("success", false, "error", "project_database_not_registered")));
        Database.Environment environment;
        try {
            environment = Database.Environment.valueOf(String.valueOf(request.pathParam("environment")).trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            return Access.failure(badRequest("invalid_environment", "Environment must be STAGE or PRODUCTION."));
        }
        return Access.success(projectCode, environment, session);
    }

    private void audit(Access access, HTTP.Request request, String action, String resource, String outcome, Map<String, Object> details) {
        auditLog.record(outcome.equals("SUCCEEDED") ? Severity.INFO : Severity.WARNING,
                "DATABASE", action, access.session().userId(), actorName(access.session()),
                access.projectCode(), "DATABASE_OBJECT", resource, outcome,
                clientIp(request), null, details);
    }

    private static String actorName(Session session) {
        return session.displayName() == null || session.displayName().isBlank()
                ? session.username() : session.displayName();
    }

    private static HTTP.Response versionResponse(ArtifactVersion version, String message) {
        return HTTP.Response.json(200, versionResponseMap(version, message));
    }

    private static Map<String, Object> versionResponseMap(ArtifactVersion version, String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("version", version.version());
        result.put("parentVersion", version.parentVersion());
        result.put("active", version.active());
        result.put("createdAt", version.createdAt());
        result.put("authorName", version.authorName());
        result.put("message", version.message());
        result.put("purpose", version.purpose());
        result.put("files", version.files());
        result.put("messageText", message);
        return result;
    }

    private static String validateCommitText(String message, String purpose) {
        if (message == null || message.isBlank() || message.length() > 500) throw new IllegalArgumentException("A commit message is required (maximum 500 characters).");
        if (purpose == null || purpose.isBlank() || purpose.length() > 2000) throw new IllegalArgumentException("An explanation of the database object's purpose is mandatory (maximum 2000 characters).");
        return purpose;
    }

    private static boolean validIdentifier(String value) {
        return value != null && !value.isBlank() && value.length() <= 128
                && IDENTIFIER_PATTERN.matcher(value).matches();
    }

    private static String quoteIdentifier(String value) { return "[" + value.replace("]", "]]" ) + "]"; }
    private static String qualified(String schema, String name) { return quoteIdentifier(schema) + "." + quoteIdentifier(name); }
    private static Object column(Map<String, Object> row, String name) {
        if (row == null) return null;
        if (row.containsKey(name)) return row.get(name);
        for (Map.Entry<String, Object> entry : row.entrySet()) if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
        return null;
    }
    private static long number(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value != null) try { return Long.parseLong(value.toString()); } catch (NumberFormatException ignored) { }
        return 0L;
    }
    private static String string(Object value) { return value == null ? null : value.toString(); }
    private static boolean truth(Object value) {
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        return value != null && (value.toString().equalsIgnoreCase("true") || value.toString().equals("1"));
    }
    private static String clientIp(HTTP.Request request) {
        if (request.remoteAddress() == null) return null;
        InetAddress address = request.remoteAddress().getAddress();
        return address == null ? null : address.getHostAddress();
    }
    private static String safeError(Throwable throwable) {
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) return "The database operation failed.";
        String safe = message.replaceAll("(?i)(password|pwd)=([^;\\s]+)", "$1=[redacted]");
        return safe.length() <= 1400 ? safe : safe.substring(0, 1400);
    }
    private static HTTP.Response forbidden(String permission) {
        return HTTP.Response.json(403, Map.of("success", false, "error", "permission_denied", "requiredPermission", permission));
    }
    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of("success", false, "error", code, "message", message));
    }
    private static HTTP.Response notFound(String code, String message) {
        return HTTP.Response.json(404, Map.of("success", false, "error", code, "message", message));
    }
    private static HTTP.Response conflict(String code, String message) {
        return HTTP.Response.json(409, Map.of("success", false, "error", code, "message", message));
    }
    private static HTTP.Response serverError(String code, String message) {
        return HTTP.Response.json(503, Map.of("success", false, "error", code, "message", message));
    }
    private static void register(HTTP http, List<RouteRegistration> added, String method, String path, HTTP.Handler handler) {
        http.route(method, path, handler);
        added.add(new RouteRegistration(method, path));
    }
    private static void removeRoutes(HTTP http, List<RouteRegistration> routes) {
        for (int i = routes.size() - 1; i >= 0; i--) http.removeRoute(routes.get(i).method(), routes.get(i).path());
    }

    public record ValidateInput(String sql) { }
    public record ScriptInput(String sql, String message, String purpose) { }
    public record SchemaInput(String schema, String message, String purpose) { }
    public record ColumnInput(String name, String type, Integer length, Integer precision, Integer scale,
                              Boolean nullable, Boolean identity, String defaultExpression) { }
    public record TableDesignInput(String schema, String table, List<ColumnInput> columns, List<String> primaryKey,
                                   String message, String purpose, List<String> constraints) { }
    public record DeleteInput(String confirmName, String message, String purpose) { }
    public record RowMutationInput(Map<String, Object> key, Map<String, Object> values) { }
    private record NormalizedColumn(String name, String type, boolean nullable, boolean identity, String defaultExpression) { }
    private record ScriptTarget(ArtifactKind kind, String schema, String name, String operation,
                                boolean deleted, String sourceSql) { }
    private record VersionPlan(ArtifactKind kind, String artifactName, String schema, String objectName,
                               String operation, boolean deleted, String sourceSql, boolean genericScript) { }
    private record PublishedVersion(ArtifactKind kind, String artifactName,
                                    Optional<String> previous, String publishedVersion) { }
    private record HistoryCandidate(ArtifactKind kind, String artifactName, ArtifactVersion version) { }
    private record ScriptCommitResult(List<ArtifactVersion> versions, List<VersionPlan> plans,
                                      List<Database.ScriptResultSet> resultSets,
                                      List<Integer> updateCounts) {
        private ScriptCommitResult {
            versions = List.copyOf(versions == null ? List.of() : versions);
            plans = List.copyOf(plans == null ? List.of() : plans);
            resultSets = List.copyOf(resultSets == null ? List.of() : resultSets);
            updateCounts = List.copyOf(updateCounts == null ? List.of() : updateCounts);
        }
    }
    private record ColumnInfo(String name, String type, long maxLengthBytes, long precision, long scale,
                               boolean nullable, boolean identity, boolean computed) { }
    private record TableMetadata(List<ColumnInfo> columns, List<String> primaryKey) { }
    private static final class ForeignKeyDefinition {
        private final String referencedSchema;
        private final String referencedTable;
        private final String deleteAction;
        private final String updateAction;
        private final List<String> parentColumns = new ArrayList<>();
        private final List<String> referencedColumns = new ArrayList<>();
        private ForeignKeyDefinition(String referencedSchema, String referencedTable, String deleteAction, String updateAction) {
            this.referencedSchema = referencedSchema;
            this.referencedTable = referencedTable;
            this.deleteAction = deleteAction;
            this.updateAction = updateAction;
        }
        String referencedSchema() { return referencedSchema; }
        String referencedTable() { return referencedTable; }
        String deleteAction() { return deleteAction; }
        String updateAction() { return updateAction; }
        List<String> parentColumns() { return parentColumns; }
        List<String> referencedColumns() { return referencedColumns; }
    }
    private record Access(String projectCode, Database.Environment environment, Session session, HTTP.Response error) {
        static Access success(String projectCode, Database.Environment environment, Session session) { return new Access(projectCode, environment, session, null); }
        static Access failure(HTTP.Response error) { return new Access(null, null, null, error); }
    }
    private record RouteRegistration(String method, String path) { }
}
