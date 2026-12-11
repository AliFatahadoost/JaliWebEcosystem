package io.jali.config;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;
import io.jali.projects.Projects;
import io.jali.runtime.StageRuntime;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Local-administrator API for editing the filesystem-backed Jali settings.
 * Secrets are deliberately never returned to the browser.
 */
public final class SettingsApi implements Core.Subsystem {

    private static final Logger LOGGER = Logger.getLogger(SettingsApi.class.getName());
    private static final String ROUTE = "/api/settings";
    private static final String BACKUP_ROUTE = ROUTE + "/database-backup";
    private static final String RUN_BACKUP_ROUTE = BACKUP_ROUTE + "/run";

    private final Authentication authentication;
    private final Projects projects;
    private final DatabaseBackups backups;
    private final AuditLog auditLog;
    private final StageRuntime stageRuntime;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile HTTP http;
    private volatile Core core;

    public SettingsApi(Authentication authentication, Projects projects, DatabaseBackups backups,
                       AuditLog auditLog, StageRuntime stageRuntime) {
        this.authentication = Objects.requireNonNull(authentication,
                "Authentication is required.");
        this.projects = Objects.requireNonNull(projects,
                "Projects is required.");
        this.backups = Objects.requireNonNull(backups, "Database backups are required.");
        this.auditLog = Objects.requireNonNull(auditLog, "Audit log is required.");
        this.stageRuntime = Objects.requireNonNull(stageRuntime, "Stage runtime is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) return;
        HTTP shared = core.http();
        try {
            shared.get(ROUTE, this::handleGet);
            shared.put(ROUTE, this::handlePut);
            shared.get(BACKUP_ROUTE, this::handleGetBackup);
            shared.put(BACKUP_ROUTE, this::handlePutBackup);
            shared.post(RUN_BACKUP_ROUTE, this::handleRunBackup);
            this.core = core;
            this.http = shared;
            LOGGER.info("Local administrator settings API initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(shared);
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        HTTP shared = http;
        http = null;
        core = null;
        if (shared != null) removeRoutes(shared);
    }

    private static void removeRoutes(HTTP shared) {
        shared.removeRoute("GET", ROUTE);
        shared.removeRoute("PUT", ROUTE);
        shared.removeRoute("GET", BACKUP_ROUTE);
        shared.removeRoute("PUT", BACKUP_ROUTE);
        shared.removeRoute("POST", RUN_BACKUP_ROUTE);
    }

    private HTTP.Response handleGetBackup(HTTP.Request request) {
        HTTP.Response rejected = authorizeBackup(request);
        return rejected == null ? backupResponse(200, backups.status()) : rejected;
    }

    private HTTP.Response handlePutBackup(HTTP.Request request) {
        HTTP.Response rejected = authorizeBackup(request);
        if (rejected != null) return rejected;
        if (!request.hasJsonContentType()) {
            return error(415, "unsupported_media_type", "Send backup settings as application/json.");
        }
        try {
            Map<?, ?> body = request.json(Map.class);
            if (body == null || !(body.get("enabled") instanceof Boolean enabled)
                    || !(body.get("folder") instanceof String folder)
                    || !(body.get("intervalHours") instanceof Integer intervalHours)
                    || !(body.get("retentionDays") instanceof Integer retentionDays)) {
                return error(400, "invalid_backup_settings", "Supply the folder, schedule status, interval and retention.");
            }
            DatabaseBackups.Settings settings = new DatabaseBackups.Settings(
                    enabled, folder.strip(), intervalHours, retentionDays);
            Map<String, Object> status = backups.save(settings);
            Session actor = authentication.currentSession(request);
            recordSettingsAudit(request, actor, "DATABASE_BACKUP_SETTINGS_SAVED", "databaseBackup", Map.of(
                    "enabled", enabled, "intervalHours", intervalHours, "retentionDays", retentionDays));
            return backupResponse(200, status);
        } catch (HTTP.HttpException | IllegalArgumentException exception) {
            return error(400, "invalid_backup_settings", safeMessage(exception));
        } catch (IllegalStateException exception) {
            return error(409, "database_backup_unavailable", safeMessage(exception));
        } catch (IOException exception) {
            return error(500, "backup_settings_save_failed", "Jali could not safely save the backup settings.");
        }
    }

    private HTTP.Response handleRunBackup(HTTP.Request request) {
        HTTP.Response rejected = authorizeBackup(request);
        if (rejected != null) return rejected;
        if (!request.hasJsonContentType()) {
            return error(415, "unsupported_media_type", "Send the backup request as application/json.");
        }
        try {
            if (request.json(Map.class) == null) {
                return error(400, "invalid_backup_request", "Send a JSON object to start a backup.");
            }
            Session actor = authentication.currentSession(request);
            if (actor == null) return error(401, "authentication_required", "Sign in to manage Jali settings.");
            Map<String, Object> status = backups.runNow(new DatabaseBackups.BackupActor(
                    actor.userId(), actor.displayName(), actor.sourceIp(), AuditLog.correlationId(request)));
            return backupResponse(202, status);
        } catch (HTTP.HttpException | IllegalArgumentException exception) {
            return error(400, "invalid_backup_request", safeMessage(exception));
        } catch (IllegalStateException exception) {
            return error(409, "database_backup_unavailable", safeMessage(exception));
        } catch (IOException exception) {
            return error(500, "database_backup_start_failed", "Jali could not safely record the backup request.");
        }
    }

    private HTTP.Response authorizeBackup(HTTP.Request request) {
        HTTP.Response rejected = authorize(request);
        if (rejected != null) return rejected;
        Core current = core;
        HTTP.Listener listener = current == null ? null : current.panelListener();
        if (listener == null || request.localAddress().getPort() != listener.address().getPort()) {
            return error(403, "management_listener_required", "Manage database backups through the local admin panel.");
        }
        return null;
    }

    private void recordSettingsAudit(HTTP.Request request, Session actor, String action, String setting,
                                     Map<String, Object> details) {
        if (actor == null) return;
        auditLog.record(AuditLog.Severity.INFO, "SECURITY", action, actor.userId(), actor.displayName(),
                null, "SETTING", setting, "SUCCESS", actor.sourceIp(), AuditLog.correlationId(request), details);
    }

    private static HTTP.Response backupResponse(int status, Map<String, Object> backup) {
        return HTTP.Response.json(status, Map.of("success", true, "backup", backup))
                .withHeader("Cache-Control", "no-store");
    }

    private HTTP.Response handleGet(HTTP.Request request) {
        HTTP.Response rejected = authorize(request);
        if (rejected != null) return rejected;

        Configuration configuration = core.configuration();
        Map<String, Object> panel = new LinkedHashMap<>();
        panel.put("port", configuration.getPanelInt("port", 9090));
        panel.put("bindAddress", configuration.getPanelProperty("bindAddress", "127.0.0.1"));
        panel.put("productionBindAddress", configuration.productionBindAddress());
        HTTP.Listener management = core.panelListener();
        panel.put("managementListener", management == null || !management.isRunning()
                ? null : listenerAddress(management.address()));
        panel.put("productionListeners", stageRuntime.productionListenerAddresses().stream()
                .map(SettingsApi::listenerAddress).toList());

        Map<String, Object> security = new LinkedHashMap<>();
        security.put("ipMode", configuration.getSecurityProperty("ipMode", "allowlist"));
        security.put("sessionTtlMinutes", configuration.getSecurityInt("session.ttlMinutes", 180));
        security.put("loginMaxAttempts", configuration.getSecurityInt("rateLimit.login.maxAttempts", 5));
        security.put("loginWindowSeconds", configuration.getSecurityInt("rateLimit.login.windowSeconds", 300));
        security.put("publishedServiceOrigins", PublishedServiceCors.configuredOrigins(configuration));
        security.put("logRetentionDays", configuration.getSecurityInt("log.retentionDays", 30));

        Map<String, Object> effects = new LinkedHashMap<>();
        effects.put("panelPortRequiresRestart", true);
        effects.put("productionBindAddressRequiresRestart", true);
        effects.put("sessionTtlAppliesToNewSessions", true);
        effects.put("loginRateLimitsApplyImmediately", true);
        effects.put("publishedServiceOriginsApplyImmediately", true);
        effects.put("httpsListenerImplemented", false);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("panel", panel);
        response.put("security", security);
        response.put("effects", effects);
        return HTTP.Response.json(200, response).withHeader("Cache-Control", "no-store");
    }

    private static Map<String, Object> listenerAddress(InetSocketAddress address) {
        return Map.of("address", address.getAddress().getHostAddress(), "port", address.getPort());
    }

    @SuppressWarnings("unchecked")
    private HTTP.Response handlePut(HTTP.Request request) {
        HTTP.Response rejected = authorize(request);
        if (rejected != null) return rejected;
        Session actor = authentication.currentSession(request);
        if (actor == null) {
            return error(401, "authentication_required", "Sign in to manage Jali settings.");
        }
        if (!request.hasJsonContentType()) {
            return error(415, "unsupported_media_type", "Send settings as application/json.");
        }

        final Map<String, Object> body;
        try {
            body = request.json(Map.class);
        } catch (HTTP.HttpException exception) {
            return error(400, "invalid_settings_request", "A JSON settings object is required.");
        }
        if (body == null) {
            return error(400, "invalid_settings_request", "A JSON settings object is required.");
        }

        Configuration configuration = core.configuration();
        List<String> changed = new ArrayList<>();
        boolean restartRequired = false;
        Map<String, String> panelUpdates = new LinkedHashMap<>();
        Map<String, String> securityUpdates = new LinkedHashMap<>();
        List<String> updatedOrigins = null;

        try {
            Map<String, Object> panel = body.get("panel") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();
            Map<String, Object> security = body.get("security") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();

            // Validate every submitted value first. This prevents a malformed
            // later field from leaving a partially-applied configuration update.
            if (panel.containsKey("port")) {
                int port = integer(panel.get("port"), "panel.port", 1, 65535);
                boolean inUseByProject = projects.listProjects(actor).stream()
                        .anyMatch(project -> project.stagePort() == port || project.prodPort() == port);
                if (inUseByProject) {
                    throw new IllegalArgumentException("The management panel port cannot match an active project Stage or Production port.");
                }
                panelUpdates.put("port", String.valueOf(port));
                changed.add("panel.port");
                restartRequired = true;
            }
            if (panel.containsKey("productionBindAddress")) {
                String address = string(panel.get("productionBindAddress"), "productionBindAddress", 255);
                validateIpAddress(address);
                panelUpdates.put("production.bindAddress", address);
                changed.add("production.bindAddress");
                restartRequired = true;
            }
            if (security.containsKey("ipMode")) {
                String mode = string(security.get("ipMode"), "ipMode", 16).toLowerCase();
                if (!mode.equals("all") && !mode.equals("allowlist")) {
                    throw new IllegalArgumentException("IP mode must be 'all' or 'allowlist'.");
                }
                securityUpdates.put("ipMode", mode);
                changed.add("security.ipMode");
            }
            if (security.containsKey("sessionTtlMinutes")) {
                int minutes = integer(security.get("sessionTtlMinutes"), "sessionTtlMinutes", 1, 43200);
                securityUpdates.put("session.ttlMinutes", String.valueOf(minutes));
                changed.add("security.session.ttlMinutes");
            }
            if (security.containsKey("loginMaxAttempts")) {
                int attempts = integer(security.get("loginMaxAttempts"), "loginMaxAttempts", 1, 1000);
                securityUpdates.put("rateLimit.login.maxAttempts", String.valueOf(attempts));
                changed.add("security.rateLimit.login.maxAttempts");
            }
            if (security.containsKey("loginWindowSeconds")) {
                int seconds = integer(security.get("loginWindowSeconds"), "loginWindowSeconds", 1, 86400);
                securityUpdates.put("rateLimit.login.windowSeconds", String.valueOf(seconds));
                changed.add("security.rateLimit.login.windowSeconds");
            }
            if (security.containsKey("logRetentionDays")) {
                int days = integer(security.get("logRetentionDays"), "logRetentionDays", 1, 3650);
                securityUpdates.put("log.retentionDays", String.valueOf(days));
                changed.add("security.logRetentionDays");
                restartRequired = true;
            }
            if (security.containsKey("publishedServiceOrigins")) {
                List<String> origins = PublishedServiceCors.normalizeOrigins(security.get("publishedServiceOrigins"));
                String saved = String.join(",", origins);
                if (!saved.equals(configuration.getSecurityProperty(PublishedServiceCors.ORIGINS_PROPERTY, ""))) {
                    securityUpdates.put(PublishedServiceCors.ORIGINS_PROPERTY, saved);
                    changed.add("security.publishedServiceOrigins");
                    updatedOrigins = origins;
                }
            }

            for (Map.Entry<String, String> entry : panelUpdates.entrySet()) {
                configuration.setPanelProperty(entry.getKey(), entry.getValue());
            }
            for (Map.Entry<String, String> entry : securityUpdates.entrySet()) {
                configuration.setSecurityProperty(entry.getKey(), entry.getValue());
            }
        } catch (IllegalArgumentException exception) {
            return error(400, "invalid_settings_value", safeMessage(exception));
        } catch (IOException exception) {
            LOGGER.log(Level.SEVERE, "Could not persist Jali settings.", exception);
            return error(500, "settings_save_failed", "Jali could not safely write the configuration files.");
        }
        if (updatedOrigins != null) {
            recordSettingsAudit(request, actor, "PUBLISHED_SERVICE_ORIGINS_UPDATED", "publishedServiceOrigins",
                    Map.of("originCount", updatedOrigins.size()));
        }
        if (!changed.isEmpty()) {
            recordSettingsAudit(request, actor, "ENGINE_SETTINGS_UPDATED", "engineSettings",
                    Map.of("changed", changed));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("changed", changed);
        result.put("restartRequired", restartRequired);
        result.put("message", changed.isEmpty() ? "No settings were changed." : "Settings were written to Jali's configuration files.");
        return HTTP.Response.json(200, result).withHeader("Cache-Control", "no-store");
    }

    private HTTP.Response authorize(HTTP.Request request) {
        if (!running.get() || core == null) {
            return error(503, "settings_api_unavailable", "The settings service is not available.");
        }
        Session session = authentication.currentSession(request);
        if (session == null) return error(401, "authentication_required", "Sign in to manage Jali settings.");
        if (!session.administrator() || !isLoopback(request)) {
            return error(403, "local_administrator_required", "Only the local main administrator can change Jali settings.");
        }
        return null;
    }

    private static boolean isLoopback(HTTP.Request request) {
        return request.remoteAddress() != null
                && request.remoteAddress().getAddress() != null
                && request.remoteAddress().getAddress().isLoopbackAddress();
    }

    private static int integer(Object value, String name, int min, int max) {
        if (value == null) throw new IllegalArgumentException(name + " is required.");
        final int parsed;
        try {
            if (value instanceof Number number) parsed = number.intValue();
            else parsed = Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a whole number.");
        }
        if (parsed < min || parsed > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max + ".");
        }
        return parsed;
    }

    private static String string(Object value, String name, int maxLength) {
        if (value == null) throw new IllegalArgumentException(name + " is required.");
        String parsed = String.valueOf(value).trim();
        if (parsed.isEmpty() || parsed.length() > maxLength) {
            throw new IllegalArgumentException(name + " must contain 1 to " + maxLength + " characters.");
        }
        return parsed;
    }

    private static void validateIpAddress(String value) {
        // Do not allow hostnames here: resolving a hostname at save time can
        // silently bind the Production listener to a different interface later.
        boolean ipv4Shape = value.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
        boolean ipv6Shape = value.indexOf(':') >= 0
                && value.matches("[0-9A-Fa-f:.%]+")
                && value.contains(":");
        if (!ipv4Shape && !ipv6Shape) {
            throw new IllegalArgumentException("Use a literal IPv4 or IPv6 address for the Production bind address.");
        }
        try {
            InetAddress.getByName(value);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Production bind address is not a valid IP address.");
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "The settings value is invalid." : message;
    }

    private static HTTP.Response error(int status, String code, String message) {
        return HTTP.Response.json(status, Map.of("success", false, "error", code, "message", message))
                .withHeader("Cache-Control", "no-store");
    }
}
