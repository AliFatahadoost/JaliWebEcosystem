package io.jali.authentication;

import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Verifies fresh credentials before selected Workbench writes without replacing route authorization. */
public final class StepUpAuthentication implements Core.Subsystem {
    private static final String VERIFY_ROUTE = "/api/auth/step-up";
    private static final String PROOF_HEADER = "X-Jali-Step-Up";
    private static final Duration PENDING_TTL = Duration.ofMinutes(3);
    private static final Duration APPROVED_TTL = Duration.ofSeconds(75);
    private static final Duration RESULT_TTL = Duration.ofMinutes(5);
    private static final Duration ATTEMPT_WINDOW = Duration.ofMinutes(5);
    private static final int MAX_VERIFICATIONS_PER_ACTOR = 5;
    private static final int MAX_ACTORS_WITH_ATTEMPTS = 256;
    private static final int MAX_CHALLENGES = 256;
    private static final int MAX_CHALLENGES_PER_SESSION = 24;
    private static final Pattern IDENTIFIER = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern USER = Pattern.compile("/api/admin/users/[^/]+");
    private static final Pattern PASSWORD = Pattern.compile("/api/admin/users/[^/]+/password");
    private static final Pattern ROLE = Pattern.compile("/api/admin/access/roles/[^/]+");
    private static final Pattern MEMBERSHIP = Pattern.compile("/api/admin/projects/[^/]+/members/[^/]+");
    private static final Pattern JAVA_TRUST = Pattern.compile("/api/admin/projects/[^/]+/java-trust");
    private static final Pattern PROJECT = Pattern.compile("/api/projects/[^/]+");
    private static final Pattern ROOT_PAGE = Pattern.compile("/api/projects/[^/]+/root-page");
    private static final Pattern PROMOTION = Pattern.compile("/api/projects/[^/]+/deployments/production/(?:promote|promote-all)");

    private final Authentication authentication;
    private final Authorization authorization;
    private final AuditLog audit;
    private final HTTP.Middleware middleware = this::guard;
    private final Object lock = new Object();
    private final Map<String, Challenge> challenges = new HashMap<>();
    private final Map<String, AttemptWindow> verificationLimits = new HashMap<>();

    private HTTP http;
    private int panelPort;

    public StepUpAuthentication(Authentication authentication, Authorization authorization, AuditLog audit) {
        this.authentication = Objects.requireNonNull(authentication);
        this.authorization = Objects.requireNonNull(authorization);
        this.audit = Objects.requireNonNull(audit);
    }

    @Override
    public void start(Core core) {
        panelPort = core.configuration().getPanelInt("port", 9090);
        HTTP shared = core.http();
        shared.post(VERIFY_ROUTE, this::verify);
        try {
            shared.addMiddleware(middleware);
            http = shared;
        } catch (RuntimeException failure) {
            shared.removeRoute("POST", VERIFY_ROUTE);
            throw failure;
        }
    }

    @Override
    public void stop() {
        if (http == null) return;
        http.removeMiddleware(middleware);
        http.removeRoute("POST", VERIFY_ROUTE);
        http = null;
        synchronized (lock) {
            challenges.clear();
            verificationLimits.clear();
        }
    }

