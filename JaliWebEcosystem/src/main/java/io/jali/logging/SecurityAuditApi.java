package io.jali.logging;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.core.Core;
import io.jali.http.HTTP;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Local owner access to redacted security history and its independent retention policy. */
public final class SecurityAuditApi implements Core.Subsystem {
    private static final Logger LOGGER = Logger.getLogger(SecurityAuditApi.class.getName());
    private static final String ROUTE = "/api/admin/security-audit";
    private static final String RETENTION_ROUTE = ROUTE + "/retention";
    private static final String RETENTION_PROPERTY = "audit.security.retentionDays";
    private static final int PAGE_SIZE = 50;
    private static final int MAX_RETENTION_DAYS = 3650;
    private static final int MIN_RETENTION_DAYS = 30;
    private static final int PRUNE_BATCH = 1000;
    private static final Set<String> FILTERS = Set.of("before", "category", "outcome", "q", "days");
    private static final Set<String> CATEGORIES = Set.of("SECURITY", "DEPLOYMENT");
    private static final Set<String> OUTCOMES = Set.of("SUCCESS", "SUCCEEDED", "FAILED", "DENIED", "REJECTED");

    private final AuditLog audit;
    private final Authentication authentication;
    private volatile Core core;
    private ScheduledExecutorService retentionWorker;

