package io.jali.web;

import io.jali.authentication.ConnectionPing;
import io.jali.core.Core;
import io.jali.http.HTTP;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Serves the integrated Jali Workbench browser application.
 *
 * <p>This subsystem serves only fixed classpath resources. It does not
 * map request paths to arbitrary filesystem paths, does not create another
 * listener, and does not replace any backend API. All API requests continue
 * to use the Core shared HTTP server and their existing authentication and
 * authorization checks.</p>
 */
public final class WorkbenchResources implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(WorkbenchResources.class.getName());

    private static final String PAGE_ROUTE = "/";
    private static final String INDEX_ROUTE = "/index.html";
    private static final String APP_ROUTE = "/app";
    private static final String INSTALL_ROUTE = "/installation";
    private static final String INSTALL_ALIAS_ROUTE = "/install";
    private static final String LOGIN_ROUTE = "/login";
    private static final String DASHBOARD_ROUTE = "/dashboard";
    private static final String SCRIPT_ROUTE = "/assets/workbench/app.js";
    private static final String DRAFT_SCRIPT_ROUTE = "/assets/workbench/local-drafts.js";
    private static final String STYLE_ROUTE = "/assets/workbench/styles.css";
    private static final String ADMIN_STYLE_ROUTE = "/assets/workbench/admin.css";
    private static final String DOC_EN_ROUTE = "/assets/docs/jali-ecosystem.en.md";
    private static final String DOC_FA_ROUTE = "/assets/docs/jali-ecosystem.fa.md";

    private static final String PAGE_RESOURCE = "/web/workbench/index.html";
    private static final String SCRIPT_RESOURCE = "/assets/workbench/app.js";
    private static final String STYLE_RESOURCE = "/assets/workbench/styles.css";
    private static final String ADMIN_STYLE_RESOURCE = "/assets/workbench/admin.css";
    private static final String DOC_EN_RESOURCE = "/assets/docs/jali-ecosystem.en.md";
    private static final String DOC_FA_RESOURCE = "/assets/docs/jali-ecosystem.fa.md";
    private static final String SCRIPT_NONCE_PLACEHOLDER = "__JALI_WORKBENCH_SCRIPT_NONCE__";
    private static final SecureRandom NONCE_RANDOM = new SecureRandom();

    private static final String CONTENT_SECURITY_POLICY =
            "default-src 'none'; "
            + "base-uri 'none'; "
            + "connect-src 'self'%s; "
            + "font-src 'self' data:; "
            + "form-action 'self'; "
            + "frame-ancestors 'none'; "
            + "frame-src 'none'; "
            + "img-src 'self' data: blob:; "
            + "object-src 'none'; "
            + "script-src %s; "
            + "script-src-attr 'none'; "
            + "style-src 'self'; "
            + "style-src-attr 'unsafe-inline'; "
            + "worker-src 'none'";

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConnectionPing connectionPing;

    private volatile HTTP http;
    private volatile int panelPort = 9090;
    private volatile String pageTemplate;
    private volatile byte[] scriptBytes;
    private volatile byte[] draftScriptBytes;
    private volatile byte[] styleBytes;
    private volatile byte[] adminStyleBytes;
    private volatile byte[] docEnBytes;
    private volatile byte[] docFaBytes;
    private volatile List<String> routes = List.of();

    public WorkbenchResources(ConnectionPing connectionPing) {
        this.connectionPing = Objects.requireNonNull(connectionPing);
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) {
            return;
        }

        HTTP shared = core.http();
        panelPort = core.configuration().getPanelInt("port", 9090);
        List<String> added = new ArrayList<>();

        try {
            pageTemplate = new String(readResource(PAGE_RESOURCE), StandardCharsets.UTF_8);
            scriptBytes = readResource(SCRIPT_RESOURCE);
            draftScriptBytes = readResource(DRAFT_SCRIPT_ROUTE);
            styleBytes = readResource(STYLE_RESOURCE);
            adminStyleBytes = readResource(ADMIN_STYLE_RESOURCE);
            docEnBytes = readResource(DOC_EN_RESOURCE);
            docFaBytes = readResource(DOC_FA_RESOURCE);

            register(shared, added, PAGE_ROUTE, this::servePage);
            register(shared, added, INDEX_ROUTE, this::servePage);
            register(shared, added, APP_ROUTE, this::servePage);
            // Direct installation URLs enter the same application shell.
            // The browser checks installation status and shows the wizard only
            // while setup is incomplete; after installation it displays Login.
            register(shared, added, INSTALL_ROUTE, this::servePage);
            register(shared, added, INSTALL_ALIAS_ROUTE, this::servePage);
            register(shared, added, LOGIN_ROUTE, this::servePage);
            register(shared, added, DASHBOARD_ROUTE, this::servePage);
            register(shared, added, SCRIPT_ROUTE, request -> serveAsset(request,
                    "text/javascript; charset=UTF-8", scriptBytes));
            register(shared, added, DRAFT_SCRIPT_ROUTE, request -> serveAsset(request,
                    "text/javascript; charset=UTF-8", draftScriptBytes));
            register(shared, added, STYLE_ROUTE, request -> serveAsset(request,
                    "text/css; charset=UTF-8", styleBytes));
            register(shared, added, ADMIN_STYLE_ROUTE, request -> serveAsset(request,
                    "text/css; charset=UTF-8", adminStyleBytes));
            register(shared, added, DOC_EN_ROUTE, request -> serveAsset(request,
                    "text/markdown; charset=UTF-8", docEnBytes));
            register(shared, added, DOC_FA_ROUTE, request -> serveAsset(request,
                    "text/markdown; charset=UTF-8", docFaBytes));

            http = shared;
            routes = List.copyOf(added);
            LOGGER.info("Integrated Jali Workbench registered at / with login and installation aliases.");
        } catch (RuntimeException exception) {
            remove(shared, added);
            clear();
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
            remove(shared, routes);
        }
        routes = List.of();
        clear();
    }

    public boolean isRunning() {
        return running.get();
    }

    private HTTP.Response servePage(HTTP.Request request) {
        if (!isLocalPanelRequest(request)) {
            return HTTP.Response.text(404, "Not found.");
        }
        byte[] nonceBytes = new byte[16];
        NONCE_RANDOM.nextBytes(nonceBytes);
        String nonce = Base64.getEncoder().withoutPadding().encodeToString(nonceBytes);
        byte[] page = pageTemplate.replace(SCRIPT_NONCE_PLACEHOLDER, nonce).getBytes(StandardCharsets.UTF_8);
        String policy = CONTENT_SECURITY_POLICY.formatted(connectionPing.connectSources(), "'nonce-" + nonce + "'");
        return secure(HTTP.Response.bytes(200, "text/html; charset=UTF-8", page), policy);
    }

    private HTTP.Response serveAsset(
            HTTP.Request request,
            String contentType,
            byte[] bytes
    ) {
        if (!isLocalPanelRequest(request)) {
            return HTTP.Response.text(404, "Not found.");
        }
        return secure(HTTP.Response.bytes(200, contentType, bytes), CONTENT_SECURITY_POLICY.formatted("", "'none'"));
    }

    private boolean isLocalPanelRequest(HTTP.Request request) {
        if (request == null || request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null
                || request.localAddress() == null) {
            return false;
        }
        InetAddress peer = request.remoteAddress().getAddress();
        return peer.isLoopbackAddress()
                && request.localAddress().getPort() == panelPort;
    }

    private static HTTP.Response secure(HTTP.Response response, String policy) {
        return response
                .withHeader("Content-Security-Policy", policy)
                .withHeader("X-Content-Type-Options", "nosniff")
                .withHeader("Referrer-Policy", "no-referrer")
                .withHeader("Cross-Origin-Opener-Policy", "same-origin")
                .withHeader("Cross-Origin-Resource-Policy", "same-origin")
                .withHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=(), usb=()")
                .withHeader("X-Permitted-Cross-Domain-Policies", "none")
                .withHeader("Cache-Control", "no-store")
                .withHeader("X-Frame-Options", "DENY");
    }

    private static byte[] readResource(String path) {
        try (InputStream input = WorkbenchResources.class.getResourceAsStream(path)) {
            if (input == null) {
                throw new IllegalStateException("Workbench resource is missing: " + path);
            }
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not load Workbench resource: " + path,
                    exception);
        }
    }

    private static void register(
            HTTP shared,
            List<String> added,
            String path,
            HTTP.Handler handler
    ) {
        shared.get(path, handler);
        added.add(path);
    }

    private static void remove(HTTP shared, List<String> paths) {
        for (int i = paths.size() - 1; i >= 0; i--) {
            shared.removeRoute("GET", paths.get(i));
        }
    }

    private void clear() {
        pageTemplate = null;
        scriptBytes = null;
        draftScriptBytes = null;
        styleBytes = null;
        adminStyleBytes = null;
        docEnBytes = null;
        docFaBytes = null;
    }
}
