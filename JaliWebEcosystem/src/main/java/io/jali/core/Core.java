package io.jali.core;

import io.jali.config.Configuration;
import io.jali.http.HTTP;

import java.io.IOException;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;

import java.nio.file.Path;

import java.time.Duration;
import java.time.Instant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.util.logging.Level;
import java.util.logging.Logger;


/**
 * ============================================================
 * JALI CORE
 * ============================================================
 *
 * Central application context and lifecycle coordinator.
 *
 * RESPONSIBILITIES:
 *
 * 1. Initialize shared application infrastructure.
 * 2. Maintain references to Configuration and HTTP.
 * 3. Register application subsystems.
 * 4. Initialize subsystems in registration order.
 * 5. Shut down subsystems in reverse registration order.
 * 6. Roll back startup if a subsystem fails.
 * 7. Start the management HTTP listener.
 * 8. Maintain application lifecycle state.
 * 9. Provide application health and uptime information.
 *
 *
 * ARCHITECTURE:
 *
 * Core is the central coordinator of Jali.
 *
 * It owns shared infrastructure but does not implement
 * individual subsystem business logic.
 *
 *
 * INITIALIZATION ORDER:
 *
 * Core
 *   |
 *   +-- Configuration
 *   |
 *   +-- HTTP
 *   |
 *   +-- Registered Subsystems
 *   |
 *   +-- Panel HTTP Listener
 *
 *
 * SHUTDOWN ORDER:
 *
 * Panel HTTP Listener
 *   |
 *   +-- Subsystem N
 *   |
 *   +-- Subsystem N-1
 *   |
 *   +-- Subsystem 1
 *   |
 *   +-- HTTP
 *
 *
 * SUBSYSTEM INTEGRATION:
 *
 * Other Jali packages implement Core.Subsystem.
 *
 * They receive the Core instance during initialization.
 *
 * This gives them access to shared infrastructure without
 * creating duplicate configuration or HTTP instances.
 *
 *
 * IMPORTANT:
 *
 * Subsystems must not create their own application-level
 * Configuration or HTTP instances.
 *
 * They should use the instances provided by Core.
 *
 * ============================================================
 */
public final class Core implements AutoCloseable {


    // ========================================================
    // APPLICATION INFORMATION
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(Core.class.getName());

    private static final String APPLICATION_NAME =
            "Jali Web Ecosystem";

    private static final String APPLICATION_VERSION =
            "1.0.0";


    // ========================================================
    // INITIAL HTTP CONFIGURATION
    // ========================================================

    private static final int PANEL_BACKLOG = 64;
    private static final Set<String> SAFE_PANEL_METHODS = Set.of("GET", "HEAD", "OPTIONS");


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile State state = State.INITIALIZED;

    private volatile Instant startedAt;

    private volatile Instant stoppedAt;


    // ========================================================
    // SHARED INFRASTRUCTURE
    // ========================================================

    private final Path homeDirectory;

    private final Configuration configuration;

    private final HTTP http;


    // ========================================================
    // SUBSYSTEM REGISTRY
    // ========================================================

    private final List<SubsystemEntry> registeredSubsystems =
            new ArrayList<>();

    private final List<SubsystemEntry> startedSubsystems =
            new ArrayList<>();


    // ========================================================
    // PANEL LISTENER
    // ========================================================

    private HTTP.Listener panelListener;


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates the central Jali application context.
     *
     * The constructor is private.
     *
     * Use Core.initialize(homeDirectory) instead.
     */
    private Core(
            Path homeDirectory,
            Configuration configuration,
            HTTP http
    ) {

        this.homeDirectory = homeDirectory;

        this.configuration = configuration;

        this.http = http;
    }


    // ========================================================
    // INITIALIZATION
    // ========================================================