    private HTTP.Response guard(HTTP.Request request, HTTP.Handler next) throws Exception {
        if (!isPanel(request)) return next.handle(request);
        Authentication.Session session = authentication.currentSession(request);
        Action action = actionFor(request, session != null && session.administrator());
        if (action == null) return next.handle(request);

        HTTP.Response denied = authorize(session, action);
        if (denied != null) return denied;
        String binding = authentication.sessionBinding(request);
        if (binding == null) return unauthorized();
        Operation operation = Operation.from(request, action);

        List<String> suppliedProofs = request.headers().getOrDefault(PROOF_HEADER, List.of());
        if (suppliedProofs.isEmpty()) return issue(request, binding, operation);
        if (suppliedProofs.size() != 1 || !validId(suppliedProofs.get(0))) return expired();

        Challenge challenge;
        synchronized (lock) {
            Instant now = Instant.now();
            prune(now);
            challenge = challenges.get(suppliedProofs.get(0));
            if (challenge == null || !challenge.binding.equals(binding) || !challenge.operation.equals(operation)) {
                return expired();
            }
            if (challenge.phase == Phase.FINISHED) return challenge.response;
            if (challenge.phase == Phase.RUNNING) {
                return problem(409, "step_up_in_progress", "This request is already being applied.")
                        .withHeader("Retry-After", "1");
            }
            if (challenge.phase != Phase.APPROVED) {
                return problem(428, "step_up_unverified", "Complete the verification before retrying.");
            }
            challenge.phase = Phase.RUNNING;
        }

        // A receipt exists while the handler runs and for a short period afterward. The same
        // approved request can never call the handler twice, including after a lost response.
        HTTP.Response response = null;
        try {
            response = next.handle(request);
            if (response == null) response = HTTP.Response.noContent();
            response = noStore(response);
            return response;
        } finally {
            synchronized (lock) {
                challenge.response = response == null
                        ? problem(500, "step_up_result_unknown", "The operation result is unavailable. Check current state before trying again.")
                        : response;
                challenge.deadline = Instant.now().plus(RESULT_TTL);
                challenge.phase = Phase.FINISHED;
            }
        }
    }

    private HTTP.Response issue(HTTP.Request request, String binding, Operation operation) {
        String id = UUID.randomUUID().toString();
        Instant now = Instant.now();
        synchronized (lock) {
            prune(now);
            long sessionCount = challenges.values().stream().filter(entry -> entry.binding.equals(binding)).count();
            if (challenges.size() >= MAX_CHALLENGES || sessionCount >= MAX_CHALLENGES_PER_SESSION) {
                return problem(429, "step_up_capacity", "Too many recent approvals. Wait a few minutes before trying again.");
            }
            challenges.put(id, new Challenge(binding, operation, now.plus(PENDING_TTL)));
        }
        return noStore(HTTP.Response.json(428, Map.of(
                "error", "step_up_required",
                "message", "Confirm your identity to " + operation.action.description + ".",
                "action", operation.action.code,
                "challengeId", id,
                "mfaRequired", authentication.stepUpMfaRequired(request)
        )));
    }

