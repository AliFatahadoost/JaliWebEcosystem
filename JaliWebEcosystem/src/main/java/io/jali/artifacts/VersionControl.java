package io.jali.artifacts;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.projects.Projects;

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
 * The shared HTTP server currently has a 1 MiB request-body limit. This
 * service deliberately caps the total UTF-8 source payload of a single
 * commit below that limit. Larger uploads need a separate bounded/chunked
 * upload protocol rather than increasing the global HTTP limit casually.
 */
public final class VersionControl implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(VersionControl.class.getName());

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
        this.artifactStore = Objects.requireNonNull(
                artifactStore,
                "ArtifactStore is required."
        );
        this.projects = Objects.requireNonNull(
                projects,
                "Projects is required."
        );
        this.authentication = Objects.requireNonNull(
                authentication,
                "Authentication is required."
        );
        this.authorization = Objects.requireNonNull(
                authorization,
                "Authorization is required."
        );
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
                || !authorization.isRunning()) {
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

            ArtifactStore.ArtifactVersion committed = artifactStore.commit(
                    projectCode,
                    kind,
                    artifactName,
                    commitRequest
            );

            return HTTP.Response.json(201, Map.of(
                    "success", true,
                    "message", "Artifact version committed.",
                    "version", committed
            ));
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

            artifactStore.activateVersion(
                    projectCode,
                    kind,
                    artifactName,
                    input.version()
            );

            Optional<ArtifactStore.ArtifactVersion> active =
                    artifactStore.getActiveArtifact(projectCode, kind, artifactName);

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "message", "Artifact version activated.",
                    "activeVersion", active.orElseThrow()
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_activation_request", safeMessage(exception));
        } catch (ArtifactStore.ArtifactException exception) {
            return artifactFailure(exception);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Artifact activation failed.", exception);
            return internalError("artifact_activation_failed");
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
            case PAGE, COMPONENT -> "component:" + action;
            case TABLE, PROCEDURE, VIEW, FUNCTION, DATABASE_SCRIPT -> "db:" + action;
            case EASY_WEBSERVICE, JAVA_MODULE -> "webservice:" + action;
        };
    }

    private static ArtifactStore.ArtifactKind resolveKind(HTTP.Request request) {
        String kind = request.pathParam("kind");
        return ArtifactStore.ArtifactKind.fromId(kind);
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
            List<DependencyInput> dependencies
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
