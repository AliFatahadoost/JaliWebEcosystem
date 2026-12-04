package io.jali.installation;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.config.Configuration;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.database.DatabaseMigrations;
import io.jali.http.HTTP;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Installation
 *
 * Provides the local first-run installation workflow for Jali.
 *
 * Responsibilities:
 *
 * 1. Expose installation status without disclosing credentials.
 * 2. Configure and test the SQL Server system-database connection.
 * 3. Apply the registered database migrations explicitly.
 * 4. Create the configuration-based local main administrator.
 * 5. Mark installation complete after verifying all prerequisites.
 *
 * Security model:
 *
 * - All installer routes are restricted to the configured panel listener.
 * - The remote address must be loopback.
 * - The Host header must identify localhost/loopback.
 * - Supplied Origin headers must match the local panel origin.
 * - Once an administrator exists, subsequent mutation requests require
 *   that administrator's authenticated local session.
 * - Once installation is complete, all installer mutation routes are closed.
 *
 * The main administrator is stored in panel.properties and is not inserted
 * into Auth.Users. Developer identities remain database-backed.
 *
 * IMPORTANT:
 *
 * This subsystem does not start a second HTTP server. It registers routes
 * on Core's shared HTTP service. Register it after Database, migrations,
 * and Authentication have started.
 */