    /**
     * Initializes the central Jali infrastructure.
     *
     * Initialization includes:
     *
     * 1. Normalizing the Jali home directory.
     * 2. Loading Configuration.
     * 3. Creating the shared HTTP subsystem.
     *
     * The HTTP listener is not started yet.
     *
     * Additional subsystems can be registered before
     * calling start().
     *
     * @param requestedHome Jali home directory
     *
     * @return initialized Core instance
     *
     * @throws IOException if initialization fails
     */
    public static Core initialize(
            Path requestedHome
    ) throws IOException {

        if (requestedHome == null) {

            throw new IllegalArgumentException(
                    "Jali home directory cannot be null."
            );
        }

        Path home =
                requestedHome.toAbsolutePath().normalize();


        // --------------------------------------------
        // CONFIGURATION
        // --------------------------------------------

        Configuration configuration =
                Configuration.load(home);


        // --------------------------------------------
        // HTTP INFRASTRUCTURE
        // --------------------------------------------

        HTTP http =
                new HTTP(() -> configuration.getSecurityInt("rateLimit.global.requestsPerMinute", 600));


        // --------------------------------------------
        // CORE
        // --------------------------------------------

        return new Core(
                home,
                configuration,
                http
        );
    }


    // ========================================================
    // SUBSYSTEM REGISTRATION
    // ========================================================

    /**
     * Registers an application subsystem.
     *
     * Subsystems are started in registration order.
     *
     * They are stopped in reverse registration order.
     *
     * Registration is only allowed before Core.start().
     *
     * Example:
     *
     * core.registerSubsystem(
     *     "authentication",
     *     new Authentication()
     * );
     *
     * @param id unique subsystem identifier
     * @param subsystem subsystem implementation
     */
    public synchronized Core registerSubsystem(
            String id,
            Subsystem subsystem
    ) {

        ensureState(State.INITIALIZED);

        if (id == null
                || !id.matches("[A-Za-z][A-Za-z0-9._-]{0,63}")) {

            throw new IllegalArgumentException(
                    "Invalid subsystem identifier."
            );
        }

        if (subsystem == null) {

            throw new IllegalArgumentException(
                    "Subsystem cannot be null."
            );
        }


        for (SubsystemEntry entry : registeredSubsystems) {

            if (entry.id.equals(id)) {

                throw new IllegalArgumentException(
                        "Subsystem already registered: " + id
                );
            }
        }


        registeredSubsystems.add(
                new SubsystemEntry(
                        id,
                        subsystem
                )
        );


        LOGGER.info(
                "Registered subsystem: " + id
        );


        return this;
    }


    // ========================================================
    // APPLICATION STARTUP
    // ========================================================

    /**
     * Starts the complete Jali application.
     *
     * Startup sequence:
     *
     * 1. Register Core-managed routes.
     * 2. Register panel security middleware.
     * 3. Initialize registered subsystems.
     * 4. Start the panel HTTP listener.
     * 5. Mark Core as RUNNING.
     *
     * If startup fails, already-started subsystems are
     * stopped in reverse order.
     *
     * @throws Exception if a subsystem or listener fails
     */
    public synchronized void start()
            throws Exception {

        ensureState(State.INITIALIZED);

        state = State.STARTING;


        LOGGER.info(
                "Starting " + APPLICATION_NAME + "..."
        );


        try {


            // ----------------------------------------
            // CORE HTTP ROUTES
            // ----------------------------------------

            registerCoreRoutes();


            // ----------------------------------------
            // PANEL SECURITY
            // ----------------------------------------

            registerPanelRequestProtection();


            // ----------------------------------------
            // SUBSYSTEM INITIALIZATION
            // ----------------------------------------

            for (SubsystemEntry entry : registeredSubsystems) {

                LOGGER.info(
                        "Starting subsystem: " + entry.id
                );


                entry.subsystem.start(this);


                startedSubsystems.add(entry);


                LOGGER.info(
                        "Subsystem started: " + entry.id
                );
            }


            // ----------------------------------------
            // PANEL HTTP LISTENER
            // ----------------------------------------

            startPanelListener();


            // ----------------------------------------
            // RUNNING
            // ----------------------------------------

            startedAt = Instant.now();

            state = State.RUNNING;


            printStartupInformation();


        } catch (Exception | Error failure) {

            LOGGER.log(
                    Level.SEVERE,
                    "Jali startup failed.",
                    failure
            );


            rollbackStartedSubsystems(failure);


            if (panelListener != null) {

                panelListener.stop();

                panelListener = null;
            }


            http.close();


            state = State.FAILED;


            throw failure;
        }
    }


