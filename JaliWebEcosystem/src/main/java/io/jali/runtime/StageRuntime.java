package io.jali.runtime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jali.artifacts.ArtifactStore;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.net.URLEncoder;

/**
 * StageRuntime
 *
 * FILE 049 introduces the first read-only browser runtime for a deployed
 * Stage release. It serves files exclusively from the immutable deployment
 * snapshot selected by stage/ACTIVE_DEPLOYMENT. It never serves the mutable
 * stage source tree and it never falls back to the artifact repository's
 * per-artifact ACTIVE pointers.
 *
 * The runtime is registered on Core's existing shared HTTP server. It does
 * not create another listener. The Stage preview URL therefore uses the
 * panel's current localhost port:
 *
 *   http://127.0.0.1:<panel-port>/stage/{projectCode}
 *
 * Current scope:
 * - Serve the default Stage page and named pages.
 * - Serve files belonging to captured page/component artifacts.
 * - Validate the deployment manifest and all captured files before caching
 *   a release snapshot.
 * - Re-check the SHA-256 hash of every requested file immediately before it
 *   is returned, so a file changed after the initial snapshot scan is not
 *   served.
 * - Rewrite ordinary relative HTML src/href/poster and CSS url(...) links to
 *   the controlled Stage file endpoint.
 *
 * Deliberately not implemented in this milestone:
 * - A separate StagePort listener or Production listener.
 * - JaliTML parsing or page/component composition.
 * - Server-side Java module loading or execution.
 * - SQL migrations, stored procedure execution, or WebService execution.
 * - Runtime write APIs or writable-folder APIs.
 *
 * Those capabilities require separate host, compiler, sandbox, permission,
 * and execution boundaries. Static browser JavaScript remains browser-side
 * content, not server-side Java execution.
 */