public final class Installation implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(Installation.class.getName());

    private static final String STATUS_ROUTE =
            "/api/installer/status";

    private static final String DATABASE_ROUTE =
            "/api/installer/database";

    private static final String MIGRATIONS_STATUS_ROUTE =
            "/api/installer/migrations";

    private static final String MIGRATIONS_APPLY_ROUTE =
            "/api/installer/migrations/apply";

    private static final String ADMINISTRATOR_ROUTE =
            "/api/installer/administrator";

    private static final String COMPLETE_ROUTE =
            "/api/installer/complete";

    private final Database database;
    private final DatabaseMigrations migrations;
    private final Authentication authentication;

    private volatile Core core;
    private volatile boolean running;

    public Installation(
            Database database,
            DatabaseMigrations migrations,
            Authentication authentication
    ) {
        this.database = Objects.requireNonNull(database);
        this.migrations = Objects.requireNonNull(migrations);
        this.authentication = Objects.requireNonNull(authentication);
    }

    /**
     * Registers installation routes on the shared Core HTTP service.
     */
    @Override
    public synchronized void start(Core core) {
        if (running) {
            throw new IllegalStateException("Installation subsystem is already running.");
        }
        Objects.requireNonNull(core, "Core is required.");

        if (!database.isRunning() || !migrations.isRunning() || !authentication.isRunning()) {
            throw new IllegalStateException(
                    "Database, DatabaseMigrations, and Authentication must start before Installation."
            );
        }

        this.core = core;
        HTTP http = core.http();

        try {
            http.get(STATUS_ROUTE, this::handleStatus);
            http.post(DATABASE_ROUTE, this::handleDatabaseConfiguration);
            http.get(MIGRATIONS_STATUS_ROUTE, this::handleMigrationStatus);
            http.post(MIGRATIONS_APPLY_ROUTE, this::handleApplyMigrations);
            http.post(ADMINISTRATOR_ROUTE, this::handleCreateAdministrator);
            http.post(COMPLETE_ROUTE, this::handleCompleteInstallation);
            running = true;

            LOGGER.info("Installation subsystem initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(http);
            this.core = null;
            throw exception;
        }
    }

    /** Removes installer routes during shutdown. */
    @Override
    public synchronized void stop() {
        if (core != null) {
            removeRoutes(core.http());
        }
        running = false;
        core = null;
    }

    public boolean isRunning() {
        return running;
    }

    private void removeRoutes(HTTP http) {
        http.removeRoute("GET", STATUS_ROUTE);
        http.removeRoute("POST", DATABASE_ROUTE);
        http.removeRoute("GET", MIGRATIONS_STATUS_ROUTE);
        http.removeRoute("POST", MIGRATIONS_APPLY_ROUTE);
        http.removeRoute("POST", ADMINISTRATOR_ROUTE);
        http.removeRoute("POST", COMPLETE_ROUTE);
    }

    // -----------------------------------------------------------------
    // Status
    // -----------------------------------------------------------------

    private HTTP.Response handleStatus(HTTP.Request request) {
        HTTP.Response rejected = verifyLocalPanelRequest(request);
        if (rejected != null) {
            return rejected;
        }

        boolean configured = database.isSystemDatabaseConfigured();
        boolean reachable = configured && database.pingSystemDatabase();
        boolean administratorConfigured = isAdministratorConfigured();
        boolean completed = isInstallationComplete();

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("application", "Jali Web Ecosystem");
        status.put("installationComplete", completed);
        status.put("databaseConfigured", configured);
        status.put("databaseReachable", reachable);
        status.put("administratorConfigured", administratorConfigured);
        status.put("migrationServiceRunning", migrations.isRunning());
        status.put("nextStep", determineNextStep(
                reachable,
                administratorConfigured,
                completed
        ));

        return HTTP.Response.json(200, status);
    }

    private String determineNextStep(
            boolean databaseReachable,
            boolean administratorConfigured,
            boolean completed
    ) {
        if (completed) {
            return "complete";
        }
        if (!databaseReachable) {
            return "configure_database";
        }
        if (!migrationsAreCurrent()) {
            return "apply_migrations";
        }
        if (!administratorConfigured) {
            return "create_administrator";
        }
        return "complete_installation";
    }

    // -----------------------------------------------------------------
    // Database configuration
    // -----------------------------------------------------------------

    /**
     * Connects to the supplied SQL Server database and persists the
     * configuration only after the connection test succeeds.
     */
    private HTTP.Response handleDatabaseConfiguration(HTTP.Request request) {
        HTTP.Response rejected = verifyBootstrapMutation(request);
        if (rejected != null) {
            return rejected;
        }

        DatabaseSetupRequest input;
        try {
            input = request.json(DatabaseSetupRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest(exception.errorCode(), exception.getMessage());
        }

        if (input.jdbcUrl() == null
                || !input.jdbcUrl().trim().toLowerCase().startsWith("jdbc:sqlserver://")) {
            return badRequest(
                    "invalid_jdbc_url",
                    "A Microsoft SQL Server JDBC URL is required."
            );
        }

        if (input.username() == null || input.username().isBlank()) {
            return badRequest("invalid_username", "SQL Server username is required.");
        }
        if (input.password() == null || input.password().isEmpty()) {
            return badRequest("invalid_password", "SQL Server password is required.");
        }

        Configuration configuration = core.configuration();
        String oldUrl = configuration.getPanelProperty("systemDb.url", "");
        String oldUsername = configuration.getPanelProperty("systemDb.user", "");
        String oldPassword = configuration.getPanelProperty("systemDb.pass", "");

        try {
            // Constructing the config performs local input validation.
            Database.DatabaseConfig candidate = new Database.DatabaseConfig(
                    input.jdbcUrl().trim(),
                    input.username().trim(),
                    input.password()
            );

            // Persist first, then reload. Database.reloadSystemDatabase()
            // tests a candidate pool before replacing the current pool.
            configuration.setPanelProperty("systemDb.url", candidate.jdbcUrl());
            configuration.setPanelProperty("systemDb.user", candidate.username());
            configuration.setPanelProperty("systemDb.pass", input.password());

            try {
                database.reloadSystemDatabase();
            } catch (Exception connectionFailure) {
                restoreDatabaseConfiguration(
                        configuration,
                        oldUrl,
                        oldUsername,
                        oldPassword
                );
                LOGGER.log(Level.WARNING,
                        "System database connection test failed.",
                        connectionFailure);
                return HTTP.Response.json(503, Map.of(
                        "error", "database_connection_failed",
                        "message", "Jali could not connect to the configured SQL Server database. Check the URL, credentials, database name, and network access."
                ));
            }

            return HTTP.Response.json(200, Map.of(
                    "connected", true,
                    "saved", true,
                    "message", "The SQL Server connection was tested and saved."
            ));

        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_database_configuration", exception.getMessage());
        } catch (IOException exception) {
            restoreDatabaseConfigurationQuietly(
                    configuration,
                    oldUrl,
                    oldUsername,
                    oldPassword
            );
            LOGGER.log(Level.SEVERE, "Could not persist system database configuration.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "configuration_write_failed",
                    "message", "The database configuration could not be saved."
            ));
        } catch (Exception exception) {
            restoreDatabaseConfigurationQuietly(
                    configuration,
                    oldUrl,
                    oldUsername,
                    oldPassword
            );
            LOGGER.log(Level.SEVERE, "System database setup failed.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "database_setup_failed",
                    "message", "The database setup could not be completed."
            ));
        }
    }

    private void restoreDatabaseConfiguration(
            Configuration configuration,
            String url,
            String username,
            String password
    ) throws IOException {
        configuration.setPanelProperty("systemDb.url", url);
        configuration.setPanelProperty("systemDb.user", username);
        configuration.setPanelProperty("systemDb.pass", password);
        database.reloadSystemDatabase();
    }

    private void restoreDatabaseConfigurationQuietly(
            Configuration configuration,
            String url,
            String username,
            String password
    ) {
        try {
            restoreDatabaseConfiguration(configuration, url, username, password);
        } catch (Exception rollbackFailure) {
            LOGGER.log(Level.SEVERE,
                    "Could not restore the previous system database configuration.",
                    rollbackFailure);
            try {
                database.disconnectSystemDatabase();
            } catch (Exception disconnectFailure) {
                LOGGER.log(Level.SEVERE,
                        "Could not disconnect after configuration rollback failure.",
                        disconnectFailure);
            }
        }
    }

    // -----------------------------------------------------------------
    // Migration status and execution
    // -----------------------------------------------------------------

    private HTTP.Response handleMigrationStatus(HTTP.Request request) {
        HTTP.Response rejected = verifyBootstrapMutation(request);
        if (rejected != null) {
            return rejected;
        }

        if (!database.isSystemDatabaseConfigured() || !database.pingSystemDatabase()) {
            return HTTP.Response.json(409, Map.of(
                    "error", "database_not_ready",
                    "message", "Configure and connect the system database first."
            ));
        }

        try {
            DatabaseMigrations.MigrationStatus status = migrations.getStatus();
            DatabaseMigrations.ValidationReport validation =
                    migrations.validateMigrationHistory();

            return HTTP.Response.json(200, Map.of(
                    "appliedCount", status.appliedCount(),
                    "pendingCount", status.pendingCount(),
                    "latestAppliedVersion", status.latestAppliedVersion(),
                    "latestAvailableVersion", status.latestAvailableVersion(),
                    "upToDate", status.upToDate(),
                    "historyValid", validation.isValid(),
                    "missingDefinitions", validation.missingDefinitions(),
                    "checksumMismatches", validation.checksumMismatches(),
                    "versionGaps", validation.versionGaps()
            ));
        } catch (Exception exception) {
            LOGGER.log(Level.SEVERE, "Could not read database migration status.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "migration_status_failed",
                    "message", "Jali could not read the migration history."
            ));
        }
    }

    private HTTP.Response handleApplyMigrations(HTTP.Request request) {
        HTTP.Response rejected = verifyBootstrapMutation(request);
        if (rejected != null) {
            return rejected;
        }

        if (!database.isSystemDatabaseConfigured() || !database.pingSystemDatabase()) {
            return HTTP.Response.json(409, Map.of(
                    "error", "database_not_ready",
                    "message", "Configure and connect the system database first."
            ));
        }

        try {
            DatabaseMigrations.MigrationReport report = migrations.migrate();
            DatabaseMigrations.ValidationReport validation =
                    migrations.validateMigrationHistory();

            if (!validation.isValid()) {
                return HTTP.Response.json(409, Map.of(
                        "error", "migration_history_invalid",
                        "message", "Migration execution completed, but migration history validation found inconsistencies.",
                        "missingDefinitions", validation.missingDefinitions(),
                        "checksumMismatches", validation.checksumMismatches(),
                        "versionGaps", validation.versionGaps()
                ));
            }

            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "newlyApplied", report.newlyApplied(),
                    "alreadyApplied", report.alreadyApplied(),
                    "newlyAppliedCount", report.newlyAppliedCount(),
                    "alreadyAppliedCount", report.alreadyAppliedCount(),
                    "completedAt", report.completedAt().toString()
            ));
        } catch (Exception exception) {
            LOGGER.log(Level.SEVERE, "Database migrations failed.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "migration_execution_failed",
                    "message", "One or more database migrations failed. Inspect the Jali server log before retrying."
            ));
        }
    }

    // -----------------------------------------------------------------
    // Administrator creation
    // -----------------------------------------------------------------

    private HTTP.Response handleCreateAdministrator(HTTP.Request request) {
        HTTP.Response rejected = verifyBootstrapMutation(request);
        if (rejected != null) {
            return rejected;
        }

        if (!database.isSystemDatabaseConfigured() || !database.pingSystemDatabase()) {
            return HTTP.Response.json(409, Map.of(
                    "error", "database_not_ready",
                    "message", "The system database must be connected first."
            ));
        }

        try {
            DatabaseMigrations.MigrationStatus status = migrations.getStatus();
            DatabaseMigrations.ValidationReport validation =
                    migrations.validateMigrationHistory();

            if (!status.upToDate() || !validation.isValid()) {
                return HTTP.Response.json(409, Map.of(
                        "error", "migrations_not_ready",
                        "message", "Apply and validate all database migrations before creating the administrator."
                ));
            }
        } catch (Exception exception) {
            LOGGER.log(Level.SEVERE, "Could not verify migrations before administrator setup.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "migration_validation_failed",
                    "message", "Jali could not verify the database migration state."
            ));
        }

        if (isAdministratorConfigured()) {
            return HTTP.Response.json(409, Map.of(
                    "error", "administrator_already_configured",
                    "message", "The main administrator has already been configured."
            ));
        }

        AdministratorSetupRequest input;
        try {
            input = request.json(AdministratorSetupRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest(exception.errorCode(), exception.getMessage());
        }

        if (input.username() == null) {
            return badRequest("invalid_username", "Administrator username is required.");
        }
        String username = input.username().trim();
        if (!username.matches("[A-Za-z0-9._-]{3,80}")) {
            return badRequest(
                    "invalid_username",
                    "Use 3–80 characters: letters, numbers, dot, underscore, or hyphen."
            );
        }
        if (input.password() == null || input.confirmPassword() == null
                || !input.password().equals(input.confirmPassword())) {
            return badRequest("password_mismatch", "The password and confirmation do not match.");
        }

        char[] password = input.password().toCharArray();
        Configuration configuration = core.configuration();
        String oldAdminUsername = configuration.getPanelProperty("admin.username", "");
        String oldAdminHash = configuration.getPanelProperty("admin.passHash", "");
        String oldLocalOnly = configuration.getPanelProperty("admin.localOnly", "true");
        try {
            String hash = Authentication.hashPassword(password);
            try {
                configuration.setPanelProperty("admin.username", username);
                configuration.setPanelProperty("admin.passHash", hash);
                configuration.setPanelProperty("admin.localOnly", "true");
            } catch (IOException persistenceFailure) {
                try {
                    configuration.setPanelProperty("admin.username", oldAdminUsername);
                    configuration.setPanelProperty("admin.passHash", oldAdminHash);
                    configuration.setPanelProperty("admin.localOnly", oldLocalOnly);
                } catch (IOException rollbackFailure) {
                    persistenceFailure.addSuppressed(rollbackFailure);
                }
                throw persistenceFailure;
            }

            return HTTP.Response.json(201, Map.of(
                    "created", true,
                    "username", username,
                    "administratorType", "configuration_based_local_admin",
                    "nextStep", "sign_in_and_complete_installation"
            ));
        } catch (IllegalArgumentException exception) {
            return badRequest("weak_password", exception.getMessage());
        } catch (IOException exception) {
            LOGGER.log(Level.SEVERE, "Could not persist main administrator credentials.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "administrator_setup_failed",
                    "message", "The administrator credentials could not be saved."
            ));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    // -----------------------------------------------------------------
    // Complete installation
    // -----------------------------------------------------------------

    private HTTP.Response handleCompleteInstallation(HTTP.Request request) {
        HTTP.Response rejected = verifyLocalPanelRequest(request);
        if (rejected != null) {
            return rejected;
        }

        if (isInstallationComplete()) {
            return HTTP.Response.json(200, Map.of(
                    "complete", true,
                    "message", "Jali installation is already complete."
            ));
        }

        Session session = authentication.currentSession(request);
        if (session == null || !session.administrator()) {
            return HTTP.Response.json(403, Map.of(
                    "error", "administrator_required",
                    "message", "Sign in as the local main administrator to complete installation."
            ));
        }

        if (!isAdministratorConfigured()
                || !database.isSystemDatabaseConfigured()
                || !database.pingSystemDatabase()) {
            return HTTP.Response.json(409, Map.of(
                    "error", "installation_prerequisites_missing",
                    "message", "A configured administrator and reachable system database are required."
            ));
        }

        try {
            DatabaseMigrations.MigrationStatus status = migrations.getStatus();
            DatabaseMigrations.ValidationReport validation =
                    migrations.validateMigrationHistory();

            if (!status.upToDate() || !validation.isValid()) {
                return HTTP.Response.json(409, Map.of(
                        "error", "migrations_not_ready",
                        "message", "All migrations must be applied and the migration history must be valid."
                ));
            }

            core.configuration().setPanelProperty(
                    "installation.completed",
                    "true"
            );

            LOGGER.info("Jali first-run installation completed by the local administrator.");

            return HTTP.Response.json(200, Map.of(
                    "complete", true,
                    "message", "Jali installation is complete."
            ));
        } catch (Exception exception) {
            LOGGER.log(Level.SEVERE, "Could not complete Jali installation.", exception);
            return HTTP.Response.json(500, Map.of(
                    "error", "installation_completion_failed",
                    "message", "Jali could not mark the installation as complete."
            ));
        }
    }

    // -----------------------------------------------------------------
    // Access checks
    // -----------------------------------------------------------------

    /**
     * Validates loopback peer, panel listener, Host and optional Origin.
     */
    private HTTP.Response verifyLocalPanelRequest(HTTP.Request request) {
        if (core == null || request == null) {
            return HTTP.Response.json(503, Map.of("error", "installer_unavailable"));
        }

        InetAddress peer = request.remoteAddress() == null
                ? null
                : request.remoteAddress().getAddress();
        if (peer == null || !peer.isLoopbackAddress()) {
            return HTTP.Response.json(403, Map.of("error", "local_access_required"));
        }

        int panelPort = core.configuration().getPanelInt("port", 9090);
        if (request.localAddress() == null
                || request.localAddress().getPort() != panelPort) {
            return HTTP.Response.json(404, Map.of("error", "not_found"));
        }

        if (!isAllowedHost(request.header("Host"), panelPort)) {
            return HTTP.Response.json(403, Map.of("error", "invalid_host"));
        }

        if (!isAllowedOrigin(request, panelPort)) {
            return HTTP.Response.json(403, Map.of("error", "invalid_origin"));
        }

        return null;
    }

    /**
     * Mutating bootstrap operations are open only while the installation
     * is incomplete. If an administrator already exists, that administrator
     * must authenticate before changing the database configuration or
     * applying additional migrations.
     */
    private HTTP.Response verifyBootstrapMutation(HTTP.Request request) {
        HTTP.Response rejected = verifyLocalPanelRequest(request);
        if (rejected != null) {
            return rejected;
        }

        if (isInstallationComplete()) {
            return HTTP.Response.json(423, Map.of(
                    "error", "installation_locked",
                    "message", "The first-run installer is closed."
            ));
        }

        if (isAdministratorConfigured()) {
            Session session = authentication.currentSession(request);
            if (session == null || !session.administrator()) {
                return HTTP.Response.json(403, Map.of(
                        "error", "administrator_required",
                        "message", "Authenticate as the configured local administrator first."
                ));
            }
        }

        return null;
    }

    private boolean isAllowedHost(String hostHeader, int panelPort) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return false;
        }

        String host = hostHeader.trim().toLowerCase();
        return host.equals("localhost")
                || host.equals("localhost:" + panelPort)
                || host.equals("127.0.0.1")
                || host.equals("127.0.0.1:" + panelPort)
                || host.equals("[::1]")
                || host.equals("[::1]:" + panelPort)
                || host.equals("::1")
                || host.equals("::1:" + panelPort);
    }

    private boolean isAllowedOrigin(HTTP.Request request, int panelPort) {
        String originHeader = request.header("Origin");
        if (originHeader == null || originHeader.isBlank()) {
            return true;
        }

        try {
            URI origin = URI.create(originHeader);
            if (origin.getHost() == null || origin.getUserInfo() != null
                    || origin.getPath() != null && !origin.getPath().isEmpty()
                    || origin.getQuery() != null || origin.getFragment() != null) {
                return false;
            }

            String scheme = request.isSecure() ? "https" : "http";
            if (!scheme.equalsIgnoreCase(origin.getScheme())) {
                return false;
            }

            int originPort = origin.getPort() < 0
                    ? ("https".equalsIgnoreCase(scheme) ? 443 : 80)
                    : origin.getPort();

            if (originPort != panelPort) {
                return false;
            }

            String originHost = origin.getHost().toLowerCase();
            return originHost.equals("localhost")
                    || originHost.equals("127.0.0.1")
                    || originHost.equals("::1");
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    // -----------------------------------------------------------------
    // Installation state helpers
    // -----------------------------------------------------------------

    private boolean isAdministratorConfigured() {
        String username = core.configuration().getPanelProperty("admin.username", "");
        String passwordHash = core.configuration().getPanelProperty("admin.passHash", "");
        return !username.isBlank() && !passwordHash.isBlank();
    }

    private boolean isInstallationComplete() {
        return core.configuration().getPanelBoolean("installation.completed", false);
    }

    private boolean migrationsAreCurrent() {
        if (!database.isSystemDatabaseConfigured() || !database.pingSystemDatabase()) {
            return false;
        }
        try {
            return migrations.getStatus().upToDate()
                    && migrations.validateMigrationHistory().isValid();
        } catch (Exception exception) {
            LOGGER.log(Level.FINE, "Migration state is not ready yet.", exception);
            return false;
        }
    }

    private HTTP.Response badRequest(String error, String message) {
        return HTTP.Response.json(400, Map.of(
                "error", error == null ? "invalid_request" : error,
                "message", message == null ? "The request is invalid." : message
        ));
    }

    // -----------------------------------------------------------------
    // Request models
    // -----------------------------------------------------------------

    /** SQL Server system database setup request. */
    public record DatabaseSetupRequest(
            String jdbcUrl,
            String username,
            String password
    ) {
        @Override
        public String toString() {
            return "DatabaseSetupRequest{jdbcUrl='" + jdbcUrl
                    + "', username='" + username
                    + "', password='[REDACTED]'}";
        }
    }

    /** Initial local administrator setup request. */
    public record AdministratorSetupRequest(
            String username,
            String password,
            String confirmPassword
    ) {
        @Override
        public String toString() {
            return "AdministratorSetupRequest{username='" + username
                    + "', password='[REDACTED]', confirmPassword='[REDACTED]'}";
        }
    }
}