    private HTTP.Response verify(HTTP.Request request) {
        if (!isPanel(request)) return problem(404, "not_found", "This endpoint is unavailable.");
        Authentication.Session session = authentication.currentSession(request);
        String binding = authentication.sessionBinding(request);
        if (session == null || binding == null) return unauthorized();
        if (!request.hasJsonContentType()) {
            return problem(415, "json_required", "Send a JSON verification request.");
        }
        Verification input;
        try {
            input = request.json(Verification.class);
        } catch (HTTP.HttpException exception) {
            return problem(400, "invalid_step_up", "Supply a valid approval reference and current credentials.");
        }
        if (input == null || !validId(input.challengeId) || input.password == null || input.password.isEmpty()
                || input.password.length() > Authentication.MAX_PASSWORD_CODE_UNITS
                || (input.mfaCode != null && input.mfaCode.length() > 64)) {
            return problem(400, "invalid_step_up", "Supply a valid approval reference and current credentials.");
        }

        Challenge challenge;
        synchronized (lock) {
            Instant now = Instant.now();
            prune(now);
            challenge = challenges.get(input.challengeId);
            if (challenge == null || !challenge.binding.equals(binding)) return expired();
        }
        HTTP.Response denied = authorize(session, challenge.operation.action);
        if (denied != null) return denied;

        String actor = session.administrator() ? "owner" : "developer:" + session.userId();
        synchronized (lock) {
            Instant now = Instant.now();
            prune(now);
            if (challenges.get(input.challengeId) != challenge || !challenge.deadline.isAfter(now)) return expired();
            if (challenge.phase == Phase.APPROVED) return noStore(HTTP.Response.noContent());
            if (challenge.phase != Phase.PENDING) {
                return problem(409, "step_up_in_progress", "This approval is already being processed.");
            }
            if (!reserveAttempt(actor, now)) {
                return problem(429, "step_up_rate_limited", "Too many verification attempts. Wait a few minutes before trying again.");
            }
            challenge.phase = Phase.VERIFYING;
        }

        boolean correct = false;
        boolean approved = false;
        try {
            correct = authentication.verifyStepUp(request, input.password, input.mfaCode);
        } finally {
            synchronized (lock) {
                Instant now = Instant.now();
                if (correct && challenge.deadline.isAfter(now) && challenges.get(input.challengeId) == challenge) {
                    challenge.deadline = now.plus(APPROVED_TTL);
                    challenge.phase = Phase.APPROVED;
                    verificationLimits.remove(actor);
                    approved = true;
                } else {
                    challenge.phase = Phase.PENDING;
                }
            }
        }
        audit.record(approved ? AuditLog.Severity.INFO : AuditLog.Severity.WARNING,
                "SECURITY", approved ? "STEP_UP_APPROVED" : "STEP_UP_FAILED",
                session.userId(), session.username(), challenge.operation.action.project,
                "WORKBENCH_ACTION", challenge.operation.action.code,
                approved ? "SUCCESS" : "DENIED", session.sourceIp(), AuditLog.correlationId(request), Map.of());
        if (approved) return noStore(HTTP.Response.noContent());
        if (correct) return expired();
        return problem(403, "step_up_verification_failed", "The current credentials could not be verified.");
    }

    private boolean reserveAttempt(String actor, Instant now) {
        AttemptWindow window = verificationLimits.get(actor);
        if (window == null) {
            if (verificationLimits.size() >= MAX_ACTORS_WITH_ATTEMPTS) return false;
            verificationLimits.put(actor, new AttemptWindow(now.plus(ATTEMPT_WINDOW), 1));
            return true;
        }
        if (window.attempts >= MAX_VERIFICATIONS_PER_ACTOR) return false;
        verificationLimits.put(actor, new AttemptWindow(window.deadline, window.attempts + 1));
        return true;
    }

    private void prune(Instant now) {
        challenges.values().removeIf(challenge -> challenge.phase != Phase.RUNNING
                && challenge.phase != Phase.VERIFYING && !challenge.deadline.isAfter(now));
        verificationLimits.values().removeIf(window -> !window.deadline.isAfter(now));
    }

    private boolean isPanel(HTTP.Request request) {
        return request.localAddress().getPort() == panelPort
                && request.remoteAddress().getAddress().isLoopbackAddress();
    }

    private HTTP.Response authorize(Authentication.Session session, Action action) {
        if (session == null) return unauthorized();
        if (session.mustChangePassword()) {
            return problem(403, "password_change_required", "Change your temporary password before continuing.");
        }
        if (action.projectPermissions.isEmpty()) {
            return session.administrator() ? null
                    : problem(403, "administrator_required", "This operation requires the local owner.");
        }
        if (action.project == null || action.projectPermissions.stream()
                .noneMatch(permission -> authorization.hasPermission(session, action.project, permission))) {
            return problem(403, "permission_denied", "You do not have permission to make this project change.");
        }
        return null;
    }