    public SecurityAuditApi(AuditLog audit, Authentication authentication) {
        this.audit = Objects.requireNonNull(audit, "AuditLog is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
    }

    @Override
    public synchronized void start(Core ownerCore) {
        if (core != null) return;
        core = Objects.requireNonNull(ownerCore, "Core is required.");
        HTTP http = core.http();
        try {
            http.get(ROUTE, this::list);
            http.put(RETENTION_ROUTE, this::updateRetention);
            retentionWorker = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "jali-security-audit-retention");
                thread.setDaemon(true);
                return thread;
            });
            retentionWorker.scheduleWithFixedDelay(this::applyRetention, 1, 1, TimeUnit.HOURS);
        } catch (RuntimeException exception) {
            stop();
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        if (retentionWorker != null) {
            retentionWorker.shutdownNow();
            retentionWorker = null;
        }
        Core current = core;
        core = null;
        if (current != null) {
            current.http().removeRoute("GET", ROUTE);
            current.http().removeRoute("PUT", RETENTION_ROUTE);
        }
    }

    private HTTP.Response list(HTTP.Request request) {
        HTTP.Response denied = authorize(request);
        if (denied != null) return denied;

        try {
            validateFilters(request);
            int days = parseDays(request.queryParam("days"));
            Long cursor = cursor(request.queryParam("before"));
            String category = choice(request.queryParam("category"), CATEGORIES);
            String outcome = choice(request.queryParam("outcome"), OUTCOMES);
            String search = search(request.queryParam("q"));
            List<AuditLog.SecurityEvent> events = audit.securityPage(
                    Instant.now().minus(days, ChronoUnit.DAYS), cursor, category, outcome, search, PAGE_SIZE + 1);
            boolean more = events.size() > PAGE_SIZE;
            List<AuditLog.SecurityEvent> page = more ? events.subList(0, PAGE_SIZE) : events;
            return response(200, Map.of(
                    "success", true,
                    "events", page,
                    "nextCursor", more ? page.get(page.size() - 1).id() : "",
                    "retentionDays", retentionDays(),
                    "droppedEvents", audit.getStatistics().droppedEvents()
            ));
        } catch (IllegalArgumentException exception) {
            return error(400, "invalid_security_audit_filter", "Choose a valid date range, filter, and page.");
        } catch (RuntimeException exception) {
            return error(503, "security_audit_unavailable", "Security audit history could not be read.");
        }
    }

    private synchronized HTTP.Response updateRetention(HTTP.Request request) {
        HTTP.Response denied = authorize(request);
        if (denied != null) return denied;
        if (!request.hasJsonContentType()) {
            return error(415, "unsupported_media_type", "Send retention settings as application/json.");
        }

        try {
            Map<?, ?> body = request.json(Map.class);
            if (body == null || body.size() != 1 || !(body.get("retentionDays") instanceof Integer days)
                    || (days != 0 && (days < MIN_RETENTION_DAYS || days > MAX_RETENTION_DAYS))) {
                return error(400, "invalid_security_audit_retention",
                        "Use 0 for disabled or a retention period between 30 and 3650 days.");
            }
            int previous = retentionDays();
            if (previous != days) {
                Session actor = authentication.currentSession(request);
                if (actor == null || !actor.administrator()) {
                    return error(401, "authentication_required", "Sign in to continue.");
                }
                core.configuration().setSecurityProperty(RETENTION_PROPERTY, Integer.toString(days));
                audit.record(AuditLog.Severity.INFO, "SECURITY", "SECURITY_AUDIT_RETENTION_UPDATED",
                        actor.userId(), actor.displayName(), null, "SETTING", RETENTION_PROPERTY,
                        "SUCCESS", null, AuditLog.correlationId(request), Map.of("previousDays", previous, "days", days));
            }
            return response(200, Map.of("success", true, "retentionDays", days));
        } catch (HTTP.HttpException exception) {
            return error(400, "invalid_security_audit_retention", "Send a valid retention settings object.");
        } catch (IOException | RuntimeException exception) {
            return error(503, "security_audit_retention_unavailable", "Security audit retention could not be saved.");
        }
    }

    private synchronized void applyRetention() {
        if (core == null) return;
        try {
            int days = retentionDays();
            if (days == 0) return;
            int deleted = audit.pruneSecurityEvents(Instant.now().minus(days, ChronoUnit.DAYS), PRUNE_BATCH);
            if (deleted > 0) {
                audit.record(AuditLog.Severity.INFO, "SECURITY", "SECURITY_AUDIT_RETENTION_APPLIED",
                        null, "SYSTEM", null, "SETTING", RETENTION_PROPERTY, "SUCCESS", null,
                        AuditLog.correlationId(null), Map.of("retentionDays", days, "eventsRemoved", deleted));
            }
        } catch (RuntimeException ignored) {
            LOGGER.warning("Jali security audit retention could not run.");
        }
    }

    private int retentionDays() {
        int configured = core.configuration().getSecurityInt(RETENTION_PROPERTY, 0);
        return configured >= MIN_RETENTION_DAYS && configured <= MAX_RETENTION_DAYS ? configured : 0;
    }

    private HTTP.Response authorize(HTTP.Request request) {
        Core current = core;
        if (current == null || !audit.isRunning()) {
            return error(503, "security_audit_unavailable", "Security audit is unavailable.");
        }
        HTTP.Listener listener = current.panelListener();
        if (listener == null || request.localAddress() == null
                || request.localAddress().getPort() != listener.address().getPort()
                || request.remoteAddress() == null || request.remoteAddress().getAddress() == null
                || !request.remoteAddress().getAddress().isLoopbackAddress()) {
            return error(403, "management_listener_required", "This action requires the local Workbench listener.");
        }
        Session session = authentication.currentSession(request);
        if (session == null) return error(401, "authentication_required", "Sign in to continue.");
        if (!session.administrator() || session.mustChangePassword()) {
            return error(403, "local_owner_required", "Only the local owner may view security audit history.");
        }
        return null;
    }

    private static void validateFilters(HTTP.Request request) {
        request.queryParameters().forEach((name, values) -> {
            if (!FILTERS.contains(name) || values.size() != 1) throw new IllegalArgumentException();
        });
    }

    private static int parseDays(String value) {
        if (value == null || value.isBlank()) return 30;
        int days = Integer.parseInt(value);
        if (days < 1 || days > MAX_RETENTION_DAYS) throw new IllegalArgumentException();
        return days;
    }

    private static Long cursor(String value) {
        if (value == null || value.isBlank()) return null;
        long id = Long.parseLong(value);
        if (id < 1) throw new IllegalArgumentException();
        return id;
    }

    private static String choice(String value, Set<String> allowed) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) throw new IllegalArgumentException();
        return normalized;
    }

    private static String search(String value) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.strip();
        if (normalized.length() > 80 || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException();
        }
        return normalized;
    }

    private static HTTP.Response error(int status, String code, String message) {
        return response(status, Map.of("success", false, "error", code, "message", message));
    }

    private static HTTP.Response response(int status, Map<String, Object> body) {
        return HTTP.Response.json(status, body).withHeader("Cache-Control", "no-store")
                .withHeader("X-Content-Type-Options", "nosniff");
    }
}
