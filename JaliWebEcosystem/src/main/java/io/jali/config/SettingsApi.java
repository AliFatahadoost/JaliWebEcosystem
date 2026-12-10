package io.jali.config;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.projects.Projects;

import java.io.IOException;
import java.net.InetAddress;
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

    private final Authentication authentication;
    private final Projects projects;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile HTTP http;
    private volatile Core core;

    public SettingsApi(Authentication authentication, Projects projects) {
        this.authentication = Objects.requireNonNull(authentication,
                "Authentication is required.");
        this.projects = Objects.requireNonNull(projects,
                "Projects is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) return;
        HTTP shared = core.http();
        try {
            shared.get(ROUTE, this::handleGet);
            shared.put(ROUTE, this::handlePut);
            this.core = core;
            this.http = shared;
            LOGGER.info("Local administrator settings API initialized.");
        } catch (RuntimeException exception) {
            shared.removeRoute("GET", ROUTE);
            shared.removeRoute("PUT", ROUTE);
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
        if (shared != null) {
            shared.removeRoute("GET", ROUTE);
            shared.removeRoute("PUT", ROUTE);
        }
    }

    private HTTP.Response handleGet(HTTP.Request request) {
        HTTP.Response rejected = authorize(request);
        if (rejected != null) return rejected;

        Configuration configuration = core.configuration();
        Map<String, Object> panel = new LinkedHashMap<>();
        panel.put("port", configuration.getPanelInt("port", 9090));
        panel.put("bindAddress", configuration.getPanelProperty("bindAddress", "127.0.0.1"));
        panel.put("productionBindAddress", configuration.getPanelProperty("production.bindAddress", "0.0.0.0"));

        Map<String, Object> security = new LinkedHashMap<>();
        security.put("ipMode", configuration.getSecurityProperty("ipMode", "allowlist"));
        security.put("sessionTtlMinutes", configuration.getSecurityInt("session.ttlMinutes", 180));
        security.put("loginMaxAttempts", configuration.getSecurityInt("rateLimit.login.maxAttempts", 5));
        security.put("loginWindowSeconds", configuration.getSecurityInt("rateLimit.login.windowSeconds", 300));
        security.put("logRetentionDays", configuration.getSecurityInt("log.retentionDays", 30));

        Map<String, Object> effects = new LinkedHashMap<>();
        effects.put("panelPortRequiresRestart", true);
        effects.put("productionBindAddressRequiresRestart", true);
        effects.put("sessionTtlAppliesToNewSessions", true);
        effects.put("loginRateLimitsApplyImmediately", true);
        effects.put("httpsListenerImplemented", false);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("panel", panel);
        response.put("security", security);
        response.put("effects", effects);
        return HTTP.Response.json(200, response).withHeader("Cache-Control", "no-store");
    }

    @SuppressWarnings("unchecked")
    private HTTP.Response handlePut(HTTP.Request request) {
        HTTP.Response rejected = authorize(request);
        if (rejected != null) return rejected;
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

        try {
            Map<String, Object> panel = body.get("panel") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();
            Map<String, Object> security = body.get("security") instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : Map.of();

            // Validate every submitted value first. This prevents a malformed
            // later field from leaving a partially-applied configuration update.
            if (panel.containsKey("port")) {
                int port = integer(panel.get("port"), "panel.port", 1, 65535);
                Session administrator = authentication.currentSession(request);
                boolean inUseByProject = projects.listProjects(administrator).stream()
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