    private static Action actionFor(HTTP.Request request, boolean administrator) {
        String path = request.path();
        return switch (request.method()) {
            case "POST" -> {
                if (administrator && path.equals("/api/auth/change-password")) {
                    yield owner("change_owner_password", "change the local owner password");
                }
                if (path.equals("/api/admin/users")) yield owner("create_developer", "add a developer");
                if (PASSWORD.matcher(path).matches()) yield owner("reset_developer_password", "reset a developer password");
                if (path.equals("/api/admin/access/roles")) yield owner("create_role", "create a role");
                if (path.equals("/api/settings/database-backup/run")) yield owner("run_backup", "start a database backup");
                if (path.equals("/api/projects")) yield owner("create_project", "create a project");
                if (path.equals("/api/project-templates/import")) yield owner("import_project_template", "create a project from a template");
                if (PROMOTION.matcher(path).matches()) {
                    yield new Action("promote_production", "promote to Production",
                            request.pathParam("projectCode"), List.of("deploy:production"));
                }
                yield null;
            }
            case "PUT" -> {
                if (USER.matcher(path).matches()) yield owner("update_developer", "update a developer account");
                if (ROLE.matcher(path).matches()) yield owner("update_role", "change a role");
                if (MEMBERSHIP.matcher(path).matches()) yield owner("change_membership", "change project access");
                if (JAVA_TRUST.matcher(path).matches()) yield owner("update_java_trust", "change trust for a Java module");
                if (path.equals("/api/settings")) yield owner("update_settings", "change engine settings");
                if (path.equals("/api/settings/database-backup")) yield owner("update_backup", "change database backup settings");
                if (path.equals("/api/admin/security-audit/retention")) yield owner("update_audit_retention", "change audit retention");
                yield null;
            }
            case "PATCH" -> {
                if (ROOT_PAGE.matcher(path).matches()) {
                    yield new Action("change_project_root", "change the project root Page for Stage and Production",
                            request.pathParam("projectCode"), List.of("config:write", "component:write"));
                }
                yield null;
            }
            case "DELETE" -> {
                if (MEMBERSHIP.matcher(path).matches()) yield owner("remove_membership", "revoke project access");
                if (PROJECT.matcher(path).matches()) yield owner("archive_project", "archive the project");
                yield null;
            }
            default -> null;
        };
    }

    private static Action owner(String code, String description) {
        return new Action(code, description, null, List.of());
    }

    private static boolean validId(String id) {
        return id != null && id.length() == 36 && IDENTIFIER.matcher(id).matches();
    }

    private static HTTP.Response unauthorized() {
        return problem(401, "unauthorized", "Sign in to continue.");
    }

    private static HTTP.Response expired() {
        return problem(410, "step_up_expired", "This approval is unavailable. Check whether the operation already completed before starting again.");
    }

    private static HTTP.Response problem(int status, String code, String message) {
        return noStore(HTTP.Response.json(status, Map.of("error", code, "message", message)));
    }

    private static HTTP.Response noStore(HTTP.Response response) {
        return response.withHeader("Cache-Control", "no-store");
    }

    private enum Phase { PENDING, VERIFYING, APPROVED, RUNNING, FINISHED }

    private record Action(String code, String description, String project, List<String> projectPermissions) { }

    private record Operation(Action action, String method, String path, String query, String contentType, String bodyDigest) {
        static Operation from(HTTP.Request request, Action action) {
            try {
                MessageDigest hash = MessageDigest.getInstance("SHA-256");
                byte[] body = request.body();
                String digest = HexFormat.of().formatHex(hash.digest(body));
                java.util.Arrays.fill(body, (byte) 0);
                return new Operation(action, request.method(), request.path(), request.uri().getRawQuery(),
                        request.header("Content-Type"), digest);
            } catch (NoSuchAlgorithmException failure) {
                throw new IllegalStateException("SHA-256 is required for action approval.", failure);
            }
        }
    }

    private record AttemptWindow(Instant deadline, int attempts) { }

    public record Verification(String challengeId, String password, String mfaCode) { }

    private static final class Challenge {
        final String binding;
        final Operation operation;
        Instant deadline;
        Phase phase = Phase.PENDING;
        HTTP.Response response;

        Challenge(String binding, Operation operation, Instant deadline) {
            this.binding = binding;
            this.operation = operation;
            this.deadline = deadline;
        }
    }
}
