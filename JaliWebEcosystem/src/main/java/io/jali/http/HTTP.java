package io.jali.http;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

import java.util.logging.Level;
import java.util.logging.Logger;


/**
 * ============================================================
 * JALI HTTP
 * ============================================================
 *
 * Central HTTP/HTTPS transport and routing subsystem.
 *
 * RESPONSIBILITIES:
 *
 * 1. Start HTTP listeners.
 * 2. Start HTTPS listeners.
 * 3. Support multiple listeners and ports.
 * 4. Register application routes.
 * 5. Match dynamic URL parameters.
 * 6. Handle incoming HTTP requests.
 * 7. Generate HTTP responses.
 * 8. Provide JSON serialization.
 * 9. Execute middleware.
 * 10. Manage HTTP worker threads.
 * 11. Enforce request body limits.
 * 12. Apply common HTTP security headers.
 *
 *
 * ARCHITECTURE:
 *
 * This class is the public HTTP API.
 *
 * Authentication, authorization, project resolution,
 * database access and application business logic do not
 * belong here.
 *
 * They will be implemented in their respective packages
 * and connected through routes and middleware.
 *
 *
 * EXAMPLE:
 *
 * HTTP http = new HTTP();
 *
 * http.get("/health", request ->
 *     HTTP.Response.json(Map.of("status", "running"))
 * );
 *
 * http.post("/api/users", request -> {
 *
 *     Map data = request.json(Map.class);
 *
 *     return HTTP.Response.json(data);
 * });
 *
 * http.startHttp(
 *     "panel",
 *     new InetSocketAddress("127.0.0.1", 9090),
 *     64
 * );
 *
 *
 * DYNAMIC ROUTES:
 *
 * /api/projects/{projectId}/pages/{pageName}
 *
 * Request:
 *
 * /api/projects/5/pages/Home
 *
 * Parameters:
 *
 * projectId = 5
 * pageName  = Home
 *
 *
 * MIDDLEWARE:
 *
 * Authentication, RBAC, CORS, request logging and
 * other request filters are implemented externally.
 *
 *
 * ============================================================
 */
public final class HTTP implements AutoCloseable {


    // ========================================================
    // INTERNAL CONFIGURATION
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(HTTP.class.getName());