    // ========================================================
    // CORE ROUTES
    // ========================================================

    /**
     * Registers routes owned by Core itself.
     *
     * These are infrastructure endpoints rather than
     * business endpoints.
     *
     * /health
     */
    private void registerCoreRoutes() {

        http.get(
                "/health",
                request -> {


                    // The health endpoint belongs to the panel.
                    // It must not be exposed through project ports.

                    int panelPort =
                            configuration.getPanelInt(
                                    "port",
                                    9090
                            );


                    if (request.localAddress().getPort()
                            != panelPort) {

                        return HTTP.Response.json(
                                404,
                                Map.of(
                                        "error",
                                        "not_found"
                                )
                        );
                    }


                    return HTTP.Response.json(
                            Map.of(
                                    "status",
                                    "running",
                                    "application",
                                    "jali",
                                    "name",
                                    APPLICATION_NAME,
                                    "version",
                                    APPLICATION_VERSION,
                                    "uptimeSeconds",
                                    getUptimeSeconds(),
                                    "state",
                                    state.name().toLowerCase()
                            )
                    );
                }
        );
    }


    // ========================================================
    // PANEL HOST PROTECTION
    // ========================================================

    /**
     * Protects the local management panel against unexpected Host headers
     * and cross-origin browser writes.
     *
     * Only requests reaching the configured panel port
     * are checked here.
     *
     * Future project listeners will use their own
     * domain and host configuration.
     */
    private void registerPanelRequestProtection() {

        int panelPort =
                configuration.getPanelInt(
                        "port",
                        9090
                );


        http.addMiddleware(
                (request, next) -> {


                    if (request.localAddress().getPort()
                            != panelPort) {

                        return next.handle(request);
                    }


                    String host =
                            request.header("Host");


                    if (!isAllowedPanelHost(
                            host,
                            panelPort
                    )) {

                        return HTTP.Response.text(
                                403,
                                "Access denied."
                        );
                    }

                    if (!SAFE_PANEL_METHODS.contains(request.method())
                            && !isSameOriginPanelWrite(request, host, panelPort)) {
                        return HTTP.Response.json(403, Map.of(
                                "error", "invalid_origin",
                                "message", "Management requests must originate from the Jali panel."
                        ));
                    }

                    return next.handle(request);
                }
        );
    }


    /**
     * Validates the Host header for the local panel.
     */
    private boolean isAllowedPanelHost(
            String host,
            int port
    ) {

        if (host == null) {

            return false;
        }


        String normalized =
                host.trim().toLowerCase();


        return normalized.equals("localhost")
                || normalized.equals("localhost:" + port)

                || normalized.equals("127.0.0.1")
                || normalized.equals("127.0.0.1:" + port)

                || normalized.equals("[::1]")
                || normalized.equals("[::1]:" + port)

                || normalized.equals("::1")
                || normalized.equals("::1:" + port);
    }

