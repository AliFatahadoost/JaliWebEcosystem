package io.jali.runtime;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jali.artifacts.ArtifactStore;
import io.jali.authentication.Authentication;
import io.jali.config.PublishedServiceCors;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;
import io.jali.webservices.WebServices;
import io.jali.utils.JaliBrowserUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
 * Stage preview follows each artifact's immutable ACTIVE version directly,
 * so successful commits and activations become visible on the next request.
 * Production is isolated: a listener is created for each configured
 * Production port and reads only versions recorded in the Production
 * active-artifact manifest written by DeploymentManager.
 *
 * Stage preview remains available through the management listener:
 *   http://127.0.0.1:<panel-port>/stage/{projectCode}
 * Production is served through each project's configured production port
 * and context path.
 *
 * Current scope:
 * - Serve the selected root Page and named Pages by their configured context.
 * - Expand project-wide custom Components before page authorization.
 * - Execute optional Stage authentication and page-authorization hooks with
 *   the requested context and composed HTML in the request-scoped context.
 * - Apply access-code filtering and remove all access-code attributes before
 *   sending the final HTML to the browser.
 * - Serve page/component/shared-library assets and project writable files.
 * - Rewrite relative HTML/CSS references and /writable/ paths to controlled
 *   Stage file routes.
 *
 * Static browser JavaScript remains browser-side content. The per-project
 * JaliUtils.js helper bundle is injected ahead of Page and Component scripts.
 */