    private static final ObjectMapper JSON =
            new ObjectMapper(JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(100).build())
                    .build())
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** Shared request-body ceiling; file uploads use a 16 MiB per-file limit. */
    private static final int DEFAULT_MAX_BODY_SIZE =
            16 * 1024 * 1024;

    private static final int MAX_THREAD_QUEUE =
            512;

    static {
        // The JDK reads these before it parses the first request. Explicit JVM settings take precedence.
        System.getProperties().putIfAbsent("jdk.httpserver.maxConnections", "256");
        System.getProperties().putIfAbsent("sun.net.httpserver.maxReqTime", "60");
        System.getProperties().putIfAbsent("sun.net.httpserver.maxReqHeaders", "128");
        System.getProperties().putIfAbsent("sun.net.httpserver.maxReqHeaderSize", "49152");
    }


    // ========================================================
    // STATE
    // ========================================================

    private final ThreadPoolExecutor managementExecutor;
    private final ThreadPoolExecutor publishedExecutor;

    private final int maxRequestBodyBytes;
    private final RequestGuard requestGuard;

    private final CopyOnWriteArrayList<Route> routes =
            new CopyOnWriteArrayList<>();

    private final CopyOnWriteArrayList<Middleware> middlewares =
            new CopyOnWriteArrayList<>();

    private final Map<String, Listener> listeners =
            new ConcurrentHashMap<>();

    private final AtomicBoolean closed =
            new AtomicBoolean(false);


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates an HTTP subsystem with default settings.
     *
     * Default maximum request body: 16 MB, matching the runtime file-upload limit.
     */
    public HTTP() {
        this(() -> 600);
    }

    /** Creates the shared transport with a live, per-peer request budget. */
    public HTTP(IntSupplier requestsPerMinute) {
        this(
                DEFAULT_MAX_BODY_SIZE,
                Math.max(
                        4,
                        Math.min(
                                16,
                                Runtime.getRuntime().availableProcessors()
                        )
                ),
                requestsPerMinute
        );
    }


    /**
     * Creates an HTTP subsystem with custom settings.
     *
     * @param maxRequestBodyBytes maximum accepted request body
     * @param workerCount number of HTTP worker threads
     */
    public HTTP(
            int maxRequestBodyBytes,
            int workerCount
    ) {
        this(maxRequestBodyBytes, workerCount, () -> 600);
    }

    private HTTP(int maxRequestBodyBytes, int workerCount, IntSupplier requestsPerMinute) {

        if (maxRequestBodyBytes < 1
                || maxRequestBodyBytes > 64 * 1024 * 1024) {

            throw new IllegalArgumentException(
                    "Request body limit must be between 1 byte and 64 MB."
            );
        }

        if (workerCount < 1 || workerCount > 256) {

            throw new IllegalArgumentException(
                    "HTTP worker count must be between 1 and 256."
            );
        }

        this.maxRequestBodyBytes = maxRequestBodyBytes;
        this.requestGuard = new RequestGuard(Objects.requireNonNull(requestsPerMinute));

        this.managementExecutor = createExecutor(Math.min(4, workerCount), "management");
        this.publishedExecutor = createExecutor(workerCount, "published");
    }


    // ========================================================
    // ROUTE REGISTRATION
    // ========================================================

    /**
     * Registers an HTTP route.
     *
     * Supported methods:
     *
     * GET
     * POST
     * PUT
     * PATCH
     * DELETE
     * OPTIONS
     *
     * Example:
     *
     * route("GET", "/api/users", handler);
     *
     * @param method HTTP method
     * @param pathPattern route pattern
     * @param handler request handler
     */
    public HTTP route(
            String method,
            String pathPattern,
            Handler handler
    ) {

        ensureOpen();

        if (method == null || handler == null) {

            throw new IllegalArgumentException(
                    "HTTP method and handler are required."
            );
        }

        String normalizedMethod =
                method.toUpperCase(Locale.ROOT);

        if (!RequestGuard.METHODS.contains(normalizedMethod)) {

            throw new IllegalArgumentException(
                    "Invalid HTTP method."
            );
        }

        String normalizedPattern =
                normalizePattern(pathPattern);

        Route newRoute =
                new Route(
                        normalizedMethod,
                        normalizedPattern,
                        handler
                );


        synchronized (routes) {

            for (Route existing : routes) {

                if (existing.method.equals(normalizedMethod)
                        && existing.pattern.equals(normalizedPattern)) {

                    throw new IllegalArgumentException(
                            "Route already registered: "
                            + normalizedMethod
                            + " "
                            + normalizedPattern
                    );
                }
            }

            routes.add(newRoute);

            // Static routes take precedence over dynamic routes.

            routes.sort(
                    (first, second) -> {

                        int specificity =
                                Integer.compare(
                                        second.staticSegments,
                                        first.staticSegments
                                );

                        if (specificity != 0) {

                            return specificity;
                        }

                        return Integer.compare(
                                second.segments.size(),
                                first.segments.size()
                        );
                    }
            );
        }

        return this;
    }


    /**
     * Registers a GET route.
     */
    public HTTP get(
            String path,
            Handler handler
    ) {

        return route("GET", path, handler);
    }


    /**
     * Registers a POST route.
     */
    public HTTP post(
            String path,
            Handler handler
    ) {

        return route("POST", path, handler);
    }


    /**
     * Registers a PUT route.
     */
    public HTTP put(
            String path,
            Handler handler
    ) {

        return route("PUT", path, handler);
    }


    /**
     * Registers a PATCH route.
     */
    public HTTP patch(
            String path,
            Handler handler
    ) {

        return route("PATCH", path, handler);
    }


    /**
     * Registers a DELETE route.
     */
    public HTTP delete(
            String path,
            Handler handler
    ) {

        return route("DELETE", path, handler);
    }


    /**
     * Removes a previously registered route.
     */
    public boolean removeRoute(
            String method,
            String path
    ) {

        String normalizedMethod =
                method.toUpperCase(Locale.ROOT);

        String normalizedPath =
                normalizePattern(path);

        return routes.removeIf(
                route -> route.method.equals(normalizedMethod)
                        && route.pattern.equals(normalizedPath)
        );
    }


    // ========================================================
    // MIDDLEWARE
    // ========================================================

    /**
     * Registers global middleware.
     *
     * Middleware executes before the selected route handler.
     *
     * Middleware can:
     *
     * - Continue to the next handler.
     * - Return an HTTP response immediately.
     * - Reject an unauthorized request.
     * - Add information to request attributes.
     *
     * Registration order determines execution order.
     */
    public HTTP addMiddleware(
            Middleware middleware
    ) {

        ensureOpen();

        if (middleware == null) {

            throw new IllegalArgumentException(
                    "Middleware cannot be null."
            );
        }

        middlewares.add(middleware);

        return this;
    }


    /**
     * Removes registered middleware.
     */
    public boolean removeMiddleware(
            Middleware middleware
    ) {

        return middlewares.remove(middleware);
    }


    // ========================================================
    // HTTP LISTENER
    // ========================================================

    /**
     * Starts an HTTP listener.
     *
     * Example:
     *
     * startHttp(
     *     "panel",
     *     new InetSocketAddress("127.0.0.1", 9090),
     *     64
     * );
     *
     * Project listeners will be registered separately.
     *
     * @param id unique listener identifier
     * @param address listening address
     * @param backlog incoming connection backlog
     */
    public synchronized Listener startHttp(
            String id,
            InetSocketAddress address,
            int backlog
    ) throws IOException {
        return startHttp(id, address, backlog, null);
    }

    /**
     * Starts an HTTP listener with an optional listener-scoped handler.
     * When supplied, the handler receives every request on this listener
     * after the normal request parsing, size limits, security headers and
     * global middleware. It is useful for project listeners whose routing
     * depends on the local port as well as the request path.
     */
    public synchronized Listener startHttp(
            String id,
            InetSocketAddress address,
            int backlog,
            Handler listenerHandler
    ) throws IOException {
        validateListener(id, address, backlog);
        HttpServer server = HttpServer.create(address, backlog);
        return installListener(id, server, false, listenerHandler);
    }


    // ========================================================
    // HTTPS LISTENER
    // ========================================================

    /**
     * Starts an HTTPS listener.
     *
     * SSLContext is supplied by the future Security
     * subsystem, which will manage certificates and keystores.
     *
     * Only TLS 1.2 and TLS 1.3 are enabled.
     */
    public synchronized Listener startHttps(
            String id,
            InetSocketAddress address,
            int backlog,
            SSLContext sslContext
    ) throws IOException {

        validateListener(id, address, backlog);

        if (sslContext == null) {

            throw new IllegalArgumentException(
                    "SSLContext is required for HTTPS."
            );
        }


        String[] supportedProtocols =
                sslContext
                        .getSupportedSSLParameters()
                        .getProtocols();


        Set<String> supported =
                new LinkedHashSet<>(
                        Arrays.asList(supportedProtocols)
                );


        List<String> secureProtocols =
                new ArrayList<>();


        if (supported.contains("TLSv1.3")) {

            secureProtocols.add("TLSv1.3");
        }

        if (supported.contains("TLSv1.2")) {

            secureProtocols.add("TLSv1.2");
        }

        if (secureProtocols.isEmpty()) {

            throw new IOException(
                    "The supplied SSLContext does not support TLS 1.2 or TLS 1.3."
            );
        }


        HttpsServer server =
                HttpsServer.create(address, backlog);


        server.setHttpsConfigurator(
                new HttpsConfigurator(sslContext) {

                    @Override
                    public void configure(
                            HttpsParameters parameters
                    ) {

                        SSLParameters sslParameters =
                                sslContext.getDefaultSSLParameters();

                        sslParameters.setProtocols(
                                secureProtocols.toArray(new String[0])
                        );

                        parameters.setSSLParameters(
                                sslParameters
                        );
                    }
                }
        );


        return installListener(
                id,
                server,
                true,
                null
        );
    }


    // ========================================================
    // LISTENER INSTALLATION
    // ========================================================

    private Listener installListener(
            String id,
            HttpServer server,
            boolean secure,
            Handler listenerHandler
    ) throws IOException {

        ensureOpen();

        if (listeners.containsKey(id)) {

            throw new IllegalArgumentException(
                    "Listener already exists: " + id
            );
        }

        try {

            server.setExecutor(listenerHandler == null ? managementExecutor : publishedExecutor);

            server.createContext(
                    "/",
                    exchange -> dispatch(exchange, secure, listenerHandler)
            );

            server.start();


            Listener listener =
                    new Listener(
                            this,
                            id,
                            server,
                            secure
                    );

            listeners.put(
                    id,
                    listener
            );

            LOGGER.info(
                    "HTTP listener started: "
                    + id
                    + " on "
                    + server.getAddress()
            );

            return listener;

        } catch (RuntimeException exception) {

            server.stop(0);

            throw exception;
        }
    }


    // ========================================================
    // LISTENER VALIDATION
    // ========================================================

    private void validateListener(
            String id,
            InetSocketAddress address,
            int backlog
    ) {

        ensureOpen();

        if (id == null
                || !id.matches("[A-Za-z0-9._-]{1,64}")) {

            throw new IllegalArgumentException(
                    "Invalid listener identifier."
            );
        }

        if (address == null) {

            throw new IllegalArgumentException(
                    "Listener address is required."
            );
        }

        if (backlog < 0) {

            throw new IllegalArgumentException(
                    "Listener backlog cannot be negative."
            );
        }
    }


    // ========================================================
    // REQUEST DISPATCH
    // ========================================================

    /**
     * Central request dispatcher.
     *
     * All incoming requests pass through this method.
     *
     * Pipeline:
     *
     * HTTP Request
     *
     *       |
     *       v
     *
     * Security Headers
     *
     *       |
     *       v
     *
     * Request Path Validation
     *
     *       |
     *       v
     *
     * Route Matching
     *
     *       |
     *       v
     *
     * Request Construction
     *
     *       |
     *       v
     *
     * Middleware Chain
     *
     *       |
     *       v
     *
     * Route Handler
     *
     *       |
     *       v
     *
     * HTTP Response
     */
    private void dispatch(
            HttpExchange exchange,
            boolean secure,
            Handler listenerHandler
    ) {

        try {

            applySecurityHeaders(exchange);

            Response rejected = requestGuard.inspect(exchange, listenerHandler == null);
            if (rejected != null) {
                sendResponse(exchange, rejected, "HEAD".equals(exchange.getRequestMethod()));
                return;
            }

            // --------------------------------------------
            // METHOD
            // --------------------------------------------

            String method = exchange.getRequestMethod();
            boolean headOnly = "HEAD".equals(method);


            // --------------------------------------------
            // PATH
            // --------------------------------------------

            String path =
                    decodeRequestPath(
                            exchange.getRequestURI()
                    );


            // --------------------------------------------
            // ROUTE MATCHING
            // --------------------------------------------

            RouteMatch match = listenerHandler == null
                    ? findRoute(method, path)
                    : new RouteMatch(null, Map.of());


            if (match == null) {

                if (hasMatchingPath(path)) {

                    Set<String> allowed =
                            getAllowedMethods(path);

                    exchange.getResponseHeaders().set(
                            "Allow",
                            String.join(", ", allowed)
                    );

                    sendResponse(
                            exchange,
                            Response.json(
                                    405,
                                    Map.of(
                                            "error",
                                            "method_not_allowed"
                                    )
                            ),
                            headOnly
                    );

                } else {

                    sendResponse(
                            exchange,
                            Response.json(
                                    404,
                                    Map.of(
                                            "error",
                                            "not_found"
                                    )
                            ),
                            headOnly
                    );
                }

                return;
            }


            // --------------------------------------------
            // REQUEST BODY
            // --------------------------------------------

            Map<String, List<String>> query = parseQuery(exchange.getRequestURI());
            byte[] body = readRequestBody(exchange,
                    RequestGuard.bodyLimit(path, listenerHandler == null, maxRequestBodyBytes));


            // --------------------------------------------
            // REQUEST OBJECT
            // --------------------------------------------

            Request request =
                    new Request(
                            method,
                            path,
                            match.parameters,
                            query,
                            copyHeaders(exchange.getRequestHeaders()),
                            body,
                            exchange.getRemoteAddress(),
                            exchange.getLocalAddress(),
                            secure,
                            exchange.getRequestURI()
                    );


            // --------------------------------------------
            // HANDLER PIPELINE
            // --------------------------------------------

            Handler pipeline = listenerHandler != null
                    ? listenerHandler
                    : match.route.handler;


            List<Middleware> middlewareSnapshot =
                    List.copyOf(middlewares);


            for (int i = middlewareSnapshot.size() - 1;
                    i >= 0;
                    i--) {

                Middleware middleware =
                        middlewareSnapshot.get(i);

                Handler next =
                        pipeline;

                pipeline = currentRequest ->
                        middleware.handle(
                                currentRequest,
                                next
                        );
            }


            // --------------------------------------------
            // EXECUTION
            // --------------------------------------------

            Response response =
                    pipeline.handle(request);


            if (response == null) {

                response = Response.noContent();
            }


            // --------------------------------------------
            // SEND RESPONSE
            // --------------------------------------------

            sendResponse(
                    exchange,
                    response,
                    headOnly
            );

        } catch (HttpException exception) {

            sendError(
                    exchange,
                    exception.status,
                    exception.errorCode,
                    exception.getMessage()
            );

        } catch (Exception exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Unhandled HTTP request exception.",
                    exception
            );

            sendError(
                    exchange,
                    500,
                    "internal_server_error",
                    "An unexpected server error occurred."
            );

        } finally {

            exchange.close();
        }
    }


    // ========================================================
    // ROUTE MATCHING
    // ========================================================

    private RouteMatch findRoute(
            String method,
            String path
    ) {

        List<String> requestSegments =
                splitPath(path);


        boolean headRequest =
                method.equals("HEAD");


        for (Route route : routes) {

            if (!route.method.equals(method)
                    && !(headRequest && route.method.equals("GET"))) {

                continue;
            }


            boolean hasWildcard = !route.segments.isEmpty()
                    && route.segments.get(route.segments.size() - 1).wildcard;
            int fixedCount = hasWildcard ? route.segments.size() - 1 : route.segments.size();
            if ((!hasWildcard && route.segments.size() != requestSegments.size())
                    || (hasWildcard && requestSegments.size() <= fixedCount)) {
                continue;
            }

            Map<String, String> parameters = new LinkedHashMap<>();

            boolean matched = true;


            for (int i = 0; i < fixedCount; i++) {
                PathSegment expected = route.segments.get(i);
                String actual = requestSegments.get(i);

                if (expected.parameter != null) {
                    parameters.put(expected.parameter, actual);
                } else if (!expected.literal.equals(actual)) {

                    matched = false;

                    break;
                }
            }


            if (matched) {
                if (hasWildcard) {
                    String wildcardName = route.segments.get(route.segments.size() - 1).parameter;
                    parameters.put(wildcardName, String.join("/", requestSegments.subList(fixedCount, requestSegments.size())));
                }
                return new RouteMatch(route, Map.copyOf(parameters));
            }
        }

        return null;
    }


    /**
     * Determines whether a URL exists independently
     * of its HTTP method.
     */
    private boolean hasMatchingPath(
            String path
    ) {

        List<String> requestSegments =
                splitPath(path);


        for (Route route : routes) {

            boolean hasWildcard = !route.segments.isEmpty()
                    && route.segments.get(route.segments.size() - 1).wildcard;
            int fixedCount = hasWildcard ? route.segments.size() - 1 : route.segments.size();
            if ((!hasWildcard && route.segments.size() != requestSegments.size())
                    || (hasWildcard && requestSegments.size() <= fixedCount)) {
                continue;
            }

            boolean matched = true;

            for (int i = 0; i < fixedCount; i++) {

                PathSegment expected =
                        route.segments.get(i);

                String actual =
                        requestSegments.get(i);


                if (expected.parameter != null) {

                    continue;
                }

                if (!expected.literal.equals(actual)) {

                    matched = false;

                    break;
                }
            }


            if (matched) {

                return true;
            }
        }

        return false;
    }


    /**
     * Returns the methods supported by a matching path.
     */
    private Set<String> getAllowedMethods(
            String path
    ) {

        Set<String> allowed =
                new LinkedHashSet<>();


        List<String> requestSegments =
                splitPath(path);


        for (Route route : routes) {

            boolean hasWildcard = !route.segments.isEmpty()
                    && route.segments.get(route.segments.size() - 1).wildcard;
            int fixedCount = hasWildcard ? route.segments.size() - 1 : route.segments.size();
            if ((!hasWildcard && route.segments.size() != requestSegments.size())
                    || (hasWildcard && requestSegments.size() <= fixedCount)) {
                continue;
            }

            boolean matched = true;

            for (int i = 0; i < fixedCount; i++) {

                PathSegment expected =
                        route.segments.get(i);

                String actual =
                        requestSegments.get(i);


                if (expected.parameter != null) {

                    continue;
                }

                if (!expected.literal.equals(actual)) {

                    matched = false;

                    break;
                }
            }


            if (matched) {

                allowed.add(route.method);

                if (route.method.equals("GET")) {

                    allowed.add("HEAD");
                }
            }
        }


        return allowed;
    }


    // ========================================================
    // PATH NORMALIZATION
    // ========================================================

    private static String normalizePattern(
            String pattern
    ) {

        if (pattern == null || !pattern.startsWith("/")) {

            throw new IllegalArgumentException(
                    "Route paths must start with /."
            );
        }

        if (pattern.contains("?")
                || pattern.contains("#")
                || pattern.contains("\\")
                || pattern.contains("%")
                || pattern.contains("//")) {

            throw new IllegalArgumentException(
                    "Invalid route pattern."
            );
        }


        String normalized = pattern;

        if (normalized.length() > 1
                && normalized.endsWith("/")) {

            normalized = normalized.substring(
                    0,
                    normalized.length() - 1
            );
        }


        if (normalized.equals("/")) {

            return "/";
        }


        String[] segments =
                normalized.substring(1).split("/");


        for (String segment : segments) {

            if (segment.isBlank()
                    || segment.equals(".")
                    || segment.equals("..")) {

                throw new IllegalArgumentException(
                        "Invalid route segment."
                );
            }


            if (segment.startsWith("{") && segment.endsWith("}")) {
                boolean wildcard = segment.startsWith("{*");
                String parameter = segment.substring(wildcard ? 2 : 1, segment.length() - 1);
                if (!parameter.matches("[A-Za-z][A-Za-z0-9_]*")) {
                    throw new IllegalArgumentException("Invalid route parameter: " + parameter);
                }
                if (wildcard && !segment.equals(segments[segments.length - 1])) {
                    throw new IllegalArgumentException("A wildcard route parameter must be the final segment.");
                }

            } else if (segment.contains("{")
                    || segment.contains("}")) {

                throw new IllegalArgumentException(
                        "Route parameters must occupy an entire segment."
                );
            }
        }

        return normalized;
    }


    // ========================================================
    // REQUEST PATH DECODING
    // ========================================================

    /**
     * Decodes the incoming URL path.
     *
     * Rejects:
     *
     * - Directory traversal.
     * - Encoded forward slashes.
     * - Encoded backslashes.
     * - Invalid URL encoding.
     * - Null characters.
     */
    private static String decodeRequestPath(
            URI uri
    ) throws HttpException {

        String rawPath =
                uri.getRawPath();


        if (rawPath == null || rawPath.isEmpty()) {

            return "/";
        }


        String lower =
                rawPath.toLowerCase(Locale.ROOT);


        if (lower.contains("%2f")
                || lower.contains("%5c")
                || rawPath.contains("\\")) {

            throw new HttpException(
                    400,
                    "invalid_path",
                    "Invalid URL path."
            );
        }


        String[] rawSegments =
                rawPath.split("/", -1);
        if (rawSegments.length > 257) {
            throw new HttpException(414, "too_many_path_segments", "Request path has too many segments.");
        }


        StringBuilder result =
                new StringBuilder();


        for (int i = 1; i < rawSegments.length; i++) {

            String segment =
                    rawSegments[i];


            if (segment.isEmpty()) {

                if (i == rawSegments.length - 1) {

                    continue;
                }

                throw new HttpException(
                        400,
                        "invalid_path",
                        "Repeated path separators are not allowed."
                );
            }


            String decoded;

            try {

                decoded = URLDecoder.decode(
                        segment.replace("+", "%2B"),
                        StandardCharsets.UTF_8
                );

            } catch (IllegalArgumentException exception) {

                throw new HttpException(
                        400,
                        "invalid_encoding",
                        "Invalid URL encoding."
                );
            }


            if (decoded.equals(".")
                    || decoded.equals("..")
                    || decoded.contains("/")
                    || decoded.contains("\\")
                    || decoded.chars().anyMatch(Character::isISOControl)) {

                throw new HttpException(
                        400,
                        "invalid_path",
                        "Invalid URL path."
                );
            }


            result.append("/")
                    .append(decoded);
        }


        if (result.isEmpty()) {

            return "/";
        }

        return result.toString();
    }


    // ========================================================
    // QUERY STRING PARSING
    // ========================================================

    private static Map<String, List<String>> parseQuery(
            URI uri
    ) throws HttpException {

        Map<String, List<String>> result =
                new LinkedHashMap<>();


        String query =
                uri.getRawQuery();


        if (query == null || query.isEmpty()) {

            return Collections.emptyMap();
        }


        try {

            String[] pairs = query.split("&");
            if (pairs.length > 256) {
                throw new HttpException(400, "too_many_query_parameters", "The request has too many query parameters.");
            }
            for (String pair : pairs) {

                String[] parts =
                        pair.split("=", 2);


                String key =
                        URLDecoder.decode(
                                parts[0],
                                StandardCharsets.UTF_8
                        );


                String value =
                        parts.length > 1

                        ? URLDecoder.decode(
                                parts[1],
                                StandardCharsets.UTF_8
                        )

                        : "";


                result.computeIfAbsent(
                        key,
                        ignored -> new ArrayList<>()
                ).add(value);
            }

        } catch (IllegalArgumentException exception) {

            throw new HttpException(
                    400,
                    "invalid_query",
                    "Invalid query string."
            );
        }


        Map<String, List<String>> immutable =
                new LinkedHashMap<>();


        result.forEach(
                (key, values) -> immutable.put(
                        key,
                        List.copyOf(values)
                )
        );


        return Collections.unmodifiableMap(immutable);
    }


    // ========================================================
    // PATH SEGMENTS
    // ========================================================

    private static List<String> splitPath(
            String path
    ) {

        if (path.equals("/")) {

            return List.of();
        }

        return List.of(
                path.substring(1).split("/")
        );
    }


    // ========================================================
    // REQUEST BODY
    // ========================================================

    /**
     * Reads the incoming request body.
     *
     * The maximum configured body size is enforced.
     */
    private byte[] readRequestBody(
            HttpExchange exchange,
            int bodyLimit
    ) throws IOException, HttpException {

        String contentLength =
                exchange.getRequestHeaders()
                        .getFirst("Content-Length");


        if (contentLength != null) {

            try {

                long length =
                        Long.parseLong(contentLength);

                if (length < 0
                        || length > bodyLimit) {

                    throw new HttpException(
                            413,
                            "request_too_large",
                            "Request body exceeds the allowed size."
                    );
                }

            } catch (NumberFormatException exception) {

                throw new HttpException(
                        400,
                        "invalid_content_length",
                        "Invalid Content-Length header."
                );
            }
        }


        try (
                InputStream input =
                        exchange.getRequestBody()
        ) {

            byte[] body =
                    input.readNBytes(
                            bodyLimit + 1
                    );


            if (body.length > bodyLimit) {

                throw new HttpException(
                        413,
                        "request_too_large",
                        "Request body exceeds the allowed size."
                );
            }


            return body;
        }
    }


    // ========================================================
    // REQUEST HEADER COPYING
    // ========================================================

    private static Map<String, List<String>> copyHeaders(
            Headers headers
    ) {

        Map<String, List<String>> result =
                new TreeMap<>(String.CASE_INSENSITIVE_ORDER);


        headers.forEach(
                (key, values) -> result.put(
                        key,
                        List.copyOf(values)
                )
        );


        return Collections.unmodifiableMap(result);
    }


    // ========================================================
    // SECURITY HEADERS
    // ========================================================

    private static void applySecurityHeaders(
            HttpExchange exchange
    ) {

        Headers headers =
                exchange.getResponseHeaders();


        headers.set(
                "X-Content-Type-Options",
                "nosniff"
        );


        headers.set(
                "X-Frame-Options",
                "DENY"
        );


        headers.set(
                "Referrer-Policy",
                "no-referrer"
        );


        headers.set(
                "Cache-Control",
                "no-store"
        );
    }


    // ========================================================
    // RESPONSE SENDING
    // ========================================================

    /**
     * Sends an HTTP response.
     */
    private static void sendResponse(
            HttpExchange exchange,
            Response response,
            boolean headOnly
    ) throws IOException {

        Headers headers =
                exchange.getResponseHeaders();


        if (response.contentType != null) {

            headers.set(
                    "Content-Type",
                    response.contentType
            );
        }


        response.headers.forEach(
                headers::set
        );


        byte[] body =
                response.body;


        if (headOnly
                || response.status == 204
                || response.status == 304) {

            exchange.sendResponseHeaders(
                    response.status,
                    -1
            );

            return;
        }


        exchange.sendResponseHeaders(
                response.status,
                body.length
        );


        try (
                OutputStream output =
                        exchange.getResponseBody()
        ) {

            if (body.length > 0) {

                output.write(body);
            }
        }
    }


    // ========================================================
    // ERROR RESPONSES
    // ========================================================

    private static void sendError(
            HttpExchange exchange,
            int status,
            String error,
            String message
    ) {

        try {

            if (exchange.getResponseCode() != -1) {

                return;
            }


            sendResponse(
                    exchange,
                    Response.json(
                            status,
                            Map.of(
                                    "error", error,
                                    "message", message
                            )
                    ).withHeader("Connection", "close"),
                    "HEAD".equals(exchange.getRequestMethod())
            );

        } catch (IOException exception) {

            LOGGER.log(
                    Level.FINE,
                    "Could not send HTTP error response.",
                    exception
            );
        }
    }


    // ========================================================
    // EXECUTOR
    // ========================================================

    /**
     * Creates a bounded pool so a busy published listener cannot consume management workers.
     */
    private static ThreadPoolExecutor createExecutor(
            int workerCount,
            String lane
    ) {

        AtomicInteger counter =
                new AtomicInteger(1);


        ThreadFactory factory = task -> {

            Thread thread = new Thread(
                    task,
                    "jali-http-" + lane + "-" + counter.getAndIncrement()
            );

            thread.setDaemon(false);

            return thread;
        };


        return new ThreadPoolExecutor(

                workerCount,

                workerCount,

                0,

                TimeUnit.MILLISECONDS,

                new ArrayBlockingQueue<>(
                        MAX_THREAD_QUEUE
                ),

                factory,

                new ThreadPoolExecutor.AbortPolicy()
        );
    }


    // ========================================================
    // LISTENER MANAGEMENT
    // ========================================================

    /**
     * Returns a listener by identifier.
     */
    public Listener getListener(
            String id
    ) {

        return listeners.get(id);
    }


    /**
     * Returns an immutable snapshot of running listeners.
     */
    public Map<String, Listener> getListeners() {

        return Collections.unmodifiableMap(
                new LinkedHashMap<>(listeners)
        );
    }


    /**
     * Stops a listener without stopping the entire HTTP system.
     */
    public synchronized void stopListener(
            String id,
            int delaySeconds
    ) {

        Listener listener =
                listeners.remove(id);

        if (listener != null) {

            listener.stopInternal(delaySeconds);
        }
    }


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    public boolean isClosed() {

        return closed.get();
    }


    private void ensureOpen() {

        if (closed.get()) {

            throw new IllegalStateException(
                    "HTTP subsystem has already been closed."
            );
        }
    }


    // ========================================================
    // SHUTDOWN
    // ========================================================

    /**
     * Stops all HTTP/HTTPS listeners and both worker pools.
     *
     * This method is safe to call more than once.
     */
    @Override
    public synchronized void close() {

        if (!closed.compareAndSet(false, true)) {

            return;
        }


        LOGGER.info(
                "Stopping Jali HTTP subsystem."
        );


        for (Listener listener : listeners.values()) {

            listener.stopInternal(1);
        }


        listeners.clear();


        managementExecutor.shutdown();
        publishedExecutor.shutdown();


        try {

            if (!managementExecutor.awaitTermination(5, TimeUnit.SECONDS)) managementExecutor.shutdownNow();
            if (!publishedExecutor.awaitTermination(5, TimeUnit.SECONDS)) publishedExecutor.shutdownNow();

        } catch (InterruptedException exception) {

            managementExecutor.shutdownNow();
            publishedExecutor.shutdownNow();

            Thread.currentThread().interrupt();
        }


        LOGGER.info(
                "Jali HTTP subsystem stopped."
        );
    }


    // ========================================================
    // PUBLIC HANDLER INTERFACE
    // ========================================================

    /**
     * Represents an HTTP route handler.
     *
     * The handler receives a Request and returns a Response.
     *
     * Handlers may throw exceptions.
     */
    @FunctionalInterface
    public interface Handler {

        Response handle(Request request)
                throws Exception;
    }


    // ========================================================
    // PUBLIC MIDDLEWARE INTERFACE
    // ========================================================

    /**
     * Represents a middleware component.
     *
     * Middleware receives the current request and the
     * next handler in the execution pipeline.
     *
     * Returning a Response immediately terminates the
     * pipeline.
     *
     * Calling next.handle(request) continues execution.
     */
    @FunctionalInterface
    public interface Middleware {

        Response handle(
                Request request,
                Handler next
        ) throws Exception;
    }


    // ========================================================
    // REQUEST
    // ========================================================

    /**
     * Represents an incoming HTTP request.
     *
     * Provides access to:
     *
     * - HTTP method.
     * - Request path.
     * - Path parameters.
     * - Query parameters.
     * - Headers.
     * - Request body.
     * - JSON deserialization.
     * - Remote address.
     * - Local address.
     * - Protocol security state.
     * - Request attributes.
     *
     * Attributes allow authentication middleware to attach
     * session information for later handlers.
     */
    public static final class Request {


        private final String method;

        private final String path;

        private final Map<String, String> pathParameters;

        private final Map<String, List<String>> queryParameters;

        private final Map<String, List<String>> headers;

        private final byte[] body;

        private final InetSocketAddress remoteAddress;

        private final InetSocketAddress localAddress;

        private final boolean secure;

        private final URI uri;

        private final Map<String, Object> attributes =
                new ConcurrentHashMap<>();


        private Request(
                String method,
                String path,
                Map<String, String> pathParameters,
                Map<String, List<String>> queryParameters,
                Map<String, List<String>> headers,
                byte[] body,
                InetSocketAddress remoteAddress,
                InetSocketAddress localAddress,
                boolean secure,
                URI uri
        ) {

            this.method = method;

            this.path = path;

            this.pathParameters = pathParameters;

            this.queryParameters = queryParameters;

            this.headers = headers;

            this.body = body.clone();

            this.remoteAddress = remoteAddress;

            this.localAddress = localAddress;

            this.secure = secure;

            this.uri = uri;
        }


        public String method() {

            return method;
        }


        public String path() {

            return path;
        }


        public URI uri() {

            return uri;
        }


        public String pathParam(
                String name
        ) {

            return pathParameters.get(name);
        }


        public String queryParam(
                String name
        ) {

            List<String> values =
                    queryParameters.get(name);

            if (values == null || values.isEmpty()) {

                return null;
            }

            return values.get(0);
        }


        public String queryParam(
                String name,
                String fallback
        ) {

            String value =
                    queryParam(name);

            return value == null
                    ? fallback
                    : value;
        }


        public List<String> queryParams(
                String name
        ) {

            return queryParameters.getOrDefault(
                    name,
                    List.of()
            );
        }


        public Map<String, String> pathParameters() {

            return pathParameters;
        }


        public Map<String, List<String>> queryParameters() {

            return queryParameters;
        }


        public String header(
                String name
        ) {

            List<String> values =
                    headers.get(name);

            if (values == null || values.isEmpty()) {

                return null;
            }

            return values.get(0);
        }


        public Map<String, List<String>> headers() {

            return headers;
        }

        /** Returns a request copy that omits a reserved cookie before project dispatch. */
        public Request withoutCookie(String name) {
            Objects.requireNonNull(name);
            List<String> cookies = headers.get("Cookie");
            if (cookies == null) return this;

            List<String> remaining = new ArrayList<>(cookies.size());
            boolean removed = false;
            for (String cookieHeader : cookies) {
                List<String> parts = new ArrayList<>();
                for (String part : cookieHeader.split(";")) {
                    int separator = part.indexOf('=');
                    if (separator >= 0 && part.substring(0, separator).strip().equals(name)) {
                        removed = true;
                    } else if (!part.isBlank()) {
                        parts.add(part.strip());
                    }
                }
                if (!parts.isEmpty()) remaining.add(String.join("; ", parts));
            }
            if (!removed) return this;

            Map<String, List<String>> sanitized = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            sanitized.putAll(headers);
            if (remaining.isEmpty()) sanitized.remove("Cookie");
            else sanitized.put("Cookie", List.copyOf(remaining));
            return new Request(this, Collections.unmodifiableMap(sanitized));
        }

        private Request(Request original, Map<String, List<String>> headers) {
            this.method = original.method;
            this.path = original.path;
            this.pathParameters = original.pathParameters;
            this.queryParameters = original.queryParameters;
            this.headers = headers;
            this.body = original.body;
            this.remoteAddress = original.remoteAddress;
            this.localAddress = original.localAddress;
            this.secure = original.secure;
            this.uri = original.uri;
            this.attributes.putAll(original.attributes);
        }


        public byte[] body() {

            return body.clone();
        }


        public String bodyAsString() {

            return new String(
                    body,
                    StandardCharsets.UTF_8
            );
        }

        public boolean hasJsonContentType() {
            String contentType = header("Content-Type");
            if (contentType == null) return false;
            int parameters = contentType.indexOf(';');
            String mediaType = parameters < 0 ? contentType : contentType.substring(0, parameters);
            return mediaType.trim().equalsIgnoreCase("application/json");
        }


        /**
         * Converts the request JSON body into a Java object.
         *
         * Example:
         *
         * UserInput input = request.json(UserInput.class);
         */
        public <T> T json(
                Class<T> type
        ) throws HttpException {

            if (body.length == 0) {

                throw new HttpException(
                        400,
                        "empty_request_body",
                        "A JSON request body is required."
                );
            }

            try {

                return JSON.readValue(
                        body,
                        type
                );

            } catch (IOException exception) {

                throw new HttpException(
                        400,
                        "invalid_json",
                        "The request body contains invalid JSON."
                );
            }
        }


        public InetSocketAddress remoteAddress() {

            return remoteAddress;
        }


        public InetSocketAddress localAddress() {

            return localAddress;
        }


        public boolean isSecure() {

            return secure;
        }


        /**
         * Stores information associated with this request.
         *
         * Useful for authentication middleware.
         */
        public void setAttribute(
                String name,
                Object value
        ) {

            if (value == null) {

                attributes.remove(name);

            } else {

                attributes.put(name, value);
            }
        }


        /**
         * Retrieves a request attribute.
         */
        @SuppressWarnings("unchecked")
        public <T> T attribute(
                String name,
                Class<T> type
        ) {

            Object value =
                    attributes.get(name);

            if (value == null) {

                return null;
            }

            return type.cast(value);
        }

    }


    // ========================================================
    // RESPONSE
    // ========================================================

    /**
     * Represents an outgoing HTTP response.
     *
     * Provides constructors for:
     *
     * - JSON.
     * - HTML.
     * - Plain text.
     * - Binary data.
     * - Redirects.
     * - Empty responses.
     *
     * Responses are immutable.
     */
    public static final class Response {


        private final int status;

        private final String contentType;

        private final byte[] body;

        private final Map<String, String> headers;


        private Response(
                int status,
                String contentType,
                byte[] body,
                Map<String, String> headers
        ) {

            if (status < 100 || status > 599) {

                throw new IllegalArgumentException(
                        "Invalid HTTP status code."
                );
            }

            this.status = status;

            this.contentType = contentType;

            this.body = body.clone();

            this.headers = Map.copyOf(headers);
        }
        
        /**
        * Returns the HTTP response status code.
        */
        public int status() {
            return status;
        }

        public String header(String name) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey().equalsIgnoreCase(name)) return header.getValue();
            }
            return null;
        }

        public Response withoutHeader(String name) {
            if (header(name) == null) return this;
            Map<String, String> updated = new LinkedHashMap<>(headers);
            updated.keySet().removeIf(key -> key.equalsIgnoreCase(name));
            return new Response(status, contentType, body, updated);
        }


        public static Response json(
                Object value
        ) {

            return json(
                    200,
                    value
            );
        }


        public static Response json(
                int status,
                Object value
        ) {

            try {

                return new Response(
                        status,
                        "application/json; charset=UTF-8",
                        JSON.writeValueAsBytes(value),
                        Map.of()
                );

            } catch (Exception exception) {

                throw new IllegalStateException(
                        "Unable to serialize JSON response.",
                        exception
                );
            }
        }


        public static Response text(
                String value
        ) {

            return text(
                    200,
                    value
            );
        }


        public static Response text(
                int status,
                String value
        ) {

            return new Response(
                    status,
                    "text/plain; charset=UTF-8",
                    value.getBytes(StandardCharsets.UTF_8),
                    Map.of()
            );
        }


        public static Response html(
                String value
        ) {

            return html(
                    200,
                    value
            );
        }


        public static Response html(
                int status,
                String value
        ) {

            return new Response(
                    status,
                    "text/html; charset=UTF-8",
                    value.getBytes(StandardCharsets.UTF_8),
                    Map.of()
            );
        }


        public static Response bytes(
                int status,
                String contentType,
                byte[] value
        ) {

            return new Response(
                    status,
                    contentType,
                    value,
                    Map.of()
            );
        }


        public static Response noContent() {

            return new Response(
                    204,
                    null,
                    new byte[0],
                    Map.of()
            );
        }


        public static Response redirect(
                String location
        ) {

            return new Response(
                    302,
                    null,
                    new byte[0],
                    Map.of(
                            "Location",
                            validateHeaderValue(location)
                    )
            );
        }


        /**
         * Returns a new response with an additional header.
         */
        public Response withHeader(
                String name,
                String value
        ) {

            if (name == null
                    || !name.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+")) {

                throw new IllegalArgumentException(
                        "Invalid HTTP response header name."
                );
            }


            Map<String, String> updated =
                    new LinkedHashMap<>(headers);
            updated.keySet().removeIf(key -> key.equalsIgnoreCase(name));


            updated.put(
                    name,
                    validateHeaderValue(value)
            );


            return new Response(
                    status,
                    contentType,
                    body,
                    updated
            );
        }


        private static String validateHeaderValue(
                String value
        ) {

            if (value == null || value.chars().anyMatch(c -> (c < ' ' && c != '\t') || c == 127)) {

                throw new IllegalArgumentException(
                        "Invalid HTTP header value."
                );
            }

            return value;
        }

    }


    // ========================================================
    // HTTP EXCEPTION
    // ========================================================

    /**
     * Represents an intentional HTTP error.
     *
     * Can be thrown by route handlers or request processing
     * components.
     *
     * Example:
     *
     * throw new HTTP.HttpException(
     *     403,
     *     "forbidden",
     *     "Access denied."
     * );
     */
    public static final class HttpException
            extends Exception {


        private final int status;

        private final String errorCode;


        public HttpException(
                int status,
                String errorCode,
                String message
        ) {

            super(message);

            if (status < 400 || status > 599) {

                throw new IllegalArgumentException(
                        "HTTP exception status must be between 400 and 599."
                );
            }

            this.status = status;

            this.errorCode =
                    errorCode == null
                            ? "http_error"
                            : errorCode;
        }


        public int status() {

            return status;
        }


        public String errorCode() {

            return errorCode;
        }

    }


    // ========================================================
    // LISTENER HANDLE
    // ========================================================

    /**
     * Represents an individual HTTP or HTTPS listener.
     *
     * A listener can be stopped independently.
     *
     * All listeners share the HTTP routing system
     * and worker pool.
     */
    public static final class Listener {


        private final HTTP owner;

        private final String id;

        private final HttpServer server;

        private final boolean secure;

        private final AtomicBoolean running =
                new AtomicBoolean(true);


        private Listener(
                HTTP owner,
                String id,
                HttpServer server,
                boolean secure
        ) {

            this.owner = owner;

            this.id = id;

            this.server = server;

            this.secure = secure;
        }


        public String id() {

            return id;
        }


        public boolean isSecure() {

            return secure;
        }


        public boolean isRunning() {

            return running.get();
        }


        public InetSocketAddress address() {

            return server.getAddress();
        }


        /**
         * Stops this listener only.
         */
        public void stop() {

            owner.stopListener(
                    id,
                    1
            );
        }


        /**
         * Internal listener shutdown.
         */
        private void stopInternal(
                int delaySeconds
        ) {

            if (!running.compareAndSet(true, false)) {

                return;
            }

            server.stop(
                    Math.max(0, delaySeconds)
            );
        }

    }


    // ========================================================
    // INTERNAL ROUTE REPRESENTATION
    // ========================================================

    private static final class Route {


        private final String method;

        private final String pattern;

        private final List<PathSegment> segments;

        private final int staticSegments;

        private final Handler handler;


        private Route(
                String method,
                String pattern,
                Handler handler
        ) {

            this.method = method;

            this.pattern = pattern;

            this.handler = handler;


            List<PathSegment> parsed =
                    new ArrayList<>();


            int staticCount = 0;


            if (!pattern.equals("/")) {

                String[] parts =
                        pattern.substring(1).split("/");


                for (String part : parts) {

                    if (part.startsWith("{")
                            && part.endsWith("}")) {

                        boolean wildcard = part.startsWith("{*");
                        parsed.add(new PathSegment(
                                null,
                                part.substring(wildcard ? 2 : 1, part.length() - 1),
                                wildcard
                        ));

                    } else {

                        parsed.add(new PathSegment(part, null, false));

                        staticCount++;
                    }
                }
            }


            this.segments =
                    List.copyOf(parsed);

            this.staticSegments =
                    staticCount;
        }

    }


    // ========================================================
    // INTERNAL PATH SEGMENT
    // ========================================================

    private record PathSegment(
            String literal,
            String parameter,
            boolean wildcard
    ) {}


    // ========================================================
    // INTERNAL ROUTE MATCH
    // ========================================================

    private record RouteMatch(
            Route route,
            Map<String, String> parameters
    ) {}


}