    private static boolean isSameOriginPanelWrite(HTTP.Request request, String host, int port) {
        String fetchSite = request.header("Sec-Fetch-Site");
        if (fetchSite != null && !fetchSite.equals("same-origin")) return false;

        String originHeader = request.header("Origin");
        if (originHeader == null) {
            // Local command-line clients may omit browser-origin headers.
            return true;
        }

        String expectedHost = host.trim();
        String portSuffix = ":" + port;
        if (!expectedHost.equals("::1") && expectedHost.endsWith(portSuffix)) {
            expectedHost = expectedHost.substring(0, expectedHost.length() - portSuffix.length());
        }
        if (expectedHost.equals("::1")) expectedHost = "[::1]";

        String scheme = request.isSecure() ? "https" : "http";
        try {
            URI origin = URI.create(originHeader);
            int originPort = origin.getPort() < 0 ? (request.isSecure() ? 443 : 80) : origin.getPort();
            return scheme.equalsIgnoreCase(origin.getScheme())
                    && expectedHost.equalsIgnoreCase(origin.getHost())
                    && originPort == port
                    && !origin.getRawAuthority().endsWith(":")
                    && origin.getRawUserInfo() == null
                    && origin.getRawPath().isEmpty()
                    && origin.getRawQuery() == null
                    && origin.getRawFragment() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }


    // ========================================================
    // PANEL LISTENER
    // ========================================================

    /**
     * Starts the management panel HTTP server.
     *
     * Initially, Jali is restricted to loopback addresses.
     *
     * Remote access will be enabled through the future
     * Security and Server Management subsystems.
     */
    private void startPanelListener()
            throws IOException {

        String bindAddress =
                configuration.getPanelProperty(
                        "bindAddress",
                        "127.0.0.1"
                );


        int port =
                configuration.getPanelInt(
                        "port",
                        9090
                );


        InetAddress address =
                InetAddress.getByName(bindAddress);


        // --------------------------------------------
        // LOCALHOST ENFORCEMENT
        // --------------------------------------------

        if (!address.isLoopbackAddress()) {

            throw new IOException(
                    "Remote panel binding is not available "
                    + "during the initial installation. "
                    + "The panel must bind to localhost."
            );
        }


        // --------------------------------------------
        // START LISTENER
        // --------------------------------------------

        panelListener = http.startHttp(
                "panel",
                new InetSocketAddress(
                        address,
                        port
                ),
                PANEL_BACKLOG
        );
    }


    // ========================================================
    // STARTUP ROLLBACK
    // ========================================================

    /**
     * Stops successfully initialized subsystems in reverse
     * order when startup fails.
     *
     * Rollback failures are attached to the original
     * startup exception.
     */
    private void rollbackStartedSubsystems(
            Throwable originalFailure
    ) {

        for (int i = startedSubsystems.size() - 1;
                i >= 0;
                i--) {

            SubsystemEntry entry =
                    startedSubsystems.get(i);


            try {

                LOGGER.info(
                        "Rolling back subsystem: " + entry.id
                );

                entry.subsystem.stop();


            } catch (Exception exception) {

                originalFailure.addSuppressed(exception);


                LOGGER.log(
                        Level.SEVERE,
                        "Subsystem rollback failed: " + entry.id,
                        exception
                );
            }
        }


        startedSubsystems.clear();
    }


    // ========================================================
    // SHUTDOWN
    // ========================================================

    /**
     * Gracefully shuts down Jali.
     *
     * Shutdown order:
     *
     * 1. Stop panel listener.
     * 2. Stop started subsystems in reverse order.
     * 3. Close HTTP infrastructure.
     * 4. Mark Core as STOPPED.
     *
     * This method can safely be called multiple times.
     */
    @Override
    public synchronized void close() {

        if (state == State.STOPPING
                || state == State.STOPPED) {

            return;
        }


        LOGGER.info("Stopping Jali Core...");


        state = State.STOPPING;


        // --------------------------------------------
        // PANEL LISTENER
        // --------------------------------------------

        if (panelListener != null) {

            panelListener.stop();

            panelListener = null;
        }


        // --------------------------------------------
        // SUBSYSTEM SHUTDOWN
        // --------------------------------------------

        for (int i = startedSubsystems.size() - 1;
                i >= 0;
                i--) {

            SubsystemEntry entry =
                    startedSubsystems.get(i);


            try {

                LOGGER.info(
                        "Stopping subsystem: " + entry.id
                );

                entry.subsystem.stop();


                LOGGER.info(
                        "Subsystem stopped: " + entry.id
                );

            } catch (Exception exception) {

                LOGGER.log(
                        Level.SEVERE,
                        "Failed to stop subsystem: " + entry.id,
                        exception
                );
            }
        }


        startedSubsystems.clear();


        // --------------------------------------------
        // HTTP INFRASTRUCTURE
        // --------------------------------------------

        http.close();


        // --------------------------------------------
        // FINAL STATE
        // --------------------------------------------

        stoppedAt = Instant.now();

        state = State.STOPPED;


        LOGGER.info("Jali Core stopped.");
    }


    // ========================================================
    // APPLICATION INFORMATION
    // ========================================================

    /**
     * Returns the application home directory.
     */
    public Path homeDirectory() {

        return homeDirectory;
    }


    /**
     * Returns the shared Configuration instance.
     */
    public Configuration configuration() {

        return configuration;
    }


    /**
     * Returns the shared HTTP instance.
     */
    public HTTP http() {

        return http;
    }


    /**
     * Returns the current application state.
     */
    public State state() {

        return state;
    }


    /**
     * Returns whether Jali is running.
     */
    public boolean isRunning() {

        return state == State.RUNNING;
    }


    /**
     * Returns the panel listener.
     *
     * Null before startup or after shutdown.
     */
    public HTTP.Listener panelListener() {

        return panelListener;
    }


    /**
     * Returns the instant at which Jali started.
     */
    public Instant startedAt() {

        return startedAt;
    }


    /**
     * Returns the application uptime in seconds.
     */
    public long getUptimeSeconds() {

        if (startedAt == null) {

            return 0;
        }


        Instant end =
                stoppedAt == null
                        ? Instant.now()
                        : stoppedAt;


        return Duration.between(
                startedAt,
                end
        ).toSeconds();
    }


    /**
     * Returns the registered subsystem identifiers.
     */
    public synchronized Set<String> getSubsystemIds() {

        Set<String> result =
                new LinkedHashSet<>();


        for (SubsystemEntry entry : registeredSubsystems) {

            result.add(entry.id);
        }


        return Collections.unmodifiableSet(result);
    }


    // ========================================================
    // STARTUP INFORMATION
    // ========================================================

    private void printStartupInformation() {

        HTTP.Listener listener =
                panelListener;


        LOGGER.info("----------------------------------------");

        LOGGER.info(APPLICATION_NAME);

        LOGGER.info(
                "Version: " + APPLICATION_VERSION
        );

        LOGGER.info(
                "Home: " + homeDirectory
        );

        LOGGER.info(
                "Panel: http://"
                + listener.address().getAddress().getHostAddress()
                + ":"
                + listener.address().getPort()
        );

        LOGGER.info(
                "Subsystems: " + startedSubsystems.size()
        );

        LOGGER.info("----------------------------------------");

        LOGGER.info("Jali is running.");
    }


    // ========================================================
    // STATE VALIDATION
    // ========================================================

    /**
     * Ensures Core is in the expected state.
     */
    private void ensureState(
            State expected
    ) {

        if (state != expected) {

            throw new IllegalStateException(
                    "Invalid Core state. Expected "
                    + expected
                    + " but was "
                    + state
            );
        }
    }


    // ========================================================
    // PUBLIC SUBSYSTEM INTERFACE
    // ========================================================

    /**
     * Contract for all Jali application subsystems.
     *
     * Each subsystem must implement:
     *
     * start():
     * Initialize resources, register routes and prepare
     * its functionality.
     *
     * stop():
     * Release resources and terminate background tasks.
     *
     * IMPORTANT:
     *
     * Subsystem A must be registered before subsystem B
     * if B depends on A.
     *
     * Example:
     *
     * Configuration-related infrastructure is initialized
     * before any subsystem receives Core.
     *
     * Authentication should be registered before modules
     * that depend on authenticated sessions.
     */
    public interface Subsystem {


        /**
         * Initializes this subsystem.
         *
         * @param core shared application context
         */
        void start(Core core) throws Exception;


        /**
         * Stops this subsystem and releases its resources.
         */
        void stop() throws Exception;
    }


    // ========================================================
    // APPLICATION STATES
    // ========================================================

    public enum State {

        INITIALIZED,

        STARTING,

        RUNNING,

        STOPPING,

        STOPPED,

        FAILED

    }


    // ========================================================
    // INTERNAL SUBSYSTEM ENTRY
    // ========================================================

    private record SubsystemEntry(
            String id,
            Subsystem subsystem
    ) {}


}