public final class StageRuntime implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(StageRuntime.class.getName());

    private static final String BASE_ROUTE = "/stage/{projectCode}";
    private static final String ROOT_ROUTE = BASE_ROUTE;
    private static final String PAGE_ROUTE = BASE_ROUTE + "/page/{pageName}";
    private static final String FILE_ROUTE = BASE_ROUTE + "/file";

    private static final int MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
    private static final int MAX_FILES = 10_000;
    private static final long MAX_RELEASE_BYTES = 512L * 1024L * 1024L;
    private static final long MAX_SERVED_FILE_BYTES = 16L * 1024L * 1024L;

    private static final String ACTIVE_DEPLOYMENT_FILE = "ACTIVE_DEPLOYMENT";
    private static final String MANIFEST_FILE = "deployment-manifest.json";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() { };

    private static final Pattern HTML_REFERENCE = Pattern.compile(
            "(?is)(\\b(?:src|href|poster)\\s*=\\s*)(['\"])(.*?)\\2"
    );
    private static final Pattern CSS_URL = Pattern.compile(
            "(?is)url\\(\\s*(['\"]?)(.*?)\\1\\s*\\)"
    );

    private final Projects projects;
    private final ArtifactStore artifactStore;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, ReleaseSnapshot> releaseCache =
            new ConcurrentHashMap<>();

    private volatile HTTP http;
    private volatile int panelPort = 9090;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    /** Creates the Stage runtime using the existing project and artifact services. */
    public StageRuntime(Projects projects, ArtifactStore artifactStore) {
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.artifactStore = Objects.requireNonNull(
                artifactStore,
                "ArtifactStore is required."
        );
    }

    /** Registers Stage preview routes on Core's shared HTTP server. */
    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        if (!projects.isRunning() || !artifactStore.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "Projects and ArtifactStore must be running before StageRuntime."
            );
        }

        HTTP sharedHttp = core.http();
        this.panelPort = core.configuration().getPanelInt("port", 9090);
        List<RouteRegistration> added = new ArrayList<>();

        try {
            register(sharedHttp, added, "GET", ROOT_ROUTE, this::handleProjectRoot);
            register(sharedHttp, added, "GET", PAGE_ROUTE, this::handleNamedPage);
            register(sharedHttp, added, "GET", FILE_ROUTE, this::handleArtifactFile);

            this.http = sharedHttp;
            this.registeredRoutes = List.copyOf(added);

            LOGGER.info(
                    "Stage runtime initialized on the shared HTTP listener. "
                            + "Preview route: /stage/{projectCode}"
            );
        } catch (RuntimeException exception) {
            removeRoutes(sharedHttp, added);
            this.http = null;
            this.registeredRoutes = List.of();
            running.set(false);
            throw exception;
        }
    }

    /** Removes this subsystem's routes and cached release snapshots. */
    @Override
    public synchronized void stop() {
        running.set(false);

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            removeRoutes(sharedHttp, registeredRoutes);
        }

        registeredRoutes = List.of();
        releaseCache.clear();
    }

    /** Returns whether the Stage runtime routes are registered. */
    public boolean isRunning() {
        return running.get();
    }

    /** Invalidates one project's cached snapshot after an operational change. */
    public void invalidateProject(String projectCode) {
        if (projectCode != null && !projectCode.isBlank()) {
            releaseCache.remove(projectCode.toUpperCase(Locale.ROOT));
        }
    }

    private HTTP.Response handleProjectRoot(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        String requestedCode = request.pathParam("projectCode");
        try {
            ProjectInfo project = requireProject(requestedCode);
            ReleaseSnapshot snapshot = loadActiveRelease(project);
            StageArtifact defaultPage = chooseDefaultPage(snapshot);
            if (defaultPage == null) {
                return securedResponse(notFound("stage_page_not_found",
                        "The active Stage release does not contain an HTML page artifact."));
            }
            return securedResponse(servePage(project.code(), defaultPage));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to serve the Stage project root.", exception);
            return securedResponse(internalError("stage_runtime_failed"));
        }
    }

    private HTTP.Response handleNamedPage(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        String requestedCode = request.pathParam("projectCode");
        String requestedPage = request.pathParam("pageName");

        try {
            ProjectInfo project = requireProject(requestedCode);
            ReleaseSnapshot snapshot = loadActiveRelease(project);
            StageArtifact page = findArtifact(snapshot, "page", requestedPage);
            if (page == null) {
                return securedResponse(notFound("stage_page_not_found",
                        "The requested page is not part of the active Stage release."));
            }
            return securedResponse(servePage(project.code(), page));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to serve a named Stage page.", exception);
            return securedResponse(internalError("stage_runtime_failed"));
        }
    }

    private HTTP.Response handleArtifactFile(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        String requestedCode = request.pathParam("projectCode");
        String kind = normalizeKind(request.queryParam("kind"));
        String name = request.queryParam("name");
        String path = request.queryParam("path");

        if (!"page".equals(kind) && !"component".equals(kind)) {
            return securedResponse(badRequest(
                    "unsupported_stage_file_kind",
                    "Stage currently serves files from page and component artifacts only."
            ));
        }
        if (!isSafeSegment(name) || !isSafeRelativePath(path)) {
            return securedResponse(badRequest(
                    "invalid_stage_file_reference",
                    "A valid artifact name and relative file path are required."
            ));
        }

        try {
            ProjectInfo project = requireProject(requestedCode);
            ReleaseSnapshot snapshot = loadActiveRelease(project);
            StageArtifact artifact = findArtifact(snapshot, kind, name);
            if (artifact == null) {
                return securedResponse(notFound("stage_artifact_not_found",
                        "The requested artifact is not part of the active Stage release."));
            }

            StageFile stageFile = artifact.files().get(path);
            if (stageFile == null) {
                return securedResponse(notFound("stage_file_not_found",
                        "The requested file is not part of the captured artifact version."));
            }

            byte[] content = readAndVerifyRequestedFile(stageFile);
            return securedResponse(serveBytes(project.code(), artifact, stageFile, content));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to serve a Stage artifact file.", exception);
            return securedResponse(internalError("stage_file_read_failed"));
        }
    }

    private HTTP.Response servePage(String projectCode, StageArtifact page) {
        StageFile htmlFile = chooseHtmlFile(page);
        if (htmlFile == null) {
            return notFound("stage_html_file_not_found",
                    "The page artifact does not contain an .html or .htm file.");
        }
        byte[] content = readAndVerifyRequestedFile(htmlFile);
        return serveBytes(projectCode, page, htmlFile, content);
    }

    private HTTP.Response serveBytes(
            String projectCode,
            StageArtifact artifact,
            StageFile file,
            byte[] originalBytes
    ) {
        if (originalBytes.length > MAX_SERVED_FILE_BYTES) {
            return HTTP.Response.json(413, Map.of(
                    "error", "stage_file_too_large",
                    "message", "The Stage runtime file exceeds the 16 MiB response limit."
            ));
        }

        String contentType = contentType(file.relativePath());
        byte[] responseBytes = originalBytes;

        if (contentType.startsWith("text/html")) {
            String html = new String(originalBytes, StandardCharsets.UTF_8);
            responseBytes = rewriteHtmlReferences(
                    projectCode,
                    artifact.kind(),
                    artifact.name(),
                    file.relativePath(),
                    html
            ).getBytes(StandardCharsets.UTF_8);
        } else if (contentType.startsWith("text/css")) {
            String css = new String(originalBytes, StandardCharsets.UTF_8);
            responseBytes = rewriteCssReferences(
                    projectCode,
                    artifact.kind(),
                    artifact.name(),
                    file.relativePath(),
                    css
            ).getBytes(StandardCharsets.UTF_8);
        }

        return HTTP.Response.bytes(200, contentType, responseBytes);
    }

    private boolean isPanelRequest(HTTP.Request request) {
        if (request == null
                || request.localAddress() == null
                || request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null) {
            return false;
        }
        InetSocketAddress local = request.localAddress();
        return local.getPort() == panelPort
                && request.remoteAddress().getAddress().isLoopbackAddress();
    }

    private HTTP.Response securedResponse(HTTP.Response response) {
        String panelOrigin = "http://127.0.0.1:" + panelPort;
        String stageContentPolicy =
                "sandbox allow-scripts allow-popups allow-top-navigation-by-user-activation; "
                + "default-src 'none'; "
                + "script-src " + panelOrigin + " 'unsafe-inline' data: blob:; "
                + "style-src " + panelOrigin + " 'unsafe-inline' data:; "
                + "img-src " + panelOrigin + " data: blob:; "
                + "font-src " + panelOrigin + " data:; "
                + "media-src " + panelOrigin + " data: blob:; "
                + "connect-src 'none'; "
                + "frame-src 'none'; "
                + "form-action 'none'; "
                + "object-src 'none'; "
                + "base-uri 'none'; "
                + "frame-ancestors 'none'";

        return response
                .withHeader("Cache-Control", "no-store")
                .withHeader("Content-Security-Policy", stageContentPolicy)
                .withHeader("X-Content-Type-Options", "nosniff")
                .withHeader("X-Frame-Options", "DENY")
                .withHeader("Referrer-Policy", "no-referrer")
                .withHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    }

    private ReleaseSnapshot loadActiveRelease(ProjectInfo project) {
        String projectCode = project.code();
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectRoot(projectCode);
        Path stageRoot = projectRoot.resolve("stage").normalize();
        Path releasesRoot = stageRoot.resolve("releases").normalize();
        Path pointerPath = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE).normalize();

        try {
            requireSafeDirectory(projectsRoot, "Projects directory");
            requireSafeDirectory(projectRoot, "Project directory");
            requireSafeDirectory(stageRoot, "Stage directory");
            requireSafeDirectory(releasesRoot, "Stage releases directory");
            if (!pointerPath.startsWith(stageRoot)
                    || Files.isSymbolicLink(pointerPath)
                    || !Files.isRegularFile(pointerPath, LinkOption.NOFOLLOW_LINKS)) {
                throw new StageRuntimeException(503, "stage_not_deployed",
                        "This project does not have an active Stage deployment.");
            }

            long pointerSize = Files.size(pointerPath);
            if (pointerSize <= 0 || pointerSize > 128) {
                throw new StageRuntimeException(503, "stage_pointer_invalid",
                        "The Stage active deployment pointer has an invalid size.");
            }
            String deploymentCode = Files.readString(pointerPath, StandardCharsets.UTF_8).trim();
            if (!isDeploymentCode(deploymentCode)) {
                throw new StageRuntimeException(503, "stage_pointer_invalid",
                        "The Stage active deployment pointer contains an invalid release code.");
            }

            Path releaseRoot = releasesRoot.resolve(deploymentCode).normalize();
            if (!releaseRoot.startsWith(releasesRoot)) {
                throw new StageRuntimeException(503, "unsafe_stage_release_path",
                        "The active Stage release path is invalid.");
            }
            requireSafeDirectory(releaseRoot, "Active Stage release directory");

            Path manifestPath = releaseRoot.resolve(MANIFEST_FILE).normalize();
            if (!manifestPath.startsWith(releaseRoot)
                    || Files.isSymbolicLink(manifestPath)
                    || !Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)) {
                throw new StageRuntimeException(503, "stage_manifest_missing",
                        "The active Stage release has no readable deployment manifest.");
            }

            long manifestSize = Files.size(manifestPath);
            if (manifestSize <= 0 || manifestSize > MAX_MANIFEST_BYTES) {
                throw new StageRuntimeException(503, "stage_manifest_invalid_size",
                        "The active Stage deployment manifest has an invalid size.");
            }

            byte[] manifestBytes = Files.readAllBytes(manifestPath);
            String manifestHash = sha256Hex(manifestBytes);
            String cacheKey = projectCode.toUpperCase(Locale.ROOT);
            ReleaseSnapshot cached = releaseCache.get(cacheKey);
            if (cached != null
                    && cached.deploymentCode().equals(deploymentCode)
                    && cached.manifestSha256().equals(manifestHash)) {
                return cached;
            }

            ReleaseSnapshot verified = parseAndVerifyRelease(
                    projectCode,
                    deploymentCode,
                    releaseRoot,
                    manifestBytes,
                    manifestHash
            );
            releaseCache.put(cacheKey, verified);
            return verified;
        } catch (StageRuntimeException exception) {
            throw exception;
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING,
                    "Could not load active Stage release for project " + projectCode + ".",
                    exception);
            throw new StageRuntimeException(503, "stage_release_unavailable",
                    "The active Stage release could not be read safely.");
        }
    }

    private ReleaseSnapshot parseAndVerifyRelease(
            String projectCode,
            String deploymentCode,
            Path releaseRoot,
            byte[] manifestBytes,
            String manifestHash
    ) throws IOException {
        Map<String, Object> manifest = JSON.readValue(manifestBytes, MAP_TYPE);
        int formatVersion = integerValue(manifest.get("formatVersion"), 0);
        if (formatVersion != 1 && formatVersion != 2) {
            throw new IOException("Unsupported deployment manifest format.");
        }
        if (!projectCode.equalsIgnoreCase(stringValue(manifest.get("projectCode")))
                || !deploymentCode.equals(stringValue(manifest.get("deploymentCode")))
                || !"STAGE".equalsIgnoreCase(stringValue(manifest.get("targetEnvironment")))) {
            throw new IOException("Deployment manifest identity does not match the active Stage release.");
        }

        Object rawArtifacts = manifest.get("artifacts");
        if (!(rawArtifacts instanceof List<?> manifestArtifacts) || manifestArtifacts.isEmpty()) {
            throw new IOException("Deployment manifest has no captured artifacts.");
        }

        Path artifactsRoot = releaseRoot.resolve("artifacts").normalize();
        requireSafeDirectory(artifactsRoot, "Stage release artifacts directory");

        Map<String, StageArtifact> allArtifacts = new LinkedHashMap<>();
        Map<String, Path> allExpectedFiles = new LinkedHashMap<>();
        long totalBytes = 0L;
        int totalFiles = 0;

        for (Object rawArtifact : manifestArtifacts) {
            if (!(rawArtifact instanceof Map<?, ?> rawMap)) {
                throw new IOException("Deployment manifest contains an invalid artifact entry.");
            }
            Map<String, Object> item = stringMap(rawMap);
            String kindId = stringValue(item.get("kind"));
            String name = stringValue(item.get("name"));
            String version = stringValue(item.get("version"));
            if (!isSafeSegment(name) || !isSafeSegment(version)) {
                throw new IOException("Deployment manifest contains an unsafe artifact identity.");
            }

            ArtifactStore.ArtifactKind kind;
            try {
                kind = ArtifactStore.ArtifactKind.fromId(kindId);
            } catch (RuntimeException exception) {
                throw new IOException("Deployment manifest contains an unsupported artifact kind.", exception);
            }
            Path artifactRoot = artifactsRoot.resolve(kind.directory())
                    .resolve(name)
                    .resolve(version)
                    .normalize();
            if (!artifactRoot.startsWith(artifactsRoot)) {
                throw new IOException("A captured artifact path escapes the Stage release.");
            }
            requireSafeDescendantDirectory(artifactsRoot, artifactRoot, "Captured artifact directory");

            Map<String, StageFile> actualFiles = new LinkedHashMap<>();
            MessageDigest aggregate = sha256Digest();
            long artifactBytes = 0L;

            List<Path> entries;
            try (Stream<Path> paths = Files.walk(artifactRoot)) {
                entries = new ArrayList<>(paths
                        .filter(path -> !path.equals(artifactRoot))
                        .toList());
            }
            // Match DeploymentManager's deterministic aggregate-hash ordering:
            // case-insensitive path order, with natural order as the tie-breaker.
            entries.sort(Comparator.comparing(
                    (Path path) -> artifactRoot.relativize(path).toString()
                            .replace(path.getFileSystem().getSeparator(), "/"),
                    String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())
            ));

            for (Path entry : entries) {
                    if (Files.isSymbolicLink(entry)) {
                        throw new IOException("A symbolic link exists in a captured artifact.");
                    }
                    if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                        continue;
                    }
                    if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("A captured artifact contains an unsupported filesystem entry.");
                    }

                    String relative = artifactRoot.relativize(entry).toString()
                            .replace(entry.getFileSystem().getSeparator(), "/");
                    if (!isSafeRelativePath(relative)) {
                        throw new IOException("A captured artifact contains an unsafe relative file path.");
                    }
                    if (actualFiles.containsKey(relative)) {
                        throw new IOException("A captured artifact contains a duplicate file path.");
                    }

                    MessageDigest fileDigest = sha256Digest();
                    long fileBytes = 0L;
                    aggregate.update(relative.getBytes(StandardCharsets.UTF_8));
                    aggregate.update((byte) 0);

                    try (InputStream input = Files.newInputStream(entry, StandardOpenOption.READ)) {
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            fileDigest.update(buffer, 0, read);
                            aggregate.update(buffer, 0, read);
                            fileBytes += read;
                            artifactBytes += read;
                            totalBytes += read;
                            if (totalBytes > MAX_RELEASE_BYTES) {
                                throw new IOException("The Stage release exceeds the 512 MiB verification limit.");
                            }
                        }
                    }

                    String fileHash = HexFormat.of().formatHex(fileDigest.digest());
                    StageFile stageFile = new StageFile(
                            kindId,
                            name,
                            version,
                            relative,
                            entry.toAbsolutePath().normalize(),
                            artifactRoot,
                            fileBytes,
                            fileHash
                    );
                    actualFiles.put(relative, stageFile);
                    allExpectedFiles.put(
                            artifactsRoot.relativize(entry).toString().replace(entry.getFileSystem().getSeparator(), "/"),
                            entry.toAbsolutePath().normalize()
                    );
                    totalFiles++;
                    if (totalFiles > MAX_FILES) {
                        throw new IOException("The Stage release exceeds the 10,000 file verification limit.");
                    }
            }

            int declaredFileCount = integerValue(item.get("fileCount"), -1);
            long declaredBytes = longValue(item.get("totalBytes"), -1L);
            String declaredAggregateHash = stringValue(item.get("sha256"));
            String actualAggregateHash = HexFormat.of().formatHex(aggregate.digest());

            if (declaredFileCount != actualFiles.size()
                    || declaredBytes != artifactBytes
                    || declaredAggregateHash == null
                    || !declaredAggregateHash.equalsIgnoreCase(actualAggregateHash)) {
                throw new IOException("A captured artifact failed its aggregate integrity check: "
                        + kindId + "/" + name + "/" + version);
            }

            if (formatVersion >= 2) {
                verifyManifestFileEntries(item.get("files"), actualFiles, kindId, name);
            }

            String artifactKey = artifactKey(kindId, name);
            StageArtifact artifact = new StageArtifact(
                    kindId,
                    name,
                    version,
                    Map.copyOf(actualFiles)
            );
            if (allArtifacts.putIfAbsent(artifactKey, artifact) != null) {
                throw new IOException("The deployment manifest contains duplicate artifact identities.");
            }
        }

        // Reject untracked files and symlinks anywhere below the release artifact root.
        try (Stream<Path> paths = Files.walk(artifactsRoot)) {
            for (Path entry : paths.toList()) {
                if (entry.equals(artifactsRoot)) {
                    continue;
                }
                if (Files.isSymbolicLink(entry)) {
                    throw new IOException("A symbolic link exists in the Stage release artifact tree.");
                }
                if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    String relative = artifactsRoot.relativize(entry).toString()
                            .replace(entry.getFileSystem().getSeparator(), "/");
                    if (!allExpectedFiles.containsKey(relative)) {
                        throw new IOException("The Stage release contains a file not declared by its manifest.");
                    }
                }
            }
        }

        Map<String, StageArtifact> pages = new LinkedHashMap<>();
        for (StageArtifact artifact : allArtifacts.values()) {
            if ("page".equalsIgnoreCase(artifact.kind())) {
                pages.put(artifact.name().toLowerCase(Locale.ROOT), artifact);
            }
        }

        if (pages.isEmpty()) {
            throw new IOException("The active Stage release contains no page artifacts.");
        }

        return new ReleaseSnapshot(
                projectCode,
                deploymentCode,
                releaseRoot,
                formatVersion,
                manifestHash,
                Map.copyOf(allArtifacts),
                Map.copyOf(pages),
                totalFiles,
                totalBytes
        );
    }

    private static void verifyManifestFileEntries(
            Object rawFiles,
            Map<String, StageFile> actualFiles,
            String kind,
            String name
    ) throws IOException {
        if (!(rawFiles instanceof List<?> declaredEntries)) {
            throw new IOException("A format-2 artifact is missing per-file integrity entries.");
        }

        Map<String, Map<String, Object>> expected = new LinkedHashMap<>();
        for (Object rawEntry : declaredEntries) {
            if (!(rawEntry instanceof Map<?, ?> rawMap)) {
                throw new IOException("A format-2 file integrity entry is invalid.");
            }
            Map<String, Object> entry = stringMap(rawMap);
            String path = stringValue(entry.get("path"));
            if (!isSafeRelativePath(path) || expected.putIfAbsent(path, entry) != null) {
                throw new IOException("A format-2 manifest contains a missing or duplicate file path.");
            }
        }

        if (!expected.keySet().equals(actualFiles.keySet())) {
            throw new IOException("The captured artifact file set does not match its format-2 manifest.");
        }

        for (Map.Entry<String, StageFile> actual : actualFiles.entrySet()) {
            Map<String, Object> declared = expected.get(actual.getKey());
            StageFile file = actual.getValue();
            if (longValue(declared.get("sizeBytes"), -1L) != file.sizeBytes()
                    || !file.sha256().equalsIgnoreCase(stringValue(declared.get("sha256")))) {
                throw new IOException("A captured file failed its format-2 checksum: "
                        + kind + "/" + name + "/" + actual.getKey());
            }
        }
    }

    private byte[] readAndVerifyRequestedFile(StageFile file) {
        try {
            Path path = file.absolutePath().toAbsolutePath().normalize();
            Path artifactRoot = file.artifactRoot().toAbsolutePath().normalize();
            if (!path.startsWith(artifactRoot)) {
                throw new IOException("The requested Stage file escaped its artifact root.");
            }
            requireSafeDescendantDirectory(
                    artifactRoot,
                    path.getParent(),
                    "Requested Stage file parent directory"
            );
            if (Files.isSymbolicLink(path)
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The requested Stage file is not a regular file.");
            }
            long size = Files.size(path);
            if (size != file.sizeBytes() || size > MAX_SERVED_FILE_BYTES) {
                throw new IOException("The requested Stage file size no longer matches the verified manifest.");
            }
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length != file.sizeBytes()
                    || !sha256Hex(bytes).equalsIgnoreCase(file.sha256())) {
                throw new IOException("The requested Stage file checksum no longer matches the verified manifest.");
            }
            return bytes;
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING,
                    "Refusing to serve a Stage file that failed its integrity check: " + file.relativePath(),
                    exception);
            throw new StageRuntimeException(503, "stage_file_integrity_failed",
                    "The requested Stage file failed its integrity check and was not served.");
        }
    }

    private ProjectInfo requireProject(String projectCode) {
        if (!isSafeSegment(projectCode)) {
            throw new StageRuntimeException(404, "project_not_found", "The requested project was not found.");
        }
        Optional<ProjectInfo> project = projects.getProject(projectCode);
        if (project.isEmpty()) {
            throw new StageRuntimeException(404, "project_not_found", "The requested project was not found.");
        }
        return project.get();
    }

    private Path projectRoot(String projectCode) {
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path root = projectsRoot.resolve(projectCode).normalize();
        if (!root.startsWith(projectsRoot)) {
            throw new StageRuntimeException(503, "unsafe_project_path",
                    "The project directory is outside the configured projects root.");
        }
        return root;
    }

    private static void requireSafeDirectory(Path directory, String description) throws IOException {
        if (directory == null
                || Files.isSymbolicLink(directory)
                || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(description + " is missing or unsafe.");
        }
    }

    /** Checks every directory component below an already-verified root. */
    private static void requireSafeDescendantDirectory(
            Path verifiedRoot,
            Path directory,
            String description
    ) throws IOException {
        Path root = verifiedRoot.toAbsolutePath().normalize();
        Path target = directory.toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            throw new IOException(description + " escapes its permitted root.");
        }
        requireSafeDirectory(root, "Permitted directory root");
        Path current = root;
        for (Path segment : root.relativize(target)) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)
                    || !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException(description + " contains a missing or symbolic-link directory.");
            }
        }
    }

    private static StageArtifact chooseDefaultPage(ReleaseSnapshot snapshot) {
        StageArtifact home = snapshot.pages().get("home");
        if (home != null && chooseHtmlFile(home) != null) {
            return home;
        }
        return snapshot.pages().values().stream()
                .filter(page -> chooseHtmlFile(page) != null)
                .sorted(Comparator.comparing(
                        StageArtifact::name,
                        String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())
                ))
                .findFirst()
                .orElse(null);
    }

    private static StageFile chooseHtmlFile(StageArtifact artifact) {
        List<StageFile> htmlFiles = artifact.files().values().stream()
                .filter(file -> {
                    String lower = file.relativePath().toLowerCase(Locale.ROOT);
                    return lower.endsWith(".html") || lower.endsWith(".htm");
                })
                .sorted(Comparator.comparing(
                        StageFile::relativePath,
                        String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())
                ))
                .toList();
        if (htmlFiles.isEmpty()) {
            return null;
        }
        return htmlFiles.stream()
                .filter(file -> {
                    String lower = file.relativePath().toLowerCase(Locale.ROOT);
                    return lower.equals("index.html") || lower.equals("index.htm");
                })
                .findFirst()
                .orElse(htmlFiles.get(0));
    }

    private static StageArtifact findArtifact(
            ReleaseSnapshot snapshot,
            String kind,
            String name
    ) {
        if (!isSafeSegment(name)) {
            return null;
        }
        return snapshot.artifacts().get(artifactKey(kind, name));
    }

    private static String artifactKey(String kind, String name) {
        return kind.toLowerCase(Locale.ROOT) + "|" + name.toLowerCase(Locale.ROOT);
    }

    private static String rewriteHtmlReferences(
            String projectCode,
            String kind,
            String artifactName,
            String sourcePath,
            String html
    ) {
        Matcher matcher = HTML_REFERENCE.matcher(html);
        StringBuffer output = new StringBuffer();
        while (matcher.find()) {
            String reference = matcher.group(3);
            String replacement = toStageFileUrl(
                    projectCode, kind, artifactName, sourcePath, reference
            );
            if (replacement == null) {
                matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group()));
            } else {
                String rebuilt = matcher.group(1) + matcher.group(2) + replacement + matcher.group(2);
                matcher.appendReplacement(output, Matcher.quoteReplacement(rebuilt));
            }
        }
        matcher.appendTail(output);
        return output.toString();
    }

    private static String rewriteCssReferences(
            String projectCode,
            String kind,
            String artifactName,
            String sourcePath,
            String css
    ) {
        Matcher matcher = CSS_URL.matcher(css);
        StringBuffer output = new StringBuffer();
        while (matcher.find()) {
            String reference = matcher.group(2).trim();
            String replacement = toStageFileUrl(
                    projectCode, kind, artifactName, sourcePath, reference
            );
            if (replacement == null) {
                matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group()));
            } else {
                String rebuilt = "url(\"" + replacement + "\")";
                matcher.appendReplacement(output, Matcher.quoteReplacement(rebuilt));
            }
        }
        matcher.appendTail(output);
        return output.toString();
    }

    private static String toStageFileUrl(
            String projectCode,
            String kind,
            String artifactName,
            String sourcePath,
            String rawReference
    ) {
        if (rawReference == null || rawReference.isBlank()) {
            return null;
        }
        String reference = rawReference.trim();
        if (reference.startsWith("#")
                || reference.startsWith("//")
                || reference.startsWith("/")
                || reference.startsWith("data:")
                || reference.startsWith("blob:")
                || reference.startsWith("javascript:")
                || reference.startsWith("mailto:")
                || reference.startsWith("tel:")
                || reference.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
            return null;
        }

        int suffixIndex = reference.length();
        int queryIndex = reference.indexOf('?');
        int fragmentIndex = reference.indexOf('#');
        if (queryIndex >= 0) {
            suffixIndex = Math.min(suffixIndex, queryIndex);
        }
        if (fragmentIndex >= 0) {
            suffixIndex = Math.min(suffixIndex, fragmentIndex);
        }
        String relativePart = reference.substring(0, suffixIndex);
        String suffix = fragmentIndex >= 0 ? reference.substring(fragmentIndex) : "";
        if (relativePart.isBlank()) {
            return null;
        }

        String resolved = resolveRelativePath(sourcePath, relativePart);
        if (resolved == null) {
            return null;
        }

        return "/stage/" + encode(projectCode)
                + "/file?kind=" + encode(kind)
                + "&name=" + encode(artifactName)
                + "&path=" + encode(resolved)
                + suffix;
    }

    private static String resolveRelativePath(String currentFile, String reference) {
        if (reference.indexOf('\\') >= 0 || reference.indexOf('\0') >= 0) {
            return null;
        }
        List<String> segments = new ArrayList<>();
        int slash = currentFile.lastIndexOf('/');
        if (slash >= 0) {
            String parent = currentFile.substring(0, slash);
            for (String segment : parent.split("/")) {
                if (!segment.isBlank()) {
                    segments.add(segment);
                }
            }
        }
        for (String segment : reference.split("/", -1)) {
            if (segment.isBlank() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                if (segments.isEmpty()) {
                    return null;
                }
                segments.remove(segments.size() - 1);
            } else {
                segments.add(segment);
            }
        }
        if (segments.isEmpty()) {
            return null;
        }
        return String.join("/", segments);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String normalizeKind(String kind) {
        return kind == null || kind.isBlank() ? "page" : kind.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isSafeSegment(String value) {
        return value != null
                && !value.isBlank()
                && value.length() <= 160
                && value.matches("[A-Za-z0-9][A-Za-z0-9._-]*")
                && !value.equals(".")
                && !value.equals("..");
    }

    private static boolean isSafeRelativePath(String value) {
        if (value == null || value.isBlank()
                || value.length() > 1024
                || value.startsWith("/")
                || value.indexOf('\\') >= 0
                || value.indexOf('\0') >= 0) {
            return false;
        }
        String[] parts = value.split("/", -1);
        for (String part : parts) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private static boolean isDeploymentCode(String value) {
        return value != null && value.matches("STG-[A-Z0-9-]{10,70}");
    }

    private static String contentType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html; charset=UTF-8";
        if (lower.endsWith(".css")) return "text/css; charset=UTF-8";
        if (lower.endsWith(".js")) return "text/javascript; charset=UTF-8";
        if (lower.endsWith(".mjs")) return "text/javascript; charset=UTF-8";
        if (lower.endsWith(".json")) return "application/json; charset=UTF-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".otf")) return "font/otf";
        if (lower.endsWith(".txt")) return "text/plain; charset=UTF-8";
        if (lower.endsWith(".xml")) return "application/xml; charset=UTF-8";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".wasm")) return "application/wasm";
        return "application/octet-stream";
    }

    private static Map<String, Object> stringMap(Map<?, ?> raw) throws IOException {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IOException("A JSON object contains a non-string key.");
            }
            result.put(key, entry.getValue());
        }
        return result;
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private static int integerValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.toString());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static long longValue(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256Digest().digest(bytes));
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of("error", code, "message", message));
    }

    private static HTTP.Response notFound(String code, String message) {
        return HTTP.Response.json(404, Map.of("error", code, "message", message));
    }

    private static HTTP.Response internalError(String code) {
        return HTTP.Response.json(500, Map.of("error", code));
    }

    private static HTTP.Response failure(StageRuntimeException exception) {
        return HTTP.Response.json(exception.status(), Map.of(
                "error", exception.code(),
                "message", exception.getMessage()
        ));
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

    private record RouteRegistration(String method, String path) { }

    private record ReleaseSnapshot(
            String projectCode,
            String deploymentCode,
            Path releaseRoot,
            int manifestFormatVersion,
            String manifestSha256,
            Map<String, StageArtifact> artifacts,
            Map<String, StageArtifact> pages,
            int totalFiles,
            long totalBytes
    ) { }

    private record StageArtifact(
            String kind,
            String name,
            String version,
            Map<String, StageFile> files
    ) { }

    private record StageFile(
            String kind,
            String artifactName,
            String version,
            String relativePath,
            Path absolutePath,
            Path artifactRoot,
            long sizeBytes,
            String sha256
    ) { }

    private static final class StageRuntimeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final int status;
        private final String code;

        private StageRuntimeException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        private int status() {
            return status;
        }

        private String code() {
            return code;
        }
    }
}
