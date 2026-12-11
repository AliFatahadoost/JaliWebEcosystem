package io.jali.artifacts;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.http.HTTP;
import io.jali.projects.Projects;
import io.jali.webservices.WebServices;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * VersionControl
 *
 * HTTP application service for JaliVC.
 *
 * ArtifactStore remains the owner of immutable filesystem versions and
 * ACTIVE pointers. DependencyGraph remains the owner of dependency analysis
 * and acknowledgements. This class exposes those existing services through
 * authenticated, project-scoped HTTP endpoints; it does not introduce a
 * second repository or duplicate artifact data in SQL Server.
 *
 * Routes:
 *
 * GET  /api/projects/{projectCode}/vc/artifacts
 * GET  /api/projects/{projectCode}/vc/artifacts/{kind}/{artifactName}/versions
 * GET  /api/projects/{projectCode}/vc/artifacts/{kind}/{artifactName}/versions/{version}
 * GET  /api/projects/{projectCode}/vc/artifacts/{kind}/{artifactName}/versions/{version}/files
 * GET  /api/projects/{projectCode}/vc/artifacts/{kind}/{artifactName}/versions/{version}/file?path=...
 * POST /api/projects/{projectCode}/vc/artifacts/{kind}/{artifactName}/commit
 * POST /api/projects/{projectCode}/vc/artifacts/{kind}/{artifactName}/activate
 *
 * Permission requirements:
 * - Artifact reads: the owning module's read permission
 *   (component:read, db:read or webservice:read)
 * - Artifact commits: the owning module's write permission
 *   (component:write, db:write or webservice:write)
 * - Activations: vc:activate plus the owning module's read permission
 * - The separate Version Control navigation entry requires vc:read
 *
 * All permission checks are performed on the server. Hiding buttons in a
 * browser is not considered authorization.
 *
 * Source files are text artifacts. Individual file retrieval rejects bytes
 * that are not valid UTF-8 instead of silently corrupting them.
 *
 * The shared HTTP server allows bounded binary uploads for writable files;
 * version-control source commits retain their smaller, explicit 850 KiB cap.
 */
