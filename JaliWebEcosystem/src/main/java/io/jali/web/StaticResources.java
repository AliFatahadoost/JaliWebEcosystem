package io.jali.web;

import io.jali.core.Core;
import io.jali.http.HTTP;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Serves the fixed Jali browser application pages and their static assets.
 *
 * <p>Only nine explicitly named classpath resources are exposed:
 * the Database Explorer, Project Manager, and JaliVC pages, together
 * with their CSS and JavaScript assets. Request paths are never converted
 * into filesystem paths or arbitrary classpath resource names. This
 * prevents path traversal and accidental exposure of configuration,
 * source files, or control-plane data.</p>
 *
 * <p>The HTML shells are served on the loopback management listener. Their
 * APIs independently enforce authentication, project membership, and
 * permissions. Serving a page does not grant access to project data.</p>
 *
 * <p>The HTTP router normalizes trailing slashes when registering and
 * matching routes. Therefore this class registers only one route for each
 * page (for example, {@code /projects}); registering {@code /projects/}
 * separately would create a duplicate route.</p>
 */
public final class StaticResources implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(StaticResources.class.getName());

    private static final String DATABASE_PAGE_ROUTE = "/database";
    private static final String PROJECTS_PAGE_ROUTE = "/projects";
    private static final String JALIVC_PAGE_ROUTE = "/vc";

    private static final String DATABASE_CSS_ROUTE =
            "/assets/css/database-explorer.css";
    private static final String DATABASE_JS_ROUTE =
            "/assets/js/database-explorer.js";

    private static final String PROJECTS_CSS_ROUTE =
            "/assets/css/project-manager.css";
    private static final String PROJECTS_JS_ROUTE =
            "/assets/js/project-manager.js";

    private static final String JALIVC_CSS_ROUTE =
            "/assets/css/jalivc.css";
    private static final String JALIVC_JS_ROUTE =
            "/assets/js/jalivc.js";

    private static final String DATABASE_PAGE_RESOURCE =
            "/web/database-explorer.html";
    private static final String PROJECTS_PAGE_RESOURCE =
            "/web/project-manager.html";
    private static final String JALIVC_PAGE_RESOURCE =
            "/web/jalivc.html";

    private static final String DATABASE_CSS_RESOURCE =
            "/assets/css/database-explorer.css";
    private static final String DATABASE_JS_RESOURCE =
            "/assets/js/database-explorer.js";

    private static final String PROJECTS_CSS_RESOURCE =
            "/assets/css/project-manager.css";
    private static final String PROJECTS_JS_RESOURCE =
            "/assets/js/project-manager.js";
    private static final String JALIVC_CSS_RESOURCE =
            "/assets/css/jalivc.css";
    private static final String JALIVC_JS_RESOURCE =
            "/assets/js/jalivc.js";

    private static final String HTML_CONTENT_TYPE =
            "text/html; charset=UTF-8";
    private static final String CSS_CONTENT_TYPE =
            "text/css; charset=UTF-8";
    private static final String JS_CONTENT_TYPE =
            "text/javascript; charset=UTF-8";

    private static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; "
            + "base-uri 'self'; "
            + "connect-src 'self'; "
            + "font-src 'self'; "
            + "form-action 'self'; "
            + "frame-ancestors 'none'; "
            + "img-src 'self' data:; "
            + "object-src 'none'; "
            + "script-src 'self'; "
            + "style-src 'self'";

    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile HTTP http;
    private volatile int panelPort = 9090;

    private volatile byte[] databasePageBytes;
    private volatile byte[] databaseCssBytes;
    private volatile byte[] databaseJsBytes;

    private volatile byte[] projectsPageBytes;
    private volatile byte[] projectsCssBytes;
    private volatile byte[] projectsJsBytes;

    private volatile byte[] jalivcPageBytes;
    private volatile byte[] jalivcCssBytes;
    private volatile byte[] jalivcJsBytes;

    /** Routes successfully registered by this subsystem, in registration order. */
    private volatile List<String> registeredRoutes = List.of();

    /** Creates the static resource server. */
    public StaticResources() {
    }

    /**
     * Loads the nine approved resources and registers their exact routes on
     * the shared Core HTTP server. No additional listener is created.
     *
     * <p>If a route registration fails, only routes successfully registered
     * by this start attempt are removed. A pre-existing route that caused a
     * duplicate-registration failure is never removed.</p>
     */
    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        HTTP sharedHttp = core.http();
        this.panelPort = core.configuration().getPanelInt("port", 9090);

        List<String> newlyRegisteredRoutes = new ArrayList<>();

        try {
            // Load all resources before registering routes. Missing files fail fast.
            databasePageBytes = readClasspathResource(DATABASE_PAGE_RESOURCE);
            databaseCssBytes = readClasspathResource(DATABASE_CSS_RESOURCE);
            databaseJsBytes = readClasspathResource(DATABASE_JS_RESOURCE);

            projectsPageBytes = readClasspathResource(PROJECTS_PAGE_RESOURCE);
            projectsCssBytes = readClasspathResource(PROJECTS_CSS_RESOURCE);
            projectsJsBytes = readClasspathResource(PROJECTS_JS_RESOURCE);

            jalivcPageBytes = readClasspathResource(JALIVC_PAGE_RESOURCE);
            jalivcCssBytes = readClasspathResource(JALIVC_CSS_RESOURCE);
            jalivcJsBytes = readClasspathResource(JALIVC_JS_RESOURCE);

            // Database Explorer routes.
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    DATABASE_PAGE_ROUTE, this::serveDatabasePage);
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    DATABASE_CSS_ROUTE, this::serveDatabaseCss);
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    DATABASE_JS_ROUTE, this::serveDatabaseJavaScript);

            // Project Manager routes.
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    PROJECTS_PAGE_ROUTE, this::serveProjectsPage);
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    PROJECTS_CSS_ROUTE, this::serveProjectsCss);
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    PROJECTS_JS_ROUTE, this::serveProjectsJavaScript);

            // JaliVC routes. Register /vc once: HTTP normalizes trailing slashes.
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    JALIVC_PAGE_ROUTE, this::serveJaliVcPage);
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    JALIVC_CSS_ROUTE, this::serveJaliVcCss);
            registerGet(sharedHttp, newlyRegisteredRoutes,
                    JALIVC_JS_ROUTE, this::serveJaliVcJavaScript);

            this.http = sharedHttp;
            this.registeredRoutes = List.copyOf(newlyRegisteredRoutes);

            LOGGER.info(
                    "Static resources initialized. Database Explorer: "
                            + DATABASE_PAGE_ROUTE
                            + "; Project Manager: "
                            + PROJECTS_PAGE_ROUTE
                            + "; JaliVC: "
                            + JALIVC_PAGE_ROUTE
            );

        } catch (RuntimeException exception) {
            removeRegisteredRoutes(sharedHttp, newlyRegisteredRoutes);
            clearResourceState();
            running.set(false);
            throw exception;
        }
    }

    /** Removes this subsystem's routes and releases cached resource bytes. */
    @Override
    public synchronized void stop() {
        running.set(false);

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            removeRegisteredRoutes(sharedHttp, registeredRoutes);
        }

        registeredRoutes = List.of();
        clearResourceState();
    }

    /** Returns whether the resource routes are registered. */
    public boolean isRunning() {
        return running.get();
    }

    private static void registerGet(
            HTTP sharedHttp,
            List<String> registered,
            String route,
            HTTP.Handler handler
    ) {
        sharedHttp.get(route, handler);
        registered.add(route);
    }

    private static void removeRegisteredRoutes(
            HTTP sharedHttp,
            List<String> registered
    ) {
        for (int index = registered.size() - 1; index >= 0; index--) {
            sharedHttp.removeRoute("GET", registered.get(index));
        }
    }

    private HTTP.Response serveDatabasePage(HTTP.Request request) {
        return servePage(request, databasePageBytes);
    }

    private HTTP.Response serveProjectsPage(HTTP.Request request) {
        return servePage(request, projectsPageBytes);
    }

    private HTTP.Response serveJaliVcPage(HTTP.Request request) {
        return servePage(request, jalivcPageBytes);
    }

    private HTTP.Response servePage(HTTP.Request request, byte[] content) {
        if (!isPanelRequest(request)) {
            return notFound();
        }

        if (!running.get() || content == null) {
            return unavailable();
        }

        return securedResponse(
                HTTP.Response.bytes(200, HTML_CONTENT_TYPE, content)
        ).withHeader("Content-Security-Policy", CONTENT_SECURITY_POLICY);
    }

    private HTTP.Response serveDatabaseCss(HTTP.Request request) {
        return serveAsset(request, databaseCssBytes, CSS_CONTENT_TYPE);
    }

    private HTTP.Response serveDatabaseJavaScript(HTTP.Request request) {
        return serveAsset(request, databaseJsBytes, JS_CONTENT_TYPE);
    }

    private HTTP.Response serveProjectsCss(HTTP.Request request) {
        return serveAsset(request, projectsCssBytes, CSS_CONTENT_TYPE);
    }

    private HTTP.Response serveProjectsJavaScript(HTTP.Request request) {
        return serveAsset(request, projectsJsBytes, JS_CONTENT_TYPE);
    }

    private HTTP.Response serveJaliVcCss(HTTP.Request request) {
        return serveAsset(request, jalivcCssBytes, CSS_CONTENT_TYPE);
    }

    private HTTP.Response serveJaliVcJavaScript(HTTP.Request request) {
        return serveAsset(request, jalivcJsBytes, JS_CONTENT_TYPE);
    }

    private HTTP.Response serveAsset(
            HTTP.Request request,
            byte[] content,
            String contentType
    ) {
        if (!isPanelRequest(request)) {
            return notFound();
        }

        if (!running.get() || content == null) {
            return unavailable();
        }

        return securedResponse(
                HTTP.Response.bytes(200, contentType, content)
        );
    }

    private boolean isPanelRequest(HTTP.Request request) {
        if (request == null
                || request.localAddress() == null
                || request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null) {
            return false;
        }

        return request.localAddress().getPort() == panelPort
                && request.remoteAddress().getAddress().isLoopbackAddress();
    }

    private static HTTP.Response securedResponse(HTTP.Response response) {
        return response
                .withHeader("Cache-Control", "no-store")
                .withHeader("X-Content-Type-Options", "nosniff")
                .withHeader("X-Frame-Options", "DENY")
                .withHeader("Referrer-Policy", "no-referrer")
                .withHeader("Cross-Origin-Resource-Policy", "same-origin")
                .withHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    }

    private static HTTP.Response notFound() {
        return HTTP.Response.json(404, Map.of("error", "not_found"));
    }

    private static HTTP.Response unavailable() {
        return HTTP.Response.json(
                503,
                Map.of("error", "static_resources_unavailable")
        );
    }

    private void clearResourceState() {
        databasePageBytes = null;
        databaseCssBytes = null;
        databaseJsBytes = null;

        projectsPageBytes = null;
        projectsCssBytes = null;
        projectsJsBytes = null;

        jalivcPageBytes = null;
        jalivcCssBytes = null;
        jalivcJsBytes = null;
    }

    private static byte[] readClasspathResource(String resourcePath) {
        try (InputStream input = StaticResources.class.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new IllegalStateException(
                        "Required Jali web resource is missing from the classpath: "
                                + resourcePath
                                + ". Ensure it is under src/main/resources."
                );
            }

            return input.readAllBytes();

        } catch (IOException exception) {
            LOGGER.log(
                    Level.SEVERE,
                    "Could not read web resource: " + resourcePath,
                    exception
            );

            throw new IllegalStateException(
                    "Could not load Jali web resource: " + resourcePath,
                    exception
            );
        }
    }
}
