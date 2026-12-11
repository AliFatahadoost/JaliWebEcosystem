package io.jali.webservices;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jali.artifacts.ArtifactStore;
import io.jali.artifacts.ArtifactStore.ArtifactDependency;
import io.jali.artifacts.ArtifactStore.ArtifactKind;
import io.jali.artifacts.ArtifactStore.ArtifactVersion;
import io.jali.artifacts.DependencyGraph;
import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.config.PublishedServiceCors;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;
import io.jali.utils.JaliContext;
import io.jali.utils.JaliModule;
import io.jali.utils.JaliUtils;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Stage-only Web Services subsystem.
 *
 * <p>Easy Web Services expose a stored procedure through declarative
 * service.json metadata. Java Modules expose a user class through module.json
 * metadata and the request-scoped JaliModule contract. Both are stored in the
 * existing immutable ArtifactStore and participate in its dependency graph.</p>
 *
 * <p>Runtime service routes are intentionally limited to one path segment in
 * this first implementation: /stage/{projectCode}/api/{servicePath}. The
 * project, method and path are resolved against the ACTIVE Stage artifact on
 * every call, so committing or activating a version does not require route
 * re-registration or a server restart.</p>
 */
public final class WebServices implements Core.Subsystem, AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(WebServices.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> OBJECT_MAP = new TypeReference<>() { };

    private static final String PROCEDURES_ROUTE =
            "/api/projects/{projectCode}/webservices/procedures";
    private static final String COMPATIBILITY_ROUTE =
            "/api/projects/{projectCode}/webservices/compatibility";
    private static final String TEST_ROUTE =
            "/api/projects/{projectCode}/webservices/{kind}/{artifactName}/test";
    private static final String JAVA_TRUST_ROUTE = "/api/admin/projects/{projectCode}/java-trust";
    private static final String RUNTIME_ROUTE =
            "/stage/{projectCode}/api/{servicePath}";

    private static final String PROCEDURE_SQL = """
            SELECT
                s.name AS ProcedureSchema,
                p.name AS ProcedureName,
                p.modify_date AS ModifiedAt,
                prm.parameter_id AS ParameterOrdinal,
                prm.name AS ParameterName,
                TYPE_NAME(prm.user_type_id) AS DataType,
                prm.max_length AS MaxLengthBytes,
                prm.precision AS NumericPrecision,
                prm.scale AS NumericScale,
                prm.is_output AS IsOutput,
                prm.has_default_value AS HasDefaultValue,
                prm.default_value AS DefaultValue
            FROM sys.procedures p
            INNER JOIN sys.schemas s ON s.schema_id = p.schema_id
            LEFT JOIN sys.parameters prm
                ON prm.object_id = p.object_id
               AND prm.parameter_id > 0
            WHERE p.is_ms_shipped = 0
              AND s.name NOT IN (N'sys', N'INFORMATION_SCHEMA', N'guest')
            ORDER BY s.name, p.name, prm.parameter_id
            """;

    private static final String SINGLE_PROCEDURE_SQL = """
            SELECT
                s.name AS ProcedureSchema,
                p.name AS ProcedureName,
                p.modify_date AS ModifiedAt,
                prm.parameter_id AS ParameterOrdinal,
                prm.name AS ParameterName,
                TYPE_NAME(prm.user_type_id) AS DataType,
                prm.max_length AS MaxLengthBytes,
                prm.precision AS NumericPrecision,
                prm.scale AS NumericScale,
                prm.is_output AS IsOutput,
                prm.has_default_value AS HasDefaultValue,
                prm.default_value AS DefaultValue
            FROM sys.procedures p
            INNER JOIN sys.schemas s ON s.schema_id = p.schema_id
            LEFT JOIN sys.parameters prm
                ON prm.object_id = p.object_id
               AND prm.parameter_id > 0
            WHERE p.is_ms_shipped = 0
              AND s.name NOT IN (N'sys', N'INFORMATION_SCHEMA', N'guest')
              AND s.name = ? AND p.name = ?
            ORDER BY prm.parameter_id
            """;

    private static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> PROJECT_TOKEN_COOKIES = Set.of("REQUEST_TOKEN", "request_token", "token");
    private static final List<String> DEFAULT_HOOKS = List.of(
            "authenticate",
            "authorizationAccessPage",
            "authorizationAccessWebService"
    );
    private static final Pattern JAVA_CLASS_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final Pattern JAVA_PACKAGE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*");
    private static final Pattern SHARED_IMPORT = Pattern.compile("(?s)JALI:IMPORT\\s*(\\{.*?\\})");
    private static final Pattern PARAMETER_NAME = Pattern.compile("@[A-Za-z_][A-Za-z0-9_@$#]*");
    private static final Pattern INPUT_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final Pattern ROUTE_PATH = Pattern.compile("/api/[A-Za-z][A-Za-z0-9._~-]{0,79}");
    private static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PROCEDURE_ROWS = 10000;

    private final Database database;
    private final Projects projects;
    private final ArtifactStore artifactStore;
    private final DependencyGraph dependencyGraph;
    private final Authentication authentication;
    private final Authorization authorization;
    private final AuditLog audit;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Map<String, CompiledModule> compiledModules = new ConcurrentHashMap<>();
    /** Projects whose default request hooks have already been checked/upgraded in this JVM. */
    private final Set<String> defaultHookChecks = ConcurrentHashMap.newKeySet();

    private volatile HTTP http;
    private volatile Core core;
    private volatile List<RouteRegistration> registeredRoutes = List.of();
    private volatile Path compileRoot;

    public WebServices(
            Database database,
            Projects projects,
            ArtifactStore artifactStore,
            DependencyGraph dependencyGraph,
            Authentication authentication,
            Authorization authorization,
            AuditLog audit
    ) {
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.artifactStore = Objects.requireNonNull(artifactStore, "ArtifactStore is required.");
        this.dependencyGraph = Objects.requireNonNull(dependencyGraph, "DependencyGraph is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
        this.audit = Objects.requireNonNull(audit, "AuditLog is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) return;

        if (!database.isRunning() || !projects.isRunning() || !artifactStore.isRunning()
                || !authentication.isRunning() || !authorization.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "Database, Projects, ArtifactStore, Authentication and Authorization "
                            + "must be running before WebServices."
            );
        }

        this.core = core;
        this.http = core.http();
        this.compileRoot = core.homeDirectory().resolve("tmp").resolve("webservices")
                .toAbsolutePath().normalize();

        List<RouteRegistration> added = new ArrayList<>();
        try {
            Files.createDirectories(compileRoot);
            if (Files.isSymbolicLink(compileRoot) || !Files.isDirectory(compileRoot)) {
                throw new IOException("The Web Services compilation directory is unsafe.");
            }

            register(http, added, "GET", PROCEDURES_ROUTE, this::handleListProcedures);
            register(http, added, "GET", COMPATIBILITY_ROUTE, this::handleCompatibility);
            register(http, added, "POST", TEST_ROUTE, this::handleTest);
            register(http, added, "GET", JAVA_TRUST_ROUTE, this::handleJavaTrust);
            register(http, added, "PUT", JAVA_TRUST_ROUTE, this::handleJavaTrust);
            for (String method : METHODS) {
                register(http, added, method, RUNTIME_ROUTE, this::handleRuntime);
            }

            // Default hooks are provisioned lazily on the first Stage page or
            // Web Service request for each project. Project listing requires
            // an authenticated panel session and does not belong in startup.

            registeredRoutes = List.copyOf(added);
            LOGGER.info("Stage Web Services and Java-module runtime initialized.");
        } catch (Exception exception) {
            removeRoutes(http, added);
            closeCompiledModules();
            this.http = null;
            this.core = null;
            running.set(false);
            throw new IllegalStateException("Could not initialize Web Services.", exception);
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        HTTP shared = http;
        http = null;
        if (shared != null) removeRoutes(shared, registeredRoutes);
        registeredRoutes = List.of();
        closeCompiledModules();
        core = null;
    }

    @Override
    public void close() {
        stop();
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean isJavaVersionTrusted(String projectCode, String name, String version,
                                        Database.Environment environment) {
        return isJavaVersionTrusted(projectCode, name, version, environment,
                artifactStore.readFiles(projectCode, ArtifactKind.JAVA_MODULE, name, version));
    }

    public boolean isJavaVersionTrusted(String projectCode, String name, String version,
                                        Database.Environment environment, Map<String, byte[]> files) {
        List<JavaPackageSource> packages = resolveJavaPackageSources(projectCode, parseDefinitionFile(files, "module.json"));
        return isJavaTrusted(javaTrustKey(projectCode, name, version, environment),
                javaExecutionDigest(files, packages), packages.isEmpty() && isBuiltInJavaHook(name, files));
    }

    private synchronized HTTP.Response handleJavaTrust(HTTP.Request request) {
        HTTP.Listener listener = core.panelListener();
        if (listener == null || request.localAddress() == null
                || request.localAddress().getPort() != listener.address().getPort()
                || request.remoteAddress() == null || request.remoteAddress().getAddress() == null
                || !request.remoteAddress().getAddress().isLoopbackAddress()) {
            return exceptionResponse(new ServiceException(403, "management_listener_required",
                    "Use the local Workbench listener to review Java execution."));
        }
        Session session = authentication.currentSession(request);
        if (session == null) {
            return exceptionResponse(new ServiceException(401, "authentication_required", "Sign in to continue."));
        }
        if (!session.administrator() || session.mustChangePassword()) {
            return exceptionResponse(new ServiceException(403, "local_owner_required",
                    "Only the local owner may review Java execution."));
        }

        try {
            ProjectInfo project = requireProject(request.pathParam("projectCode"));
            if (!request.queryParameters().keySet().equals(Set.of("name", "version", "environment"))
                    || request.queryParameters().values().stream().anyMatch(values -> values.size() != 1)) {
                throw new IllegalArgumentException("Choose a Java artifact, version, and environment.");
            }
            String name = request.queryParam("name");
            String version = request.queryParam("version");
            if (!JAVA_CLASS_NAME.matcher(name).matches() || !isProductionVersion(version)) {
                throw new IllegalArgumentException("Choose an exact Java Module version.");
            }
            Database.Environment environment = Database.Environment.valueOf(request.queryParam("environment"));
            if (artifactStore.getVersion(project.code(), ArtifactKind.JAVA_MODULE, name, version).isEmpty()) {
                throw new ServiceException(404, "java_module_version_not_found", "The committed Java version does not exist.");
            }
            Map<String, byte[]> files = artifactStore.readFiles(project.code(), ArtifactKind.JAVA_MODULE, name, version);
            List<JavaPackageSource> packages = resolveJavaPackageSources(
                    project.code(), parseDefinitionFile(files, "module.json"));
            String digest = javaExecutionDigest(files, packages);
            String key = javaTrustKey(project.code(), name, version, environment);
            boolean builtIn = packages.isEmpty() && isBuiltInJavaHook(name, files);
            boolean approved = isJavaTrusted(key, digest, builtIn);
            if ("PUT".equals(request.method())) {
                if (!request.hasJsonContentType()) {
                    throw new ServiceException(415, "json_content_type_required", "Send the approval as application/json.");
                }
                JavaTrustChange change = request.json(JavaTrustChange.class);
                if (change == null || change.approved() == null || change.digest() == null
                        || !change.digest().matches("[0-9a-f]{64}")) {
                    throw new IllegalArgumentException("Confirm the reviewed Java version digest and approval state.");
                }
                if (!digest.equals(change.digest())) {
                    throw new ServiceException(409, "java_review_changed", "The Java source changed. Review the current files again.");
                }
                if (builtIn) {
                    throw new ServiceException(409, "built_in_java_hook", "The exact engine-provided hook is built in.");
                }
                String savedDigest = core.configuration().getSecurityProperty(key, "");
                if (change.approved() && !approved) {
                    compileSources(name, files, packages, false);
                    core.configuration().setSecurityProperty(key, digest);
                    approved = true;
                } else if (!change.approved() && !savedDigest.isEmpty()) {
                    core.configuration().removeSecurityProperty(key);
                    approved = false;
                }
                if (!savedDigest.equals(approved ? digest : "")) {
                    audit.record(AuditLog.Severity.INFO, "SECURITY", "JAVA_MODULE_TRUST_CHANGED",
                            session.userId(), session.displayName(), project.code(), "ARTIFACT",
                            "ws.java/" + name + "/" + version + "/" + environment.name(), "SUCCESS",
                            null, AuditLog.correlationId(request), Map.of("approved", approved));
                }
            }
            return HTTP.Response.json(Map.of(
                    "success", true, "name", name, "version", version, "environment", environment.name(),
                    "digest", digest, "approved", approved, "builtIn", builtIn,
                    "dependencies", packages.stream().map(item -> Map.of(
                            "name", item.artifactName(), "version", item.version())).toList()
            )).withHeader("Cache-Control", "no-store");
        } catch (ServiceException exception) {
            return exceptionResponse(exception).withHeader("Cache-Control", "no-store");
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_java_review", "Send a valid Java execution review.");
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_java_review", safeMessage(exception));
        } catch (IOException | RuntimeException exception) {
            LOGGER.warning("Jali could not access Java execution approvals.");
            return exceptionResponse(new ServiceException(503, "java_review_unavailable",
                    "Java execution approvals are temporarily unavailable."));
        }
    }

    private boolean isJavaTrusted(String key, String digest, boolean builtIn) {
        return builtIn || digest.equals(core.configuration().getSecurityProperty(key, ""));
    }

    private static String javaTrustKey(String projectCode, String name, String version, Database.Environment environment) {
        MessageDigest digest = sha256();
        for (String part : List.of(projectCode.toUpperCase(Locale.ROOT), name, version, environment.name())) {
            digestField(digest, part.getBytes(StandardCharsets.UTF_8));
        }
        return "java.trust." + HexFormat.of().formatHex(digest.digest());
    }

    private static String javaExecutionDigest(Map<String, byte[]> files, List<JavaPackageSource> packages) {
        MessageDigest digest = sha256();
        digestFiles(digest, files);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(packages.size()).array());
        packages.stream().sorted(Comparator.comparing(JavaPackageSource::artifactName)).forEach(item -> {
            digestField(digest, item.artifactName().getBytes(StandardCharsets.UTF_8));
            digestField(digest, item.version().getBytes(StandardCharsets.UTF_8));
            digestFiles(digest, item.files());
        });
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void digestFiles(MessageDigest digest, Map<String, byte[]> files) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(files.size()).array());
        files.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            digestField(digest, entry.getKey().getBytes(StandardCharsets.UTF_8));
            digestField(digest, entry.getValue());
        });
    }

    private static void digestField(MessageDigest digest, byte[] bytes) {
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("The Java runtime does not provide SHA-256.", exception);
        }
    }

    /**
     * Validates a Web Service artifact before ArtifactStore publishes its
     * immutable version, and returns the dependency edges that must be pinned
     * into that version's metadata.
     */
    public List<ArtifactDependency> validateAndBuildDependencies(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            Map<String, byte[]> files
    ) {
        ensureRunning();
        if (kind == ArtifactKind.EASY_WEBSERVICE) {
            Map<String, Object> definition = parseDefinitionFile(files, "service.json");
            validateEasyDefinition(projectCode, artifactName, definition, true);
            Map<String, Object> procedure = objectMap(definition.get("procedure"));
            return List.of(new ArtifactDependency(
                    ArtifactKind.PROCEDURE,
                    string(procedure.get("artifactName")),
                    string(procedure.get("version"))
            ));
        }
        if (kind == ArtifactKind.JAVA_MODULE) {
            Map<String, Object> definition = parseDefinitionFile(files, "module.json");
            validateJavaDefinition(projectCode, artifactName, definition, files, true);
            List<JavaPackageSource> packages = resolveJavaPackageSources(projectCode, definition);
            validateJavaSourceFiles(artifactName, files, definition, packages);
            return packages.stream()
                    .map(item -> new ArtifactDependency(ArtifactKind.JAVA_PACKAGE, item.artifactName(), item.version()))
                    .toList();
        }
        if (kind == ArtifactKind.JAVA_PACKAGE) {
            Map<String, Object> definition = parseDefinitionFile(files, "package.json");
            validateJavaPackageFiles(projectCode, artifactName, files, definition);
            return List.of();
        }
        if (kind == ArtifactKind.JAVASCRIPT_LIBRARY || kind == ArtifactKind.CSS_LIBRARY) {
            Map<String, Object> definition = parseDefinitionFile(files, "library.json");
            validateSharedLibraryFiles(kind, artifactName, files, definition);
            return readSharedImports(projectCode, files, Set.of(
                    kind == ArtifactKind.JAVASCRIPT_LIBRARY ? "shared.js" : "shared.css"));
        }
        if (kind == ArtifactKind.PAGE || kind == ArtifactKind.COMPONENT) {
            validateUiArtifact(projectCode, kind, artifactName, files);
            List<ArtifactDependency> dependencies = new ArrayList<>(
                    readSharedImports(projectCode, files, Set.of("shared.js", "shared.css")));
            dependencies.addAll(readComponentDependencies(projectCode, kind, artifactName, files));
            return List.copyOf(dependencies);
        }
        return List.of();
    }

    /**
     * Runs the two request hooks used for a page request. A null result means
     * the request is allowed; otherwise the returned response should be sent.
     */
    public HTTP.Response authorizePageRequest(String projectCode, HTTP.Request request) {
        PageAuthorizationResult result = authorizePageForRender(
                projectCode, request, "", "/", true, true);
        if (result.allowed()) return null;
        return HTTP.Response.json(result.status(), Map.of(
                "success", false,
                "error", result.status() == 401 ? "request_authentication_rejected" : "page_access_denied"));
    }

    /**
     * Runs configured page hooks against the fully composed HTML. The page
     * hook may replace the HTML through JaliUtils.setPageHtml() and may mark
     * access codes with JaliUtils.disableElement().
     */
    public PageAuthorizationResult authorizePageForRender(
            String projectCode,
            HTTP.Request request,
            String html,
            String pageContext,
            boolean authenticationRequired,
            boolean authorizationRequired
    ) {
        ensureRunning();
        String initialHtml = html == null ? "" : html;
        try {
            RequestData data = pageAuthorizationRequestData(request, extractRequestToken(request));
            JaliContext context = newPageContext(projectCode, request.method(), request.path(),
                    data.token(), "page", Map.of("pageContext", pageContext == null ? "/" : pageContext),
                    data.body(), data.url(), data.rawBody(), pageContext, initialHtml);

            if (authenticationRequired && !runHook(projectCode, "authenticate", context)) {
                return PageAuthorizationResult.denied(401, "request_authentication_rejected");
            }
            if (authorizationRequired && !runHook(projectCode, "authorizationAccessPage", context)) {
                return PageAuthorizationResult.denied(403, "page_access_denied");
            }
            return PageAuthorizationResult.allowed(context.pageHtml(), context.disabledAccessCodes());
        } catch (ServiceException exception) {
            return PageAuthorizationResult.denied(exception.status(), exception.code());
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Page request authorization hook failed.", exception);
            return PageAuthorizationResult.denied(500, "page_authorization_hook_failed");
        }
    }

    /**
     * Runs the Production request hooks from the exact artifact versions in
     * Production's active-artifact manifest. Production never falls back to
     * a newer Stage hook or creates missing starter hooks implicitly.
     */
    public PageAuthorizationResult authorizeProductionPageForRender(
            String projectCode,
            HTTP.Request request,
            String html,
            String pageContext,
            boolean authenticationRequired,
            boolean authorizationRequired,
            Map<String, String> productionVersions
    ) {
        ensureRunning();
        String initialHtml = html == null ? "" : html;
        try {
            RequestData data = pageAuthorizationRequestData(request, extractRequestToken(request));
            JaliContext context = newPageContext(projectCode, request.method(), request.path(),
                    data.token(), "page", Map.of("pageContext", pageContext == null ? "/" : pageContext),
                    data.body(), data.url(), data.rawBody(), pageContext, initialHtml,
                    Database.Environment.PRODUCTION);

            if (authenticationRequired && !runProductionHook(
                    projectCode, "authenticate", context, productionVersions)) {
                return PageAuthorizationResult.denied(401, "request_authentication_rejected");
            }
            if (authorizationRequired && !runProductionHook(
                    projectCode, "authorizationAccessPage", context, productionVersions)) {
                return PageAuthorizationResult.denied(403, "page_access_denied");
            }
            return PageAuthorizationResult.allowed(context.pageHtml(), context.disabledAccessCodes());
        } catch (ServiceException exception) {
            return PageAuthorizationResult.denied(exception.status(), exception.code());
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Production page authorization hook failed.", exception);
            return PageAuthorizationResult.denied(500, "production_page_authorization_failed");
        }
    }

    /** Executes an Easy Web Service or Java endpoint from Production's promoted artifact set. */
    public HTTP.Response handleProductionRuntime(
            ProjectInfo project,
            HTTP.Request request,
            String projectPath,
            Map<String, String> productionVersions
    ) {
        if (!running.get()) {
            return HTTP.Response.json(503, Map.of("error", "webservices_unavailable"));
        }
        if (project == null || request == null || projectPath == null || productionVersions == null) {
            return HTTP.Response.json(400, Map.of("error", "invalid_production_request"));
        }
        Core activeCore = core;
        if (activeCore == null) return HTTP.Response.json(503, Map.of("error", "webservices_unavailable"));
        PublishedServiceCors.Policy cors = PublishedServiceCors.evaluate(activeCore.configuration(), request);
        HTTP.Response rejection = cors.rejection();
        if (rejection != null) return cors.decorate(rejection);
        String method = cors.preflight() ? cors.method() : request.method();
        if (cors.preflight() && !METHODS.contains(method)) {
            return cors.decorate(HTTP.Response.json(403, Map.of("error", "cors_method_denied")));
        }
        return cors.decorate(executeProductionRuntime(project,
                request.withoutCookie(Authentication.SESSION_COOKIE_NAME), projectPath,
                productionVersions, method, cors.preflight()));
    }

    private HTTP.Response executeProductionRuntime(
            ProjectInfo project, HTTP.Request request, String projectPath,
            Map<String, String> productionVersions, String method, boolean preflight) {
        try {
            List<ProductionServiceMatch> matches = findProductionRuntimeServices(
                    project.code(), method, projectPath, productionVersions);
            if (matches.isEmpty()) {
                return HTTP.Response.json(404, Map.of(
                        "success", false,
                        "error", "webservice_not_found",
                        "message", "No promoted Production endpoint matches this method and path."));
            }
            if (matches.size() > 1) {
                return HTTP.Response.json(409, Map.of(
                        "success", false,
                        "error", "webservice_route_collision",
                        "message", "More than one promoted Production Web Service claims this endpoint."));
            }
            ProductionServiceMatch match = matches.get(0);
            Map<String, Object> definition = match.definition();
            if (!Boolean.TRUE.equals(definition.getOrDefault("enabled", Boolean.FALSE))) {
                return HTTP.Response.json(404, Map.of("error", "webservice_disabled"));
            }
            if (preflight) return HTTP.Response.noContent();

            ExecutionResult result = executeService(
                    project.code(), match.kind(), match.name(), match.version(), match.files(),
                    request, null, null, authenticationRequired(definition), false,
                    Database.Environment.PRODUCTION, productionVersions);
            HTTP.Response response = HTTP.Response.json(
                    result.value() == null ? List.of() : result.value());
            if (!result.warnings().isEmpty()) {
                response = response.withHeader("X-Jali-WebService-Warning",
                        String.join("; ", result.warnings()));
            }
            return response.withHeader("Cache-Control", "no-store")
                    .withHeader("X-Content-Type-Options", "nosniff");
        } catch (ServiceException exception) {
            return exceptionResponse(exception);
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Production Web Service execution failed.", exception);
            return HTTP.Response.json(500, Map.of(
                    "success", false,
                    "error", "production_webservice_execution_failed",
                    "message", "The Production Web Service could not complete the request."));
        }
    }

    public record PageAuthorizationResult(
            boolean allowed,
            int status,
            String error,
            String html,
            Set<Integer> disabledAccessCodes
    ) {
        private static PageAuthorizationResult allowed(String html, Set<Integer> codes) {
            return new PageAuthorizationResult(true, 200, "", html, Set.copyOf(codes));
        }
        private static PageAuthorizationResult denied(int status, String error) {
            return new PageAuthorizationResult(false, status, error, "", Set.of());
        }
    }

    // ---------------------------------------------------------------------
    // PANEL API
    // ---------------------------------------------------------------------

    private HTTP.Response handleListProcedures(HTTP.Request request) {
        Access access = authorizePanel(request, "webservice:read", "webservice:write", "db:read");
        if (access.error() != null) return access.error();
        try {
            List<ProcedureInfo> procedures = loadProcedureCatalog(access.projectCode());
            List<Map<String, Object>> result = new ArrayList<>();
            for (ProcedureInfo procedure : procedures) result.add(procedure.toMap());
            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "environment", "STAGE",
                    "procedures", result
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to read the Stage stored-procedure catalogue.", exception);
            return HTTP.Response.json(503, Map.of(
                    "success", false,
                    "error", "procedure_catalog_unavailable",
                    "message", "The Stage procedure catalogue could not be read."
            ));
        }
    }

    private HTTP.Response handleCompatibility(HTTP.Request request) {
        Access access = authorizePanel(request, "webservice:read", "webservice:write", "vc:read");
        if (access.error() != null) return access.error();
        try {
            ensureDefaultHooks(access.projectCode());
            List<ProcedureInfo> procedures = loadProcedureCatalog(access.projectCode());
            Map<String, ProcedureInfo> byArtifactName = new HashMap<>();
            for (ProcedureInfo procedure : procedures) byArtifactName.put(procedure.artifactName(), procedure);

            List<Map<String, Object>> entries = new ArrayList<>();
            for (String name : artifactStore.listArtifacts(access.projectCode(), ArtifactKind.EASY_WEBSERVICE)) {
                Optional<ArtifactVersion> active = artifactStore.getActiveArtifact(
                        access.projectCode(), ArtifactKind.EASY_WEBSERVICE, name);
                if (active.isEmpty()) continue;
                Map<String, Object> definition = parseDefinitionFile(
                        artifactStore.readFiles(access.projectCode(), ArtifactKind.EASY_WEBSERVICE,
                                name, active.get().version()), "service.json");
                Map<String, Object> procedureRef = objectMap(definition.get("procedure"));
                String procedureArtifactName = string(procedureRef.get("artifactName"));
                ProcedureInfo current = byArtifactName.get(procedureArtifactName);
                List<String> removed = new ArrayList<>();
                List<String> added = new ArrayList<>();
                List<String> changed = new ArrayList<>();
                Map<String, Map<String, Object>> mapped = new HashMap<>();
                for (Map<String, Object> input : inputMaps(definition.get("inputs"))) {
                    mapped.put(string(input.get("parameter")).toLowerCase(Locale.ROOT), input);
                }

                if (current == null) {
                    removed.add("The selected stored procedure no longer exists in Stage.");
                } else {
                    Map<String, SqlParameter> currentParams = new LinkedHashMap<>();
                    for (SqlParameter parameter : current.parameters()) {
                        if (!parameter.output()) currentParams.put(parameter.name().toLowerCase(Locale.ROOT), parameter);
                    }
                    for (Map.Entry<String, Map<String, Object>> entry : mapped.entrySet()) {
                        SqlParameter parameter = currentParams.get(entry.getKey());
                        if (parameter == null) {
                            removed.add(string(entry.getValue().get("parameter"))
                                    + " is no longer present in the procedure.");
                        } else if (!parameter.typeLabel().equalsIgnoreCase(string(entry.getValue().get("type")))) {
                            changed.add(parameter.name() + " changed type from "
                                    + string(entry.getValue().get("type")) + " to " + parameter.typeLabel() + ".");
                        }
                    }
                    for (SqlParameter parameter : currentParams.values()) {
                        if (!mapped.containsKey(parameter.name().toLowerCase(Locale.ROOT))) {
                            added.add(parameter.name() + " was added to the procedure and needs a mapping or default value.");
                        }
                    }
                }

                String pinnedVersion = string(procedureRef.get("version"));
                String activeVersion = current == null ? null : current.activeVersion();
                if (current != null && activeVersion == null) {
                    removed.add("The procedure exists in Stage but has no committed procedure version.");
                }
                boolean versionChanged = activeVersion != null && !activeVersion.equals(pinnedVersion);
                String status = !removed.isEmpty() ? "error"
                        : (!added.isEmpty() || !changed.isEmpty() || versionChanged) ? "warning" : "clean";

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", name);
                row.put("version", active.get().version());
                row.put("procedure", procedureRef);
                row.put("pinnedProcedureVersion", pinnedVersion);
                row.put("activeProcedureVersion", activeVersion);
                row.put("procedureVersionChanged", versionChanged);
                row.put("removedParameters", removed);
                row.put("addedParameters", added);
                row.put("changedParameters", changed);
                row.put("status", status);
                entries.add(row);
            }
            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "services", entries
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to compare Web Service procedure dependencies.", exception);
            return HTTP.Response.json(503, Map.of(
                    "success", false, "error", "webservice_compatibility_unavailable"));
        }
    }

    private HTTP.Response handleTest(HTTP.Request request) {
        Access access = authorizePanel(request, "webservice:write");
        if (access.error() != null) return access.error();

        ArtifactKind kind;
        try {
            kind = ArtifactKind.fromId(request.pathParam("kind"));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_webservice_kind", "Kind must be ws.easy or ws.java.");
        }
        if (kind != ArtifactKind.EASY_WEBSERVICE && kind != ArtifactKind.JAVA_MODULE) {
            return badRequest("invalid_webservice_kind", "Only Web Service artifacts can be tested.");
        }

        TestInput input;
        try {
            input = request.json(TestInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_test_request", "A JSON test request is required.");
        }
        if (input == null || input.parameters() == null) {
            return badRequest("invalid_test_request", "The test parameters object is required.");
        }

        try {
            String name = request.pathParam("artifactName");
            ArtifactVersion version = artifactStore.getActiveArtifact(access.projectCode(), kind, name)
                    .orElseThrow(() -> new ServiceException(404, "active_service_not_found",
                            "Commit a version of this Web Service before testing it."));
            Map<String, byte[]> files = artifactStore.readFiles(
                    access.projectCode(), kind, name, version.version());
            long started = System.nanoTime();
            ExecutionResult result = executeService(
                    access.projectCode(), kind, name, version, files,
                    null, input.parameters(), input.requestToken(),
                    input.authenticationRequired() == null
                            ? authenticationRequired(parseDefinition(kind, files))
                            : input.authenticationRequired(),
                    true
            );
            long elapsed = (System.nanoTime() - started) / 1_000_000L;
            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", access.projectCode(),
                    "kind", kind.id(),
                    "name", name,
                    "version", version.version(),
                    "status", 200,
                    "elapsedMs", elapsed,
                    "result", result.value() == null ? List.of() : result.value(),
                    "warnings", result.warnings()
            ));
        } catch (ServiceException exception) {
            return exceptionResponse(exception);
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Web Service test execution failed.", exception);
            return HTTP.Response.json(500, Map.of(
                    "success", false,
                    "error", "webservice_test_failed",
                    "message", safeMessage(exception)
            ));
        }
    }

    // ---------------------------------------------------------------------
    // STAGE RUNTIME
    // ---------------------------------------------------------------------

    private HTTP.Response handleRuntime(HTTP.Request request) {
        if (!running.get()) return HTTP.Response.json(503, Map.of("error", "webservices_unavailable"));
        String projectCode = request.pathParam("projectCode");
        String servicePath = "/api/" + request.pathParam("servicePath");

        try {
            ProjectInfo project = requireProject(projectCode);
            List<ServiceMatch> matches = findRuntimeServices(project.code(), request.method(), servicePath);
            if (matches.isEmpty()) return HTTP.Response.json(404, Map.of(
                    "error", "webservice_not_found", "message", "No enabled Stage endpoint matches this method and path."));
            if (matches.size() > 1) return HTTP.Response.json(409, Map.of(
                    "error", "webservice_route_collision", "message", "More than one active Web Service claims this endpoint."));
            ServiceMatch match = matches.get(0);
            Map<String, Object> definition = match.definition();
            if (!Boolean.TRUE.equals(definition.getOrDefault("enabled", Boolean.FALSE))) {
                return HTTP.Response.json(404, Map.of("error", "webservice_disabled"));
            }

            ExecutionResult result = executeService(
                    project.code(), match.kind(), match.name(), match.version(), match.files(),
                    request.withoutCookie(Authentication.SESSION_COOKIE_NAME), null, null,
                    authenticationRequired(definition), false
            );
            HTTP.Response response = HTTP.Response.json(
                    result.value() == null ? List.of() : result.value());
            if (!result.warnings().isEmpty()) {
                response = response.withHeader("X-Jali-WebService-Warning",
                        String.join("; ", result.warnings()));
            }
            return response.withHeader("Cache-Control", "no-store")
                    .withHeader("X-Content-Type-Options", "nosniff");
        } catch (ServiceException exception) {
            return exceptionResponse(exception);
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Stage Web Service execution failed.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "webservice_execution_failed",
                    "message", "The Stage Web Service could not complete the request."
            ));
        }
    }

    private ExecutionResult executeService(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            ArtifactVersion version,
            Map<String, byte[]> files,
            HTTP.Request request,
            Map<String, Object> testParameters,
            String testToken,
            boolean authenticationIsRequired,
            boolean testMode
    ) throws Exception {
        return executeService(projectCode, kind, artifactName, version.version(), files,
                request, testParameters, testToken, authenticationIsRequired, testMode,
                Database.Environment.STAGE, Map.of());
    }

    private ExecutionResult executeService(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version,
            Map<String, byte[]> files,
            HTTP.Request request,
            Map<String, Object> testParameters,
            String testToken,
            boolean authenticationIsRequired,
            boolean testMode,
            Database.Environment environment,
            Map<String, String> productionVersions
    ) throws Exception {
        Map<String, Object> definition = parseDefinition(kind, files);
        RequestData data;
        String method;
        String path;
        if (testMode) {
            method = string(definition.get("method")).toUpperCase(Locale.ROOT);
            path = string(definition.get("path"));
            data = requestDataForTest(method, path, definition, testParameters, testToken);
        } else {
            method = request.method();
            path = request.path();
            data = requestData(request, declaredInputs(definition), extractRequestToken(request),
                    kind == ArtifactKind.JAVA_MODULE);
        }

        if (kind == ArtifactKind.JAVA_MODULE) {
            validateRequiredJavaInputs(definition, data);
            data = coerceJavaModuleInputs(definition, data);
        }

        if (!METHODS.contains(method)) {
            throw new ServiceException(400, "invalid_service_method", "The saved Web Service method is invalid.");
        }

        JaliContext context = newContext(projectCode, method, path, data.token(), "webservice",
                data.inputs(), data.body(), data.url(), data.rawBody(), environment);

        // Production hooks are loaded from promoted versions only. Stage
        // continues to use the project's current ACTIVE artifact pointers.
        boolean authenticated = environment == Database.Environment.PRODUCTION
                ? runProductionHook(projectCode, "authenticate", context, productionVersions)
                : runHook(projectCode, "authenticate", context);
        if (!authenticated) {
            throw new ServiceException(401, "request_authentication_rejected",
                    "The authenticate Java module rejected this request.");
        }
        if (authenticationIsRequired && data.token().isBlank()) {
            throw new ServiceException(401, "request_token_required",
                    "This endpoint requires a request token. Send Authorization: Bearer <token> or a REQUEST_TOKEN cookie.");
        }
        boolean authorized = environment == Database.Environment.PRODUCTION
                ? runProductionHook(projectCode, "authorizationAccessWebService", context, productionVersions)
                : runHook(projectCode, "authorizationAccessWebService", context);
        if (!authorized) {
            throw new ServiceException(403, "webservice_access_denied",
                    "The authorizationAccessWebService Java module denied this request.");
        }

        if (kind == ArtifactKind.EASY_WEBSERVICE) {
            return executeEasyProcedure(projectCode, definition, data, context, environment, productionVersions);
        }
        if (kind == ArtifactKind.JAVA_MODULE) {
            return executeJavaEndpoint(projectCode, artifactName, version, files, definition, context,
                    environment, productionVersions);
        }
        throw new ServiceException(400, "unsupported_webservice_kind", "Unsupported Web Service kind.");
    }

    private ExecutionResult executeEasyProcedure(
            String projectCode,
            Map<String, Object> definition,
            RequestData data,
            JaliContext context,
            Database.Environment environment,
            Map<String, String> productionVersions
    ) {
        Map<String, Object> procedureRef = objectMap(definition.get("procedure"));
        String schema = string(procedureRef.get("schema"));
        String name = string(procedureRef.get("name"));
        String artifactName = string(procedureRef.get("artifactName"));
        String pinnedVersion = string(procedureRef.get("version"));

        ProcedureInfo current = loadProcedure(projectCode, schema, name, environment, productionVersions);
        if (current == null) {
            throw new ServiceException(409, "procedure_removed",
                    "The stored procedure selected by this endpoint no longer exists in Stage.");
        }
        if (current.activeVersion() == null) {
            throw new ServiceException(409, "procedure_not_versioned",
                    "The selected stored procedure has no committed Stage version.");
        }

        Map<String, Map<String, Object>> mapping = new LinkedHashMap<>();
        for (Map<String, Object> input : inputMaps(definition.get("inputs"))) {
            mapping.put(string(input.get("parameter")).toLowerCase(Locale.ROOT), input);
        }

        List<String> removed = new ArrayList<>();
        List<String> added = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> entry : mapping.entrySet()) {
            boolean exists = current.parameters().stream().anyMatch(parameter ->
                    !parameter.output() && parameter.name().equalsIgnoreCase(entry.getKey()));
            if (!exists) removed.add(string(entry.getValue().get("parameter")));
        }
        for (SqlParameter parameter : current.parameters()) {
            if (parameter.output()) {
                throw new ServiceException(409, "procedure_output_parameter_unsupported",
                        "Simple Web Services currently support input parameters only. "
                                + parameter.name() + " is an output parameter.");
            }
            if (!mapping.containsKey(parameter.name().toLowerCase(Locale.ROOT))) {
                added.add(parameter.name());
            }
        }
        if (!removed.isEmpty()) {
            throw new ServiceException(409, "procedure_parameters_removed",
                    "The procedure no longer has parameters required by this Web Service: "
                            + String.join(", ", removed) + ". Review and update its input mapping.");
        }
        if (!added.isEmpty()) {
            throw new ServiceException(409, "procedure_parameters_added",
                    "The procedure has new parameters that this Web Service has not mapped: "
                            + String.join(", ", added) + ". Add a request mapping or a default value.");
        }

        List<Object> values = new ArrayList<>();
        List<String> assignments = new ArrayList<>();
        for (SqlParameter parameter : current.parameters()) {
            Map<String, Object> input = mapping.get(parameter.name().toLowerCase(Locale.ROOT));
            Object rawValue = resolveInputValue(input, data.body(), data.url());
            boolean present = isInputPresent(input, data.body(), data.url());
            if (!present && Boolean.TRUE.equals(input.get("required"))) {
                throw missingInput(input, current);
            }
            if (!present && parameter.hasDefaultValue()) {
                // Leave this named argument out so SQL Server applies its own default.
                continue;
            }
            Object converted = present
                    ? convertValue(rawValue, parameter.typeLabel(), parameter.name())
                    : null;
            assignments.add(parameter.name() + " = ?");
            values.add(converted);
        }

        String sql = "EXEC " + quoteIdentifier(schema) + "." + quoteIdentifier(name)
                + (assignments.isEmpty() ? "" : " " + String.join(", ", assignments));
        List<Map<String, Object>> rows;
        try {
            rows = database.queryProjectFirstResult(projectCode, environment,
                    MAX_PROCEDURE_ROWS, sql, values.toArray());
        } catch (RuntimeException exception) {
            throw new ServiceException(500, "procedure_execution_failed",
                    "SQL Server could not execute the selected " + environment.name() + " procedure. "
                            + "Check the procedure definition and its inputs.");
        }

        List<String> warnings = new ArrayList<>();
        if (!pinnedVersion.equals(current.activeVersion())) {
            warnings.add("The stored procedure has changed since this Web Service was committed. "
                    + "Pinned " + pinnedVersion + ", active " + current.activeVersion() + ".");
        }
        return new ExecutionResult(rows, warnings);
    }

    private ExecutionResult executeJavaEndpoint(
            String projectCode,
            String artifactName,
            String version,
            Map<String, byte[]> files,
            Map<String, Object> definition,
            JaliContext context,
            Database.Environment environment,
            Map<String, String> productionVersions
    ) throws Exception {
        CompiledModule compiled = environment == Database.Environment.PRODUCTION
                ? compiledProductionModule(projectCode, artifactName, version, files, productionVersions)
                : compiledModule(projectCode, artifactName, version, files);
        Object result = invokeCompiled(compiled, context);
        return new ExecutionResult(result, List.of());
    }

    // ---------------------------------------------------------------------
    // DEFAULT JAVA MODULES AND HOOK EXECUTION
    // ---------------------------------------------------------------------

    private synchronized void ensureDefaultHooks(String projectCode) {
        String normalizedProject = projectCode.toUpperCase(Locale.ROOT);
        for (String hook : DEFAULT_HOOKS) {
            String checkKey = normalizedProject + "/" + hook;
            if (defaultHookChecks.contains(checkKey)) continue;

            Optional<ArtifactVersion> active = artifactStore.getActiveArtifact(
                    projectCode, ArtifactKind.JAVA_MODULE, hook);
            if (active.isPresent()) {
                if ("authorizationAccessPage".equals(hook)) {
                    upgradePristinePageAuthorizationHook(projectCode, active.get());
                }
                defaultHookChecks.add(checkKey);
                continue;
            }

            if (!artifactStore.listVersions(projectCode, ArtifactKind.JAVA_MODULE, hook).isEmpty()) {
                defaultHookChecks.add(checkKey);
                continue;
            }

            artifactStore.commit(projectCode, ArtifactKind.JAVA_MODULE, hook,
                    new ArtifactStore.CommitRequest(
                            "Create default " + hook + " request hook",
                            "Default request hook for " + hook + ". Replace the permissive starter logic with project policy.",
                            null,
                            "Jali System",
                            defaultHookFiles(hook, defaultHookSource(hook)),
                            List.of()
                    ));
            defaultHookChecks.add(checkKey);
        }
    }

    private static Map<String, byte[]> defaultHookFiles(String hook, String source) {
        String metadata = "{\n"
                + "  \"name\": \"" + hook + "\",\n"
                + "  \"purpose\": \"Default project request hook. Fill in the project policy when ready.\",\n"
                + "  \"type\": \"hook\",\n"
                + "  \"hook\": \"" + hook + "\",\n"
                + "  \"query\": \"SELECT 1 AS ready\",\n"
                + "  \"inputs\": []\n"
                + "}\n";
        return Map.of("module.json", metadata.getBytes(StandardCharsets.UTF_8),
                "src/" + hook + ".java", source.getBytes(StandardCharsets.UTF_8));
    }

    public static boolean isBuiltInJavaHook(String name, Map<String, byte[]> files) {
        if (!DEFAULT_HOOKS.contains(name)) return false;
        return sameFiles(defaultHookFiles(name, defaultHookSource(name)), files)
                || sameFiles(defaultHookFiles(name, legacyDefaultHookSource(name)), files);
    }

    private static boolean sameFiles(Map<String, byte[]> expected, Map<String, byte[]> actual) {
        return expected.keySet().equals(actual.keySet()) && expected.entrySet().stream()
                .allMatch(entry -> Arrays.equals(entry.getValue(), actual.get(entry.getKey())));
    }

    /**
     * Upgrades only the untouched starter source shipped by older Jali versions.
     * If a developer has edited the hook, its source is left completely alone.
     */
    private void upgradePristinePageAuthorizationHook(String projectCode, ArtifactVersion active) {
        try {
            String hook = "authorizationAccessPage";
            Map<String, byte[]> files = artifactStore.readFiles(projectCode, ArtifactKind.JAVA_MODULE, hook, active.version());
            if (!active.dependencies().isEmpty() || !sameFiles(defaultHookFiles(hook, legacyDefaultHookSource(hook)), files)) return;
            Map<String, byte[]> upgradedFiles = defaultHookFiles(hook, defaultHookSource(hook));
            artifactStore.commit(projectCode, ArtifactKind.JAVA_MODULE, "authorizationAccessPage",
                    new ArtifactStore.CommitRequest(
                            "Expose Page HTML and context in authorizationAccessPage",
                            "Default page authorization hook with injected Page HTML, Page context, access-code filtering and request-token examples.",
                            null,
                            "Jali System",
                            upgradedFiles,
                            active.dependencies()
                    ));
            LOGGER.info("Upgraded untouched authorizationAccessPage starter for project " + projectCode
                    + " to expose Page HTML and context helpers.");
        } catch (RuntimeException exception) {
            // Never make a Page request fail solely because a starter-template upgrade failed.
            LOGGER.log(Level.WARNING, "Could not upgrade the untouched authorizationAccessPage starter for project "
                    + projectCode + "; the existing hook remains active.", exception);
        }
    }

    /** Exact pre-UI-Builder starter source, used only to avoid overwriting user-authored code. */
    private static String legacyDefaultHookSource(String className) {
        return "package io.jali.project.modules;\n\n"
                + "import io.jali.utils.JaliContext;\n"
                + "import io.jali.utils.JaliModule;\n"
                + "import io.jali.utils.JaliUtils;\n\n"
                + "/**\n"
                + " * Default Jali request hook. Add the project's authentication or access logic here.\n"
                + " * The inherited REQUEST_TOKEN field contains the caller's request token.\n"
                + " */\n"
                + "public final class " + className + " extends JaliModule {\n\n"
                + generatedQueryBlock("SELECT 1 AS ready") + "\n\n"
                + "    public " + className + "(JaliContext context) {\n"
                + "        super(context);\n"
                + "    }\n\n"
                + "    @Override\n"
                + "    public Object execute(JaliContext context) throws Exception {\n"
                + "        // TODO: implement " + className + " policy. Default is allow until configured.\n"
                + "        return Boolean.TRUE;\n"
                + "    }\n"
                + "}\n";
    }

    private static String defaultHookSource(String className) {
        if ("authorizationAccessPage".equals(className)) {
            return "package io.jali.project.modules;\n\n"
                    + "import io.jali.utils.JaliContext;\n"
                    + "import io.jali.utils.JaliModule;\n"
                    + "import io.jali.utils.JaliUtils;\n\n"
                    + "/**\n"
                    + " * Page authorization hook. Jali injects the fully composed Page HTML and its declared context\n"
                    + " * before this method runs. REQUEST_TOKEN contains the caller's request token.\n"
                    + " */\n"
                    + "public final class authorizationAccessPage extends JaliModule {\n\n"
                    + generatedQueryBlock("SELECT 1 AS ready") + "\n\n"
                    + "    public authorizationAccessPage(JaliContext context) {\n"
                    + "        super(context);\n"
                    + "    }\n\n"
                    + "    @Override\n"
                    + "    public Object execute(JaliContext context) throws Exception {\n"
                    + "        // These are request-specific values for the Page about to be sent.\n"
                    + "        String pageContext = JaliUtils.pageContext();\n"
                    + "        String html = JaliUtils.pageHtml();\n"
                    + "        // String requestToken = REQUEST_TOKEN; // Token belongs to this request.\n\n"
                    + "        // Example: hide every element marked access-code=\"1\".\n"
                    + "        // JaliUtils.disableElement(1);\n\n"
                    + "        // Example: reject the whole Page with HTTP 403.\n"
                    + "        // if (\"/private\".equalsIgnoreCase(pageContext)) return Boolean.FALSE;\n\n"
                    + "        // Optional: edit the final HTML before access-code filtering.\n"
                    + "        // html = html.replace(\"old text\", \"new text\");\n"
                    + "        // JaliUtils.setPageHtml(html);\n\n"
                    + "        return Boolean.TRUE;\n"
                    + "    }\n"
                    + "}\n";
        }
        return legacyDefaultHookSource(className);
    }

    private boolean runHook(String projectCode, String hookName, JaliContext context) throws Exception {
        String checkKey = projectCode.toUpperCase(Locale.ROOT) + "/" + hookName;
        if (!defaultHookChecks.contains(checkKey)) {
            // The first real hook use also performs any safe, one-time starter upgrade.
            ensureDefaultHooks(projectCode);
        }
        Optional<ArtifactVersion> active = artifactStore.getActiveArtifact(
                projectCode, ArtifactKind.JAVA_MODULE, hookName);
        if (active.isEmpty()) {
            // Recreate a removed starter only when the hook has no committed history.
            defaultHookChecks.remove(checkKey);
            ensureDefaultHooks(projectCode);
        }
        ArtifactVersion version = artifactStore.getActiveArtifact(
                projectCode, ArtifactKind.JAVA_MODULE, hookName)
                .orElseThrow(() -> new ServiceException(503, "java_hook_inactive",
                        "The owner must review and activate the required Java request hook."));
        Map<String, byte[]> files = artifactStore.readFiles(
                projectCode, ArtifactKind.JAVA_MODULE, hookName, version.version());
        CompiledModule compiled = compiledModule(projectCode, hookName, version.version(), files);
        Object result = invokeCompiled(compiled, context);
        return truthy(result);
    }

    private Object invokeCompiled(CompiledModule compiled, JaliContext context) throws Exception {
        try (JaliUtils.Scope ignored = JaliUtils.bind(context)) {
            JaliModule module = compiled.constructor().newInstance(context);
            return module.execute(context);
        }
    }

    // ---------------------------------------------------------------------
    // MODULE VALIDATION AND COMPILATION
    // ---------------------------------------------------------------------

    private void validateUiArtifact(String projectCode, ArtifactKind kind, String artifactName, Map<String, byte[]> files) {
        List<String> htmlFiles = files.keySet().stream()
                .filter(path -> path.toLowerCase(Locale.ROOT).endsWith(".html")
                        || path.toLowerCase(Locale.ROOT).endsWith(".htm"))
                .toList();
        if (htmlFiles.size() != 1) {
            throw new IllegalArgumentException("A Page or Component must contain exactly one HTML entry file.");
        }
        for (String path : files.keySet()) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.equals("page.json") || lower.equals("component.json")
                    || lower.endsWith(".html") || lower.endsWith(".htm")
                    || lower.endsWith(".css") || lower.endsWith(".js") || lower.endsWith(".mjs")) {
                continue;
            }
            throw new IllegalArgumentException("Pages and Components support HTML, CSS, JavaScript and their JSON definition only. Put images and downloads in the project writable folder.");
        }

        String definitionPath = kind == ArtifactKind.PAGE ? "page.json" : "component.json";
        byte[] rawDefinition = files.get(definitionPath);
        if (rawDefinition == null) return; // Compatible with artifacts created before UI Builder metadata.
        Map<String, Object> definition;
        try {
            definition = JSON.readValue(rawDefinition, OBJECT_MAP);
        } catch (Exception exception) {
            throw new IllegalArgumentException("The " + definitionPath + " definition is not valid JSON.", exception);
        }

        if (kind == ArtifactKind.PAGE) {
            String context = string(definition.get("context"));
            if (context == null || !(context.equals("/")
                    || context.matches("/[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))) {
                throw new IllegalArgumentException("Page context must be / or one simple path such as /about.");
            }
            for (String existingName : artifactStore.listArtifacts(projectCode, ArtifactKind.PAGE)) {
                if (existingName.equalsIgnoreCase(artifactName)) continue;
                Optional<ArtifactVersion> existingVersion = artifactStore.getActiveArtifact(
                        projectCode, ArtifactKind.PAGE, existingName);
                if (existingVersion.isEmpty()) continue;
                Map<String, byte[]> existingFiles = artifactStore.readFiles(
                        projectCode, ArtifactKind.PAGE, existingName, existingVersion.get().version());
                String existingContext = "/" + existingName;
                byte[] existingDefinition = existingFiles.get("page.json");
                if (existingDefinition != null) {
                    try {
                        Map<String, Object> metadata = JSON.readValue(existingDefinition, OBJECT_MAP);
                        String configuredContext = string(metadata.get("context"));
                        if (configuredContext != null && !configuredContext.isBlank()) existingContext = configuredContext;
                    } catch (Exception exception) {
                        throw new IllegalArgumentException("An existing Page has an invalid page.json: " + existingName, exception);
                    }
                }
                if (existingContext.equalsIgnoreCase(context)) {
                    throw new IllegalArgumentException("The Page context " + context + " is already used by Page " + existingName + ".");
                }
            }
            if (definition.containsKey("requiredAuthentication")
                    && !(definition.get("requiredAuthentication") instanceof Boolean)) {
                throw new IllegalArgumentException("requiredAuthentication must be true or false.");
            }
            if (definition.containsKey("requiredAuthorization")
                    && !(definition.get("requiredAuthorization") instanceof Boolean)) {
                throw new IllegalArgumentException("requiredAuthorization must be true or false.");
            }
            String pageHtml = files.entrySet().stream()
                    .filter(entry -> entry.getKey().toLowerCase(Locale.ROOT).endsWith(".html")
                            || entry.getKey().toLowerCase(Locale.ROOT).endsWith(".htm"))
                    .map(entry -> new String(entry.getValue(), StandardCharsets.UTF_8)).findFirst().orElse("");
            Matcher accessCodeMatcher = Pattern.compile("(?is)\\baccess-code\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").matcher(pageHtml);
            while (accessCodeMatcher.find()) {
                String rawCode = accessCodeMatcher.group(1) != null ? accessCodeMatcher.group(1)
                        : accessCodeMatcher.group(2) != null ? accessCodeMatcher.group(2) : accessCodeMatcher.group(3);
                try {
                    if (Integer.parseInt(rawCode) < 0) throw new NumberFormatException();
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("Page access-code attributes must contain a non-negative integer.");
                }
            }
        } else {
            String tagName = string(definition.get("tagName"));
            if (tagName == null || !tagName.matches("[a-z][a-z0-9-]{0,63}")) {
                throw new IllegalArgumentException("Component tagName must be a lowercase custom tag such as card or user-card.");
            }
            for (String existingName : artifactStore.listArtifacts(projectCode, ArtifactKind.COMPONENT)) {
                if (existingName.equalsIgnoreCase(artifactName)) continue;
                Optional<ArtifactVersion> existingVersion = artifactStore.getActiveArtifact(
                        projectCode, ArtifactKind.COMPONENT, existingName);
                if (existingVersion.isEmpty()) continue;
                Map<String, byte[]> existingFiles = artifactStore.readFiles(
                        projectCode, ArtifactKind.COMPONENT, existingName, existingVersion.get().version());
                String existingTag = existingName.toLowerCase(Locale.ROOT);
                byte[] existingDefinition = existingFiles.get("component.json");
                if (existingDefinition != null) {
                    try {
                        Map<String, Object> metadata = JSON.readValue(existingDefinition, OBJECT_MAP);
                        String configuredTag = string(metadata.get("tagName"));
                        if (configuredTag != null && !configuredTag.isBlank()) existingTag = configuredTag;
                    } catch (Exception exception) {
                        throw new IllegalArgumentException("An existing Component has an invalid component.json: " + existingName, exception);
                    }
                }
                if (existingTag.equalsIgnoreCase(tagName)) {
                    throw new IllegalArgumentException("The custom tag <" + tagName + "> is already assigned to Component " + existingName + ".");
                }
            }
            Object attributes = definition.get("attributes");
            if (attributes != null) {
                if (!(attributes instanceof List<?> list) || list.size() > 40) {
                    throw new IllegalArgumentException("Component attributes must be a list of at most 40 names.");
                }
                Set<String> seen = new LinkedHashSet<>();
                for (Object value : list) {
                    String attr = String.valueOf(value).trim();
                    if (!attr.matches("[A-Za-z][A-Za-z0-9_-]{0,63}") || attr.equalsIgnoreCase("access-code")) {
                        throw new IllegalArgumentException("Component attribute names must be valid and cannot be access-code.");
                    }
                    if (!seen.add(attr.toLowerCase(Locale.ROOT))) {
                        throw new IllegalArgumentException("Component attribute names must be unique.");
                    }
                }
            }
            String componentHtml = files.entrySet().stream()
                    .filter(entry -> entry.getKey().toLowerCase(Locale.ROOT).endsWith(".html")
                            || entry.getKey().toLowerCase(Locale.ROOT).endsWith(".htm"))
                    .map(entry -> new String(entry.getValue(), StandardCharsets.UTF_8)).findFirst().orElse("");
            if (attributes instanceof List<?> declaredAttributes) {
                Matcher placeholderMatcher = Pattern.compile("(?i)#attribute-([A-Za-z][A-Za-z0-9_-]*)#").matcher(componentHtml);
                Set<String> declaredNames = declaredAttributes.stream().map(String::valueOf)
                        .map(value -> value.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
                while (placeholderMatcher.find()) {
                    if (!declaredNames.contains(placeholderMatcher.group(1).toLowerCase(Locale.ROOT))) {
                        throw new IllegalArgumentException("Component template uses undeclared attribute: " + placeholderMatcher.group(1));
                    }
                }
            }
            if (Pattern.compile("(?is)\\baccess-code\\s*=").matcher(componentHtml).find()) {
                throw new IllegalArgumentException("access-code is reserved and must be configured in component.json, not written in the Component HTML.");
            }
            Object accessCode = definition.get("accessCode");
            if (accessCode != null) {
                try {
                    int numericCode = accessCode instanceof Number number
                            ? new java.math.BigDecimal(number.toString()).intValueExact()
                            : Integer.parseInt(String.valueOf(accessCode));
                    if (numericCode < 0) throw new NumberFormatException();
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("Component accessCode must be a non-negative integer.");
                }
            }
        }
    }

    private List<ArtifactDependency> readComponentDependencies(
            String projectCode,
            ArtifactKind sourceKind,
            String sourceName,
            Map<String, byte[]> files
    ) {
        List<String> htmlSources = files.entrySet().stream()
                .filter(entry -> entry.getKey().toLowerCase(Locale.ROOT).endsWith(".html")
                        || entry.getKey().toLowerCase(Locale.ROOT).endsWith(".htm"))
                .map(entry -> new String(entry.getValue(), StandardCharsets.UTF_8))
                .toList();
        if (htmlSources.isEmpty()) return List.of();
        List<ArtifactDependency> dependencies = new ArrayList<>();
        for (String componentName : artifactStore.listArtifacts(projectCode, ArtifactKind.COMPONENT)) {
            if (sourceKind == ArtifactKind.COMPONENT && componentName.equalsIgnoreCase(sourceName)) continue;
            Optional<ArtifactVersion> active = artifactStore.getActiveArtifact(projectCode, ArtifactKind.COMPONENT, componentName);
            if (active.isEmpty()) continue;
            Map<String, byte[]> componentFiles = artifactStore.readFiles(
                    projectCode, ArtifactKind.COMPONENT, componentName, active.get().version());
            String tagName = componentName.toLowerCase(Locale.ROOT);
            byte[] definition = componentFiles.get("component.json");
            if (definition != null) {
                try {
                    Map<String, Object> values = JSON.readValue(definition, OBJECT_MAP);
                    String configured = string(values.get("tagName"));
                    if (configured != null && !configured.isBlank()) tagName = configured;
                } catch (Exception exception) {
                    throw new IllegalArgumentException("An existing component has an invalid component.json: " + componentName, exception);
                }
            }
            Pattern tag = Pattern.compile("(?is)<\\s*" + Pattern.quote(tagName) + "(?=[\\s/>])");
            boolean used = htmlSources.stream().anyMatch(source -> tag.matcher(source).find());
            if (used) dependencies.add(new ArtifactDependency(ArtifactKind.COMPONENT, componentName, active.get().version()));
        }
        return List.copyOf(dependencies);
    }

    private void validateJavaSourceFiles(
            String artifactName,
            Map<String, byte[]> files,
            Map<String, Object> definition,
            List<JavaPackageSource> packages
    ) {
        String sourcePath = "src/" + artifactName + ".java";
        byte[] sourceBytes = files.get(sourcePath);
        if (sourceBytes == null) {
            throw new IllegalArgumentException("Java Module must contain src/" + artifactName + ".java.");
        }
        String source = new String(sourceBytes, StandardCharsets.UTF_8);
        Set<String> allowedPackageImports = packages.stream()
                .map(JavaPackageSource::packageName)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        validateJavaSource(artifactName, source, allowedPackageImports);
        String expectedQueryBlock = generatedQueryBlock(string(definition.get("query")));
        if (!source.contains(expectedQueryBlock)) {
            throw new IllegalArgumentException(
                    "The generated Query constant was changed. Edit the Query field in the Web Services panel instead."
            );
        }
    }

    private void validateSharedLibraryFiles(
            ArtifactKind kind,
            String artifactName,
            Map<String, byte[]> files,
            Map<String, Object> definition
    ) {
        String expectedType = kind == ArtifactKind.JAVASCRIPT_LIBRARY ? "javascript" : "css";
        if (!artifactName.equals(string(definition.get("name")))) {
            throw new IllegalArgumentException("library.json name must match the library artifact name.");
        }
        if (!expectedType.equalsIgnoreCase(string(definition.get("type")))) {
            throw new IllegalArgumentException("library.json type must be '" + expectedType + "'.");
        }
        String extension = kind == ArtifactKind.JAVASCRIPT_LIBRARY ? ".js" : ".css";
        String entryFile = string(definition.get("entryFile"));
        if (!isSafeSharedPath(entryFile) || !entryFile.startsWith("src/")
                || !entryFile.toLowerCase(Locale.ROOT).endsWith(extension)
                || !files.containsKey(entryFile)) {
            throw new IllegalArgumentException("Set library.json entryFile to an existing " + extension + " file beneath src/.");
        }
        long totalBytes = 0;
        int sourceCount = 0;
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String path = entry.getKey();
            if ("library.json".equals(path)) continue;
            if (!isSafeSharedPath(path) || !path.startsWith("src/")
                    || !path.toLowerCase(Locale.ROOT).endsWith(extension)) {
                throw new IllegalArgumentException("A " + expectedType + " library may contain only " + extension + " source files beneath src/.");
            }
            byte[] content = entry.getValue();
            if (content == null || content.length > 300_000) {
                throw new IllegalArgumentException("Each shared library source file must be at most 300 KB.");
            }
            totalBytes += content.length;
            if (++sourceCount > 80) {
                throw new IllegalArgumentException("A shared library can contain at most 80 source files.");
            }
        }
        if (sourceCount == 0) throw new IllegalArgumentException("A shared library must contain at least one source file.");
        if (totalBytes > 1_500_000) throw new IllegalArgumentException("Shared library sources exceed the 1.5 MB limit.");
        String purpose = string(definition.get("purpose"));
        if (purpose.length() > 2000) throw new IllegalArgumentException("Library purpose must be 2000 characters or fewer.");
    }

    private List<ArtifactDependency> readSharedImports(
            String projectCode,
            Map<String, byte[]> sourceFiles,
            Set<String> allowedKinds
    ) {
        LinkedHashMap<String, ArtifactDependency> dependencies = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> sourceFile : sourceFiles.entrySet()) {
            String path = sourceFile.getKey();
            String lower = path.toLowerCase(Locale.ROOT);
            String expectedKind = (lower.endsWith(".js") || lower.endsWith(".mjs")) ? "shared.js"
                    : lower.endsWith(".css") ? "shared.css"
                    : lower.endsWith(".html") || lower.endsWith(".htm") ? "shared.css" : null;
            if (expectedKind == null) continue;
            String source = new String(sourceFile.getValue(), StandardCharsets.UTF_8);
            Matcher matcher = SHARED_IMPORT.matcher(source);
            while (matcher.find()) {
                Map<String, Object> marker;
                try {
                    marker = JSON.readValue(matcher.group(1), OBJECT_MAP);
                } catch (Exception invalidJson) {
                    throw new IllegalArgumentException("Invalid JALI:IMPORT metadata in " + path + ".", invalidJson);
                }
                String kindId = string(marker.get("kind"));
                if (!allowedKinds.contains(kindId) || !kindId.equals(expectedKind)) {
                    throw new IllegalArgumentException(kindId + " imports are not valid inside " + path + ".");
                }
                String name = string(marker.get("name"));
                String version = string(marker.get("version"));
                String libraryPath = string(marker.get("path"));
                if (name.isBlank() || version.isBlank() || !isSafeSharedPath(libraryPath)
                        || !libraryPath.startsWith("src/")) {
                    throw new IllegalArgumentException("JALI:IMPORT in " + path + " must specify a library name, exact version and safe src/ path.");
                }
                ArtifactKind libraryKind = "shared.js".equals(kindId)
                        ? ArtifactKind.JAVASCRIPT_LIBRARY : ArtifactKind.CSS_LIBRARY;
                ArtifactVersion versionInfo = artifactStore.getVersion(projectCode, libraryKind, name, version)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Shared library " + name + " " + version + " does not exist in this project."));
                Map<String, byte[]> libraryFiles = artifactStore.readFiles(projectCode, libraryKind, name, version);
                Map<String, Object> libraryDefinition = parseDefinitionFile(libraryFiles, "library.json");
                validateSharedLibraryFiles(libraryKind, name, libraryFiles, libraryDefinition);
                String extension = libraryKind == ArtifactKind.JAVASCRIPT_LIBRARY ? ".js" : ".css";
                if (!libraryPath.toLowerCase(Locale.ROOT).endsWith(extension)
                        || !libraryFiles.containsKey(libraryPath)) {
                    throw new IllegalArgumentException("JALI:IMPORT path " + libraryPath + " is not a file in " + name + " " + version + ".");
                }
                String key = kindId + "|" + name.toLowerCase(Locale.ROOT) + "|" + version;
                dependencies.putIfAbsent(key, new ArtifactDependency(libraryKind, name, versionInfo.version()));
            }
        }
        if (dependencies.size() > 50) throw new IllegalArgumentException("An artifact can import at most 50 shared libraries.");
        return List.copyOf(dependencies.values());
    }

    private static boolean isSafeSharedPath(String value) {
        if (value == null || value.isBlank() || value.length() > 512
                || value.startsWith("/") || value.indexOf('\\') >= 0 || value.indexOf('\0') >= 0) return false;
        for (String part : value.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    /**
     * Validates a reusable Java package artifact. A package artifact is a
     * versioned library of ordinary Java source files; it is not an endpoint
     * and does not receive a request context until called by a Java Module.
     */
    private void validateJavaPackageFiles(
            String projectCode,
            String artifactName,
            Map<String, byte[]> files,
            Map<String, Object> definition
    ) {
        if (!artifactName.equals(string(definition.get("name")))) {
            throw new IllegalArgumentException("package.json name must match the package artifact name.");
        }
        String packageName = string(definition.get("packageName"));
        validateCustomPackageName(packageName);

        // The namespace is part of the public API consumed by Java Modules.
        // Renaming it in place would invalidate every dependent source file,
        // so create a new package artifact when a different namespace is needed.
        Optional<ArtifactVersion> previous = artifactStore.getActiveArtifact(
                projectCode, ArtifactKind.JAVA_PACKAGE, artifactName);
        if (previous.isPresent()) {
            Map<String, byte[]> previousFiles = artifactStore.readFiles(
                    projectCode, ArtifactKind.JAVA_PACKAGE, artifactName, previous.get().version());
            Map<String, Object> previousDefinition = parseDefinitionFile(previousFiles, "package.json");
            String previousPackageName = string(previousDefinition.get("packageName"));
            if (!packageName.equals(previousPackageName)) {
                throw new IllegalArgumentException(
                        "The Java package namespace cannot be changed after its first commit. "
                                + "Create a new package artifact for a different namespace.");
            }
        }
        long totalBytes = 0;
        int sourceCount = 0;
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String path = entry.getKey();
            if ("package.json".equals(path)) continue;
            if (path == null || !path.startsWith("src/") || !path.endsWith(".java")
                    || path.startsWith("/") || path.contains("\\") || path.contains("..")) {
                throw new IllegalArgumentException("Custom package files must be Java source files beneath src/.");
            }
            byte[] content = entry.getValue();
            if (content == null || content.length > 250_000) {
                throw new IllegalArgumentException("Each Java source file must be at most 250 KB.");
            }
            totalBytes += content.length;
            sourceCount++;
            if (sourceCount > 60) {
                throw new IllegalArgumentException("A custom package can contain at most 60 Java source files.");
            }
            String source = new String(content, StandardCharsets.UTF_8);
            validateJavaLibrarySource(packageName, path, source);
        }
        if (sourceCount == 0) {
            throw new IllegalArgumentException("A custom package must contain at least one .java source file beneath src/.");
        }
        if (totalBytes > 900_000) {
            throw new IllegalArgumentException("Custom package Java sources exceed the 900 KB limit.");
        }
    }

    private static void validateCustomPackageName(String packageName) {
        if (packageName == null || !JAVA_PACKAGE_NAME.matcher(packageName).matches()) {
            throw new IllegalArgumentException("Enter a valid Java package name, for example com.myapp.shared.");
        }
        String lower = packageName.toLowerCase(Locale.ROOT);
        List<String> reservedRoots = List.of("java", "javax", "jdk", "sun", "com.sun", "io.jali");
        if (reservedRoots.stream().anyMatch(root -> lower.equals(root) || lower.startsWith(root + "."))) {
            throw new IllegalArgumentException("That Java namespace is reserved by the JDK or Jali. Choose a project namespace such as com.myapp.shared.");
        }
    }

    private void validateJavaLibrarySource(String packageName, String path, String source) {
        if (source == null || source.isBlank() || source.length() > 250_000) {
            throw new IllegalArgumentException("A custom Java source file is empty or too large: " + path);
        }
        Matcher packageMatcher = Pattern.compile("(?m)^\\s*package\\s+([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)\\s*;").matcher(source);
        if (!packageMatcher.find()) {
            throw new IllegalArgumentException("Java source " + path + " must declare package " + packageName + ".");
        }
        String declaredPackage = packageMatcher.group(1);
        if (!declaredPackage.equals(packageName) && !declaredPackage.startsWith(packageName + ".")) {
            throw new IllegalArgumentException("Java source " + path + " must belong to " + packageName + " or one of its subpackages.");
        }
        String expectedDirectory = "src/" + declaredPackage.replace('.', '/') + "/";
        if (!path.startsWith(expectedDirectory) || path.substring(expectedDirectory.length()).contains("/")) {
            throw new IllegalArgumentException("Java source path must match its declared package: " + expectedDirectory + "<ClassName>.java");
        }
        validateRestrictedJavaBody(source, "Custom package");
        validateAllowedImports(source, Set.of(packageName));
    }

    private static String generatedQueryBlock(String query) {
        return "    // >>> JALI:GENERATED QUERY - DO NOT EDIT\n"
                + "    public static final String Query = " + javaStringLiteral(query) + ";\n"
                + "    // <<< JALI:GENERATED QUERY";
    }

    private static String javaStringLiteral(String value) {
        String text = value == null ? "" : value;
        StringBuilder escaped = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                default -> {
                    if (ch < 32 || ch == 127) {
                        String octal = Integer.toOctalString(ch);
                        escaped.append('\\');
                        escaped.append("0".repeat(Math.max(0, 3 - octal.length()))).append(octal);
                    } else {
                        escaped.append(ch);
                    }
                }
            }
        }
        return escaped.append('"').toString();
    }

    private static void validateJavaSource(String className, String source, Set<String> allowedPackageImports) {
        if (source == null || source.length() > 250_000) {
            throw new IllegalArgumentException("Java module source is empty or too large.");
        }
        if (!source.contains("import io.jali.utils.JaliUtils;")) {
            throw new IllegalArgumentException("The mandatory JaliUtils import was removed. It cannot be removed from a Java Module.");
        }
        if (!source.contains("import io.jali.utils.JaliContext;")) {
            throw new IllegalArgumentException("The mandatory JaliContext import was removed.");
        }
        if (!source.contains("import io.jali.utils.JaliModule;")) {
            throw new IllegalArgumentException("The mandatory JaliModule import was removed.");
        }
        if (!Pattern.compile("(?m)^\\s*package\\s+io\\.jali\\.project\\.modules\\s*;").matcher(source).find()) {
            throw new IllegalArgumentException("Java Modules must remain in package io.jali.project.modules.");
        }
        if (!Pattern.compile("(?s)\\bpublic\\s+(?:final\\s+)?class\\s+" + Pattern.quote(className) + "\\s+extends\\s+JaliModule\\b")
                .matcher(source).find()) {
            throw new IllegalArgumentException("The Java source must declare public class " + className + " extends JaliModule.");
        }
        if (!Pattern.compile("\\bpublic\\s+" + Pattern.quote(className) + "\\s*\\(\\s*JaliContext\\s+\\w+\\s*\\)\\s*\\{\\s*super\\s*\\(\\s*\\w+\\s*\\)\\s*;")
                .matcher(source).find()) {
            throw new IllegalArgumentException("The Java Module must have a public JaliContext constructor that calls super(context).");
        }
        if (!Pattern.compile("\\bpublic\\s+Object\\s+execute\\s*\\(\\s*JaliContext\\s+\\w+").matcher(source).find()) {
            throw new IllegalArgumentException("The Java Module must implement public Object execute(JaliContext context).");
        }
        validateRestrictedJavaBody(source, "Java Module");
        validateAllowedImports(source, allowedPackageImports);
        if (Pattern.compile("(?s)\\bREQUEST_TOKEN\\s*=").matcher(source).find()) {
            throw new IllegalArgumentException("REQUEST_TOKEN is supplied by JaliModule and must not be redeclared.");
        }
        validateSafeQueryCalls(source);
    }

    private static void validateRestrictedJavaBody(String source, String label) {
        String lower = source.toLowerCase(Locale.ROOT);
        List<String> forbidden = List.of(
                "java.io.", "java.nio.file", "java.net.", "javax.script", "java.lang.reflect",
                "sun.misc", "jdk.internal", "processbuilder", "runtime.getruntime", "system.exit",
                "class.forname", "getdeclaredmethod", "getdeclaredfield", "setaccessible(",
                "urlclassloader", "socket(", "serversocket(", "thread.stop(", "thread.suspend("
        );
        for (String item : forbidden) {
            if (lower.contains(item)) {
                throw new IllegalArgumentException(label + " contains a restricted API: " + item + ". Use JaliUtils helpers instead.");
            }
        }
    }

    private static void validateAllowedImports(String source, Set<String> allowedPackageImports) {
        Matcher imports = Pattern.compile("(?m)^\\s*import\\s+(?:static\\s+)?([A-Za-z0-9_.*]+)\\s*;").matcher(source);
        while (imports.find()) {
            String imported = imports.group(1);
            if (imported.startsWith("io.jali.utils.") || imported.startsWith("java.lang.")
                    || imported.startsWith("java.util.") || imported.startsWith("java.time.")
                    || imported.startsWith("java.math.") || imported.startsWith("java.sql.")) {
                continue;
            }
            boolean allowed = allowedPackageImports != null && allowedPackageImports.stream()
                    .anyMatch(prefix -> imported.equals(prefix) || imported.startsWith(prefix + "."));
            if (!allowed) {
                throw new IllegalArgumentException("Java import is not allowed or its custom package is not selected in the module configuration: " + imported);
            }
        }
    }

    /**
     * Request data may only enter SQL through bound placeholders. This source
     * gate rejects a concatenated expression as the first SQL argument. It
     * accepts a string literal or the generated final String Query constant;
     * JaliUtils performs the actual PreparedStatement binding at runtime.
     */
    private static void validateSafeQueryCalls(String source) {
        boolean hasQueryConstant = Pattern.compile(
                "(?s)\\bfinal\\s+String\\s+Query\\s*=\\s*\"(?:\\\\.|[^\"\\\\])*\"\\s*;")
                .matcher(source).find();
        Matcher calls = Pattern.compile("\\b(?:JaliUtils\\s*\\.\\s*)?run(?:Query|Update)\\s*\\(").matcher(source);
        while (calls.find()) {
            int cursor = calls.end();
            while (cursor < source.length() && Character.isWhitespace(source.charAt(cursor))) cursor++;
            int argumentStart = cursor;
            boolean inString = false;
            boolean inCharacter = false;
            boolean escaped = false;
            int nested = 0;
            while (cursor < source.length()) {
                char c = source.charAt(cursor);
                if (escaped) { escaped = false; cursor++; continue; }
                if ((inString || inCharacter) && c == '\\') { escaped = true; cursor++; continue; }
                if (!inCharacter && c == '"') { inString = !inString; cursor++; continue; }
                if (!inString && c == '\'') { inCharacter = !inCharacter; cursor++; continue; }
                if (!inString && !inCharacter) {
                    if (c == '(') nested++;
                    else if (c == ')') {
                        if (nested == 0) break;
                        nested--;
                    } else if (c == ',' && nested == 0) break;
                }
                cursor++;
            }
            String firstArgument = source.substring(argumentStart, cursor).trim();
            boolean literal = isJavaStringLiteral(firstArgument);
            boolean constant = "Query".equals(firstArgument) && hasQueryConstant;
            if (!literal && !constant) {
                throw new IllegalArgumentException(
                        "The first argument of JaliUtils.runQuery/runUpdate must be a SQL string literal "
                                + "or the generated final String Query constant. Bind values with ? or #inputName; "
                                + "do not concatenate request data into SQL.");
            }
        }
    }

    private static boolean isJavaStringLiteral(String expression) {
        if (expression == null || expression.length() < 2 || expression.charAt(0) != '"') return false;
        boolean escaped = false;
        for (int i = 1; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (c == '\\') { escaped = true; continue; }
            if (c == '"') return i == expression.length() - 1;
        }
        return false;
    }

    private CompiledModule compiledModule(
            String projectCode,
            String artifactName,
            String version,
            Map<String, byte[]> files
    ) {
        List<JavaPackageSource> packages = resolveJavaPackageSources(projectCode, parseDefinitionFile(files, "module.json"));
        return trustedCompiledModule(projectCode, artifactName, version, Database.Environment.STAGE, files, packages);
    }

    private CompiledModule trustedCompiledModule(
            String projectCode,
            String artifactName,
            String version,
            Database.Environment environment,
            Map<String, byte[]> files,
            List<JavaPackageSource> packages
    ) {
        String scope = javaTrustKey(projectCode, artifactName, version, environment);
        String digest = javaExecutionDigest(files, packages);
        boolean builtIn = packages.isEmpty() && isBuiltInJavaHook(artifactName, files);
        if (!isJavaTrusted(scope, digest, builtIn)) {
            throw new ServiceException(503, "java_module_trust_required",
                    "The owner must review this exact Java Module version before it can run in " + environment.name() + ".");
        }
        CompiledModule compiled = compiledModules.computeIfAbsent(scope + ":" + digest,
                ignored -> compileSources(artifactName, files, packages, true));
        // A revocation may have arrived while this version was compiling.
        if (!isJavaTrusted(scope, digest, builtIn)) {
            throw new ServiceException(503, "java_module_trust_required", "Java execution approval was revoked.");
        }
        return compiled;
    }

    private CompiledModule compileSources(
            String artifactName,
            Map<String, byte[]> files,
            List<JavaPackageSource> packages,
            boolean retainClassLoader
    ) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("Java Module execution requires a JDK with the Java compiler, not a JRE-only runtime.");
        }
        Path moduleRoot = null;
        URLClassLoader loader = null;
        boolean keepOutput = false;
        try {
            moduleRoot = Files.createTempDirectory(compileRoot, "java-");
            Path sourceRoot = moduleRoot.resolve("src");
            Path outputRoot = moduleRoot.resolve("classes");
            Files.createDirectories(sourceRoot);
            Files.createDirectories(outputRoot);

            Map<String, byte[]> compilationFiles = new LinkedHashMap<>(files);
            for (JavaPackageSource dependency : packages) {
                for (Map.Entry<String, byte[]> source : dependency.files().entrySet()) {
                    if (!source.getKey().toLowerCase(Locale.ROOT).endsWith(".java")) continue;
                    String mergedPath = "__jali_packages/" + dependency.artifactName() + "/" + source.getKey();
                    if (compilationFiles.putIfAbsent(mergedPath, source.getValue()) != null) {
                        throw new IllegalArgumentException("Java package and module source paths overlap.");
                    }
                }
            }

            List<Path> javaSources = new ArrayList<>();
            for (Map.Entry<String, byte[]> entry : compilationFiles.entrySet()) {
                String relative = entry.getKey();
                if (!relative.toLowerCase(Locale.ROOT).endsWith(".java")) continue;
                Path relativePath = Path.of(relative);
                if (relativePath.isAbsolute() || relative.contains("..") || relative.contains("\\")) {
                    throw new IllegalArgumentException("Java source path is invalid.");
                }
                Path destination = sourceRoot.resolve(relativePath).normalize();
                if (!destination.startsWith(sourceRoot)) throw new IllegalArgumentException("Java source escaped its compilation directory.");
                Files.createDirectories(destination.getParent());
                Files.write(destination, entry.getValue(), java.nio.file.StandardOpenOption.CREATE_NEW);
                javaSources.add(destination);
            }
            if (javaSources.isEmpty()) throw new IllegalArgumentException("Java artifact has no .java source files.");

            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
                Iterable<? extends JavaFileObject> units = manager.getJavaFileObjectsFromPaths(javaSources);
                List<String> options = List.of(
                        "--release", "17",
                        "-proc:none",
                        "-sourcepath", sourceRoot.toString(),
                        "-encoding", "UTF-8",
                        "-classpath", System.getProperty("java.class.path", ""),
                        "-d", outputRoot.toString()
                );
                Boolean success = compiler.getTask(null, manager, diagnostics, options, null, units).call();
                if (!Boolean.TRUE.equals(success)) {
                    String diagnosticText = diagnostics.getDiagnostics().stream()
                            .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                            .limit(8)
                            .map(d -> "line " + d.getLineNumber() + ": " + d.getMessage(Locale.ROOT))
                            .reduce((a, b) -> a + "\n" + b).orElse("Compilation failed.");
                    throw new IllegalArgumentException("Java Module compilation failed:\n" + diagnosticText);
                }
            }

            loader = new URLClassLoader(
                    new URL[]{outputRoot.toUri().toURL()}, JaliModule.class.getClassLoader());
            Class<?> type = Class.forName("io.jali.project.modules." + artifactName, false, loader);
            if (type.getClassLoader() != loader || !JaliModule.class.isAssignableFrom(type)) {
                throw new IllegalArgumentException("The reviewed files must define the expected JaliModule class.");
            }
            @SuppressWarnings("unchecked")
            java.lang.reflect.Constructor<? extends JaliModule> constructor =
                    (java.lang.reflect.Constructor<? extends JaliModule>) type.getConstructor(JaliContext.class);
            if (!retainClassLoader) return null;
            keepOutput = true;
            return new CompiledModule(loader, constructor, moduleRoot);
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to compile or load the Java Module.", exception);
        } finally {
            if (!keepOutput) {
                try {
                    if (loader != null) loader.close();
                    deleteTree(moduleRoot);
                } catch (IOException exception) {
                    LOGGER.fine("Could not clean up Java compilation output.");
                }
            }
        }
    }

    private List<JavaPackageSource> resolveJavaPackageSources(
            String projectCode,
            Map<String, Object> moduleDefinition
    ) {
        Object rawPackages = moduleDefinition.get("packages");
        if (rawPackages == null) return List.of();
        if (!(rawPackages instanceof List<?> packageList)) {
            throw new IllegalArgumentException("module.json packages must be an array of selected custom package references.");
        }
        if (packageList.size() > 20) {
            throw new IllegalArgumentException("A Java Module can import at most 20 custom package artifacts.");
        }
        Set<String> seen = new LinkedHashSet<>();
        List<JavaPackageSource> result = new ArrayList<>();
        for (Object rawReference : packageList) {
            if (!(rawReference instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("Each custom package reference must contain a package name and exact version.");
            }
            Map<String, Object> reference = objectMap(rawReference);
            String name = string(reference.get("name"));
            String version = string(reference.get("version"));
            if (name.isBlank() || version.isBlank()) {
                throw new IllegalArgumentException("Each selected custom package must have an exact committed version.");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("A custom package may only be selected once: " + name);
            }
            ArtifactVersion versionInfo = artifactStore.getVersion(
                    projectCode, ArtifactKind.JAVA_PACKAGE, name, version)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Custom package " + name + " " + version + " does not exist in this project."));
            Map<String, byte[]> packageFiles = artifactStore.readFiles(
                    projectCode, ArtifactKind.JAVA_PACKAGE, name, version);
            Map<String, Object> packageDefinition = parseDefinitionFile(packageFiles, "package.json");
            if (!name.equals(string(packageDefinition.get("name")))) {
                throw new IllegalArgumentException("Custom package metadata does not match artifact " + name + ".");
            }
            String packageName = string(packageDefinition.get("packageName"));
            try {
                validateCustomPackageName(packageName);
            } catch (IllegalArgumentException invalidPackageName) {
                throw new IllegalArgumentException("Custom package " + name + " has an invalid or reserved Java package name: "
                        + invalidPackageName.getMessage());
            }
            boolean hasSource = false;
            for (Map.Entry<String, byte[]> source : packageFiles.entrySet()) {
                if (!source.getKey().endsWith(".java")) continue;
                hasSource = true;
                validateJavaLibrarySource(packageName, source.getKey(), new String(source.getValue(), StandardCharsets.UTF_8));
            }
            if (!hasSource) throw new IllegalArgumentException("Custom package " + name + " contains no Java source files.");
            result.add(new JavaPackageSource(name, versionInfo.version(), packageName, packageFiles));
        }
        return List.copyOf(result);
    }

    // ---------------------------------------------------------------------
    // PROCEDURE CATALOG AND SERVICE VALIDATION
    // ---------------------------------------------------------------------

    private List<ProcedureInfo> loadProcedureCatalog(String projectCode) {
        List<Map<String, Object>> rows = database.queryProject(
                projectCode, Database.Environment.STAGE, MAX_PROCEDURE_ROWS, PROCEDURE_SQL);
        Map<String, ProcedureBuilder> procedures = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String schema = value(row, "ProcedureSchema");
            String name = value(row, "ProcedureName");
            String key = schema + "\u0000" + name;
            ProcedureBuilder builder = procedures.computeIfAbsent(key,
                    ignored -> new ProcedureBuilder(schema, name));
            builder.modifiedAt = value(row, "ModifiedAt");
            if (row.get("ParameterName") != null) builder.parameters.add(readParameter(row));
        }
        List<ProcedureInfo> result = new ArrayList<>();
        for (ProcedureBuilder builder : procedures.values()) {
            String artifactName = databaseArtifactKey(builder.schema, builder.name);
            List<ArtifactVersion> versions = artifactStore.listVersions(
                    projectCode, ArtifactKind.PROCEDURE, artifactName);
            String activeVersion = versions.stream().filter(ArtifactVersion::active)
                    .map(ArtifactVersion::version).findFirst().orElse(null);
            result.add(new ProcedureInfo(builder.schema, builder.name, artifactName,
                    builder.modifiedAt, activeVersion, versions.size(), List.copyOf(builder.parameters)));
        }
        result.sort(Comparator.comparing(ProcedureInfo::schema, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(ProcedureInfo::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    private ProcedureInfo loadProcedure(String projectCode, String schema, String name) {
        return loadProcedure(projectCode, schema, name, Database.Environment.STAGE, Map.of());
    }

    private ProcedureInfo loadProcedure(
            String projectCode,
            String schema,
            String name,
            Database.Environment environment,
            Map<String, String> productionVersions
    ) {
        if (schema == null || name == null) return null;
        List<Map<String, Object>> rows = database.queryProject(
                projectCode, environment, 1000, SINGLE_PROCEDURE_SQL, schema, name);
        if (rows.isEmpty()) return null;
        ProcedureBuilder builder = new ProcedureBuilder(schema, name);
        for (Map<String, Object> row : rows) {
            builder.modifiedAt = value(row, "ModifiedAt");
            if (row.get("ParameterName") != null) builder.parameters.add(readParameter(row));
        }
        String key = databaseArtifactKey(schema, name);
        String activeVersion;
        int versionCount;
        if (environment == Database.Environment.PRODUCTION) {
            activeVersion = productionVersions.get(ArtifactKind.PROCEDURE.id() + "|" + key);
            versionCount = productionVersions.containsKey(ArtifactKind.PROCEDURE.id() + "|" + key) ? 1 : 0;
        } else {
            List<ArtifactVersion> versions = artifactStore.listVersions(projectCode, ArtifactKind.PROCEDURE, key);
            activeVersion = versions.stream().filter(ArtifactVersion::active)
                    .map(ArtifactVersion::version).findFirst().orElse(null);
            versionCount = versions.size();
        }
        return new ProcedureInfo(schema, name, key, builder.modifiedAt,
                activeVersion, versionCount, List.copyOf(builder.parameters));
    }

    private void validateEasyDefinition(
            String projectCode,
            String artifactName,
            Map<String, Object> definition,
            boolean checkRouteCollision
    ) {
        String configuredName = string(definition.get("name"));
        String method = string(definition.get("method")).toUpperCase(Locale.ROOT);
        String path = string(definition.get("path"));
        if (!artifactName.equals(configuredName)) throw new IllegalArgumentException("service.json name must match the artifact folder name.");
        if (!METHODS.contains(method)) throw new IllegalArgumentException("HTTP method must be GET, POST, PUT, PATCH or DELETE.");
        if (!ROUTE_PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("The endpoint path must be a single route such as /api/getUsers.");
        }
        if (definition.get("enabled") != null && !(definition.get("enabled") instanceof Boolean)) {
            throw new IllegalArgumentException("enabled must be true or false.");
        }
        if (definition.get("authenticationRequired") != null
                && !(definition.get("authenticationRequired") instanceof Boolean)) {
            throw new IllegalArgumentException("authenticationRequired must be true or false.");
        }
        Map<String, Object> procedure = objectMap(definition.get("procedure"));
        String schema = string(procedure.get("schema"));
        String procedureName = string(procedure.get("name"));
        if (schema.isBlank() || procedureName.isBlank()) {
            throw new IllegalArgumentException("Choose a stored procedure from the Stage procedure catalogue.");
        }
        ProcedureInfo current = loadProcedure(projectCode, schema, procedureName);
        if (current == null) throw new IllegalArgumentException("The selected stored procedure does not exist in Stage.");
        if (current.activeVersion() == null) {
            throw new IllegalArgumentException("Commit the selected stored procedure in the Database tab before linking a Web Service to it.");
        }
        String expectedArtifact = current.artifactName();
        String suppliedArtifact = string(procedure.get("artifactName"));
        String suppliedVersion = string(procedure.get("version"));
        if (!expectedArtifact.equals(suppliedArtifact) || !current.activeVersion().equals(suppliedVersion)) {
            throw new IllegalArgumentException("The selected procedure version is no longer active. Refresh the catalogue and review the procedure mapping.");
        }

        Map<String, SqlParameter> params = new LinkedHashMap<>();
        for (SqlParameter parameter : current.parameters()) {
            if (parameter.output()) throw new IllegalArgumentException(
                    "Simple Web Services currently support stored-procedure input parameters only. "
                            + parameter.name() + " is an output parameter.");
            params.put(parameter.name().toLowerCase(Locale.ROOT), parameter);
        }

        List<Map<String, Object>> inputs = inputMaps(definition.get("inputs"));
        Map<String, Map<String, Object>> mapped = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> input : inputs) {
            String parameterName = string(input.get("parameter"));
            String lowerParameter = parameterName.toLowerCase(Locale.ROOT);
            if (!PARAMETER_NAME.matcher(parameterName).matches()) {
                throw new IllegalArgumentException("Every service input must reference a stored-procedure parameter.");
            }
            if (!params.containsKey(lowerParameter)) throw new IllegalArgumentException(
                    "The service maps " + parameterName + ", which is not an input parameter of the selected procedure.");
            if (mapped.putIfAbsent(lowerParameter, input) != null) {
                throw new IllegalArgumentException("A stored-procedure parameter can only be mapped once: " + parameterName);
            }
            String source = string(input.get("source")).toUpperCase(Locale.ROOT);
            if (!List.of("BODY", "URL", "DEFAULT").contains(source)) {
                throw new IllegalArgumentException("Input source must be BODY, URL or DEFAULT.");
            }
            if ("DEFAULT".equals(source)) {
                if (!input.containsKey("defaultValue")) {
                    throw new IllegalArgumentException("Set a default value for " + parameterName + " or choose BODY / URL.");
                }
            } else {
                String inputName = string(input.get("name"));
                if (!INPUT_NAME.matcher(inputName).matches()) {
                    throw new IllegalArgumentException("Input names must use letters, numbers and underscores: " + parameterName);
                }
                if (!names.add(source + ":" + inputName.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("Two procedure parameters cannot use the same " + source + " input name: " + inputName);
                }
            }
            if (input.get("required") != null && !(input.get("required") instanceof Boolean)) {
                throw new IllegalArgumentException("required must be true or false for " + parameterName + ".");
            }
            String savedType = string(input.get("type"));
            SqlParameter live = params.get(lowerParameter);
            if (!savedType.isBlank() && !savedType.equalsIgnoreCase(live.typeLabel())) {
                throw new IllegalArgumentException("The type of " + parameterName + " changed. Refresh and review the input mapping.");
            }
        }
        if (mapped.size() != params.size()) {
            List<String> missing = params.values().stream()
                    .filter(parameter -> !mapped.containsKey(parameter.name().toLowerCase(Locale.ROOT)))
                    .map(SqlParameter::name).toList();
            throw new IllegalArgumentException("Map every procedure input or assign it a default value: " + String.join(", ", missing));
        }

        if (checkRouteCollision) validateUniqueRoute(projectCode, ArtifactKind.EASY_WEBSERVICE,
                artifactName, method, path);
    }

    private void validateJavaDefinition(
            String projectCode,
            String artifactName,
            Map<String, Object> definition,
            Map<String, byte[]> files,
            boolean checkRouteCollision
    ) {
        if (!artifactName.equals(string(definition.get("name")))) {
            throw new IllegalArgumentException("module.json name must match the artifact folder name.");
        }
        if (!JAVA_CLASS_NAME.matcher(artifactName).matches()) {
            throw new IllegalArgumentException("Java Module names must be valid Java class names (letters, numbers and underscores only).");
        }
        String type = string(definition.get("type")).toLowerCase(Locale.ROOT);
        if (!List.of("hook", "endpoint").contains(type)) {
            throw new IllegalArgumentException("Java Module type must be hook or endpoint.");
        }
        String query = string(definition.get("query"));
        if (query.isBlank() || query.length() > 50000) {
            throw new IllegalArgumentException("The Java Module Query field must contain 1 to 50,000 characters.");
        }
        if (definition.get("enabled") != null && !(definition.get("enabled") instanceof Boolean)) {
            throw new IllegalArgumentException("enabled must be true or false.");
        }
        if (definition.get("authenticationRequired") != null
                && !(definition.get("authenticationRequired") instanceof Boolean)) {
            throw new IllegalArgumentException("authenticationRequired must be true or false.");
        }
        Object packages = definition.get("packages");
        if (packages != null && !(packages instanceof List<?>)) {
            throw new IllegalArgumentException("module.json packages must be an array of selected custom package references.");
        }
        if ("hook".equals(type)) {
            String hook = string(definition.get("hook"));
            if (!DEFAULT_HOOKS.contains(hook) || !artifactName.equals(hook)) {
                throw new IllegalArgumentException("Only the three built-in request hook names can use type=hook.");
            }
        } else {
            String method = string(definition.get("method")).toUpperCase(Locale.ROOT);
            String path = string(definition.get("path"));
            if (!METHODS.contains(method)) throw new IllegalArgumentException("Java endpoint method must be GET, POST, PUT, PATCH or DELETE.");
            if (!ROUTE_PATH.matcher(path).matches()) {
                throw new IllegalArgumentException("Java endpoint path must be a single route such as /api/customEndpoint.");
            }
            validateDeclaredInputs(definition.get("inputs"));
            if (checkRouteCollision) validateUniqueRoute(projectCode,
                    ArtifactKind.JAVA_MODULE, artifactName, method, path);
        }
    }

    private void validateDeclaredInputs(Object rawInputs) {
        Set<String> seen = new LinkedHashSet<>();
        for (Map<String, Object> input : inputMaps(rawInputs)) {
            String name = string(input.get("name"));
            String source = string(input.get("source")).toUpperCase(Locale.ROOT);
            String type = string(input.get("type")).toLowerCase(Locale.ROOT);
            if (!INPUT_NAME.matcher(name).matches()) throw new IllegalArgumentException("Java Module input name is invalid: " + name);
            if (!List.of("BODY", "URL", "DEFAULT").contains(source)) throw new IllegalArgumentException("Java Module input source must be BODY, URL or DEFAULT.");
            if (!List.of("string", "int", "integer", "long", "bigint", "boolean", "bool", "decimal", "number", "date", "datetime", "uuid", "json").contains(type)) {
                throw new IllegalArgumentException("Unsupported Java Module input type: " + type);
            }
            if (!seen.add(source + ":" + name.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("Duplicate Java Module input: " + name);
            if ("DEFAULT".equals(source) && !input.containsKey("defaultValue")) {
                throw new IllegalArgumentException("Set a default value for Java Module input " + name + ".");
            }
            if (input.get("required") != null && !(input.get("required") instanceof Boolean)) {
                throw new IllegalArgumentException("required must be true or false for Java Module input " + name + ".");
            }
        }
    }

    private void validateUniqueRoute(
            String projectCode,
            ArtifactKind newKind,
            String newName,
            String method,
            String path
    ) {
        if (projectCode == null || projectCode.isBlank()) return;
        for (ArtifactKind kind : List.of(ArtifactKind.EASY_WEBSERVICE, ArtifactKind.JAVA_MODULE)) {
            for (String name : artifactStore.listArtifacts(projectCode, kind)) {
                if (kind == newKind && name.equalsIgnoreCase(newName)) continue;
                Optional<ArtifactVersion> active = artifactStore.getActiveArtifact(projectCode, kind, name);
                if (active.isEmpty()) continue;
                Map<String, byte[]> files = artifactStore.readFiles(projectCode, kind, name, active.get().version());
                Map<String, Object> definition;
                try {
                    definition = parseDefinition(kind, files);
                } catch (RuntimeException ignored) {
                    continue;
                }
                if (!"endpoint".equalsIgnoreCase(string(definition.get("type")))
                        && kind == ArtifactKind.JAVA_MODULE) continue;
                if (method.equalsIgnoreCase(string(definition.get("method")))
                        && path.equalsIgnoreCase(string(definition.get("path")))) {
                    throw new IllegalArgumentException("Another active Stage Web Service already uses " + method + " " + path + ".");
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // REQUEST DATA, INPUT MAPPING AND TYPES
    // ---------------------------------------------------------------------

    /**
     * Page authorization hooks can run for normal page loads and binary file
     * uploads. Unlike a Web Service request, page authorization has no
     * declared JSON input contract, so non-JSON request bodies are preserved
     * as raw bytes instead of being rejected by the JSON parser.
     */
    private RequestData pageAuthorizationRequestData(HTTP.Request request, String token) {
        byte[] raw = request.body();
        if (raw.length > 16 * 1024 * 1024) {
            throw new ServiceException(413, "request_body_too_large", "The request body exceeds the 16 MiB page-hook limit.");
        }
        String contentType = request.header("Content-Type");
        Map<String, Object> body = Map.of();
        if (raw.length > 0 && contentType != null
                && contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
            body = parseBody(request);
        }
        return new RequestData(Map.of(), body, request.queryParameters(), raw,
                token == null ? "" : token);
    }

    private RequestData requestData(
            HTTP.Request request,
            List<Map<String, Object>> declaredInputs,
            String token,
            boolean allowRawBody
    ) {
        byte[] raw = request.body();
        if (raw.length > 16 * 1024 * 1024) {
            throw new ServiceException(413, "request_body_too_large", "The request body exceeds the 16 MiB limit.");
        }
        String contentType = request.header("Content-Type");
        boolean jsonBody = contentType == null || contentType.toLowerCase(Locale.ROOT).contains("application/json");
        if (jsonBody && raw.length > MAX_REQUEST_BYTES) {
            throw new ServiceException(413, "request_body_too_large", "JSON request bodies are limited to 2 MiB.");
        }
        if (!jsonBody && !allowRawBody) {
            throw new ServiceException(415, "json_content_type_required",
                    "This Web Service expects application/json. Raw file bodies are available to Java Modules.");
        }
        Map<String, Object> body = raw.length == 0 || !jsonBody ? Map.of() : parseBody(request);
        Map<String, List<String>> url = request.queryParameters();
        Map<String, Object> inputs = resolveDeclaredInputs(declaredInputs, body, url);
        return new RequestData(inputs, body, url, raw, token == null ? "" : token);
    }

    private RequestData requestDataForTest(
            String method,
            String path,
            Map<String, Object> definition,
            Map<String, Object> values,
            String token
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, List<String>> url = new LinkedHashMap<>();
        List<Map<String, Object>> inputs = declaredInputs(definition);
        for (Map<String, Object> input : inputs) {
            String source = string(input.get("source")).toUpperCase(Locale.ROOT);
            String name = string(input.get("name"));
            if ("DEFAULT".equals(source)) continue;
            if (values.containsKey(name)) {
                Object value = values.get(name);
                if ("BODY".equals(source)) body.put(name, value);
                else url.put(name, List.of(value == null ? "" : String.valueOf(value)));
            }
        }
        Map<String, Object> resolved = resolveDeclaredInputs(inputs, body, url);
        byte[] raw = new byte[0];
        if (!body.isEmpty()) {
            try { raw = JSON.writeValueAsBytes(body); }
            catch (Exception exception) { throw new ServiceException(400, "invalid_test_body", "Test values could not be serialized."); }
        }
        return new RequestData(resolved, body, url, raw, token == null ? "" : token);
    }

    private static void validateRequiredJavaInputs(Map<String, Object> definition, RequestData data) {
        Map<String, Object> expected = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (Map<String, Object> input : declaredInputs(definition)) {
            String source = string(input.get("source")).toUpperCase(Locale.ROOT);
            String name = string(input.get("name"));
            if ("DEFAULT".equals(source)) continue;
            boolean present = "BODY".equals(source)
                    ? data.body().containsKey(name)
                    : data.url().containsKey(name) && !data.url().get(name).isEmpty();
            if (!present && Boolean.TRUE.equals(input.get("required"))) {
                missing.add(name);
                expected.put(name, Map.of(
                        "type", string(input.get("type")),
                        "source", source
                ));
            }
        }
        if (!missing.isEmpty()) {
            throw new ServiceException(400, "missing_required_input",
                    "Required Java Module input(s) are missing: " + String.join(", ", missing) + ".",
                    expected);
        }
    }

    private RequestData coerceJavaModuleInputs(Map<String, Object> definition, RequestData data) {
        Map<String, Object> converted = new LinkedHashMap<>(data.inputs());
        for (Map<String, Object> input : declaredInputs(definition)) {
            String name = string(input.get("name"));
            if (converted.containsKey(name)) {
                converted.put(name, convertJavaInput(converted.get(name), string(input.get("type")), name));
            }
        }
        return new RequestData(converted, data.body(), data.url(), data.rawBody(), data.token());
    }

    private static Map<String, Object> resolveDeclaredInputs(
            List<Map<String, Object>> declared,
            Map<String, Object> body,
            Map<String, List<String>> url
    ) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map<String, Object> input : declared) {
            String source = string(input.get("source")).toUpperCase(Locale.ROOT);
            String name = string(input.get("name"));
            if ("DEFAULT".equals(source)) {
                values.put(name.isBlank() ? string(input.get("parameter")) : name, input.get("defaultValue"));
            } else if ("BODY".equals(source)) {
                if (body.containsKey(name)) values.put(name, body.get(name));
            } else if ("URL".equals(source)) {
                List<String> found = url.get(name);
                if (found != null && !found.isEmpty()) values.put(name, found.get(0));
            }
        }
        return values;
    }

    private static Object resolveInputValue(
            Map<String, Object> input,
            Map<String, Object> body,
            Map<String, List<String>> url
    ) {
        String source = string(input.get("source")).toUpperCase(Locale.ROOT);
        if ("DEFAULT".equals(source)) return input.get("defaultValue");
        String name = string(input.get("name"));
        if ("BODY".equals(source)) return body.get(name);
        List<String> values = url.get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private static boolean isInputPresent(
            Map<String, Object> input,
            Map<String, Object> body,
            Map<String, List<String>> url
    ) {
        String source = string(input.get("source")).toUpperCase(Locale.ROOT);
        if ("DEFAULT".equals(source)) return true;
        String name = string(input.get("name"));
        return "BODY".equals(source) ? body.containsKey(name)
                : url.containsKey(name) && !url.get(name).isEmpty();
    }

    private static Map<String, Object> parseBody(HTTP.Request request) {
        byte[] bytes = request.body();
        if (bytes.length == 0) return Map.of();
        String contentType = request.header("Content-Type");
        if (contentType != null && !contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
            throw new ServiceException(415, "json_content_type_required",
                    "This endpoint expects application/json for values assigned to the request body.");
        }
        try {
            Map<String, Object> body = JSON.readValue(bytes, OBJECT_MAP);
            return body == null ? Map.of() : body;
        } catch (Exception exception) {
            throw new ServiceException(400, "invalid_json_body",
                    "The request body must be a valid JSON object.");
        }
    }

    private static Object convertValue(Object value, String sqlType, String parameterName) {
        if (value == null) return null;
        String type = sqlType == null ? "" : sqlType.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        String text = String.valueOf(value);
        try {
            if (type.startsWith("nvarchar") || type.startsWith("varchar") || type.startsWith("nchar")
                    || type.startsWith("char") || type.startsWith("ntext") || type.startsWith("text")
                    || type.startsWith("xml") || type.startsWith("sysname")) {
                return text;
            }
            if (type.startsWith("bigint")) return value instanceof Number n ? n.longValue() : Long.valueOf(text);
            if (type.startsWith("int")) return value instanceof Number n ? n.intValue() : Integer.valueOf(text);
            if (type.startsWith("smallint")) return value instanceof Number n ? n.shortValue() : Short.valueOf(text);
            if (type.startsWith("tinyint")) {
                int number = value instanceof Number n ? n.intValue() : Integer.parseInt(text);
                if (number < 0 || number > 255) throw new IllegalArgumentException("SQL Server tinyint must be between 0 and 255.");
                return number;
            }
            if (type.startsWith("bit")) {
                if (value instanceof Boolean) return value;
                if ("1".equals(text) || "true".equalsIgnoreCase(text)) return true;
                if ("0".equals(text) || "false".equalsIgnoreCase(text)) return false;
                throw new IllegalArgumentException("Use true or false.");
            }
            if (type.startsWith("decimal") || type.startsWith("numeric")
                    || type.startsWith("money") || type.startsWith("smallmoney")) {
                // JSON numbers may arrive as Integer, Long, Double or BigDecimal;
                // URL parameters arrive as strings. Convert all of them through
                // their decimal text representation (never through doubleValue)
                // and trim URL/form whitespace before parsing.
                if (value instanceof BigDecimal decimal) return decimal;
                if (value instanceof java.math.BigInteger integer) return new BigDecimal(integer);
                if (value instanceof Number number) return new BigDecimal(number.toString());
                String numericText = normalizeNumericText(text);
                if (numericText.isEmpty()) throw new NumberFormatException("Empty numeric value");
                BigDecimal decimal = new BigDecimal(numericText);
                java.util.regex.Matcher shape = java.util.regex.Pattern
                        .compile("(?i)^(?:decimal|numeric)\\((\\d+),(\\d+)\\)$")
                        .matcher(type);
                if (shape.matches()) {
                    int precision = Integer.parseInt(shape.group(1));
                    int scale = Integer.parseInt(shape.group(2));
                    decimal = decimal.setScale(scale, java.math.RoundingMode.HALF_UP);
                    if (decimal.precision() > precision) {
                        throw new ArithmeticException("Numeric precision exceeds the declared SQL precision.");
                    }
                }
                return decimal;
            }
            if (type.startsWith("float") || type.startsWith("real")) {
                return value instanceof Number n ? n.doubleValue() : Double.valueOf(text);
            }
            if (type.startsWith("uniqueidentifier")) return UUID.fromString(text);
            if (type.startsWith("datetimeoffset")) return OffsetDateTime.parse(text);
            if (type.startsWith("datetime2") || type.startsWith("datetime") || type.startsWith("smalldatetime")) {
                String normalized = text.replace('T', ' ');
                if (normalized.length() == 10) normalized += " 00:00:00";
                return Timestamp.valueOf(normalized);
            }
            if (type.startsWith("date")) return Date.valueOf(text.substring(0, 10));
            if (type.startsWith("time")) return Time.valueOf(text);
            if (type.startsWith("varbinary") || type.startsWith("binary")) return Base64.getDecoder().decode(text);
            if (type.startsWith("timestamp") || type.startsWith("rowversion")) {
                throw new IllegalArgumentException("rowversion/timestamp inputs cannot be supplied by a Web Service.");
            }
            return value;
        } catch (RuntimeException exception) {
            throw new ServiceException(400, "invalid_input_value",
                    "Value for " + parameterName + " is not valid for SQL type " + sqlType + ".");
        }
    }

    /** Normalizes common Unicode digit input before SQL numeric conversion. */
    private static String normalizeNumericText(String raw) {
        if (raw == null) return "";
        StringBuilder normalized = new StringBuilder(raw.length());
        for (int offset = 0; offset < raw.length();) {
            int codePoint = raw.codePointAt(offset);
            offset += Character.charCount(codePoint);
            int digit = Character.digit(codePoint, 10);
            if (digit >= 0) {
                normalized.append((char) ('0' + digit));
            } else if (codePoint == 0x066B || codePoint == 0xFF0E) {
                normalized.append('.');
            } else if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
                // Ignore leading/trailing and embedded grouping whitespace.
            } else {
                normalized.appendCodePoint(codePoint);
            }
        }
        return normalized.toString();
    }

    private static Object convertJavaInput(Object value, String declaredType, String name) {
        if (value == null) return null;
        String type = declaredType == null ? "string" : declaredType.toLowerCase(Locale.ROOT);
        String text = String.valueOf(value);
        try {
            return switch (type) {
                case "int", "integer" -> value instanceof Number n ? n.intValue() : Integer.valueOf(text);
                case "long", "bigint" -> value instanceof Number n ? n.longValue() : Long.valueOf(text);
                case "boolean", "bool" -> {
                    if (value instanceof Boolean) yield value;
                    if ("true".equalsIgnoreCase(text) || "1".equals(text)) yield true;
                    if ("false".equalsIgnoreCase(text) || "0".equals(text)) yield false;
                    throw new IllegalArgumentException();
                }
                case "decimal", "number" -> new BigDecimal(text);
                case "date" -> LocalDate.parse(text);
                case "datetime" -> LocalDateTime.parse(text.replace(' ', 'T'));
                case "uuid" -> UUID.fromString(text);
                case "json" -> value;
                default -> text;
            };
        } catch (RuntimeException exception) {
            throw new ServiceException(400, "invalid_input_value", "Value for " + name + " is not valid for " + declaredType + ".");
        }
    }

    private HTTP.Response exceptionResponse(ServiceException exception) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("error", exception.code());
        body.put("message", exception.getMessage());
        if (exception.expected() != null) body.put("expected", exception.expected());
        return HTTP.Response.json(exception.status(), body);
    }

    // ---------------------------------------------------------------------
    // MODULE AND ROUTE LOOKUP
    // ---------------------------------------------------------------------

    private List<ProductionServiceMatch> findProductionRuntimeServices(
            String projectCode,
            String method,
            String path,
            Map<String, String> productionVersions
    ) {
        List<ProductionServiceMatch> found = new ArrayList<>();
        for (ArtifactKind kind : List.of(ArtifactKind.EASY_WEBSERVICE, ArtifactKind.JAVA_MODULE)) {
            String prefix = kind.id() + "|";
            for (Map.Entry<String, String> active : productionVersions.entrySet()) {
                if (!active.getKey().startsWith(prefix)) continue;
                String name = active.getKey().substring(prefix.length());
                if (!isSafeArtifactName(name) || active.getValue() == null || active.getValue().isBlank()) continue;
                if (kind == ArtifactKind.JAVA_MODULE) {
                    // The three request hooks are never exposed as API endpoints.
                    if (DEFAULT_HOOKS.contains(name)) continue;
                }
                Map<String, byte[]> files = readProductionArtifactFiles(
                        projectCode, kind, name, active.getValue());
                Map<String, Object> definition;
                try {
                    definition = parseDefinition(kind, files);
                } catch (RuntimeException ignored) {
                    continue;
                }
                if (kind == ArtifactKind.JAVA_MODULE
                        && !"endpoint".equalsIgnoreCase(string(definition.get("type")))) continue;
                if (method.equalsIgnoreCase(string(definition.get("method")))
                        && path.equalsIgnoreCase(string(definition.get("path")))) {
                    found.add(new ProductionServiceMatch(kind, name, active.getValue(), files, definition));
                }
            }
        }
        return found;
    }

    private static boolean isSafeArtifactName(String name) {
        return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,159}")
                && !name.equals(".") && !name.equals("..");
    }

    /** Reads one immutable artifact copied into the Production tree. */
    private Map<String, byte[]> readProductionArtifactFiles(
            String projectCode,
            ArtifactKind kind,
            String name,
            String version
    ) {
        if (!isSafeArtifactName(projectCode) || !isSafeArtifactName(name)
                || version == null || !version.matches("v(?:\\.[0-9]+){5}")) {
            throw new ServiceException(500, "production_artifact_reference_invalid",
                    "The Production artifact reference is invalid.");
        }
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectsRoot.resolve(projectCode).normalize();
        Path productionRoot = projectRoot.resolve("production").normalize();
        Path artifactRoot = productionRoot.resolve(kind.directory()).resolve(name).resolve(version).normalize();
        if (!productionRoot.startsWith(projectsRoot) || !artifactRoot.startsWith(productionRoot)
                || Files.isSymbolicLink(projectRoot) || Files.isSymbolicLink(productionRoot)
                || Files.isSymbolicLink(artifactRoot)
                || !Files.isDirectory(artifactRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new ServiceException(503, "production_artifact_unavailable",
                    "A required artifact version is not available in Production: " + kind.id() + "/" + name + ".");
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0L;
        try (Stream<Path> paths = Files.walk(artifactRoot)) {
            for (Path file : paths.filter(path -> !path.equals(artifactRoot)).toList()) {
                if (Files.isSymbolicLink(file)) {
                    throw new ServiceException(503, "production_artifact_unsafe",
                            "A Production artifact contains a symbolic link.");
                }
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    throw new ServiceException(503, "production_artifact_unsafe",
                            "A Production artifact contains an unsupported file.");
                }
                String relative = artifactRoot.relativize(file).toString()
                        .replace(file.getFileSystem().getSeparator(), "/");
                if (!isSafeRelativeArtifactPath(relative)) {
                    throw new ServiceException(503, "production_artifact_unsafe",
                            "A Production artifact contains an unsafe file path.");
                }
                long size = Files.size(file);
                if (size > 16L * 1024L * 1024L || total + size > 64L * 1024L * 1024L) {
                    throw new ServiceException(413, "production_artifact_too_large",
                            "A Production artifact exceeds the runtime file-size limit.");
                }
                total += size;
                files.put(relative, Files.readAllBytes(file));
            }
        } catch (IOException exception) {
            throw new ServiceException(503, "production_artifact_read_failed",
                    "A promoted Production artifact could not be read.");
        }
        if (files.isEmpty()) {
            throw new ServiceException(503, "production_artifact_empty",
                    "A promoted Production artifact contains no files.");
        }
        return Collections.unmodifiableMap(files);
    }

    private static boolean isSafeRelativeArtifactPath(String path) {
        if (path == null || path.isBlank() || path.startsWith("/")
                || path.indexOf('\\') >= 0 || path.indexOf('\0') >= 0) return false;
        for (String part : path.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }

    private List<JavaPackageSource> resolveJavaPackageSources(
            String projectCode,
            Map<String, Object> moduleDefinition,
            Map<String, String> productionVersions
    ) {
        Object rawPackages = moduleDefinition.get("packages");
        if (rawPackages == null) return List.of();
        if (!(rawPackages instanceof List<?> packageList)) {
            throw new IllegalArgumentException("module.json packages must be an array of selected custom package references.");
        }
        if (packageList.size() > 20) {
            throw new IllegalArgumentException("A Java Module can import at most 20 custom package artifacts.");
        }
        Set<String> seen = new LinkedHashSet<>();
        List<JavaPackageSource> result = new ArrayList<>();
        for (Object rawReference : packageList) {
            if (!(rawReference instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("Each custom package reference must contain a package name and exact version.");
            }
            Map<String, Object> reference = objectMap(rawReference);
            String name = string(reference.get("name"));
            String version = string(reference.get("version"));
            if (name.isBlank() || version.isBlank()) {
                throw new IllegalArgumentException("Each selected custom package must have an exact committed version.");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("A custom package may only be selected once: " + name);
            }
            String promotedVersion = productionVersions.get(ArtifactKind.JAVA_PACKAGE.id() + "|" + name);
            if (!version.equals(promotedVersion)) {
                throw new ServiceException(503, "production_package_dependency_missing",
                        "Production does not contain the exact Java package version required by this Module: " + name + " " + version + ".");
            }
            Map<String, byte[]> packageFiles = readProductionArtifactFiles(
                    projectCode, ArtifactKind.JAVA_PACKAGE, name, version);
            Map<String, Object> packageDefinition = parseDefinitionFile(packageFiles, "package.json");
            if (!name.equals(string(packageDefinition.get("name")))) {
                throw new IllegalArgumentException("Custom package metadata does not match artifact " + name + ".");
            }
            String packageName = string(packageDefinition.get("packageName"));
            validateCustomPackageName(packageName);
            boolean hasSource = false;
            for (Map.Entry<String, byte[]> source : packageFiles.entrySet()) {
                if (!source.getKey().endsWith(".java")) continue;
                hasSource = true;
                validateJavaLibrarySource(packageName, source.getKey(), new String(source.getValue(), StandardCharsets.UTF_8));
            }
            if (!hasSource) throw new IllegalArgumentException("Custom package " + name + " contains no Java source files.");
            result.add(new JavaPackageSource(name, version, packageName, packageFiles));
        }
        return List.copyOf(result);
    }

    private CompiledModule compiledProductionModule(
            String projectCode,
            String artifactName,
            String version,
            Map<String, byte[]> files,
            Map<String, String> productionVersions
    ) {
        try {
            Map<String, Object> definition = parseDefinitionFile(files, "module.json");
            List<JavaPackageSource> packages = resolveJavaPackageSources(projectCode, definition, productionVersions);
            return trustedCompiledModule(projectCode, artifactName, version, Database.Environment.PRODUCTION, files, packages);
        } catch (Exception exception) {
            if (exception instanceof ServiceException serviceException) throw serviceException;
            throw new ServiceException(500, "production_java_module_compile_failed",
                    "The promoted Production Java Module could not be compiled.");
        }
    }

    private boolean runProductionHook(
            String projectCode,
            String hookName,
            JaliContext context,
            Map<String, String> productionVersions
    ) throws Exception {
        String version = productionVersions.get(ArtifactKind.JAVA_MODULE.id() + "|" + hookName);
        if (version == null || version.isBlank()) {
            throw new ServiceException(500, "production_hook_not_promoted",
                    "The required request hook has not been promoted to Production: " + hookName + ".");
        }
        Map<String, byte[]> files = readProductionArtifactFiles(
                projectCode, ArtifactKind.JAVA_MODULE, hookName, version);
        CompiledModule compiled = compiledProductionModule(
                projectCode, hookName, version, files, productionVersions);
        return truthy(invokeCompiled(compiled, context));
    }

    private static boolean isProductionVersion(String value) {
        return value != null && value.matches("v(?:\\.[0-9]+){5}");
    }

    private List<ServiceMatch> findRuntimeServices(String projectCode, String method, String path) {
        List<ServiceMatch> found = new ArrayList<>();
        for (ArtifactKind kind : List.of(ArtifactKind.EASY_WEBSERVICE, ArtifactKind.JAVA_MODULE)) {
            for (String name : artifactStore.listArtifacts(projectCode, kind)) {
                Optional<ArtifactVersion> active = artifactStore.getActiveArtifact(projectCode, kind, name);
                if (active.isEmpty()) continue;
                Map<String, byte[]> files = artifactStore.readFiles(projectCode, kind, name, active.get().version());
                Map<String, Object> definition;
                try { definition = parseDefinition(kind, files); }
                catch (RuntimeException ignored) { continue; }
                if (kind == ArtifactKind.JAVA_MODULE && !"endpoint".equalsIgnoreCase(string(definition.get("type")))) continue;
                if (method.equalsIgnoreCase(string(definition.get("method")))
                        && path.equalsIgnoreCase(string(definition.get("path")))) {
                    found.add(new ServiceMatch(kind, name, active.get(), files, definition));
                }
            }
        }
        return found;
    }

    private Map<String, Object> parseDefinition(ArtifactKind kind, Map<String, byte[]> files) {
        String file = kind == ArtifactKind.EASY_WEBSERVICE ? "service.json" : "module.json";
        return parseDefinitionFile(files, file);
    }

    private static Map<String, Object> parseDefinitionFile(Map<String, byte[]> files, String file) {
        byte[] bytes = files.get(file);
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("The source folder must contain " + file + ".");
        try { return JSON.readValue(bytes, OBJECT_MAP); }
        catch (Exception exception) { throw new IllegalArgumentException(file + " must contain valid JSON.", exception); }
    }

    private static List<Map<String, Object>> declaredInputs(Map<String, Object> definition) {
        return inputMaps(definition.get("inputs"));
    }

    private static List<Map<String, Object>> inputMaps(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Map<String, Object> copy = new LinkedHashMap<>();
                map.forEach((key, value) -> copy.put(String.valueOf(key), value));
                result.add(copy);
            }
        }
        return result;
    }

    private Access authorizePanel(HTTP.Request request, String... requiredAny) {
        if (!running.get()) return Access.failure(HTTP.Response.json(503, Map.of("error", "webservices_unavailable")));
        Session session = authentication.currentSession(request);
        if (session == null) return Access.failure(HTTP.Response.json(401, Map.of("error", "unauthorized")));
        if (session.mustChangePassword()) return Access.failure(HTTP.Response.json(403, Map.of("error", "password_change_required")));
        String code = request.pathParam("projectCode");
        if (code == null || !code.trim().matches("[A-Za-z][A-Za-z0-9_]{2,30}")) {
            return Access.failure(badRequest("invalid_project_code", "Invalid project code."));
        }
        code = code.trim().toUpperCase(Locale.ROOT);
        boolean allowed = false;
        for (String permission : requiredAny) {
            if (authorization.hasPermission(session, code, permission)) {
                allowed = true;
                break;
            }
        }
        if (!allowed) return Access.failure(HTTP.Response.json(403, Map.of("error", "permission_denied")));
        if (projects.getProject(code).isEmpty()) return Access.failure(HTTP.Response.json(404, Map.of("error", "project_not_found")));
        if (!database.isProjectRegistered(code)) return Access.failure(HTTP.Response.json(503, Map.of("error", "project_database_not_registered")));
        return Access.success(code);
    }

    private ProjectInfo requireProject(String projectCode) {
        if (projectCode == null || !projectCode.trim().matches("[A-Za-z][A-Za-z0-9_]{2,30}")) {
            throw new ServiceException(404, "project_not_found", "The project does not exist.");
        }
        return projects.getProject(projectCode.trim().toUpperCase(Locale.ROOT))
                .filter(ProjectInfo::active)
                .orElseThrow(() -> new ServiceException(404, "project_not_found", "The project does not exist."));
    }

    private JaliContext newContext(
            String projectCode,
            String method,
            String path,
            String token,
            String hook,
            Map<String, Object> inputs,
            Map<String, Object> body,
            Map<String, List<String>> url,
            byte[] rawBody
    ) {
        return newContext(projectCode, method, path, token, hook, inputs, body, url,
                rawBody, Database.Environment.STAGE);
    }

    private JaliContext newContext(
            String projectCode,
            String method,
            String path,
            String token,
            String hook,
            Map<String, Object> inputs,
            Map<String, Object> body,
            Map<String, List<String>> url,
            byte[] rawBody,
            Database.Environment environment
    ) {
        return newPageContext(projectCode, method, path, token, hook, inputs, body, url,
                rawBody, "", "", environment);
    }

    private JaliContext newPageContext(
            String projectCode,
            String method,
            String path,
            String token,
            String hook,
            Map<String, Object> inputs,
            Map<String, Object> body,
            Map<String, List<String>> url,
            byte[] rawBody,
            String pageContext,
            String pageHtml
    ) {
        return newPageContext(projectCode, method, path, token, hook, inputs, body, url,
                rawBody, pageContext, pageHtml, Database.Environment.STAGE);
    }

    private JaliContext newPageContext(
            String projectCode,
            String method,
            String path,
            String token,
            String hook,
            Map<String, Object> inputs,
            Map<String, Object> body,
            Map<String, List<String>> url,
            byte[] rawBody,
            String pageContext,
            String pageHtml,
            Database.Environment environment
    ) {
        Path projectDirectory = artifactStore.getProjectsDirectory().resolve(projectCode).normalize();
        Path writable = environment == Database.Environment.PRODUCTION
                ? projectDirectory.resolve("production").resolve("writable").normalize()
                : projectDirectory.resolve("writable").normalize();
        if (!writable.startsWith(projectDirectory)) throw new IllegalStateException("Invalid writable directory.");
        try {
            Files.createDirectories(writable);
        } catch (IOException exception) {
            throw new IllegalStateException("The request writable directory could not be prepared.", exception);
        }
        String applicationBasePath = "/stage/" + projectCode + "/";
        if (environment == Database.Environment.PRODUCTION) {
            applicationBasePath = projects.getProject(projectCode)
                    .map(ProjectInfo::prodContext)
                    .filter(value -> value != null && !value.isBlank())
                    .orElse("/");
        }
        if (!applicationBasePath.startsWith("/")) applicationBasePath = "/" + applicationBasePath;
        if (!applicationBasePath.endsWith("/")) applicationBasePath += "/";
        return new JaliContext(projectCode, environment.name(), method, path, token, hook,
                inputs, body, url, rawBody, database, writable, pageContext, pageHtml,
                applicationBasePath);
    }

    private static String extractRequestToken(HTTP.Request request) {
        if (request == null) return "";
        String authorization = request.header("Authorization");
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authorization.substring(7).trim();
        }
        String header = request.header("X-Request-Token");
        if (header != null && !header.isBlank()) return header.trim();
        for (String cookie : request.headers().getOrDefault("Cookie", List.of())) {
            for (String part : cookie.split(";")) {
                int equals = part.indexOf('=');
                if (equals <= 0) continue;
                String name = part.substring(0, equals).trim();
                if (PROJECT_TOKEN_COOKIES.contains(name)) {
                    return part.substring(equals + 1).trim();
                }
            }
        }
        return "";
    }

    private static boolean truthy(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean bool) return bool;
        if (value instanceof Number number) return number.doubleValue() != 0.0d;
        String text = String.valueOf(value).trim();
        return !text.isEmpty() && !"false".equalsIgnoreCase(text) && !"0".equals(text);
    }

    private static boolean authenticationRequired(Map<String, Object> definition) {
        Object explicit = definition.get("authenticationRequired");
        if (explicit instanceof Boolean bool) return bool;
        return "required".equalsIgnoreCase(string(definition.get("authentication")));
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of("success", false, "error", code, "message", message));
    }

    private static void register(HTTP http, List<RouteRegistration> added,
                                 String method, String path, HTTP.Handler handler) {
        http.route(method, path, handler);
        added.add(new RouteRegistration(method, path));
    }

    private static void removeRoutes(HTTP http, List<RouteRegistration> routes) {
        if (http == null) return;
        for (int i = routes.size() - 1; i >= 0; i--) {
            RouteRegistration route = routes.get(i);
            http.removeRoute(route.method(), route.path());
        }
    }

    private void closeCompiledModules() {
        for (CompiledModule module : compiledModules.values()) {
            try { module.close(); }
            catch (IOException exception) { LOGGER.log(Level.FINE, "Could not close Java module class loader.", exception); }
        }
        compiledModules.clear();
    }

    private void ensureRunning() {
        if (!running.get()) throw new IllegalStateException("WebServices is not running.");
    }

    private static SqlParameter readParameter(Map<String, Object> row) {
        String name = value(row, "ParameterName");
        String type = value(row, "DataType");
        int maxLength = asInt(row.get("MaxLengthBytes"), 0);
        int precision = asInt(row.get("NumericPrecision"), 0);
        int scale = asInt(row.get("NumericScale"), 0);
        String formatted = formatSqlType(type, maxLength, precision, scale);
        return new SqlParameter(
                asInt(row.get("ParameterOrdinal"), 0), name, type, formatted,
                maxLength, precision, scale,
                truthy(row.get("IsOutput")), truthy(row.get("HasDefaultValue")), row.get("DefaultValue")
        );
    }

    private static String formatSqlType(String type, int maxLength, int precision, int scale) {
        String normalized = type == null ? "sql_variant" : type.toLowerCase(Locale.ROOT);
        if (List.of("nvarchar", "nchar").contains(normalized)) {
            return normalized + "(" + (maxLength < 0 ? "max" : maxLength / 2) + ")";
        }
        if (List.of("varchar", "char", "varbinary", "binary").contains(normalized)) {
            return normalized + "(" + (maxLength < 0 ? "max" : maxLength) + ")";
        }
        if (List.of("decimal", "numeric").contains(normalized)) return normalized + "(" + precision + "," + scale + ")";
        if (List.of("datetime2", "datetimeoffset", "time").contains(normalized)) return normalized + "(" + scale + ")";
        return normalized;
    }

    private static String databaseArtifactKey(String schema, String name) {
        String readable = (schema + "_" + name).replaceAll("[^A-Za-z0-9_-]", "_");
        String suffix;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest((schema + "\u0000" + name).getBytes(StandardCharsets.UTF_8));
            suffix = java.util.HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
        if (readable.length() > 48) readable = readable.substring(0, 48);
        return "db_" + readable + "_" + suffix;
    }

    private static String quoteIdentifier(String value) {
        if (value == null || value.isBlank() || value.length() > 128 || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid SQL object identifier.");
        }
        return "[" + value.replace("]", "]]" ) + "]";
    }

    private static ServiceException missingInput(Map<String, Object> input, ProcedureInfo procedure) {
        Map<String, Object> expected = new LinkedHashMap<>();
        for (SqlParameter parameter : procedure.parameters()) {
            Map<String, Object> definition = new LinkedHashMap<>();
            definition.put("type", parameter.typeLabel());
            definition.put("source", "BODY or URL");
            expected.put(parameter.name().replaceFirst("^@", ""), definition);
        }
        return new ServiceException(400, "missing_required_input",
                "A required request value is missing: " + string(input.get("name")) + ".",
                expected);
    }

    private static Map<String, Object> objectMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) return new LinkedHashMap<>();
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String value(Map<String, Object> row, String name) {
        Object result = row.get(name);
        return result == null ? "" : String.valueOf(result);
    }

    private static int asInt(Object value, int fallback) {
        if (value instanceof Number number) return number.intValue();
        try { return value == null ? fallback : Integer.parseInt(String.valueOf(value)); }
        catch (NumberFormatException exception) { return fallback; }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "The requested operation failed." : message;
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isSymbolicLink(root)) throw new IOException("Refusing to delete a symbolic link.");
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                if (Files.isSymbolicLink(path)) throw new IOException("Symbolic links are not allowed in compiler output.");
                Files.deleteIfExists(path);
            }
        }
    }

    // ---------------------------------------------------------------------
    // PUBLIC DATA CONTRACTS
    // ---------------------------------------------------------------------

    public record TestInput(Map<String, Object> parameters, String requestToken,
                            Boolean authenticationRequired) { }

    public record SqlParameter(int ordinal, String name, String dataType, String typeLabel,
                               int maxLengthBytes, int precision, int scale,
                               boolean output, boolean hasDefaultValue, Object defaultValue) { }

    public record ProcedureInfo(String schema, String name, String artifactName,
                                String modifiedAt, String activeVersion, int versionCount,
                                List<SqlParameter> parameters) {
        public Map<String, Object> toMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("schema", schema);
            result.put("name", name);
            result.put("artifactName", artifactName);
            result.put("modifiedAt", modifiedAt);
            result.put("activeVersion", activeVersion);
            result.put("versionCount", versionCount);
            result.put("versioned", activeVersion != null);
            result.put("parameters", parameters.stream().map(parameter -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ordinal", parameter.ordinal());
                row.put("name", parameter.name());
                row.put("dataType", parameter.dataType());
                row.put("type", parameter.typeLabel());
                row.put("output", parameter.output());
                row.put("hasDefaultValue", parameter.hasDefaultValue());
                row.put("defaultValue", parameter.defaultValue());
                return row;
            }).toList());
            return result;
        }
    }

    private record JavaPackageSource(String artifactName, String version, String packageName,
                                     Map<String, byte[]> files) { }

    private record JavaTrustChange(String digest, Boolean approved) { }

    private record RequestData(Map<String, Object> inputs, Map<String, Object> body,
                               Map<String, List<String>> url, byte[] rawBody, String token) { }

    private record ExecutionResult(Object value, List<String> warnings) { }

    private record ServiceMatch(ArtifactKind kind, String name, ArtifactVersion version,
                                Map<String, byte[]> files, Map<String, Object> definition) { }

    private record ProductionServiceMatch(ArtifactKind kind, String name, String version,
                                          Map<String, byte[]> files, Map<String, Object> definition) { }

    private record Access(String projectCode, HTTP.Response error) {
        private static Access success(String code) { return new Access(code, null); }
        private static Access failure(HTTP.Response error) { return new Access(null, error); }
    }

    private record RouteRegistration(String method, String path) { }

    private record CompiledModule(URLClassLoader classLoader,
                                  java.lang.reflect.Constructor<? extends JaliModule> constructor,
                                  Path compilationDirectory) implements AutoCloseable {
        @Override public void close() throws IOException {
            try {
                classLoader.close();
            } finally {
                deleteTree(compilationDirectory);
            }
        }
    }

    private static final class ProcedureBuilder {
        private final String schema;
        private final String name;
        private final List<SqlParameter> parameters = new ArrayList<>();
        private String modifiedAt = "";
        private ProcedureBuilder(String schema, String name) { this.schema = schema; this.name = name; }
    }

    private static final class ServiceException extends RuntimeException {
        private final int status;
        private final String code;
        private final Map<String, Object> expected;
        private ServiceException(int status, String code, String message) {
            this(status, code, message, null);
        }
        private ServiceException(int status, String code, String message, Map<String, Object> expected) {
            super(message); this.status = status; this.code = code; this.expected = expected;
        }
        private int status() { return status; }
        private String code() { return code; }
        private Map<String, Object> expected() { return expected; }
    }
}