public final class VersionControl implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(VersionControl.class.getName());
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String BASE_ROUTE =
            "/api/projects/{projectCode}/vc";

    private static final String ARTIFACTS_ROUTE =
            BASE_ROUTE + "/artifacts";

    private static final String VERSIONS_ROUTE =
            ARTIFACTS_ROUTE + "/{kind}/{artifactName}/versions";

    private static final String VERSION_ROUTE =
            VERSIONS_ROUTE + "/{version}";

    private static final String VERSION_FILES_ROUTE =
            VERSION_ROUTE + "/files";

    private static final String VERSION_FILE_ROUTE =
            VERSION_ROUTE + "/file";

    private static final String COMMIT_ROUTE =
            ARTIFACTS_ROUTE + "/{kind}/{artifactName}/commit";

    private static final String ACTIVATE_ROUTE =
            ARTIFACTS_ROUTE + "/{kind}/{artifactName}/activate";

    private static final int DEFAULT_ARTIFACT_LIMIT = 100;
    private static final int MAX_ARTIFACT_LIMIT = 200;
    private static final int MAX_COMMIT_FILES = 64;
    private static final long MAX_COMMIT_SOURCE_BYTES = 850L * 1024L;

    private final ArtifactStore artifactStore;
    private final Projects projects;
    private final Authentication authentication;
    private final Authorization authorization;
    private final WebServices webServices;
    private final ArtifactIndex artifactIndex;
    private final Database database;

    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile HTTP http;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    /**
     * Creates the JaliVC HTTP service.
     *
     * @param artifactStore immutable filesystem artifact repository
     * @param projects project registry
     * @param authentication session resolver
     * @param authorization project permission checker
     */
    public VersionControl(
            ArtifactStore artifactStore,
            Projects projects,
            Authentication authentication,
            Authorization authorization
    ) {
        this(artifactStore, projects, authentication, authorization, null, null, null);
    }

    public VersionControl(
            ArtifactStore artifactStore,
            Projects projects,
            Authentication authentication,
            Authorization authorization,
            WebServices webServices
    ) {
        this(artifactStore, projects, authentication, authorization, webServices, null, null);
    }

    public VersionControl(
            ArtifactStore artifactStore,
            Projects projects,
            Authentication authentication,
            Authorization authorization,
            WebServices webServices,
            ArtifactIndex artifactIndex
    ) {
        this(artifactStore, projects, authentication, authorization, webServices, artifactIndex, null);
    }

    public VersionControl(
            ArtifactStore artifactStore,
            Projects projects,
            Authentication authentication,
            Authorization authorization,
            WebServices webServices,
            ArtifactIndex artifactIndex,
            Database database
    ) {
        this.artifactStore = Objects.requireNonNull(artifactStore, "ArtifactStore is required.");
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
        this.webServices = webServices;
        this.artifactIndex = artifactIndex;
        this.database = database;
    }

    /** Registers the project-scoped JaliVC HTTP routes. */
    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        if (!projects.isRunning()
                || !artifactStore.isRunning()
                || !authentication.isRunning()
                || !authorization.isRunning()
                || (artifactIndex != null && !artifactIndex.isRunning())
                || (database != null && !database.isRunning())) {
            running.set(false);
            throw new IllegalStateException(
                    "Projects, ArtifactStore, Authentication and Authorization "
                            + "must be running before VersionControl."
            );
        }

        HTTP sharedHttp = core.http();
        List<RouteRegistration> added = new ArrayList<>();

        try {
            register(sharedHttp, added, "GET", ARTIFACTS_ROUTE,
                    this::handleListArtifacts);
            register(sharedHttp, added, "GET", VERSIONS_ROUTE,
                    this::handleListVersions);
            register(sharedHttp, added, "GET", VERSION_ROUTE,
                    this::handleGetVersion);
            register(sharedHttp, added, "GET", VERSION_FILES_ROUTE,
                    this::handleListVersionFiles);
            register(sharedHttp, added, "GET", VERSION_FILE_ROUTE,
                    this::handleGetVersionFile);
            register(sharedHttp, added, "POST", COMMIT_ROUTE,
                    this::handleCommit);
            register(sharedHttp, added, "POST", ACTIVATE_ROUTE,
                    this::handleActivate);

            this.http = sharedHttp;
            this.registeredRoutes = List.copyOf(added);

            LOGGER.info("JaliVC HTTP service initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(sharedHttp, added);
            this.http = null;
            this.registeredRoutes = List.of();
            running.set(false);
            throw exception;
        }
    }

    /** Removes only routes registered by this subsystem. */
    @Override
    public synchronized void stop() {
        running.set(false);

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            removeRoutes(sharedHttp, registeredRoutes);
        }

        registeredRoutes = List.of();
    }

    /** Returns whether the JaliVC HTTP service is active. */
    public boolean isRunning() {
        return running.get();
    }

    private static void register(
            HTTP sharedHttp,
            List<RouteRegistration> added,
            String method,
            String path,
            HTTP.Handler handler
    ) {
        sharedHttp.route(method, path, handler);
        added.add(new RouteRegistration(method, path));
    }

    private static void removeRoutes(
            HTTP sharedHttp,
            List<RouteRegistration> registrations
    ) {
        for (int index = registrations.size() - 1; index >= 0; index--) {
            RouteRegistration route = registrations.get(index);
            sharedHttp.removeRoute(route.method(), route.path());
        }
    }

    // ============================================================
    // ARTIFACT LISTING
    // ============================================================

    private HTTP.Response handleListArtifacts(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");

        try {
            int limit = parseBoundedInt(
                    request.queryParam("limit"),
                    DEFAULT_ARTIFACT_LIMIT,
                    1,
                    MAX_ARTIFACT_LIMIT
            );
            int offset = parseBoundedInt(
                    request.queryParam("offset"),
                    0,
                    0,
                    100000
            );

            String search = normalizeSearch(request.queryParam("search"));
            String kindFilter = request.queryParam("kind");

            List<ArtifactStore.ArtifactKind> kinds = new ArrayList<>();
            boolean explicitKind = kindFilter != null && !kindFilter.isBlank()
                    && !kindFilter.equalsIgnoreCase("all");
            if (explicitKind) {
                ArtifactStore.ArtifactKind requestedKind = ArtifactStore.ArtifactKind.fromId(kindFilter);
                if (!hasArtifactMetadataPermission(session, projectCode, requestedKind)) {
                    return forbidden();
                }
                kinds.add(requestedKind);
            } else {
                for (ArtifactStore.ArtifactKind candidate : ArtifactStore.ArtifactKind.values()) {
                    if (hasArtifactMetadataPermission(session, projectCode, candidate)) {
                        kinds.add(candidate);
                    }
                }
                if (kinds.isEmpty() && !hasPermission(session, projectCode, "vc:read")) {
                    return forbidden();
                }
            }

            List<ArtifactEntry> all = new ArrayList<>();
            for (ArtifactStore.ArtifactKind kind : kinds) {
                for (String name : artifactStore.listArtifacts(projectCode, kind)) {
                    if (search != null
                            && !name.toLowerCase(java.util.Locale.ROOT)
                                    .contains(search)) {
                        continue;
                    }

                    List<ArtifactStore.ArtifactVersion> versions =
                            artifactStore.listVersions(projectCode, kind, name);
                    Optional<ArtifactStore.ArtifactVersion> active =
                            versions.stream()
                                    .filter(ArtifactStore.ArtifactVersion::active)
                                    .findFirst();

                    all.add(new ArtifactEntry(
                            kind.id(),
                            name,
                            active.map(ArtifactStore.ArtifactVersion::version).orElse(null),
                            versions.size(),
                            active.orElse(null)
                    ));
                }
            }

            all.sort((first, second) -> {
                int kindOrder = first.kind().compareToIgnoreCase(second.kind());
                return kindOrder != 0
                        ? kindOrder
                        : first.name().compareToIgnoreCase(second.name());
            });

            int total = all.size();
            int from = Math.min(offset, total);
            int to = Math.min(from + limit, total);
            List<ArtifactEntry> page = List.copyOf(all.subList(from, to));

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", projectCode,
                    "artifacts", page,
                    "total", total,
                    "limit", limit,
                    "offset", offset,
                    "hasMore", to < total
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_artifact_query", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to list project artifacts.", exception);
            return internalError("artifact_listing_failed");
        }
    }

    // ============================================================
    // VERSION HISTORY
    // ============================================================

    private HTTP.Response handleListVersions(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");

        try {
            ArtifactStore.ArtifactKind kind = resolveKind(request);
            if (!hasArtifactMetadataPermission(session, projectCode, kind)) {
                return forbidden();
            }
            String artifactName = request.pathParam("artifactName");
            int limit = parseBoundedInt(
                    request.queryParam("limit"),
                    50,
                    1,
                    200
            );
            int offset = parseBoundedInt(
                    request.queryParam("offset"),
                    0,
                    0,
                    1000000
            );
            List<ArtifactStore.ArtifactVersion> allVersions =
                    artifactStore.listVersions(projectCode, kind, artifactName);
            int total = allVersions.size();
            int from = Math.min(offset, total);
            int to = Math.min(from + limit, total);
            List<ArtifactStore.ArtifactVersion> versions =
                    List.copyOf(allVersions.subList(from, to));

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", projectCode,
                    "kind", kind.id(),
                    "artifactName", artifactName,
                    "versions", versions,
                    "total", total,
                    "limit", limit,
                    "offset", offset,
                    "hasMore", to < total
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_artifact_identity", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to list artifact versions.", exception);
            return internalError("version_listing_failed");
        }
    }

    private HTTP.Response handleGetVersion(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");

        try {
            ArtifactStore.ArtifactKind kind = resolveKind(request);
            if (!hasArtifactMetadataPermission(session, projectCode, kind)) {
                return forbidden();
            }
            String artifactName = request.pathParam("artifactName");
            String version = request.pathParam("version");

            Optional<ArtifactStore.ArtifactVersion> result =
                    artifactStore.getVersion(projectCode, kind, artifactName, version);

            if (result.isEmpty()) {
                return notFound("version_not_found");
            }

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "version", result.get()
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_artifact_identity", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to retrieve artifact version.", exception);
            return internalError("version_read_failed");
        }
    }

    // ============================================================
    // VERSION FILES
    // ============================================================

    private HTTP.Response handleListVersionFiles(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");

        try {
            ArtifactStore.ArtifactKind kind = resolveKind(request);
            if (!hasArtifactReadPermission(session, projectCode, kind)) {
                return forbidden();
            }
            String artifactName = request.pathParam("artifactName");
            String version = request.pathParam("version");

            Optional<ArtifactStore.ArtifactVersion> artifact =
                    artifactStore.getVersion(projectCode, kind, artifactName, version);

            if (artifact.isEmpty()) {
                return notFound("version_not_found");
            }

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "projectCode", projectCode,
                    "kind", kind.id(),
                    "artifactName", artifactName,
                    "version", version,
                    "files", artifact.get().files(),
                    "fileCount", artifact.get().files().size()
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_artifact_identity", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to list artifact files.", exception);
            return internalError("artifact_files_listing_failed");
        }
    }

    private HTTP.Response handleGetVersionFile(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");

        try {
            ArtifactStore.ArtifactKind kind = resolveKind(request);
            if (!hasArtifactReadPermission(session, projectCode, kind)) {
                return forbidden();
            }
            String artifactName = request.pathParam("artifactName");
            String version = request.pathParam("version");
            String requestedPath = request.queryParam("path");

            if (requestedPath == null || requestedPath.isBlank()) {
                return badRequest("file_path_required", "A relative source file path is required.");
            }

            Map<String, byte[]> files = artifactStore.readFiles(
                    projectCode,
                    kind,
                    artifactName,
                    version
            );

            byte[] content = files.get(requestedPath);
            if (content == null) {
                return notFound("artifact_file_not_found");
            }

            String text = decodeUtf8(content);
            return HTTP.Response.text(200, text)
                    .withHeader("Cache-Control", "no-store")
                    .withHeader("X-Content-Type-Options", "nosniff");
        } catch (CharacterCodingException exception) {
            return HTTP.Response.json(415, Map.of(
                    "error", "unsupported_file_encoding",
                    "message", "This JaliVC endpoint currently serves UTF-8 text source files only."
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_artifact_identity", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to read artifact source file.", exception);
            return internalError("artifact_file_read_failed");
        }
    }

    // ============================================================
    // COMMIT
    // ============================================================

    private HTTP.Response handleCommit(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");

        CommitInput input;
        try {
            input = request.json(CommitInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_commit_request", "A valid JSON commit request is required.");
        }

        try {
            ArtifactStore.ArtifactKind kind = resolveKind(request);
            if (!hasArtifactWritePermission(session, projectCode, kind)) {
                return forbidden();
            }
            String artifactName = request.pathParam("artifactName");

            validateCommitInput(input);

            Map<String, byte[]> files = new LinkedHashMap<>();
            long totalBytes = 0;
            for (Map.Entry<String, String> entry : input.files().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    return badRequest("invalid_commit_file", "File names and contents cannot be null.");
                }

                byte[] content = entry.getValue().getBytes(StandardCharsets.UTF_8);
                totalBytes += content.length;
                if (totalBytes > MAX_COMMIT_SOURCE_BYTES) {
                    return HTTP.Response.json(413, Map.of(
                            "error", "commit_payload_too_large",
                            "message", "The source payload is limited to 850 KiB per commit in this HTTP version."
                    ));
                }
                files.put(entry.getKey(), content);
            }

            // JaliUtils is a standard helper in every user-authored Java
            // module/package. Enforce the import at the API boundary as well
            // as in the browser editor so direct API clients cannot bypass it.
            if (kind == ArtifactStore.ArtifactKind.JAVA_MODULE
                    || kind == ArtifactStore.ArtifactKind.JAVA_PACKAGE) {
                ensureJaliUtilsImports(files);
            }

            // Enforce the Page/Component folder contract at the API boundary,
            // not only in the browser UI. A Page or Component version is one
            // source folder with exactly one HTML entry point and any number
            // of associated CSS/JavaScript files.
            validateArtifactFolderContract(kind, files);

            List<ArtifactStore.ArtifactDependency> dependencies =
                    new ArrayList<>();
            if (input.dependencies() != null) {
                for (DependencyInput dependency : input.dependencies()) {
                    if (dependency == null) {
                        return badRequest("invalid_dependency", "Dependency entries cannot be null.");
                    }
                    dependencies.add(new ArtifactStore.ArtifactDependency(
                            ArtifactStore.ArtifactKind.fromId(dependency.kind()),
                            dependency.name(),
                            dependency.version()
                    ));
                }
            }

            // Web Service definitions are validated by their runtime before a
            // version is published. Easy Web Services receive an engine-built,
            // exact procedure-version edge; Java Modules receive exact
            // custom-package version edges from module.json. Callers cannot
            // forge either dependency set.
            if (kind == ArtifactStore.ArtifactKind.EASY_WEBSERVICE
                    || kind == ArtifactStore.ArtifactKind.JAVA_MODULE
                    || kind == ArtifactStore.ArtifactKind.JAVA_PACKAGE
                    || kind == ArtifactStore.ArtifactKind.JAVASCRIPT_LIBRARY
                    || kind == ArtifactStore.ArtifactKind.CSS_LIBRARY
                    || kind == ArtifactStore.ArtifactKind.PAGE
                    || kind == ArtifactStore.ArtifactKind.COMPONENT) {
                if (webServices == null || !webServices.isRunning()) {
                    return HTTP.Response.json(503, Map.of(
                            "error", "webservices_unavailable",
                            "message", "The Stage Web Services subsystem is not available."
                    ));
                }
                List<ArtifactStore.ArtifactDependency> validatedDependencies =
                        webServices.validateAndBuildDependencies(projectCode, kind, artifactName, files);
                // For UI artifacts, the server derives the complete dependency
                // set from the committed HTML/CSS/JS and the active Component and
                // shared-library definitions. Never merge browser-supplied edges
                // with these generated edges: the same Component/library can be
                // reported by both sources, producing duplicate or contradictory
                // pins and causing ArtifactStore to reject the commit.
                dependencies.clear();
                dependencies.addAll(validatedDependencies);
            }

            ArtifactStore.CommitRequest commitRequest =
                    new ArtifactStore.CommitRequest(
                            input.message(),
                            input.purpose(),
                            session.userId(),
                            session.displayName() == null
                                    ? session.username()
                                    : session.displayName(),
                            files,
                            dependencies
                    );

            boolean activate = kind != ArtifactStore.ArtifactKind.JAVA_MODULE;
            ArtifactStore.ArtifactVersion committed;
            if (activate) {
                committed = artifactStore.commit(projectCode, kind, artifactName, commitRequest);
            } else if (input.parentVersion() != null && !input.parentVersion().isBlank()) {
                String parentVersion = input.parentVersion().strip();
                if (artifactStore.getVersion(projectCode, kind, artifactName, parentVersion).isEmpty()) {
                    return badRequest("java_parent_version_not_found", "The Java version used as the base for this edit no longer exists.");
                }
                committed = artifactStore.commitInactive(projectCode, kind, artifactName, commitRequest, parentVersion);
            } else {
                committed = artifactStore.commitInactive(projectCode, kind, artifactName, commitRequest);
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", activate ? "Artifact version committed."
                    : "Java Module committed. The owner reviews this version in Version Control before Stage activation.");
            response.put("version", committed);
            response.put("stageUpdatedAutomatically", activate);
            response.put("indexSync", synchronizeArtifactIndex(projectCode));
            return HTTP.Response.json(201, response);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_commit_request", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Artifact commit failed.", exception);
            return internalError("artifact_commit_failed");
        }
    }

    // ============================================================
    // ACTIVATE VERSION
    // ============================================================

    private HTTP.Response handleActivate(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "vc:activate")) {
            return forbidden();
        }

        ActivateInput input;
        try {
            input = request.json(ActivateInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_activation_request", "A JSON activation request is required.");
        }

        try {
            if (input.version() == null || input.version().isBlank()) {
                return badRequest("version_required", "A version identifier is required.");
            }

            ArtifactStore.ArtifactKind kind = resolveKind(request);
            if (!hasArtifactMetadataPermission(session, projectCode, kind)) {
                return forbidden();
            }
            String artifactName = request.pathParam("artifactName");

            String requestedVersion = input.version().trim();
            ArtifactStore.ArtifactVersion requestedArtifact = artifactStore.getVersion(
                    projectCode, kind, artifactName, requestedVersion).orElse(null);
            if (requestedArtifact == null) {
                return notFound("artifact_version_not_found");
            }
            if (kind == ArtifactStore.ArtifactKind.JAVA_MODULE) {
                if (!session.administrator()) return forbidden();
                if (webServices == null || !webServices.isRunning()) return internalError("webservices_unavailable");
                if (!webServices.isJavaVersionTrusted(projectCode, artifactName, requestedVersion,
                        Database.Environment.STAGE)) {
                    return HTTP.Response.json(409, Map.of(
                            "error", "java_module_owner_approval_required",
                            "message", "Approve this exact Java Module version for Stage in Version Control before activating it."
                    ));
                }
            }
            String currentVersion = artifactStore.getActiveVersion(projectCode, kind, artifactName).orElse(null);
            boolean databaseSchemaApplied = false;
            if (!Objects.equals(currentVersion, requestedVersion) && isDatabaseArtifact(kind)) {
                if (database == null || !database.isRunning()) {
                    return HTTP.Response.json(503, Map.of(
                            "success", false,
                            "error", "stage_database_unavailable",
                            "message", "The Stage database service is unavailable; the database artifact ACTIVE pointer was not changed."
                    ));
                }
                if (!authorization.hasPermission(session, projectCode, "db:execute")) {
                    return forbidden();
                }
                String unsupported = databaseVersionActivationBlocker(projectCode, kind, artifactName, requestedVersion);
                if (unsupported != null) {
                    return HTTP.Response.json(409, Map.of(
                            "success", false,
                            "error", "database_version_restore_requires_migration",
                            "message", unsupported,
                            "kind", kind.id(),
                            "artifactName", artifactName,
                            "requestedVersion", requestedVersion
                    ));
                }
                databaseSchemaApplied = applyHistoricalDatabaseVersion(projectCode, kind, artifactName, requestedVersion);
            }

            artifactStore.activateVersion(
                    projectCode,
                    kind,
                    artifactName,
                    requestedVersion
            );

            Optional<ArtifactStore.ArtifactVersion> active =
                    artifactStore.getActiveArtifact(projectCode, kind, artifactName);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", "Artifact version activated. Stage now serves this ACTIVE version.");
            response.put("activeVersion", active.orElseThrow());
            response.put("stageUpdatedAutomatically", true);
            if (isDatabaseArtifact(kind)) response.put("stageDatabaseDefinitionApplied", databaseSchemaApplied);
            response.put("indexSync", synchronizeArtifactIndex(projectCode));
            return HTTP.Response.json(response);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_activation_request", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Artifact activation failed.", exception);
            return internalError("artifact_activation_failed");
        }
    }

    private static boolean isDatabaseArtifact(ArtifactStore.ArtifactKind kind) {
        return kind == ArtifactStore.ArtifactKind.DATABASE_SCRIPT
                || kind == ArtifactStore.ArtifactKind.TABLE
                || kind == ArtifactStore.ArtifactKind.PROCEDURE
                || kind == ArtifactStore.ArtifactKind.VIEW
                || kind == ArtifactStore.ArtifactKind.FUNCTION;
    }

    /**
     * Historical programmable-object versions can be applied safely with
     * CREATE OR ALTER. A Table rollback is intentionally blocked until Jali
     * has a previewable, data-preserving schema diff; changing its ACTIVE
     * pointer without changing SQL Server would be misleading.
     */
    private String databaseVersionActivationBlocker(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName,
            String version
    ) {
        Map<String, byte[]> files = artifactStore.readFiles(projectCode, kind, artifactName, version);
        Map<String, Object> metadata = readDatabaseMetadata(files);
        if (kind == ArtifactStore.ArtifactKind.TABLE) {
            return "Historical Table activation is blocked because it may require dropping or narrowing columns and could destroy Stage rows. Use a forward Table migration for now; a data-preserving schema restore workflow is required before Table rollback can be enabled.";
        }
        if (kind == ArtifactStore.ArtifactKind.DATABASE_SCRIPT) {
            String objectType = stringValue(metadata.get("objectType"));
            if (!"SCHEMA".equalsIgnoreCase(objectType) || files.get("script.sql") == null) {
                return "This generic database script is not a supported schema-only artifact. Only versioned CREATE SCHEMA definitions can be re-applied automatically.";
            }
            return null;
        }
        if (kind == ArtifactStore.ArtifactKind.PROCEDURE
                || kind == ArtifactStore.ArtifactKind.VIEW
                || kind == ArtifactStore.ArtifactKind.FUNCTION) {
            if (Boolean.parseBoolean(String.valueOf(metadata.get("deleted")))) {
                if (isBlank(metadata.get("schema")) || isBlank(metadata.get("objectName"))) {
                    return "The historical deletion record does not contain a valid schema and object name.";
                }
                return null;
            }
            if (files.get("definition.sql") == null) {
                return "The selected historical database object version has no definition.sql source to restore.";
            }
            return null;
        }
        return null;
    }

    private boolean applyHistoricalDatabaseVersion(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName,
            String version
    ) {
        Map<String, byte[]> files = artifactStore.readFiles(projectCode, kind, artifactName, version);
        Map<String, Object> metadata = readDatabaseMetadata(files);
        boolean deleted = Boolean.parseBoolean(String.valueOf(metadata.get("deleted")));

        if (kind == ArtifactStore.ArtifactKind.DATABASE_SCRIPT) {
            String schema = stringValue(metadata.get("schema"));
            byte[] script = files.get("script.sql");
            if (isBlank(schema) || script == null) {
                throw new IllegalArgumentException("The selected Schema version is missing its schema name or script.sql.");
            }
            List<Map<String, Object>> exists = database.queryProject(projectCode, Database.Environment.STAGE, 1,
                    "SELECT COUNT(*) AS ObjectCount FROM sys.schemas WHERE name = ?", schema);
            if (!exists.isEmpty() && numericValue(exists.get(0).get("ObjectCount")) > 0) return false;
            database.executeProjectScriptBatches(projectCode, Database.Environment.STAGE,
                    splitSqlBatches(new String(script, StandardCharsets.UTF_8)), 50);
            return true;
        }

        String schema = stringValue(metadata.get("schema"));
        String objectName = stringValue(metadata.get("objectName"));
        if (isBlank(schema) || isBlank(objectName)) {
            throw new IllegalArgumentException("The selected database object version is missing its schema or object name metadata.");
        }
        String qualified = quoteSqlIdentifier(schema) + "." + quoteSqlIdentifier(objectName);
        if (deleted) {
            String type = switch (kind) {
                case PROCEDURE -> "PROCEDURE";
                case VIEW -> "VIEW";
                case FUNCTION -> "FUNCTION";
                default -> throw new IllegalArgumentException("Unsupported historical database deletion type.");
            };
            database.executeProjectScriptBatches(projectCode, Database.Environment.STAGE,
                    List.of("DROP " + type + " IF EXISTS " + qualified), 50);
            return true;
        }

        byte[] source = files.get("definition.sql");
        if (source == null) throw new IllegalArgumentException("The selected database object version has no definition.sql.");
        String sql = new String(source, StandardCharsets.UTF_8);
        List<String> batches = splitSqlBatches(sql);
        boolean foundDefinition = false;
        List<String> restored = new ArrayList<>();
        for (String batch : batches) {
            String transformed = normalizeCreateOrAlter(batch, kind);
            if (!transformed.equals(batch)) foundDefinition = true;
            if (containsProgrammableDdlHeader(transformed, kind)) foundDefinition = true;
            restored.add(transformed);
        }
        if (!foundDefinition) {
            throw new IllegalArgumentException("The historical SQL source does not contain a supported CREATE/ALTER definition for " + kind.id() + ".");
        }
        for (String batch : restored) {
            if (Pattern.compile("(?i)\\b(?:USE\\s+|CREATE\\s+DATABASE\\b)").matcher(
                    batch.replaceAll("(?m)--.*$", " ").replaceAll("(?s)/\\*.*?\\*/", " ")).find()) {
                throw new IllegalArgumentException("Historical database source cannot switch databases or create another database.");
            }
        }
        database.executeProjectScriptBatches(projectCode, Database.Environment.STAGE, restored, 50);
        return true;
    }

    private static Map<String, Object> readDatabaseMetadata(Map<String, byte[]> files) {
        byte[] bytes = files.get("object.json");
        if (bytes == null) bytes = files.get("execution.json");
        if (bytes == null) return Map.of();
        try {
            return JSON.readValue(bytes, new TypeReference<Map<String, Object>>() { });
        } catch (IOException exception) {
            throw new IllegalArgumentException("Database artifact metadata is unreadable.", exception);
        }
    }

    private static String normalizeCreateOrAlter(String sql, ArtifactStore.ArtifactKind kind) {
        String token = switch (kind) {
            case PROCEDURE -> "PROCEDURE";
            case VIEW -> "VIEW";
            case FUNCTION -> "FUNCTION";
            default -> null;
        };
        if (token == null) return sql;
        Pattern header = Pattern.compile("(?is)(CREATE\\s+(?:OR\\s+ALTER\\s+)?|ALTER\\s+)(PROCEDURE|PROC|VIEW|FUNCTION)\\b");
        Matcher matcher = header.matcher(sql);
        if (!matcher.find()) return sql;
        String replacement = "CREATE OR ALTER " + token;
        return matcher.replaceFirst(Matcher.quoteReplacement(replacement));
    }

    private static boolean containsProgrammableDdlHeader(String sql, ArtifactStore.ArtifactKind kind) {
        String token = switch (kind) {
            case PROCEDURE -> "(?:PROCEDURE|PROC)";
            case VIEW -> "VIEW";
            case FUNCTION -> "FUNCTION";
            default -> "(?!)";
        };
        return Pattern.compile("(?is)\\bCREATE\\s+(?:OR\\s+ALTER\\s+)?" + token + "\\b").matcher(sql).find();
    }

    private static List<String> splitSqlBatches(String sql) {
        List<String> batches = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\\R", -1)) {
            if (line.trim().matches("(?i)^GO(?:\\s+\\d+)?$")) {
                if (!current.toString().isBlank()) batches.add(current.toString());
                current.setLength(0);
            } else {
                current.append(line).append('\n');
            }
        }
        if (!current.toString().isBlank()) batches.add(current.toString());
        return batches;
    }

    private static String quoteSqlIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank() || identifier.length() > 128) {
            throw new IllegalArgumentException("A valid SQL identifier is required.");
        }
        return "[" + identifier.replace("]", "]]" ) + "]";
    }

    private static boolean isBlank(Object value) {
        return value == null || value.toString().isBlank();
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private static long numericValue(Object value) {
        if (value instanceof Number number) return number.longValue();
        try { return value == null ? 0L : Long.parseLong(value.toString()); }
        catch (NumberFormatException ignored) { return 0L; }
    }

    private Map<String, Object> synchronizeArtifactIndex(String projectCode) {
        if (artifactIndex == null) {
            return Map.of("successful", false, "message", "Artifact index synchronization is not connected.");
        }
        try {
            ArtifactIndex.IndexReport report = artifactIndex.synchronizeProject(projectCode);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("successful", report.successful());
            result.put("indexedVersions", report.indexedVersions());
            result.put("indexedDependencies", report.indexedDependencies());
            result.put("completedAt", report.completedAt() == null ? null : report.completedAt().toString());
            result.put("error", report.error());
            return result;
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Artifact committed/activated but metadata index synchronization failed for " + projectCode + ".", exception);
            return Map.of("successful", false, "message", "Artifact was saved, but metadata index synchronization failed. Deployment planning remains blocked until the index is rebuilt.");
        }
    }

    // ============================================================
    // AUTHORIZATION AND VALIDATION
    // ============================================================

    private Session requireSession(HTTP.Request request) {
        return authentication.currentSession(request);
    }

    private boolean hasPermission(
            Session session,
            String projectCode,
            String permission
    ) {
        if (projectCode == null || projectCode.isBlank()) {
            return false;
        }
        return authorization.hasPermission(session, projectCode, permission);
    }

    /**
     * VC read grants access to version-control metadata (artifact names,
     * versions, authors, messages and activation state), but never to the
     * underlying source bodies. A module-specific read grant is required
     * for the file-list and file-content endpoints below.
     */
    private boolean hasArtifactMetadataPermission(
            Session session,
            String projectCode,
            ArtifactStore.ArtifactKind kind
    ) {
        return hasPermission(session, projectCode, "vc:read")
                || hasArtifactReadPermission(session, projectCode, kind);
    }

    /** Source file bodies are protected by the owning module permission. */
    private boolean hasArtifactReadPermission(
            Session session,
            String projectCode,
            ArtifactStore.ArtifactKind kind
    ) {
        return hasPermission(session, projectCode, modulePermission(kind, false));
    }

    private boolean hasArtifactWritePermission(
            Session session,
            String projectCode,
            ArtifactStore.ArtifactKind kind
    ) {
        return hasPermission(session, projectCode, modulePermission(kind, true));
    }

    private static String modulePermission(
            ArtifactStore.ArtifactKind kind,
            boolean write
    ) {
        String action = write ? "write" : "read";
        return switch (kind) {
            case PAGE, COMPONENT, JAVASCRIPT_LIBRARY, CSS_LIBRARY -> "component:" + action;
            case TABLE, PROCEDURE, VIEW, FUNCTION, DATABASE_SCRIPT -> "db:" + action;
            case EASY_WEBSERVICE, JAVA_MODULE, JAVA_PACKAGE -> "webservice:" + action;
        };
    }

    private static ArtifactStore.ArtifactKind resolveKind(HTTP.Request request) {
        String kind = request.pathParam("kind");
        return ArtifactStore.ArtifactKind.fromId(kind);
    }

    private static void ensureJaliUtilsImports(Map<String, byte[]> files) {
        files.replaceAll((path, bytes) -> {
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(".java") || bytes == null) {
                return bytes;
            }
            String source = new String(bytes, StandardCharsets.UTF_8);
            if (Pattern.compile("(?m)^\\s*import\\s+io\\.jali\\.utils\\.(?:JaliUtils|\\*)\\s*;").matcher(source).find()) {
                return bytes;
            }
            Matcher packageLine = Pattern.compile("(?m)^(\\s*package\\s+[^;]+;)").matcher(source);
            String updated = packageLine.find()
                    ? packageLine.replaceFirst(Matcher.quoteReplacement(packageLine.group(1)
                            + "\n\nimport io.jali.utils.JaliUtils;"))
                    : "import io.jali.utils.JaliUtils;\n\n" + source;
            return updated.getBytes(StandardCharsets.UTF_8);
        });
    }

    private static void validateArtifactFolderContract(
            ArtifactStore.ArtifactKind kind,
            Map<String, byte[]> files
    ) {
        String kindId = kind.id();
        if (!"page".equalsIgnoreCase(kindId)
                && !"component".equalsIgnoreCase(kindId)) {
            return;
        }

        long htmlEntryPoints = files.keySet().stream()
                .filter(Objects::nonNull)
                .map(path -> path.toLowerCase(Locale.ROOT))
                .filter(path -> path.endsWith(".html") || path.endsWith(".htm"))
                .count();

        if (htmlEntryPoints != 1) {
            throw new IllegalArgumentException(
                    "A Page or Component source folder must contain exactly one HTML entry point."
            );
        }
    }

    private static void validateCommitInput(CommitInput input) {
        if (input == null) {
            throw new IllegalArgumentException("Commit request is required.");
        }
        if (input.message() == null
                || input.message().isBlank()
                || input.message().length() > 500) {
            throw new IllegalArgumentException("Commit message must contain 1 to 500 characters.");
        }
        if (input.purpose() == null
                || input.purpose().isBlank()
                || input.purpose().length() > 16000) {
            throw new IllegalArgumentException("Artifact purpose must contain 1 to 16000 characters.");
        }
        if (input.files() == null || input.files().isEmpty()) {
            throw new IllegalArgumentException("At least one source file is required.");
        }
        if (input.files().size() > MAX_COMMIT_FILES) {
            throw new IllegalArgumentException("A commit can contain at most 64 source files in this API.");
        }
        if (input.dependencies() != null && input.dependencies().size() > 128) {
            throw new IllegalArgumentException("A commit can declare at most 128 dependencies.");
        }
    }

    private static String normalizeSearch(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        if (search.length() > 120) {
            throw new IllegalArgumentException("Search text is too long.");
        }
        return search.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static int parseBoundedInt(
            String value,
            int fallback,
            int minimum,
            int maximum
    ) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < minimum || parsed > maximum) {
                throw new IllegalArgumentException(
                        "Query parameter must be between " + minimum + " and " + maximum + "."
                );
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid numeric query parameter.");
        }
    }

    private static String decodeUtf8(byte[] content) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(content))
                .toString();
    }

    private static String safeMessage(IllegalArgumentException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank()
                ? "The request contains invalid values."
                : message;
    }

    // ============================================================
    // HTTP RESPONSES
    // ============================================================

    private static HTTP.Response unauthorized() {
        return HTTP.Response.json(401, Map.of("error", "unauthorized"));
    }

    private static HTTP.Response passwordChangeRequired() {
        return HTTP.Response.json(403, Map.of("error", "password_change_required"));
    }

    private static HTTP.Response forbidden() {
        return HTTP.Response.json(403, Map.of("error", "permission_denied"));
    }

    private static HTTP.Response notFound(String code) {
        return HTTP.Response.json(404, Map.of("error", code));
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of(
                "error", code,
                "message", message
        ));
    }

    private static HTTP.Response internalError(String code) {
        return HTTP.Response.json(500, Map.of("error", code));
    }

    private static HTTP.Response artifactFailure(ArtifactStore.ArtifactException exception) {
        String code = exception.code();
        int status = switch (code) {
            case "project_not_found", "version_not_found", "active_version_missing" -> 404;
            case "permission_denied" -> 403;
            case "version_collision" -> 409;
            default -> 400;
        };
        return HTTP.Response.json(status, Map.of(
                "error", code,
                "message", exception.getMessage() == null
                        ? "The artifact operation failed."
                        : exception.getMessage()
        ));
    }

    // ============================================================
    // REQUEST MODELS
    // ============================================================

    /** JSON payload for a new immutable artifact version. */
    public record CommitInput(
            String message,
            String purpose,
            Map<String, String> files,
            List<DependencyInput> dependencies,
            String parentVersion
    ) {
    }

    /** One version-pinned artifact dependency in a commit payload. */
    public record DependencyInput(
            String kind,
            String name,
            String version
    ) {
    }

    /** JSON payload for changing the artifact's ACTIVE pointer. */
    public record ActivateInput(
            String version
    ) {
    }

    // ============================================================
    // RESPONSE MODELS
    // ============================================================

    /** One artifact in the project-level Version Control listing. */
    public record ArtifactEntry(
            String kind,
            String name,
            String activeVersion,
            int versionCount,
            ArtifactStore.ArtifactVersion active
    ) {
    }

    private record RouteRegistration(
            String method,
            String path
    ) {
    }
}