public final class StageRuntime implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(StageRuntime.class.getName());

    private static final String BASE_ROUTE = "/stage/{projectCode}";
    private static final String ROOT_ROUTE = BASE_ROUTE;
    private static final String PAGE_ROUTE = BASE_ROUTE + "/page/{pageName}";
    private static final String PAGE_CONTEXT_ROUTE = BASE_ROUTE + "/{pageContext}";
    private static final String FILE_ROUTE = BASE_ROUTE + "/file";
    private static final String WRITABLE_ROUTE = BASE_ROUTE + "/writable/{*filePath}";
    private static final String BROWSER_UTILS_ROUTE = BASE_ROUTE + "/__jali/jali-utils.js";
    private static final String BROWSER_UPLOAD_ROUTE = BASE_ROUTE + "/__jali/upload";

    private static final int MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
    private static final int MAX_FILES = 10_000;
    private static final long MAX_RELEASE_BYTES = 512L * 1024L * 1024L;
    private static final long MAX_SERVED_FILE_BYTES = 16L * 1024L * 1024L;

    private static final String ACTIVE_DEPLOYMENT_FILE = "ACTIVE_DEPLOYMENT";
    private static final String MANIFEST_FILE = "deployment-manifest.json";
    private static final String PRODUCTION_ACTIVE_MANIFEST = "_active-artifacts.json";
    private static final int PRODUCTION_LISTENER_BACKLOG = 128;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() { };

    private static final Pattern HTML_REFERENCE = Pattern.compile(
            "(?is)(\\b(?:src|href|poster)\\s*=\\s*)(['\"])(.*?)\\2"
    );
    private static final Pattern CSS_URL = Pattern.compile(
            "(?is)url\\(\\s*(['\"]?)(.*?)\\1\\s*\\)"
    );
    private static final Pattern CSS_IMPORT = Pattern.compile(
            "(?is)(@import\\s+)(['\"])(.*?)\\2"
    );

    private final Projects projects;
    private final ArtifactStore artifactStore;
    private final WebServices webServices;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, ReleaseSnapshot> releaseCache =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReleaseSnapshot> productionReleaseCache =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, HTTP.Listener> productionListeners =
            new ConcurrentHashMap<>();

    private volatile HTTP http;
    private volatile int panelPort = 9090;
    private volatile InetAddress productionBindAddress;
    private volatile ScheduledExecutorService productionListenerMonitor;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    /** Creates the Stage runtime using the existing project and artifact services. */
    public StageRuntime(Projects projects, ArtifactStore artifactStore) {
        this(projects, artifactStore, null);
    }

    /** Creates the Stage runtime with request-hook integration. */
    public StageRuntime(Projects projects, ArtifactStore artifactStore, WebServices webServices) {
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.artifactStore = Objects.requireNonNull(artifactStore, "ArtifactStore is required.");
        this.webServices = webServices;
    }

    /** Registers Stage preview routes on Core's shared HTTP server. */
    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        if (!projects.isRunning() || !artifactStore.isRunning()
                || (webServices != null && !webServices.isRunning())) {
            running.set(false);
            throw new IllegalStateException(
                    "Projects, ArtifactStore and WebServices must be running before StageRuntime."
            );
        }

        HTTP sharedHttp = core.http();
        this.panelPort = core.configuration().getPanelInt("port", 9090);
        List<RouteRegistration> added = new ArrayList<>();

        try {
            register(sharedHttp, added, "GET", ROOT_ROUTE, this::handleProjectRoot);
            register(sharedHttp, added, "GET", PAGE_ROUTE, this::handleNamedPage);
            register(sharedHttp, added, "GET", FILE_ROUTE, this::handleArtifactFile);
            register(sharedHttp, added, "GET", WRITABLE_ROUTE, this::handleWritableFile);
            register(sharedHttp, added, "GET", BROWSER_UTILS_ROUTE, this::handleBrowserUtils);
            register(sharedHttp, added, "POST", BROWSER_UPLOAD_ROUTE, this::handleBrowserUpload);
            register(sharedHttp, added, "GET", PAGE_CONTEXT_ROUTE, this::handlePageContext);

            this.http = sharedHttp;
            this.registeredRoutes = List.copyOf(added);
            try {
                this.productionBindAddress = InetAddress.getByName(core.configuration().productionBindAddress());
            } catch (java.net.UnknownHostException invalidBindAddress) {
                throw new IllegalStateException("The configured Production bind address is invalid.", invalidBindAddress);
            }
            reconcileProductionListeners();
            this.productionListenerMonitor = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "jali-production-listener-monitor");
                thread.setDaemon(true);
                return thread;
            });
            this.productionListenerMonitor.scheduleWithFixedDelay(
                    this::reconcileProductionListenersSafely, 2, 2, TimeUnit.SECONDS);

            LOGGER.info(
                    "Stage preview runtime initialized at /stage/{projectCode}. "
                            + "Production listener ports: " + productionPorts()
            );
        } catch (RuntimeException exception) {
            stopProductionListeners();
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

        ScheduledExecutorService monitor = productionListenerMonitor;
        productionListenerMonitor = null;
        if (monitor != null) monitor.shutdownNow();
        stopProductionListeners();

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            removeRoutes(sharedHttp, registeredRoutes);
        }

        registeredRoutes = List.of();
        releaseCache.clear();
        productionReleaseCache.clear();
    }

    /** Returns whether the Stage runtime routes are registered. */
    public boolean isRunning() {
        return running.get();
    }

    /** Invalidates one project's cached snapshot after an operational change. */
    public void invalidateProject(String projectCode) {
        if (projectCode != null && !projectCode.isBlank()) {
            releaseCache.remove(projectCode.toUpperCase(Locale.ROOT));
            productionReleaseCache.remove(projectCode.toUpperCase(Locale.ROOT));
        }
    }

    /** Returns the Production TCP ports that currently have a live listener. */
    public List<Integer> productionPorts() {
        return productionListenerAddresses().stream().map(InetSocketAddress::getPort).toList();
    }

    /** Returns the addresses bound by this engine, without probing route health or network reachability. */
    public List<InetSocketAddress> productionListenerAddresses() {
        return productionListeners.values().stream()
                .filter(HTTP.Listener::isRunning)
                .map(HTTP.Listener::address)
                .sorted(Comparator.comparingInt(InetSocketAddress::getPort))
                .toList();
    }

    private void reconcileProductionListenersSafely() {
        try {
            if (running.get()) reconcileProductionListeners();
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Production listener reconciliation failed; it will retry.", exception);
        }
    }

    private synchronized void reconcileProductionListeners() {
        if (!running.get() || http == null || productionBindAddress == null) return;
        Set<Integer> desired = projects.getRouteBindings().stream()
                .filter(binding -> binding.environment() == io.jali.database.Database.Environment.PRODUCTION)
                .map(Projects.RouteBinding::port)
                .filter(port -> port > 0 && port != panelPort)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));

        for (Map.Entry<Integer, HTTP.Listener> current : new ArrayList<>(productionListeners.entrySet())) {
            if (!desired.contains(current.getKey())) {
                productionListeners.remove(current.getKey(), current.getValue());
                current.getValue().stop();
            }
        }

        for (Integer port : desired) {
            if (productionListeners.containsKey(port)) continue;
            try {
                HTTP.Listener listener = http.startHttp(
                        "production-" + port,
                        new InetSocketAddress(productionBindAddress, port),
                        PRODUCTION_LISTENER_BACKLOG,
                        this::handleProductionRequest
                );
                productionListeners.put(port, listener);
                LOGGER.info("Production application listener ready on "
                        + productionBindAddress.getHostAddress() + ":" + port);
            } catch (IOException | RuntimeException exception) {
                LOGGER.log(Level.WARNING,
                        "Could not start Production listener on port " + port
                                + "; Jali will retry automatically.", exception);
            }
        }
    }

    private synchronized void stopProductionListeners() {
        ScheduledExecutorService monitor = productionListenerMonitor;
        productionListenerMonitor = null;
        if (monitor != null) monitor.shutdownNow();
        for (HTTP.Listener listener : productionListeners.values()) {
            try { listener.stop(); }
            catch (RuntimeException exception) {
                LOGGER.log(Level.FINE, "Could not stop a Production listener cleanly.", exception);
            }
        }
        productionListeners.clear();
    }

    private HTTP.Response handleProductionRequest(HTTP.Request request) {
        if (!running.get() || request == null || request.localAddress() == null) {
            return HTTP.Response.json(503, Map.of("error", "production_runtime_unavailable"));
        }
        try {
            int port = request.localAddress().getPort();
            Projects.RouteBinding binding = projects.resolveRoute(port, request.path()).orElse(null);
            if (binding == null || binding.environment() != io.jali.database.Database.Environment.PRODUCTION) {
                return productionSecuredResponse(notFound("project_route_not_found",
                        "No Production project is configured for this port and context."));
            }
            ProjectInfo project = requireProject(binding.projectCode());
            ReleaseSnapshot snapshot = loadProductionRelease(project);
            String contextPath = binding.contextPath();
            String localPath = stripContextPath(contextPath, request.path());
            if (localPath == null) {
                return productionSecuredResponse(notFound("project_route_not_found", "The Production context was not found."));
            }
            String contextBase = normalizedContextBase(contextPath);

            boolean serviceRoute = localPath.equals("/api") || localPath.startsWith("/api/");
            if ("OPTIONS".equalsIgnoreCase(request.method())
                    && !(serviceRoute && PublishedServiceCors.isPreflight(request))) {
                return productionSecuredResponse(HTTP.Response.noContent()
                        .withHeader("Allow", "GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS"));
            }
            if ("GET".equalsIgnoreCase(request.method()) || "HEAD".equalsIgnoreCase(request.method())) {
                if ("/__jali/jali-utils.js".equals(localPath)) {
                    return productionSecuredResponse(serveBrowserUtils(project.code(), snapshot,
                            contextBase, "PRODUCTION"));
                }
                if ("/__jali/file".equals(localPath)) {
                    return productionSecuredResponse(handleProductionArtifactFile(
                            project, request, snapshot, contextBase));
                }
                if (localPath.startsWith("/writable/")) {
                    return productionSecuredResponse(handleProductionWritableFile(project, localPath, request.queryParam("download")));
                }
            }
            if ("POST".equalsIgnoreCase(request.method()) && "/__jali/upload".equals(localPath)) {
                if (webServices == null) {
                    return productionSecuredResponse(HTTP.Response.json(503,
                            Map.of("error", "production_authorization_unavailable")));
                }
                HTTP.Request projectRequest = request.withoutCookie(Authentication.SESSION_COOKIE_NAME);
                WebServices.PageAuthorizationResult authorization =
                        webServices.authorizeProductionPageForRender(project.code(), projectRequest, "", "/",
                                true, true, productionVersionMap(snapshot));
                if (!authorization.allowed()) return productionSecuredResponse(authorizationErrorPage(authorization.status()));
                return productionSecuredResponse(writeBrowserUpload(projectRoot(project.code()).resolve("production").resolve("writable"),
                        projectRoot(project.code()), projectRequest, contextBase));
            }
            if (serviceRoute) {
                if (webServices == null) {
                    return productionSecuredResponse(HTTP.Response.json(503,
                            Map.of("error", "production_webservices_unavailable")));
                }
                return productionSecuredResponse(webServices.handleProductionRuntime(
                        project, request, localPath, productionVersionMap(snapshot)));
            }
            if (!"GET".equalsIgnoreCase(request.method()) && !"HEAD".equalsIgnoreCase(request.method())) {
                return productionSecuredResponse(notFound("production_route_not_found",
                        "No promoted Production route matches this request."));
            }

            StageArtifact page;
            if ("/".equals(localPath)) {
                page = chooseRootPage(snapshot, project.rootPage());
            } else {
                page = findPageByContext(snapshot, localPath);
            }
            if (page == null) {
                return productionSecuredResponse(notFound("production_page_not_found",
                        "No promoted Page is configured for this context."));
            }
            return productionSecuredResponse(serveProductionPage(
                    project, request.withoutCookie(Authentication.SESSION_COOKIE_NAME), snapshot, page, contextPath));
        } catch (StageRuntimeException exception) {
            return productionSecuredResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to serve a Production request.", exception);
            return productionSecuredResponse(internalError("production_runtime_failed"));
        }
    }

    private static String stripContextPath(String contextPath, String requestPath) {
        if (contextPath == null || requestPath == null) return null;
        String context = contextPath.endsWith("/") ? contextPath : contextPath + "/";
        if ("/".equals(context)) return requestPath.isBlank() ? "/" : requestPath;
        String withoutTrailing = context.substring(0, context.length() - 1);
        if (requestPath.equals(withoutTrailing)) return "/";
        if (!requestPath.startsWith(context)) return null;
        String remainder = requestPath.substring(context.length());
        return remainder.isEmpty() ? "/" : "/" + remainder;
    }

    private static String normalizedContextBase(String contextPath) {
        if (contextPath == null || contextPath.isBlank() || "/".equals(contextPath)) return "/";
        return contextPath.endsWith("/") ? contextPath : contextPath + "/";
    }

    private static Map<String, String> productionVersionMap(ReleaseSnapshot snapshot) {
        Map<String, String> versions = new LinkedHashMap<>();
        for (StageArtifact artifact : snapshot.artifacts().values()) {
            versions.put(artifact.kind() + "|" + artifact.name(), artifact.version());
        }
        return Map.copyOf(versions);
    }

    private StageArtifact findPageByContext(ReleaseSnapshot snapshot, String requestedContext) {
        for (StageArtifact page : snapshot.pages().values()) {
            if (readPageDefinition(snapshot, page).context().equalsIgnoreCase(requestedContext)) return page;
        }
        return null;
    }

    private HTTP.Response serveProductionPage(
            ProjectInfo project,
            HTTP.Request request,
            ReleaseSnapshot snapshot,
            StageArtifact page,
            String contextPath
    ) {
        StageFile htmlFile = chooseHtmlFile(page);
        if (htmlFile == null) {
            return notFound("production_html_file_not_found",
                    "The promoted Page artifact does not contain an HTML entry file.");
        }
        String html = new String(readAndVerifyRequestedFile(htmlFile), StandardCharsets.UTF_8);
        Set<String> componentAssets = new LinkedHashSet<>();
        String contextBase = normalizedContextBase(contextPath);
        html = expandComponents(project.code(), snapshot, html, new LinkedHashSet<>(), 0,
                componentAssets, contextBase);
        html = injectComponentAssets(html, componentAssets);

        PageDefinition definition = readPageDefinition(snapshot, page);
        Map<String, String> versions = productionVersionMap(snapshot);
        WebServices.PageAuthorizationResult authorization = webServices == null
                ? new WebServices.PageAuthorizationResult(true, 200, "", html, Set.of())
                : webServices.authorizeProductionPageForRender(project.code(), request, html,
                        definition.context(), definition.requiredAuthentication(),
                        definition.requiredAuthorization(), versions);
        if (!authorization.allowed()) return authorizationErrorPage(authorization.status());

        String filtered = filterAccessCodeElements(authorization.html(), authorization.disabledAccessCodes());
        String rewrittenHtml = rewriteHtmlReferences(project.code(), snapshot, page,
                htmlFile.relativePath(), filtered, contextBase);
        rewrittenHtml = injectBrowserUtils(rewrittenHtml, contextBase + "__jali/jali-utils.js");
        byte[] rewritten = rewrittenHtml.getBytes(StandardCharsets.UTF_8);
        if (rewritten.length > MAX_SERVED_FILE_BYTES) {
            return HTTP.Response.json(413, Map.of("error", "production_file_too_large"));
        }
        return HTTP.Response.bytes(200, "text/html; charset=UTF-8", rewritten)
                .withHeader("Cache-Control", "no-store")
                .withHeader("X-Content-Type-Options", "nosniff");
    }

    private HTTP.Response handleProductionArtifactFile(
            ProjectInfo project,
            HTTP.Request request,
            ReleaseSnapshot snapshot,
            String contextBase
    ) {
        String kind = normalizeKind(request.queryParam("kind"));
        String name = request.queryParam("name");
        String path = request.queryParam("path");
        String requestedVersion = request.queryParam("version");
        if (!List.of("page", "component", "shared.js", "shared.css").contains(kind)
                || !isSafeSegment(name) || !isSafeRelativePath(path)) {
            return badRequest("invalid_production_file_reference", "A valid promoted artifact and relative file path are required.");
        }
        StageArtifact artifact = findArtifact(snapshot, kind, name);
        if (artifact == null) return notFound("production_artifact_not_found", "The artifact is not promoted to Production.");
        if (requestedVersion != null && !requestedVersion.isBlank()
                && !requestedVersion.equals(artifact.version())) {
            return HTTP.Response.json(409, Map.of("error", "production_artifact_version_mismatch"));
        }
        if (kind.startsWith("shared.") && (requestedVersion == null || !requestedVersion.equals(artifact.version()))) {
            return HTTP.Response.json(409, Map.of("error", "production_library_version_mismatch"));
        }
        if ("shared.js".equals(kind) && !path.toLowerCase(Locale.ROOT).endsWith(".js")
                && !path.toLowerCase(Locale.ROOT).endsWith(".mjs")) {
            return badRequest("invalid_shared_library_file", "JavaScript libraries can only serve JavaScript files.");
        }
        if ("shared.css".equals(kind) && !path.toLowerCase(Locale.ROOT).endsWith(".css")) {
            return badRequest("invalid_shared_library_file", "CSS libraries can only serve CSS files.");
        }
        StageFile file = artifact.files().get(path);
        if (file == null) return notFound("production_file_not_found", "The requested file is not part of this promoted artifact.");
        byte[] content = readAndVerifyRequestedFile(file);
        return serveBytes(project.code(), snapshot, artifact, file, content, contextBase)
                .withHeader("Cache-Control", "public, max-age=300")
                .withHeader("X-Content-Type-Options", "nosniff");
    }

    private HTTP.Response handleProductionWritableFile(ProjectInfo project, String localPath, String downloadFlag) {
        String relative = localPath.substring("/writable/".length());
        if (!isSafeRelativePath(relative)) return notFound("production_file_not_found", "The requested Production file was not found.");
        Path projectRoot = projectRoot(project.code());
        Path writableRoot = projectRoot.resolve("production").resolve("writable").normalize();
        Path target = writableRoot.resolve(relative).normalize();
        if (!target.startsWith(writableRoot) || Files.isSymbolicLink(writableRoot)
                || Files.isSymbolicLink(target)) {
            return notFound("production_file_not_found", "The requested Production file was not found.");
        }
        try {
            if (!Files.isDirectory(writableRoot, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                return notFound("production_file_not_found", "The requested Production file was not found.");
            }
            Path current = writableRoot;
            for (Path segment : writableRoot.relativize(target)) {
                current = current.resolve(segment);
                if (Files.isSymbolicLink(current)) return notFound("production_file_not_found", "The requested Production file was not found.");
            }
            long size = Files.size(target);
            if (size > MAX_SERVED_FILE_BYTES) return HTTP.Response.json(413, Map.of("error", "production_file_too_large"));
            HTTP.Response response = HTTP.Response.bytes(200, contentType(relative), Files.readAllBytes(target))
                    .withHeader("Cache-Control", "public, max-age=300")
                    .withHeader("X-Content-Type-Options", "nosniff");
            if (isDownloadRequested(downloadFlag)) {
                response = response.withHeader("Content-Disposition", attachmentHeader(target.getFileName().toString()));
            }
            return response;
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING, "Unable to read a Production writable file.", exception);
            return internalError("production_file_read_failed");
        }
    }

    private HTTP.Response productionSecuredResponse(HTTP.Response response) {
        return response.withHeader("Content-Security-Policy",
                        "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:; "
                                + "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; "
                                + "media-src 'self' data: blob:; connect-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'self'")
                .withHeader("X-Content-Type-Options", "nosniff")
                .withHeader("Referrer-Policy", "strict-origin-when-cross-origin")
                .withHeader("X-Frame-Options", "SAMEORIGIN");
    }

    private ReleaseSnapshot loadProductionRelease(ProjectInfo project) {
        String code = project.code();
        String cacheKey = code.toUpperCase(Locale.ROOT);
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectRoot(code);
        Path productionRoot = projectRoot.resolve("production").normalize();
        Path manifestFile = productionRoot.resolve(PRODUCTION_ACTIVE_MANIFEST).normalize();
        try {
            requireSafeDirectory(projectsRoot, "Projects directory");
            requireSafeDirectory(projectRoot, "Project directory");
            requireSafeDirectory(productionRoot, "Production directory");
            if (!manifestFile.startsWith(productionRoot) || Files.isSymbolicLink(manifestFile)
                    || !Files.isRegularFile(manifestFile, LinkOption.NOFOLLOW_LINKS)) {
                throw new StageRuntimeException(503, "production_not_promoted",
                        "No artifacts have been promoted to Production for this project.");
            }
            long manifestSize = Files.size(manifestFile);
            if (manifestSize <= 0 || manifestSize > MAX_MANIFEST_BYTES) {
                throw new IOException("Production active-artifact manifest has an invalid size.");
            }
            byte[] manifestBytes = Files.readAllBytes(manifestFile);
            String fingerprint = sha256Hex(manifestBytes);
            ReleaseSnapshot cached = productionReleaseCache.get(cacheKey);
            if (cached != null && cached.manifestSha256().equals(fingerprint)) return cached;

            Map<String, Object> manifest = JSON.readValue(manifestBytes, MAP_TYPE);
            Object rawArtifacts = manifest.get("artifacts");
            if (!(rawArtifacts instanceof Map<?, ?> activeMap) || activeMap.isEmpty()) {
                throw new StageRuntimeException(503, "production_empty",
                        "Production has no promoted artifacts yet.");
            }
            Map<String, StageArtifact> artifacts = new LinkedHashMap<>();
            Map<String, StageArtifact> pages = new LinkedHashMap<>();
            int totalFiles = 0;
            long totalBytes = 0L;
            for (Map.Entry<?, ?> entry : activeMap.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                String[] identity = entry.getKey().toString().split("\\|", 2);
                if (identity.length != 2 || !isSafeSegment(identity[1])) {
                    throw new IOException("Production manifest contains an invalid artifact identity.");
                }
                ArtifactStore.ArtifactKind kind = ArtifactStore.ArtifactKind.fromId(identity[0]);
                String name = identity[1];
                String version = entry.getValue().toString();
                if (!isSafeSegment(version)) throw new IOException("Production manifest contains an invalid version.");
                Path artifactRoot = productionRoot.resolve(kind.directory()).resolve(name).resolve(version).normalize();
                if (!artifactRoot.startsWith(productionRoot)) throw new IOException("Production artifact path escaped its root.");
                requireSafeDescendantDirectory(productionRoot, artifactRoot, "Production artifact directory");
                Map<String, StageFile> files = new LinkedHashMap<>();
                try (Stream<Path> paths = Files.walk(artifactRoot)) {
                    for (Path file : paths.filter(path -> !path.equals(artifactRoot)).toList()) {
                        if (Files.isSymbolicLink(file)) throw new IOException("Production artifact contains a symbolic link.");
                        if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) continue;
                        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Production artifact contains an unsupported file.");
                        String relative = artifactRoot.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
                        if (!isSafeRelativePath(relative)) throw new IOException("Production artifact contains an unsafe path.");
                        long size = Files.size(file);
                        if (size > MAX_SERVED_FILE_BYTES || totalBytes + size > MAX_RELEASE_BYTES || ++totalFiles > MAX_FILES) {
                            throw new IOException("Production artifact set exceeds configured limits.");
                        }
                        byte[] bytes = Files.readAllBytes(file);
                        totalBytes += bytes.length;
                        files.put(relative, new StageFile(kind.id(), name, version, relative,
                                file.toAbsolutePath().normalize(), artifactRoot, bytes.length, sha256Hex(bytes)));
                    }
                }
                if (files.isEmpty()) throw new IOException("A promoted Production artifact is empty: " + kind.id() + "/" + name);
                StageArtifact artifact = new StageArtifact(kind.id(), name, version, Map.copyOf(files));
                artifacts.put(artifactKey(kind.id(), name), artifact);
                if (kind == ArtifactStore.ArtifactKind.PAGE) pages.put(name.toLowerCase(Locale.ROOT), artifact);
            }
            ReleaseSnapshot snapshot = new ReleaseSnapshot(code, "PROD-" + fingerprint.substring(0, 16),
                    productionRoot, 1, fingerprint, Map.copyOf(artifacts), Map.copyOf(pages), totalFiles, totalBytes);
            productionReleaseCache.put(cacheKey, snapshot);
            return snapshot;
        } catch (StageRuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Unable to load Production artifacts for " + code + ".", exception);
            throw new StageRuntimeException(503, "production_release_unavailable",
                    "The promoted Production artifact set could not be read safely.");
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
            StageArtifact rootPage = chooseRootPage(snapshot, project.rootPage());
            if (rootPage == null) {
                return securedResponse(notFound("stage_page_not_found",
                        "The active Stage release does not contain the configured root Page."));
            }
            return securedResponse(servePage(project, request, snapshot, rootPage, "/"));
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
            String context = pageContext(snapshot, page);
            return securedResponse(servePage(project, request, snapshot, page, context));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to serve a named Stage page.", exception);
            return securedResponse(internalError("stage_runtime_failed"));
        }
    }

    private HTTP.Response handlePageContext(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        String requestedCode = request.pathParam("projectCode");
        String requestedContext = "/" + request.pathParam("pageContext");
        try {
            ProjectInfo project = requireProject(requestedCode);
            ReleaseSnapshot snapshot = loadActiveRelease(project);
            StageArtifact page = snapshot.pages().values().stream()
                    .filter(candidate -> pageContext(snapshot, candidate).equalsIgnoreCase(requestedContext))
                    .findFirst().orElse(null);
            if (page == null) {
                return securedResponse(notFound("stage_page_not_found",
                        "No active Stage Page is configured for this context."));
            }
            return securedResponse(servePage(project, request, snapshot, page, requestedContext));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to resolve a Stage Page context.", exception);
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

        if (!List.of("page", "component", "shared.js", "shared.css").contains(kind)) {
            return securedResponse(badRequest(
                    "unsupported_stage_file_kind",
                    "Stage serves page, component and shared library files only."
            ));
        }
        String requestedVersion = request.queryParam("version");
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
            if (kind.startsWith("shared.")
                    && (requestedVersion == null || !requestedVersion.equals(artifact.version()))) {
                return securedResponse(HTTP.Response.json(409, Map.of(
                        "error", "shared_library_version_mismatch",
                        "message", "The imported library version does not match the active Stage release. Deploy the pinned library version or update the import."
                )));
            }
            if ("shared.js".equals(kind) && !path.toLowerCase(Locale.ROOT).endsWith(".js")) {
                return securedResponse(badRequest("invalid_shared_library_file", "JavaScript libraries can only serve .js files."));
            }
            if ("shared.css".equals(kind) && !path.toLowerCase(Locale.ROOT).endsWith(".css")) {
                return securedResponse(badRequest("invalid_shared_library_file", "CSS libraries can only serve .css files."));
            }

            StageFile stageFile = artifact.files().get(path);
            if (stageFile == null) {
                return securedResponse(notFound("stage_file_not_found",
                        "The requested file is not part of the captured artifact version."));
            }

            byte[] content = readAndVerifyRequestedFile(stageFile);
            return securedResponse(serveBytes(project.code(), snapshot, artifact, stageFile, content));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to serve a Stage artifact file.", exception);
            return securedResponse(internalError("stage_file_read_failed"));
        }
    }

    private HTTP.Response handleBrowserUtils(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        try {
            String code = request.pathParam("projectCode");
            ProjectInfo project = requireProject(code);
            ReleaseSnapshot snapshot = loadActiveRelease(project);
            return securedResponse(serveBrowserUtils(project.code(), snapshot,
                    "/stage/" + project.code() + "/", "STAGE"));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Could not build Stage JaliUtils browser helpers.", exception);
            return securedResponse(internalError("stage_browser_utils_failed"));
        }
    }

    private HTTP.Response handleBrowserUpload(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        try {
            String code = request.pathParam("projectCode");
            ProjectInfo project = requireProject(code);
            if (webServices == null) {
                return securedResponse(HTTP.Response.json(503, Map.of("error", "stage_authorization_unavailable")));
            }
            HTTP.Request projectRequest = request.withoutCookie(Authentication.SESSION_COOKIE_NAME);
            HTTP.Response denied = webServices.authorizePageRequest(project.code(), projectRequest);
            if (denied != null) return securedResponse(denied);
            Path root = projectRoot(project.code());
            return securedResponse(writeBrowserUpload(root.resolve("writable"), root, projectRequest,
                    "/stage/" + project.code() + "/"));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Could not save a Stage writable upload.", exception);
            return securedResponse(internalError("stage_upload_failed"));
        }
    }

    private HTTP.Response serveBrowserUtils(
            String projectCode,
            ReleaseSnapshot snapshot,
            String basePath,
            String environment
    ) {
        List<Map<String, Object>> services = browserServiceDescriptors(snapshot);
        byte[] content = JaliBrowserUtils.build(projectCode, environment, basePath, services);
        return HTTP.Response.bytes(200, "application/javascript; charset=UTF-8", content)
                .withHeader("Cache-Control", "no-store")
                .withHeader("X-Content-Type-Options", "nosniff");
    }

    private List<Map<String, Object>> browserServiceDescriptors(ReleaseSnapshot snapshot) {
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> functionNames = new LinkedHashSet<>();
        for (StageArtifact artifact : snapshot.artifacts().values()) {
            String definitionPath;
            if ("ws.easy".equals(artifact.kind())) definitionPath = "service.json";
            else if ("ws.java".equals(artifact.kind())) definitionPath = "module.json";
            else continue;
            StageFile definitionFile = artifact.files().get(definitionPath);
            if (definitionFile == null) continue;
            try {
                Map<String, Object> definition = JSON.readValue(readAndVerifyRequestedFile(definitionFile), MAP_TYPE);
                if ("ws.java".equals(artifact.kind())
                        && !"endpoint".equalsIgnoreCase(stringValue(definition.get("type")))) continue;
                if (Boolean.FALSE.equals(definition.get("enabled"))) continue;
                String method = stringValue(definition.get("method")).toUpperCase(Locale.ROOT);
                String path = stringValue(definition.get("path"));
                if (!List.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(method)
                        || path == null || !path.matches("/api/[A-Za-z][A-Za-z0-9._~-]{0,79}")) continue;
                String exposedName = stringValue(definition.get("name"));
                if (exposedName == null || exposedName.isBlank()) exposedName = artifact.name();
                String safeSuffix = exposedName.replaceAll("[^A-Za-z0-9_$]", "_");
                if (safeSuffix.isBlank()) safeSuffix = "WebService";
                String functionName = "call_" + safeSuffix;
                String uniqueFunctionName = functionName;
                int duplicate = 2;
                while (!functionNames.add(uniqueFunctionName)) uniqueFunctionName = functionName + "_" + duplicate++;

                List<Map<String, Object>> inputs = new ArrayList<>();
                Object rawInputs = definition.get("inputs");
                if (rawInputs instanceof List<?> declared) {
                    for (Object rawInput : declared) {
                        if (!(rawInput instanceof Map<?, ?> map)) continue;
                        String inputName = stringValue(map.get("name"));
                        String source = stringValue(map.get("source"));
                        if (inputName == null || inputName.isBlank()) continue;
                        Map<String, Object> input = new LinkedHashMap<>();
                        input.put("name", inputName);
                        input.put("source", source == null || source.isBlank() ? "BODY" : source.toUpperCase(Locale.ROOT));
                        String inputType = stringValue(map.get("type"));
                        if (inputType != null && !inputType.isBlank()) input.put("type", inputType);
                        input.put("required", !Boolean.FALSE.equals(map.get("required")));
                        if (map.get("defaultValue") != null) input.put("defaultValue", map.get("defaultValue"));
                        inputs.add(Map.copyOf(input));
                    }
                }
                Map<String, Object> descriptor = new LinkedHashMap<>();
                descriptor.put("name", exposedName);
                descriptor.put("functionName", uniqueFunctionName);
                descriptor.put("method", method);
                descriptor.put("path", path);
                descriptor.put("inputs", List.copyOf(inputs));
                result.add(Map.copyOf(descriptor));
            } catch (Exception exception) {
                LOGGER.log(Level.FINE, "Skipping invalid Web Service definition while preparing browser helpers: "
                        + artifact.name(), exception);
            }
        }
        result.sort(Comparator.comparing((Map<String, Object> item) -> String.valueOf(item.get("name")),
                String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    private static String injectBrowserUtils(String html, String scriptPath) {
        String markup = "<script src=\"" + scriptPath.replace("&", "&amp;").replace("\"", "%22")
                + "\"></script>";
        Matcher head = Pattern.compile("(?is)<head\\b[^>]*>").matcher(html == null ? "" : html);
        String source = html == null ? "" : html;
        if (head.find()) {
            return source.substring(0, head.end()) + "\n" + markup + source.substring(head.end());
        }
        return markup + "\n" + source;
    }

    private HTTP.Response writeBrowserUpload(
            Path writableRoot,
            Path projectRoot,
            HTTP.Request request,
            String applicationBase
    ) {
        String relative = request.queryParam("path");
        if (!isSafeRelativePath(relative)) {
            return badRequest("invalid_upload_path", "Upload path must be a safe relative path beneath writable/.");
        }
        byte[] bytes = request.body();
        if (bytes.length > MAX_SERVED_FILE_BYTES) {
            return HTTP.Response.json(413, Map.of("error", "upload_too_large", "maxBytes", MAX_SERVED_FILE_BYTES));
        }
        try {
            Path safeProjectRoot = projectRoot.toAbsolutePath().normalize();
            Path root = writableRoot.toAbsolutePath().normalize();
            if (!root.startsWith(safeProjectRoot) || Files.isSymbolicLink(safeProjectRoot)) {
                return HTTP.Response.json(400, Map.of("error", "invalid_writable_root"));
            }
            ensureDirectoryWithoutLinks(safeProjectRoot, root);
            Path target = root.resolve(relative).normalize();
            if (!target.startsWith(root) || target.equals(root)) {
                return badRequest("invalid_upload_path", "Upload path must remain inside writable/.");
            }
            Path parent = target.getParent();
            ensureDirectoryWithoutLinks(root, parent);
            rejectSymlinkBelow(root, target);
            boolean overwrite = "true".equalsIgnoreCase(request.queryParam("overwrite", "false"));
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(target) || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    return HTTP.Response.json(409, Map.of("error", "upload_target_not_file"));
                }
                if (!overwrite) return HTTP.Response.json(409, Map.of("error", "file_already_exists", "path", relative));
            }
            Path temporary = parent.resolve(".jali-upload-" + java.util.UUID.randomUUID() + ".tmp");
            Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                if (overwrite) Files.move(temporary, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                else Files.move(temporary, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                if (overwrite) Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                else Files.move(temporary, target);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return HTTP.Response.json(201, Map.of(
                    "success", true,
                    "path", "writable/" + relative,
                    "sizeBytes", bytes.length,
                    "url", normalizeContextForUrl(applicationBase) + "writable/" + encodeUrlPath(relative)
            ));
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.WARNING, "A project writable upload was rejected or could not be saved.", exception);
            return HTTP.Response.json(400, Map.of("error", "upload_failed", "message", "The file could not be saved safely."));
        }
    }

    private static void ensureDirectoryWithoutLinks(Path root, Path target) throws IOException {
        Path safeRoot = root.toAbsolutePath().normalize();
        Path safeTarget = target.toAbsolutePath().normalize();
        if (!safeTarget.startsWith(safeRoot)) throw new IllegalArgumentException("Writable path escaped its root.");
        if (Files.isSymbolicLink(safeRoot)) throw new IllegalArgumentException("Writable directory cannot be a symbolic link.");
        if (!Files.exists(safeRoot, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(safeRoot);
        if (!Files.isDirectory(safeRoot, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("Writable root is not a directory.");
        Path cursor = safeRoot;
        for (Path segment : safeRoot.relativize(safeTarget)) {
            cursor = cursor.resolve(segment);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(cursor) || !Files.isDirectory(cursor, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalArgumentException("Writable path contains a symbolic link or non-directory parent.");
                }
            } else {
                Files.createDirectory(cursor);
            }
        }
    }

    private static void rejectSymlinkBelow(Path root, Path target) throws IOException {
        Path safeRoot = root.toAbsolutePath().normalize();
        Path safeTarget = target.toAbsolutePath().normalize();
        if (!safeTarget.startsWith(safeRoot)) throw new IllegalArgumentException("Writable path escaped its root.");
        Path cursor = safeRoot;
        for (Path segment : safeRoot.relativize(safeTarget)) {
            cursor = cursor.resolve(segment);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(cursor)) {
                throw new IllegalArgumentException("Symbolic links are not allowed in writable/.");
            }
        }
    }

    private static boolean isDownloadRequested(String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    private static String attachmentHeader(String fileName) {
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename*=UTF-8''" + encoded;
    }

    private static String encodeUrlPath(String relative) {
        return java.util.Arrays.stream(relative.split("/", -1))
                .map(segment -> URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(java.util.stream.Collectors.joining("/"));
    }

    private static String normalizeContextForUrl(String context) {
        if (context == null || context.isBlank()) return "/";
        String value = context.startsWith("/") ? context : "/" + context;
        return value.endsWith("/") ? value : value + "/";
    }

    private HTTP.Response handleWritableFile(HTTP.Request request) {
        if (!isPanelRequest(request)) {
            return securedResponse(notFound("not_found", "The requested resource was not found."));
        }
        String code = request.pathParam("projectCode");
        String relative = request.pathParam("filePath");
        if (!isSafeRelativePath(relative)) {
            return securedResponse(notFound("writable_file_not_found", "The requested writable file was not found."));
        }
        try {
            requireProject(code);
            Path root = projectRoot(code).resolve("writable").normalize();
            if (!root.startsWith(projectRoot(code)) || Files.isSymbolicLink(root)
                    || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                return securedResponse(notFound("writable_file_not_found", "The requested writable file was not found."));
            }
            Path file = root.resolve(relative).normalize();
            if (!file.startsWith(root) || Files.isSymbolicLink(file)) {
                return securedResponse(notFound("writable_file_not_found", "The requested writable file was not found."));
            }
            Path current = root;
            for (Path segment : root.relativize(file)) {
                current = current.resolve(segment);
                if (Files.isSymbolicLink(current)) {
                    return securedResponse(notFound("writable_file_not_found", "The requested writable file was not found."));
                }
            }
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return securedResponse(notFound("writable_file_not_found", "The requested writable file was not found."));
            }
            long size = Files.size(file);
            if (size > MAX_SERVED_FILE_BYTES) {
                return securedResponse(HTTP.Response.json(413, Map.of("error", "writable_file_too_large")));
            }
            byte[] content = Files.readAllBytes(file);
            HTTP.Response response = HTTP.Response.bytes(200, contentType(relative), content);
            if (isDownloadRequested(request.queryParam("download"))) {
                response = response.withHeader("Content-Disposition", attachmentHeader(file.getFileName().toString()));
            }
            return securedResponse(response);
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING, "Unable to read a project writable file.", exception);
            return securedResponse(internalError("writable_file_read_failed"));
        } catch (StageRuntimeException exception) {
            return securedResponse(failure(exception));
        }
    }

    private HTTP.Response servePage(
            ProjectInfo project,
            HTTP.Request request,
            ReleaseSnapshot snapshot,
            StageArtifact page,
            String requestedContext
    ) {
        StageFile htmlFile = chooseHtmlFile(page);
        if (htmlFile == null) {
            return notFound("stage_html_file_not_found",
                    "The Page artifact does not contain an .html or .htm file.");
        }
        byte[] content = readAndVerifyRequestedFile(htmlFile);
        String html = new String(content, StandardCharsets.UTF_8);
        Set<String> componentAssets = new LinkedHashSet<>();
        html = expandComponents(project.code(), snapshot, html, new LinkedHashSet<>(), 0, componentAssets);
        html = injectComponentAssets(html, componentAssets);

        PageDefinition definition = readPageDefinition(snapshot, page);
        String effectiveContext = requestedContext == null ? definition.context() : requestedContext;
        WebServices.PageAuthorizationResult authorization = webServices == null
                ? new WebServices.PageAuthorizationResult(true, 200, "", html, Set.of())
                : webServices.authorizePageForRender(project.code(),
                        request.withoutCookie(Authentication.SESSION_COOKIE_NAME), html, effectiveContext,
                        definition.requiredAuthentication(), definition.requiredAuthorization());
        if (!authorization.allowed()) {
            return authorizationErrorPage(authorization.status());
        }

        String filtered = filterAccessCodeElements(authorization.html(), authorization.disabledAccessCodes());
        String rewrittenHtml = rewriteHtmlReferences(project.code(), snapshot, page, htmlFile.relativePath(), filtered);
        rewrittenHtml = injectBrowserUtils(rewrittenHtml,
                "/stage/" + project.code() + "/__jali/jali-utils.js");
        byte[] rewritten = rewrittenHtml.getBytes(StandardCharsets.UTF_8);
        if (rewritten.length > MAX_SERVED_FILE_BYTES) {
            return HTTP.Response.json(413, Map.of(
                    "error", "stage_file_too_large",
                    "message", "The rendered Stage Page exceeds the 16 MiB response limit."
            ));
        }
        return HTTP.Response.bytes(200, "text/html; charset=UTF-8", rewritten);
    }

    private static HTTP.Response authorizationErrorPage(int status) {
        String title = status == 401 ? "Authentication required" : "Unauthorized access";
        String body = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>"
                + title + "</title></head><body><main><h1>" + title + "</h1><p>You are not allowed to view this page.</p></main></body></html>";
        return HTTP.Response.bytes(status, "text/html; charset=UTF-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private PageDefinition readPageDefinition(ReleaseSnapshot snapshot, StageArtifact page) {
        StageFile metadata = page.files().get("page.json");
        if (metadata == null) {
            String legacyContext = "/" + page.name();
            return new PageDefinition(legacyContext, true, true);
        }
        try {
            Map<String, Object> values = JSON.readValue(readAndVerifyRequestedFile(metadata), MAP_TYPE);
            String context = stringValue(values.get("context"));
            if (context == null || !(context.equals("/") || context.matches("/[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))) {
                context = "/" + page.name();
            }
            boolean auth = values.get("requiredAuthentication") instanceof Boolean value ? value : true;
            boolean authorization = values.get("requiredAuthorization") instanceof Boolean value ? value : true;
            return new PageDefinition(context, auth, authorization);
        } catch (Exception exception) {
            throw new StageRuntimeException(503, "page_definition_invalid",
                    "The Page definition is invalid in the active Stage release.");
        }
    }

    private String pageContext(ReleaseSnapshot snapshot, StageArtifact page) {
        return readPageDefinition(snapshot, page).context();
    }

    private static StageArtifact chooseRootPage(ReleaseSnapshot snapshot, String configuredRoot) {
        if (configuredRoot != null && !configuredRoot.isBlank()) {
            StageArtifact configured = snapshot.pages().get(configuredRoot.toLowerCase(Locale.ROOT));
            if (configured != null && chooseHtmlFile(configured) != null) return configured;
        }
        return chooseDefaultPage(snapshot);
    }

    private String expandComponents(
            String projectCode,
            ReleaseSnapshot snapshot,
            String html,
            Set<String> componentStack,
            int depth,
            Set<String> componentAssets
    ) {
        return expandComponents(projectCode, snapshot, html, componentStack, depth, componentAssets, null);
    }

    /** Expands Components while rewriting their asset URLs for Stage or Production. */
    private String expandComponents(
            String projectCode,
            ReleaseSnapshot snapshot,
            String html,
            Set<String> componentStack,
            int depth,
            Set<String> componentAssets,
            String productionContextBase
    ) {
        if (depth > 10) throw new StageRuntimeException(500, "component_depth_exceeded",
                "Component expansion exceeded the maximum nesting depth of 10.");
        String result = html;
        for (StageArtifact component : snapshot.artifacts().values()) {
            if (!"component".equalsIgnoreCase(component.kind())) continue;
            ComponentDefinition definition = readComponentDefinition(component);
            Pattern invocation = Pattern.compile("(?is)<\\s*" + Pattern.quote(definition.tagName())
                    + "\\b([^<>]*?)(?:/\\s*|)>");
            Matcher matcher = invocation.matcher(result);
            StringBuffer output = new StringBuffer();
            boolean changed = false;
            while (matcher.find()) {
                changed = true;
                if (componentStack.contains(component.name().toLowerCase(Locale.ROOT))) {
                    throw new StageRuntimeException(500, "component_cycle_detected",
                            "A recursive Component dependency was detected: " + component.name());
                }
                Map<String, String> attributes = parseComponentAttributes(matcher.group(1));
                if (attributes.containsKey("access-code")) {
                    throw new StageRuntimeException(400, "component_access_code_forbidden",
                            "access-code is controlled by the Component definition and cannot be passed as a custom attribute.");
                }
                for (String provided : attributes.keySet()) {
                    if (!definition.attributes().isEmpty()
                            && definition.attributes().stream().noneMatch(item -> item.equalsIgnoreCase(provided))) {
                        throw new StageRuntimeException(400, "component_attribute_unknown",
                                "Unknown attribute '" + provided + "' for Component <" + definition.tagName() + ">.");
                    }
                }
                StageFile templateFile = chooseHtmlFile(component);
                if (templateFile == null) throw new StageRuntimeException(503, "component_html_missing",
                        "A Component has no HTML template: " + component.name());
                String template = new String(readAndVerifyRequestedFile(templateFile), StandardCharsets.UTF_8);
                template = extractComponentAssetReferences(
                        projectCode, snapshot, component, templateFile.relativePath(), template,
                        componentAssets, definition.accessCode(), productionContextBase);
                for (Map.Entry<String, String> attr : attributes.entrySet()) {
                    String token = "#attribute-" + attr.getKey() + "#";
                    template = template.replaceAll("(?i)" + Pattern.quote(token), Matcher.quoteReplacement(escapeHtmlAttribute(attr.getValue())));
                }
                // Reject unresolved template parameters to avoid silently shipping broken markup.
                if (Pattern.compile("(?i)#attribute-[A-Za-z][A-Za-z0-9_-]*#").matcher(template).find()) {
                    throw new StageRuntimeException(400, "component_attribute_missing",
                            "A required Component attribute was not supplied for <" + definition.tagName() + ">.");
                }
                componentStack.add(component.name().toLowerCase(Locale.ROOT));
                String expanded = expandComponents(projectCode, snapshot, template, componentStack,
                        depth + 1, componentAssets, productionContextBase);
                componentStack.remove(component.name().toLowerCase(Locale.ROOT));
                if (definition.accessCode() != null) expanded = addComponentAccessCode(expanded, definition.accessCode());
                matcher.appendReplacement(output, Matcher.quoteReplacement(expanded));
            }
            matcher.appendTail(output);
            if (changed) result = output.toString();
        }
        return result;
    }

    /**
     * Moves a Component's external stylesheet and script references into the
     * Page head once per request. This prevents repeated custom-tag instances
     * from injecting and executing the same JavaScript file multiple times.
     */
    private String extractComponentAssetReferences(
            String projectCode,
            ReleaseSnapshot snapshot,
            StageArtifact component,
            String sourcePath,
            String template,
            Set<String> componentAssets,
            Integer accessCode
    ) {
        return extractComponentAssetReferences(projectCode, snapshot, component, sourcePath, template,
                componentAssets, accessCode, null);
    }

    private String extractComponentAssetReferences(
            String projectCode,
            ReleaseSnapshot snapshot,
            StageArtifact component,
            String sourcePath,
            String template,
            Set<String> componentAssets,
            Integer accessCode,
            String productionContextBase
    ) {
        String rewritten = rewriteHtmlReferences(projectCode, snapshot, component, sourcePath, template,
                productionContextBase);
        Pattern linkPattern = Pattern.compile("(?is)<link\\b[^>]*\\bhref\\s*=\\s*(['\"])[^'\"]+\\1[^>]*>");
        Matcher links = linkPattern.matcher(rewritten);
        StringBuffer withoutLinks = new StringBuffer();
        while (links.find()) {
            componentAssets.add(accessCode == null ? links.group() : addComponentAccessCode(links.group(), accessCode));
            links.appendReplacement(withoutLinks, "");
        }
        links.appendTail(withoutLinks);

        Pattern scriptPattern = Pattern.compile("(?is)<script\\b[^>]*\\bsrc\\s*=\\s*(['\"])[^'\"]+\\1[^>]*>(?:\\s*</script\\s*>)?");
        Matcher scripts = scriptPattern.matcher(withoutLinks.toString());
        StringBuffer withoutScripts = new StringBuffer();
        while (scripts.find()) {
            componentAssets.add(accessCode == null ? scripts.group() : addComponentAccessCode(scripts.group(), accessCode));
            scripts.appendReplacement(withoutScripts, "");
        }
        scripts.appendTail(withoutScripts);
        return withoutScripts.toString();
    }

    private static String injectComponentAssets(String html, Set<String> assets) {
        if (assets == null || assets.isEmpty()) return html;
        String markup = String.join("\n", assets);
        Matcher closingHead = Pattern.compile("(?i)</head\\s*>").matcher(html);
        if (closingHead.find()) return closingHead.replaceFirst(Matcher.quoteReplacement(markup + "\n</head>"));
        Matcher openingHead = Pattern.compile("(?i)<head\\b[^>]*>").matcher(html);
        if (openingHead.find()) return openingHead.replaceFirst(Matcher.quoteReplacement(openingHead.group() + "\n" + markup));
        return markup + "\n" + html;
    }

    private ComponentDefinition readComponentDefinition(StageArtifact component) {
        StageFile definitionFile = component.files().get("component.json");
        StageFile templateFile = chooseHtmlFile(component);
        if (templateFile == null) {
            throw new StageRuntimeException(503, "component_html_missing",
                    "A Component has no HTML template: " + component.name());
        }
        String template = new String(readAndVerifyRequestedFile(templateFile), StandardCharsets.UTF_8);
        if (definitionFile == null) {
            return new ComponentDefinition(
                    component.name().toLowerCase(Locale.ROOT),
                    componentAttributesFromTemplate(template),
                    null
            );
        }
        try {
            Map<String, Object> values = JSON.readValue(readAndVerifyRequestedFile(definitionFile), MAP_TYPE);
            String tag = stringValue(values.get("tagName"));
            if (tag == null || !tag.matches("[a-z][a-z0-9-]{0,63}")) {
                tag = component.name().toLowerCase(Locale.ROOT);
            }
            Set<String> attributes = new java.util.LinkedHashSet<>();
            Object rawAttributes = values.get("attributes");
            if (rawAttributes instanceof List<?> list) {
                for (Object value : list) attributes.add(String.valueOf(value).toLowerCase(Locale.ROOT));
            } else {
                attributes.addAll(componentAttributesFromTemplate(template));
            }
            Integer accessCode = null;
            Object rawCode = values.get("accessCode");
            if (rawCode instanceof Number number) accessCode = new java.math.BigDecimal(number.toString()).intValueExact();
            else if (rawCode != null && !String.valueOf(rawCode).isBlank()) accessCode = Integer.parseInt(String.valueOf(rawCode));
            if (accessCode != null && accessCode < 0) throw new NumberFormatException("negative access code");
            return new ComponentDefinition(tag, Set.copyOf(attributes), accessCode);
        } catch (Exception exception) {
            throw new StageRuntimeException(503, "component_definition_invalid",
                    "The Component definition is invalid in the active Stage release.");
        }
    }

    private static Set<String> componentAttributesFromTemplate(String template) {
        Set<String> attributes = new java.util.LinkedHashSet<>();
        Matcher matcher = Pattern.compile("(?i)#attribute-([A-Za-z][A-Za-z0-9_-]*)#").matcher(template);
        while (matcher.find()) attributes.add(matcher.group(1).toLowerCase(Locale.ROOT));
        return Set.copyOf(attributes);
    }

    private static Map<String, String> parseComponentAttributes(String raw) {
        Map<String, String> attributes = new LinkedHashMap<>();
        Pattern attribute = Pattern.compile("(?is)([A-Za-z][A-Za-z0-9_:-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s/>]+))");
        Matcher matcher = attribute.matcher(raw == null ? "" : raw);
        while (matcher.find()) {
            String name = matcher.group(1).toLowerCase(Locale.ROOT);
            String value = matcher.group(2) != null ? matcher.group(2)
                    : matcher.group(3) != null ? matcher.group(3) : matcher.group(4);
            attributes.put(name, value);
        }
        return attributes;
    }

    private static String escapeHtmlAttribute(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String addComponentAccessCode(String html, int accessCode) {
        StringBuilder output = new StringBuilder(html.length() + 64);
        int index = 0;
        while (index < html.length()) {
            int open = html.indexOf('<', index);
            if (open < 0) {
                output.append(html, index, html.length());
                break;
            }
            output.append(html, index, open);
            if (html.startsWith("<!--", open)) {
                int endComment = html.indexOf("-->", open + 4);
                if (endComment < 0) {
                    output.append(html.substring(open));
                    break;
                }
                output.append(html, open, endComment + 3);
                index = endComment + 3;
                continue;
            }
            int end = findHtmlTagEnd(html, open);
            if (end < 0) {
                output.append(html.substring(open));
                break;
            }
            String tagText = html.substring(open, end + 1);
            Matcher nameMatcher = Pattern.compile("(?is)^<\\s*(/?)\\s*([A-Za-z][A-Za-z0-9:-]*)").matcher(tagText);
            if (!nameMatcher.find() || !nameMatcher.group(1).isEmpty()) {
                output.append(tagText);
                index = end + 1;
                continue;
            }
            String tagName = nameMatcher.group(2).toLowerCase(Locale.ROOT);
            String cleaned = stripAccessCodeAttribute(tagText);
            String replacement = cleaned.replaceFirst("(?s)(/?)>$",
                    Matcher.quoteReplacement(" access-code=\"" + accessCode + "\"") + "$1>");
            output.append(replacement);
            index = end + 1;
            if (Set.of("script", "style", "textarea", "title").contains(tagName)
                    && !tagText.matches("(?s).*/\\s*>")) {
                int close = indexOfIgnoreCase(html, "</" + tagName, index);
                if (close < 0) {
                    output.append(html.substring(index));
                    break;
                }
                int closeEnd = findHtmlTagEnd(html, close);
                if (closeEnd < 0) {
                    output.append(html.substring(index));
                    break;
                }
                output.append(html, index, closeEnd + 1);
                index = closeEnd + 1;
            }
        }
        return output.toString();
    }

    private static String filterAccessCodeElements(String html, Set<Integer> disabledCodes) {
        if (html == null || html.isEmpty()) return "";
        Set<Integer> disabled = disabledCodes == null ? Set.of() : disabledCodes;
        StringBuilder output = new StringBuilder(html.length());
        List<HtmlStackEntry> stack = new ArrayList<>();
        int index = 0;
        while (index < html.length()) {
            HtmlStackEntry rawTop = stack.isEmpty() ? null : stack.get(stack.size() - 1);
            if (rawTop != null && Set.of("script", "style", "textarea", "title").contains(rawTop.tag())) {
                int close = indexOfIgnoreCase(html, "</" + rawTop.tag(), index);
                if (close < 0) {
                    if (!isInsideHiddenElement(stack)) output.append(html, index, html.length());
                    break;
                }
                if (close > index && !isInsideHiddenElement(stack)) output.append(html, index, close);
                index = close;
            }
            int open = html.indexOf('<', index);
            if (open < 0) {
                if (!isInsideHiddenElement(stack)) output.append(html, index, html.length());
                break;
            }
            if (open > index && !isInsideHiddenElement(stack)) output.append(html, index, open);
            if (html.startsWith("<!--", open)) {
                int endComment = html.indexOf("-->", open + 4);
                if (endComment < 0) {
                    if (!isInsideHiddenElement(stack)) output.append(html.substring(open));
                    break;
                }
                if (!isInsideHiddenElement(stack)) output.append(html, open, endComment + 3);
                index = endComment + 3;
                continue;
            }
            int end = findHtmlTagEnd(html, open);
            if (end < 0) {
                if (!isInsideHiddenElement(stack)) output.append(html.substring(open));
                break;
            }
            String tagText = html.substring(open, end + 1);
            Matcher nameMatcher = Pattern.compile("(?is)^<\\s*(/?)\\s*([A-Za-z][A-Za-z0-9:-]*)").matcher(tagText);
            if (!nameMatcher.find() || tagText.startsWith("<!") || tagText.startsWith("<?")) {
                if (!isInsideHiddenElement(stack)) output.append(tagText);
                index = end + 1;
                continue;
            }
            boolean closing = !nameMatcher.group(1).isEmpty();
            String tagName = nameMatcher.group(2).toLowerCase(Locale.ROOT);
            boolean parentHidden = isInsideHiddenElement(stack);
            if (closing) {
                int found = -1;
                for (int i = stack.size() - 1; i >= 0; i--) {
                    if (stack.get(i).tag().equals(tagName)) { found = i; break; }
                }
                boolean thisHidden = parentHidden;
                if (found >= 0) {
                    thisHidden = false;
                    for (int i = 0; i <= found; i++) if (stack.get(i).hidden()) thisHidden = true;
                    while (stack.size() > found) stack.remove(stack.size() - 1);
                }
                if (!thisHidden && !parentHidden) output.append(stripAccessCodeAttribute(tagText));
            } else {
                Integer accessCode = readAccessCode(tagText);
                boolean hidden = parentHidden || (accessCode != null && disabled.contains(accessCode));
                if (!hidden) output.append(stripAccessCodeAttribute(tagText));
                boolean selfClosing = tagText.matches("(?s).*/\\s*>") || Set.of("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr").contains(tagName);
                if (!selfClosing) stack.add(new HtmlStackEntry(tagName, hidden));
            }
            index = end + 1;
        }
        return output.toString();
    }

    private static boolean isInsideHiddenElement(List<HtmlStackEntry> stack) {
        for (HtmlStackEntry entry : stack) if (entry.hidden()) return true;
        return false;
    }

    private static Integer readAccessCode(String tag) {
        Matcher matcher = Pattern.compile("(?is)\\baccess-code\\s*=\\s*(?:\"(\\d+)\"|'(\\d+)'|(\\d+))").matcher(tag);
        if (!matcher.find()) return null;
        String raw = matcher.group(1) != null ? matcher.group(1) : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        try { return Integer.valueOf(raw); } catch (NumberFormatException exception) { return null; }
    }

    private static String stripAccessCodeAttribute(String tag) {
        return tag.replaceAll("(?is)\\s+access-code\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)", "");
    }

    private static int findHtmlTagEnd(String html, int start) {
        char quote = 0;
        for (int i = start + 1; i < html.length(); i++) {
            char ch = html.charAt(i);
            if (quote != 0) { if (ch == quote) quote = 0; }
            else if (ch == '\'' || ch == '\"') quote = ch;
            else if (ch == '>') return i;
        }
        return -1;
    }

    private static int indexOfIgnoreCase(String source, String target, int from) {
        return source.toLowerCase(Locale.ROOT).indexOf(target.toLowerCase(Locale.ROOT), from);
    }


    private HTTP.Response serveBytes(
            String projectCode,
            ReleaseSnapshot snapshot,
            StageArtifact artifact,
            StageFile file,
            byte[] originalBytes
    ) {
        return serveBytes(projectCode, snapshot, artifact, file, originalBytes, null);
    }

    private HTTP.Response serveBytes(
            String projectCode,
            ReleaseSnapshot snapshot,
            StageArtifact artifact,
            StageFile file,
            byte[] originalBytes,
            String productionContextBase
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
                    snapshot,
                    artifact,
                    file.relativePath(),
                    html,
                    productionContextBase
            ).getBytes(StandardCharsets.UTF_8);
        } else if (contentType.startsWith("text/css")) {
            String css = new String(originalBytes, StandardCharsets.UTF_8);
            responseBytes = rewriteCssReferences(
                    projectCode,
                    artifact,
                    file.relativePath(),
                    css,
                    productionContextBase
            ).getBytes(StandardCharsets.UTF_8);
        } else if (contentType.startsWith("text/javascript") && productionContextBase != null) {
            String script = new String(originalBytes, StandardCharsets.UTF_8);
            responseBytes = rewriteStageAssetUrlsForProduction(
                    projectCode, productionContextBase, script).getBytes(StandardCharsets.UTF_8);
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
                + "connect-src 'self'; "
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

    /**
     * Stage is a live view of each artifact's ACTIVE pointer. A commit or
     * activation therefore becomes visible on the next Stage request; users
     * do not need to create and execute a separate Stage deployment plan.
     *
     * Each source version remains immutable. The runtime verifies every
     * source file against a checksum captured while building the in-memory
     * snapshot, and replaces the cached snapshot only when the ACTIVE set
     * changes. Production remains an independently promoted environment.
     */
    private ReleaseSnapshot loadActiveRelease(ProjectInfo project) {
        String projectCode = project.code();
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectRoot(projectCode);
        Path stageRoot = projectRoot.resolve("stage").normalize();

        try {
            requireSafeDirectory(projectsRoot, "Projects directory");
            requireSafeDirectory(projectRoot, "Project directory");
            requireSafeDirectory(stageRoot, "Stage directory");

            List<ActiveSourceArtifact> activeSources = new ArrayList<>();
            for (ArtifactStore.ArtifactKind kind : ArtifactStore.ArtifactKind.values()) {
                for (String name : artifactStore.listArtifacts(projectCode, kind)) {
                    Optional<ArtifactStore.ArtifactVersion> active =
                            artifactStore.getActiveArtifact(projectCode, kind, name);
                    active.ifPresent(version -> activeSources.add(
                            new ActiveSourceArtifact(kind, name, version)));
                }
            }
            activeSources.sort(Comparator
                    .comparing((ActiveSourceArtifact item) -> item.kind().id())
                    .thenComparing(ActiveSourceArtifact::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(ActiveSourceArtifact::name));
            if (activeSources.isEmpty()) {
                throw new StageRuntimeException(503, "stage_has_no_active_artifacts",
                        "This project has no committed active artifacts in Stage.");
            }

            MessageDigest fingerprintDigest = sha256Digest();
            for (ActiveSourceArtifact item : activeSources) {
                fingerprintDigest.update((item.kind().id() + "|" + item.name() + "|"
                        + item.version().version() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            String fingerprint = HexFormat.of().formatHex(fingerprintDigest.digest());
            String cacheKey = projectCode.toUpperCase(Locale.ROOT);
            ReleaseSnapshot cached = releaseCache.get(cacheKey);
            if (cached != null && cached.manifestSha256().equals(fingerprint)) {
                return cached;
            }

            Map<String, StageArtifact> allArtifacts = new LinkedHashMap<>();
            Map<String, StageArtifact> pages = new LinkedHashMap<>();
            int totalFiles = 0;
            long totalBytes = 0L;

            for (ActiveSourceArtifact item : activeSources) {
                ArtifactStore.ArtifactKind kind = item.kind();
                String name = item.name();
                String version = item.version().version();
                Path artifactRoot = stageRoot.resolve(kind.directory()).resolve(name).resolve(version)
                        .toAbsolutePath().normalize();
                if (!artifactRoot.startsWith(stageRoot)) {
                    throw new IOException("An active artifact source path escaped the Stage directory.");
                }
                requireSafeDescendantDirectory(stageRoot, artifactRoot,
                        "Active artifact source directory");

                Map<String, StageFile> files = new LinkedHashMap<>();
                for (String relativePath : item.version().files()) {
                    if (!isSafeRelativePath(relativePath)) {
                        throw new IOException("An active artifact contains an unsafe source path.");
                    }
                    Path filePath = artifactRoot.resolve(relativePath).normalize();
                    if (!filePath.startsWith(artifactRoot)) {
                        throw new IOException("An active artifact file escaped its version directory.");
                    }
                    requireSafeDescendantDirectory(artifactRoot, filePath.getParent(),
                            "Active artifact file parent directory");
                    if (Files.isSymbolicLink(filePath)
                            || !Files.isRegularFile(filePath, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("An active artifact source file is missing or unsafe: " + relativePath);
                    }
                    long size = Files.size(filePath);
                    if (size > MAX_SERVED_FILE_BYTES) {
                        throw new IOException("An active artifact source file exceeds the Stage file size limit.");
                    }
                    byte[] content = Files.readAllBytes(filePath);
                    totalBytes += content.length;
                    if (totalBytes > MAX_RELEASE_BYTES || ++totalFiles > MAX_FILES) {
                        throw new IOException("The active Stage artifact set exceeds its configured size limits.");
                    }
                    StageFile stageFile = new StageFile(
                            kind.id(), name, version, relativePath, filePath,
                            artifactRoot, content.length, sha256Hex(content));
                    files.put(relativePath, stageFile);
                }
                StageArtifact artifact = new StageArtifact(
                        kind.id(), name, version, Map.copyOf(files));
                allArtifacts.put(artifactKey(kind.id(), name), artifact);
                if (kind == ArtifactStore.ArtifactKind.PAGE) {
                    pages.put(name.toLowerCase(Locale.ROOT), artifact);
                }
            }

            String liveCode = "LIVE-" + fingerprint.substring(0, 16);
            ReleaseSnapshot live = new ReleaseSnapshot(
                    projectCode,
                    liveCode,
                    stageRoot,
                    2,
                    fingerprint,
                    Map.copyOf(allArtifacts),
                    Map.copyOf(pages),
                    totalFiles,
                    totalBytes
            );
            releaseCache.put(cacheKey, live);
            return live;
        } catch (StageRuntimeException exception) {
            throw exception;
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING,
                    "Could not build the live Stage artifact view for project " + projectCode + ".",
                    exception);
            throw new StageRuntimeException(503, "stage_release_unavailable",
                    "The active Stage artifact set could not be read safely.");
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

    private String rewriteHtmlReferences(
            String projectCode,
            ReleaseSnapshot snapshot,
            StageArtifact artifact,
            String sourcePath,
            String html
    ) {
        return rewriteHtmlReferences(projectCode, snapshot, artifact, sourcePath, html, null);
    }

    private String rewriteHtmlReferences(
            String projectCode,
            ReleaseSnapshot snapshot,
            StageArtifact artifact,
            String sourcePath,
            String html,
            String productionContextBase
    ) {
        String kind = artifact.kind();
        String artifactName = artifact.name();
        Matcher matcher = HTML_REFERENCE.matcher(html);
        StringBuffer output = new StringBuffer();
        while (matcher.find()) {
            String reference = matcher.group(3);
            String replacement = toStageFileUrl(
                    projectCode, kind, artifactName, artifact.version(), sourcePath, reference,
                    productionContextBase
            );
            if (replacement == null) {
                matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group()));
            } else {
                String rebuilt = matcher.group(1) + matcher.group(2) + replacement + matcher.group(2);
                matcher.appendReplacement(output, Matcher.quoteReplacement(rebuilt));
            }
        }
        matcher.appendTail(output);
        String rewritten = output.toString();
        if (productionContextBase != null) {
            rewritten = rewriteStageAssetUrlsForProduction(projectCode, productionContextBase, rewritten);
        }

        // The suggestion workflow writes native ES-module imports plus a
        // JALI:IMPORT version marker into page JavaScript. Ensure local page
        // scripts are loaded as modules when such an import exists.
        boolean hasModuleImports = artifact.files().values().stream()
                .filter(file -> {
                    String lower = file.relativePath().toLowerCase(Locale.ROOT);
                    return lower.endsWith(".js") || lower.endsWith(".mjs");
                })
                .anyMatch(file -> {
                    try {
                        String source = new String(readAndVerifyRequestedFile(file), StandardCharsets.UTF_8);
                        return source.contains("JALI:IMPORT") || Pattern.compile("(?m)^\\s*import\\s+").matcher(source).find();
                    } catch (RuntimeException failure) {
                        throw failure;
                    }
                });
        if (hasModuleImports) {
            Pattern scriptTag = Pattern.compile(
                    "(?is)<script\\b[^>]*\\bsrc\\s*=\\s*(['\"])[^'\"]*/file\\?kind=page[^'\"]*\\1[^>]*>"
            );
            Pattern moduleType = Pattern.compile("(?i)\\btype\\s*=\\s*(['\"])module\\1");
            Pattern anyType = Pattern.compile("(?i)\\btype\\s*=\\s*(['\"])[^'\"]*\\1");
            Matcher scriptMatcher = scriptTag.matcher(rewritten);
            StringBuffer moduleHtml = new StringBuffer();
            while (scriptMatcher.find()) {
                String tag = scriptMatcher.group();
                String replacement = tag;
                if (!moduleType.matcher(tag).find()) {
                    Matcher typeMatcher = anyType.matcher(tag);
                    if (typeMatcher.find()) {
                        replacement = typeMatcher.replaceFirst("type=\"module\"");
                    } else {
                        replacement = tag.replaceFirst("(?i)<script\\b", "<script type=\"module\"");
                    }
                }
                scriptMatcher.appendReplacement(moduleHtml, Matcher.quoteReplacement(replacement));
            }
            scriptMatcher.appendTail(moduleHtml);
            rewritten = moduleHtml.toString();
        }
        return rewritten;
    }

    private String rewriteCssReferences(
            String projectCode,
            StageArtifact artifact,
            String sourcePath,
            String css
    ) {
        return rewriteCssReferences(projectCode, artifact, sourcePath, css, null);
    }

    private String rewriteCssReferences(
            String projectCode,
            StageArtifact artifact,
            String sourcePath,
            String css,
            String productionContextBase
    ) {
        Matcher matcher = CSS_URL.matcher(css);
        StringBuffer output = new StringBuffer();
        while (matcher.find()) {
            String reference = matcher.group(2).trim();
            String replacement = toStageFileUrl(
                    projectCode, artifact.kind(), artifact.name(), artifact.version(), sourcePath, reference,
                    productionContextBase
            );
            if (replacement == null) {
                matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group()));
            } else {
                String rebuilt = "url(\"" + replacement + "\")";
                matcher.appendReplacement(output, Matcher.quoteReplacement(rebuilt));
            }
        }
        matcher.appendTail(output);
        String rewritten = output.toString();

        // CSS permits both @import url("x.css") and @import "x.css". The
        // url(...) pass above handles the first form; this pass handles the
        // bare quoted form while preserving its original CSS syntax.
        Matcher importMatcher = CSS_IMPORT.matcher(rewritten);
        StringBuffer importOutput = new StringBuffer();
        while (importMatcher.find()) {
            String replacement = toStageFileUrl(
                    projectCode, artifact.kind(), artifact.name(), artifact.version(),
                    sourcePath, importMatcher.group(3).trim(), productionContextBase
            );
            if (replacement == null) {
                importMatcher.appendReplacement(importOutput, Matcher.quoteReplacement(importMatcher.group()));
            } else {
                String rebuilt = importMatcher.group(1) + importMatcher.group(2) + replacement + importMatcher.group(2);
                importMatcher.appendReplacement(importOutput, Matcher.quoteReplacement(rebuilt));
            }
        }
        importMatcher.appendTail(importOutput);
        String finalCss = importOutput.toString();
        return productionContextBase == null ? finalCss
                : rewriteStageAssetUrlsForProduction(projectCode, productionContextBase, finalCss);
    }

    private static String toStageFileUrl(
            String projectCode,
            String kind,
            String artifactName,
            String artifactVersion,
            String sourcePath,
            String rawReference
    ) {
        return toStageFileUrl(projectCode, kind, artifactName, artifactVersion,
                sourcePath, rawReference, null);
    }

    private static String toStageFileUrl(
            String projectCode,
            String kind,
            String artifactName,
            String artifactVersion,
            String sourcePath,
            String rawReference,
            String productionContextBase
    ) {
        if (rawReference == null || rawReference.isBlank()) {
            return null;
        }
        String reference = rawReference.trim();
        if (reference.startsWith("/writable/")) {
            String tail = reference.substring("/writable/".length());
            int suffixAt = tail.length();
            int queryAt = tail.indexOf('?');
            int fragmentAt = tail.indexOf('#');
            if (queryAt >= 0) suffixAt = Math.min(suffixAt, queryAt);
            if (fragmentAt >= 0) suffixAt = Math.min(suffixAt, fragmentAt);
            String relative = tail.substring(0, suffixAt);
            String suffix = tail.substring(suffixAt);
            if (isSafeRelativePath(relative)) {
                StringBuilder encoded = new StringBuilder();
                for (String part : relative.split("/")) {
                    if (encoded.length() > 0) encoded.append('/');
                    encoded.append(encode(part));
                }
                String base = productionContextBase == null
                        ? "/stage/" + encode(projectCode) + "/"
                        : normalizedContextBase(productionContextBase);
                return base + "writable/" + encoded + suffix;
            }
            return null;
        }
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
        // Preserve both query parameters and fragments when translating a
        // relative path into the immutable Stage artifact file route.
        String suffix = reference.substring(suffixIndex);
        if (relativePart.isBlank()) {
            return null;
        }

        String resolved = resolveRelativePath(sourcePath, relativePart);
        if (resolved == null) {
            return null;
        }

        if (productionContextBase != null) {
            return normalizedContextBase(productionContextBase) + "__jali/file?kind=" + encode(kind)
                    + "&name=" + encode(artifactName)
                    + "&version=" + encode(artifactVersion)
                    + "&path=" + encode(resolved)
                    + suffix;
        }
        return "/stage/" + encode(projectCode)
                + "/file?kind=" + encode(kind)
                + "&name=" + encode(artifactName)
                + (kind.startsWith("shared.") ? "&version=" + encode(artifactVersion) : "")
                + "&path=" + encode(resolved)
                + suffix;
    }

    /** Rebinds library imports inserted by the Workbench from the Stage preview URL to this Production context. */
    private static String rewriteStageAssetUrlsForProduction(
            String projectCode,
            String productionContextBase,
            String content
    ) {
        String contextBase = normalizedContextBase(productionContextBase);
        String encodedProject = Pattern.quote(encode(projectCode));
        Pattern stageFile = Pattern.compile("(?i)(?:https?://[^/\\s\"'<>]+)?/stage/"
                + encodedProject + "/file\\?");
        Matcher matcher = stageFile.matcher(content);
        return matcher.replaceAll(Matcher.quoteReplacement(contextBase + "__jali/file?"));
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

    private record ActiveSourceArtifact(ArtifactStore.ArtifactKind kind, String name,
                                        ArtifactStore.ArtifactVersion version) { }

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

    private record PageDefinition(String context, boolean requiredAuthentication, boolean requiredAuthorization) { }
    private record ComponentDefinition(String tagName, Set<String> attributes, Integer accessCode) { }
    private record HtmlStackEntry(String tag, boolean hidden) { }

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
