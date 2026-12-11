package io.jali.authentication;

import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;

import java.io.IOException;

import java.net.InetAddress;

import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import java.sql.Timestamp;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.time.Duration;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.Deque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import java.util.concurrent.ConcurrentHashMap;

import java.util.logging.Level;
import java.util.logging.Logger;

import java.security.spec.InvalidKeySpecException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;


/**
 * ============================================================
 * JALI AUTHENTICATION
 * ============================================================
 *
 * Central identity and session management subsystem.
 *
 * RESPONSIBILITIES:
 *
 * 1. Authenticate the main administrator.
 * 2. Authenticate developer accounts.
 * 3. Verify PBKDF2 password hashes.
 * 4. Generate opaque random session tokens.
 * 5. Store SHA-256 token hashes in SQL Server.
 * 6. Manage administrator sessions in memory.
 * 7. Validate existing sessions.
 * 8. Bind sessions to their original IP address.
 * 9. Handle session expiration.
 * 10. Revoke sessions.
 * 11. Enforce login rate limits.
 * 12. Enforce IP access policies.
 * 13. Provide authentication middleware.
 * 14. Register authentication HTTP endpoints.
 *
 *
 * ACCOUNT TYPES:
 *
 * ADMINISTRATOR:
 *
 * Credentials:
 * config/panel.properties
 *
 * Session:
 * In-memory.
 *
 * Access:
 * Localhost only.
 *
 *
 * DEVELOPER:
 *
 * Credentials:
 * Auth.Users
 *
 * Session:
 * Auth.UserTokens
 *
 * Access:
 * Controlled by Auth.IpRules and security.properties.
 *
 *
 * TOKEN FORMAT:
 *
 * 32 cryptographically random bytes.
 * Base64 URL encoded.
 *
 * Database:
 * SHA-256(token)
 *
 * The original token is never stored in SQL Server.
 *
 *
 * SECURITY:
 *
 * PBKDF2-HMAC-SHA256 password hashing.
 * Constant-time password hash comparison.
 * IP-bound sessions.
 * HttpOnly cookies.
 * SameSite=Strict.
 * Rate-limited login.
 *
 *
 * IMPORTANT:
 *
 * Authentication establishes identity.
 *
 * Project membership, roles and permissions are handled
 * by the Authorization subsystem.
 *
 * This class does not grant project permissions.
 *
 * ============================================================
 */
public final class Authentication implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(Authentication.class.getName());


    private static final SecureRandom SECURE_RANDOM =
            new SecureRandom();


    private static final int TOKEN_BYTES = 32;

    public static final int MIN_NEW_PASSWORD_CODE_POINTS = 15;
    public static final int MAX_PASSWORD_CODE_UNITS = 1024;

    private static final int PASSWORD_ITERATIONS = 310000;

    private static final int PASSWORD_KEY_BITS = 256;

    private static final int PASSWORD_SALT_BYTES = 16;


    private static final String PASSWORD_ALGORITHM =
            "PBKDF2WithHmacSHA256";


    private static final String PASSWORD_HASH_PREFIX =
            "pbkdf2-sha256";


    public static final String SESSION_COOKIE_NAME =
            "jali_session";


    private static final String SESSION_ATTRIBUTE =
            "jali.authentication.session";


    private static final long LAST_SEEN_UPDATE_INTERVAL =
            60000;


    // ========================================================
    // ROUTES
    // ========================================================

    private static final String LOGIN_ROUTE =
            "/api/auth/login";

    private static final String LOGOUT_ROUTE =
            "/api/auth/logout";

    private static final String SESSION_ROUTE =
            "/api/auth/me";
    private static final String CONNECTION_ROUTE = "/api/auth/connection";
    private static final String ACCOUNT_SECURITY_ROUTE = "/api/auth/account-security";
    private static final String ENROLL_MFA_ROUTE = "/api/auth/mfa/enrollment";
    private static final String CONFIRM_MFA_ROUTE = "/api/auth/mfa/confirm";
    private static final String DISABLE_MFA_ROUTE = "/api/auth/mfa/disable";
    private static final String RECOVERY_CODES_ROUTE = "/api/auth/mfa/recovery-codes";
    private static final String SESSIONS_ROUTE = "/api/auth/sessions";
    private static final String REVOKE_SESSION_ROUTE = "/api/auth/sessions/revoke";
    private static final List<String> AUTH_MUTATION_ROUTES = List.of(ENROLL_MFA_ROUTE, CONFIRM_MFA_ROUTE,
            DISABLE_MFA_ROUTE, RECOVERY_CODES_ROUTE, REVOKE_SESSION_ROUTE);


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile boolean running = false;


    // ========================================================
    // SHARED INFRASTRUCTURE
    // ========================================================

    private final Database database;


    private Core core;

    private HTTP http;

    private int panelPort;

    // ========================================================
    // ADMINISTRATOR SESSIONS
    // ========================================================

    /**
     * Administrator sessions exist only in this JVM.
     *
     * The key is the SHA-256 hash of the raw session token.
     *
     * Administrator sessions cannot be restored after
     * an application restart.
     */
    private final Map<String, OwnerSession> administratorSessions =
            new ConcurrentHashMap<>();
    private volatile AuditLog auditLog;
    private OwnerMfa ownerMfa;
    private Enrollment pendingEnrollment;


    // ========================================================
    // LAST SEEN TRACKING
    // ========================================================

    /**
     * Prevents an UPDATE statement on every HTTP request.
     *
     * LastSeenAt is refreshed at most once per minute
     * for each developer session.
     */
    private final Map<String, Long> lastSeenUpdates =
            new ConcurrentHashMap<>();


    // ========================================================
    // RATE LIMITER
    // ========================================================

    private final AttemptLimiter attemptLimiter =
            new AttemptLimiter();
    private final LoginAttemptLimiter loginAttemptLimiter = new LoginAttemptLimiter();


    // ========================================================
    // HTTP MIDDLEWARE
    // ========================================================

    /**
     * Stable middleware reference so it can be removed
     * during subsystem shutdown.
     */
    private final HTTP.Middleware sessionMiddleware =
            this::attachSession;


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates the Authentication subsystem.
     *
     * Database must be registered and started before
     * Authentication.
     *
     * @param database shared Jali database subsystem
     */
    public Authentication(
            Database database
    ) {

        if (database == null) {

            throw new IllegalArgumentException(
                    "Database subsystem is required."
            );
        }

        this.database = database;
    }


    // ========================================================
    // SUBSYSTEM STARTUP
    // ========================================================

    /**
     * Initializes authentication.
     *
     * Registers:
     *
     * POST /api/auth/login
     * POST /api/auth/logout
     * GET  /api/auth/me
     * GET  /api/auth/connection
     *
     * Also registers the optional session-resolution
     * middleware.
     *
     * The system database does not have to be configured
     * yet because local administrator authentication
     * works independently.
     */
    @Override
    public synchronized void start(
            Core core
    ) {

        if (running) {

            throw new IllegalStateException(
                    "Authentication is already running."
            );
        }

        if (core == null) {

            throw new IllegalArgumentException(
                    "Core cannot be null."
            );
        }

        if (!database.isRunning()) {

            throw new IllegalStateException(
                    "Database must be started before Authentication."
            );
        }


        this.core = core;

        this.http = core.http();
        this.panelPort = core.configuration().getPanelInt("port", 9090);
        this.ownerMfa = new OwnerMfa(core.configuration());


        try {

            // ----------------------------------------
            // SESSION MIDDLEWARE
            // ----------------------------------------

            http.addMiddleware(sessionMiddleware);


            // ----------------------------------------
            // LOGIN
            // ----------------------------------------

            http.post(
                    LOGIN_ROUTE,
                    this::handleLogin
            );


            // ----------------------------------------
            // LOGOUT
            // ----------------------------------------

            http.post(
                    LOGOUT_ROUTE,
                    this::handleLogout
            );


            // ----------------------------------------
            // SESSION INFORMATION
            // ----------------------------------------

            http.get(
                    SESSION_ROUTE,
                    this::handleSessionInformation
            );
            http.get(CONNECTION_ROUTE, this::handleConnectionCheck);
            http.get(ACCOUNT_SECURITY_ROUTE, this::handleAccountSecurity);
            http.post(ENROLL_MFA_ROUTE, this::handleMfaEnrollment);
            http.post(CONFIRM_MFA_ROUTE, this::handleMfaConfirmation);
            http.post(DISABLE_MFA_ROUTE, this::handleDisableMfa);
            http.post(RECOVERY_CODES_ROUTE, this::handleRegenerateRecovery);
            http.get(SESSIONS_ROUTE, this::handleSessions);
            http.post(REVOKE_SESSION_ROUTE, this::handleRevokeSession);


            running = true;


            LOGGER.info(
                    "Authentication subsystem initialized."
            );


        } catch (RuntimeException exception) {

            http.removeMiddleware(sessionMiddleware);

            http.removeRoute("POST", LOGIN_ROUTE);

            http.removeRoute("POST", LOGOUT_ROUTE);

            http.removeRoute("GET", SESSION_ROUTE);
            http.removeRoute("GET", CONNECTION_ROUTE);
            removeAccountRoutes();

            this.http = null;

            this.core = null;

            throw exception;
        }
    }

    private void removeAccountRoutes() {
        http.removeRoute("GET", ACCOUNT_SECURITY_ROUTE);
        http.removeRoute("GET", SESSIONS_ROUTE);
        for (String path : AUTH_MUTATION_ROUTES) http.removeRoute("POST", path);
    }

    public void setAuditLog(AuditLog auditLog) {
        this.auditLog = auditLog;
    }


    // ========================================================
    // LOGIN ENDPOINT
    // ========================================================

    /**
     * Handles POST /api/auth/login.
     *
     * Expected JSON:
     *
     * {
     *     "username": "ali",
     *     "password": "password"
     * }
     *
     * The response contains user information.
     *
     * The session token is delivered exclusively through
     * an HttpOnly cookie.
     */
    private HTTP.Response handleLogin(
            HTTP.Request request
    ) throws Exception {

        if (!request.hasJsonContentType()) {
            return HTTP.Response.json(415, Map.of(
                    "error", "unsupported_media_type",
                    "message", "Send login credentials as application/json."
            ));
        }

        LoginRequest input;


        try {

            input = request.json(LoginRequest.class);

        } catch (HTTP.HttpException exception) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_request",
                            "message",
                            "A valid JSON login request is required."
                    )
            );
        }


        // --------------------------------------------
        // INPUT VALIDATION
        // --------------------------------------------

        if (input == null || input.username() == null
                || input.password() == null) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_request",
                            "message",
                            "Username and password are required."
                    )
            );
        }


        String username =
                input.username().trim();


        String password =
                input.password();


        if (username.isBlank()
                || username.length() > 64
                || password.isEmpty()
                || password.length() > MAX_PASSWORD_CODE_UNITS) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_request",
                            "message",
                            "Invalid username or password format."
                    )
            );
        }


        // --------------------------------------------
        // SOURCE IP
        // --------------------------------------------

        String sourceIp =
                getSourceIp(request);


        if (sourceIp == null) {

            return HTTP.Response.json(
                    403,
                    Map.of(
                            "error",
                            "access_denied"
                    )
            );
        }


        // --------------------------------------------
        // IP GUARD
        // --------------------------------------------

        // This happens before password verification.

        if (!isIpAllowed(sourceIp)) {

            LOGGER.warning(
                    "Authentication rejected by IP policy."
            );

            return HTTP.Response.json(
                    403,
                    Map.of(
                            "error",
                            "ip_not_allowed",
                            "message",
                            "This IP address is not allowed."
                    )
            );
        }


        // --------------------------------------------
        // LOGIN RATE LIMIT
        // --------------------------------------------

        String attemptKey =
                sourceIp + "|" + username.toLowerCase(java.util.Locale.ROOT);


        int maxAttempts =
                core.configuration().getSecurityInt(
                        "rateLimit.login.maxAttempts",
                        5
                );


        int windowSeconds =
                core.configuration().getSecurityInt(
                        "rateLimit.login.windowSeconds",
                        300
                );


        LoginAttemptLimiter.Admission admission = loginAttemptLimiter.begin(sourceIp, attemptKey,
                maxAttempts, windowSeconds, System.nanoTime());
        if (admission.retryAfterSeconds() > 0) {
            int retryAfter = admission.retryAfterSeconds();
            String message = admission.peerCooldown()
                    ? "Too many sign-in failures from this IP address. Wait " + retryAfter + " seconds and try again."
                    : "Too many sign-in attempts. Wait " + retryAfter + " seconds and try again.";
            return noStore(HTTP.Response.json(429, Map.of("error", "too_many_attempts", "message", message,
                    "retryAfterSeconds", retryAfter))).withHeader("Retry-After", Integer.toString(retryAfter));
        }

        int status = 500;
        try {
            String administratorUsername = core.configuration().getPanelProperty("admin.username", "");
            boolean owner = !administratorUsername.isBlank() && username.equals(administratorUsername);
            HTTP.Response response = owner
                    ? authenticateAdministrator(request, username, password, input.mfaCode(), sourceIp)
                    : authenticateDeveloper(request, username, password, sourceIp);

            status = response.status();
            if (status == 200) {
                invalidatePreviousBrowserSession(request);
            } else if (status == 401) {
                recordSecurity(request, null, owner ? administratorUsername : null, "SIGN_IN_FAILED", "DENIED",
                        owner ? "owner" : "developer");
            }
            return response;
        } finally {
            loginAttemptLimiter.finish(admission, status, windowSeconds, System.nanoTime());
        }
    }


    // ========================================================
    // ADMINISTRATOR AUTHENTICATION
    // ========================================================

    /**
     * Authenticates the main administrator.
     *
     * Administrator credentials are stored in panel.properties.
     *
     * The administrator must always connect locally.
     *
     * Even if admin.localOnly is manually changed,
     * this implementation does not permit remote access.
     */
    private synchronized HTTP.Response authenticateAdministrator(
            HTTP.Request request,
            String username,
            String password,
            String mfaCode,
            String sourceIp
    ) {

        // --------------------------------------------
        // LOCALHOST ENFORCEMENT
        // --------------------------------------------

        if (!isLocalRequest(request)) {

            return unauthorized();
        }


        if (!isAllowedAdministratorHost(request)) {

            return unauthorized();
        }


        // --------------------------------------------
        // CONFIGURATION
        // --------------------------------------------

        String configuredUsername =
                core.configuration().getPanelProperty(
                        "admin.username",
                        ""
                );


        String configuredHash =
                core.configuration().getPanelProperty(
                        "admin.passHash",
                        ""
                );


        boolean localOnly =
                core.configuration().getPanelBoolean(
                        "admin.localOnly",
                        true
                );


        if (!localOnly
                || configuredUsername.isBlank()
                || configuredHash.isBlank()) {

            return unauthorized();
        }


        // --------------------------------------------
        // PASSWORD VERIFICATION
        // --------------------------------------------

        boolean valid =
                username.equals(configuredUsername)
                && verifyPassword(
                        password,
                        configuredHash
                );


        if (!valid) {

            return unauthorized();
        }

        try {
            OwnerMfa.State mfa = ownerMfa.read();
            if (mfa != null) {
                if (mfaCode == null || mfaCode.isBlank()) {
                    return authError(428, "mfa_required", "Enter the authenticator code or an unused recovery code.");
                }
                OwnerMfa.Factor verified = OwnerMfa.verify(mfa, normalizeCode(mfaCode), true, Instant.now());
                if (verified == null) {
                    recordSecurity(request, null, configuredUsername, "OWNER_MFA_LOGIN", "DENIED", "owner");
                    return unauthorized();
                }
                ownerMfa.write(verified.state());
                recordSecurity(request, null, configuredUsername,
                        verified.recoveryUsed() ? "OWNER_RECOVERY_CODE_USED" : "OWNER_MFA_LOGIN", "SUCCESS", "owner");
            }
        } catch (IOException exception) {
            LOGGER.warning("Owner authentication could not read or save MFA state.");
            return authError(503, "authentication_unavailable", "Owner authentication is temporarily unavailable.");
        }

        return createOwnerSession(request, configuredUsername, sourceIp);
    }

    private HTTP.Response createOwnerSession(HTTP.Request request, String configuredUsername, String sourceIp) {

        // --------------------------------------------
        // CREATE ADMIN SESSION
        // --------------------------------------------

        String token =
                generateToken();


        String tokenHash =
                hashToken(token);


        int ttlMinutes = absoluteMinutes();


        Instant issuedAt = Instant.now();
        Instant expiresAt =
                issuedAt.plus(
                        ttlMinutes,
                        ChronoUnit.MINUTES
                );


        Session session =
                new Session(
                        null,
                        configuredUsername,
                        "Administrator",
                        true,
                        false,
                        sourceIp,
                        expiresAt
                );


        administratorSessions.entrySet().removeIf(entry -> ownerExpired(entry.getValue(), issuedAt));
        administratorSessions.put(tokenHash, new OwnerSession(UUID.randomUUID(), session, issuedAt, issuedAt));


        // --------------------------------------------
        // RESPONSE
        // --------------------------------------------

        LOGGER.info(
                "Local administrator authentication succeeded."
        );


        return successfulLogin(
                request,
                token,
                session,
                ttlMinutes
        );
    }

    /** Changes the local administrator password and invalidates every administrator session. */
    public synchronized boolean changeAdministratorPassword(
            HTTP.Request request, String currentPassword, char[] newPassword
    ) throws IOException {
        Session session = currentSession(request);
        if (core == null || session == null || !session.administrator()
                || !session.expiresAt().isAfter(Instant.now())) {
            return false;
        }
        String token = readSessionCookie(request);
        OwnerSession current = token == null ? null : administratorSessions.get(hashToken(token));
        if (current == null || current.session() != session || ownerExpired(current, Instant.now())) {
            return false;
        }

        var configuration = core.configuration();
        String username = configuration.getPanelProperty("admin.username", "");
        String storedHash = configuration.getPanelProperty("admin.passHash", "");
        if (!session.username().equals(username) || !verifyPassword(currentPassword, storedHash)) {
            return false;
        }

        configuration.setPanelProperty("admin.passHash", hashPassword(newPassword));
        administratorSessions.clear();
        clearPendingEnrollment();
        return true;
    }

    private synchronized HTTP.Response handleAccountSecurity(HTTP.Request request) {
        if (ownerSession(request) == null) return unauthorized();
        try {
            OwnerMfa.State state = ownerMfa.read();
            return noStore(HTTP.Response.json(Map.of(
                    "mfaEnabled", state != null,
                    "recoveryCodesRemaining", state == null ? 0 : state.recoveryHashes().size(),
                    "ownerIdleMinutes", idleMinutes(),
                    "ownerAbsoluteMinutes", absoluteMinutes())));
        } catch (IOException exception) {
            return mfaUnavailable();
        }
    }

    private synchronized HTTP.Response handleMfaEnrollment(HTTP.Request request) throws HTTP.HttpException {
        OwnerSession current = ownerSession(request);
        if (current == null) return unauthorized();
        if (!request.hasJsonContentType()) return jsonRequired();
        OwnerCredentials input = request.json(OwnerCredentials.class);
        try {
            if (ownerMfa.read() != null) return authError(409, "mfa_already_enabled", "Owner MFA is already enabled.");
            HTTP.Response rejected = verifyOwnerMfaChange(request, current, input);
            if (rejected != null) return rejected;
            byte[] seed = OwnerMfa.generateSeed();
            Instant expiresAt = Instant.now().plus(Duration.ofMinutes(5));
            clearPendingEnrollment();
            pendingEnrollment = new Enrollment(current.id(), seed, expiresAt);
            String secret = OwnerMfa.provisioningSecret(seed);
            return noStore(HTTP.Response.json(Map.of(
                    "success", true, "secret", secret, "otpauthUri", OwnerMfa.provisioningUri(current.session().username(), secret),
                    "expiresAt", expiresAt.toString())));
        } catch (IOException exception) {
            return mfaUnavailable();
        }
    }

    private synchronized HTTP.Response handleMfaConfirmation(HTTP.Request request) throws HTTP.HttpException {
        OwnerSession current = ownerSession(request);
        if (current == null) return unauthorized();
        if (!request.hasJsonContentType()) return jsonRequired();
        Enrollment enrollment = pendingEnrollment;
        Instant now = Instant.now();
        if (enrollment == null || !enrollment.sessionId().equals(current.id()) || !now.isBefore(enrollment.expiresAt())) {
            return authError(409, "mfa_enrollment_expired", "Start a new authenticator enrollment.");
        }
        String attemptKey = ownerOperationKey(current);
        HTTP.Response limited = rejectLimitedOwnerOperation(attemptKey);
        if (limited != null) return limited;
        Confirmation input = request.json(Confirmation.class);
        long counter = OwnerMfa.verifyTotp(enrollment.seed(), input == null ? null : normalizeCode(input.code()), now, -1);
        if (counter < 0) {
            attemptLimiter.recordFailure(attemptKey);
            recordSecurity(request, null, current.session().username(), "OWNER_MFA_ENROLLED", "DENIED", "owner");
            return authError(400, "invalid_mfa_code", "The authenticator code was not accepted.");
        }
        try {
            if (ownerMfa.read() != null) return authError(409, "mfa_already_enabled", "Owner MFA is already enabled.");
            OwnerMfa.Recovery recovery = OwnerMfa.issueRecoveryCodes();
            ownerMfa.write(new OwnerMfa.State(enrollment.seed().clone(), counter, recovery.hashes()));
            clearPendingEnrollment();
            attemptLimiter.clear(attemptKey);
            recordSecurity(request, null, current.session().username(), "OWNER_MFA_ENROLLED", "SUCCESS", "owner");
            return rotateOwnerSession(request, current, Map.of("success", true, "recoveryCodes", recovery.codes()));
        } catch (IOException exception) {
            return mfaUnavailable();
        }
    }

    private HTTP.Response handleDisableMfa(HTTP.Request request) throws HTTP.HttpException {
        return handleMfaConfigurationChange(request, true);
    }

    private HTTP.Response handleRegenerateRecovery(HTTP.Request request) throws HTTP.HttpException {
        return handleMfaConfigurationChange(request, false);
    }

    private synchronized HTTP.Response handleMfaConfigurationChange(HTTP.Request request, boolean disable) throws HTTP.HttpException {
        OwnerSession current = ownerSession(request);
        if (current == null) return unauthorized();
        if (!request.hasJsonContentType()) return jsonRequired();
        OwnerCredentials input = request.json(OwnerCredentials.class);
        try {
            OwnerMfa.State state = ownerMfa.read();
            if (state == null) return authError(409, "mfa_not_enabled", "Owner MFA is not enabled.");
            String attemptKey = ownerOperationKey(current);
            HTTP.Response limited = rejectLimitedOwnerOperation(attemptKey);
            if (limited != null) return limited;
            String event = disable ? "OWNER_MFA_DISABLED" : "OWNER_RECOVERY_CODES_REGENERATED";
            OwnerMfa.Factor factor = input == null || !verifyOwnerPassword(input.password()) ? null
                    : OwnerMfa.verify(state, normalizeCode(input.mfaCode()), true, Instant.now());
            if (factor == null) {
                attemptLimiter.recordFailure(attemptKey);
                recordSecurity(request, null, current.session().username(), event, "DENIED", "owner");
                return authError(403, "invalid_verification", "Owner verification was not accepted.");
            }
            Map<String, Object> response = Map.of("success", true);
            if (disable) {
                ownerMfa.write(null);
            } else {
                OwnerMfa.State verified = factor.state();
                OwnerMfa.Recovery recovery = OwnerMfa.issueRecoveryCodes();
                ownerMfa.write(new OwnerMfa.State(verified.seed(), verified.counter(), recovery.hashes()));
                response = Map.of("success", true, "recoveryCodes", recovery.codes());
            }
            clearPendingEnrollment();
            attemptLimiter.clear(attemptKey);
            String username = current.session().username();
            if (factor.recoveryUsed()) recordSecurity(request, null, username, "OWNER_RECOVERY_CODE_USED", "SUCCESS", "owner");
            recordSecurity(request, null, username, event, "SUCCESS", "owner");
            return rotateOwnerSession(request, current, response);
        } catch (IOException exception) {
            return mfaUnavailable();
        }
    }

    private String ownerOperationKey(OwnerSession current) {
        return "owner-mfa|" + current.session().sourceIp();
    }

    private HTTP.Response rejectLimitedOwnerOperation(String key) {
        long retryAfter = attemptLimiter.retryAfterSeconds(key, 5, 300);
        return retryAfter == 0 ? null : authError(429, "too_many_attempts", "Wait before retrying owner verification.")
                .withHeader("Retry-After", String.valueOf(retryAfter));
    }

    private HTTP.Response verifyOwnerMfaChange(HTTP.Request request, OwnerSession current, OwnerCredentials input) {
        String key = ownerOperationKey(current);
        HTTP.Response limited = rejectLimitedOwnerOperation(key);
        if (limited != null) return limited;
        if (input != null && verifyOwnerPassword(input.password())) {
            attemptLimiter.clear(key);
            return null;
        }
        attemptLimiter.recordFailure(key);
        recordSecurity(request, null, current.session().username(), "OWNER_MFA_ENROLLMENT_STARTED", "DENIED", "owner");
        return authError(403, "invalid_verification", "Owner verification was not accepted.");
    }

    private boolean verifyOwnerPassword(String password) {
        return password != null && !password.isEmpty() && password.length() <= MAX_PASSWORD_CODE_UNITS
                && verifyPassword(password, core.configuration().getPanelProperty("admin.passHash", ""));
    }

    private void clearPendingEnrollment() {
        if (pendingEnrollment != null) Arrays.fill(pendingEnrollment.seed(), (byte) 0);
        pendingEnrollment = null;
    }

    private HTTP.Response rotateOwnerSession(HTTP.Request request, OwnerSession current, Map<String, Object> body) {
        administratorSessions.clear();
        String token = generateToken();
        Instant now = Instant.now();
        Instant expires = now.plus(Duration.ofMinutes(absoluteMinutes()));
        Session session = new Session(null, current.session().username(), current.session().displayName(), true, false,
                current.session().sourceIp(), expires);
        administratorSessions.put(hashToken(token), new OwnerSession(UUID.randomUUID(), session, now, now));
        return noStore(HTTP.Response.json(body)).withHeader("Set-Cookie", createSessionCookie(token, absoluteMinutes(), request.isSecure()));
    }

    private synchronized OwnerSession ownerSession(HTTP.Request request) {
        Session session = currentSession(request);
        String token = readSessionCookie(request);
        if (token == null || session == null || !session.administrator() || !isAllowedAdministratorHost(request)) return null;
        OwnerSession stored = administratorSessions.get(hashToken(token));
        return stored == null || stored.session() != session || ownerExpired(stored, Instant.now()) ? null : stored;
    }

    private int idleMinutes() {
        return Math.min(absoluteMinutes(), Math.max(5, core.configuration().getSecurityInt("session.idleMinutes", 30)));
    }

    private int absoluteMinutes() {
        return core.configuration().getSecurityInt("session.ttlMinutes", 180);
    }

    private boolean ownerExpired(OwnerSession session, Instant now) {
        return !now.isBefore(ownerAbsoluteExpiry(session))
                || !now.isBefore(session.lastSeenAt().plus(Duration.ofMinutes(idleMinutes())));
    }

    private Instant ownerAbsoluteExpiry(OwnerSession session) {
        Instant configuredExpiry = session.issuedAt().plus(Duration.ofMinutes(absoluteMinutes()));
        Instant issuedExpiry = session.session().expiresAt();
        return configuredExpiry.isBefore(issuedExpiry) ? configuredExpiry : issuedExpiry;
    }

    private static String normalizeCode(String input) {
        return input == null ? null : input.strip();
    }

    private static HTTP.Response jsonRequired() {
        return authError(415, "unsupported_media_type", "Send a JSON request.");
    }

    private static HTTP.Response noStore(HTTP.Response response) {
        return response.withHeader("Cache-Control", "no-store");
    }

    private static HTTP.Response authError(int status, String error, String message) {
        return noStore(HTTP.Response.json(status, Map.of("error", error, "message", message)));
    }

    private static HTTP.Response mfaUnavailable() {
        LOGGER.warning("Jali could not read or save owner MFA state.");
        return authError(503, "mfa_unavailable", "Owner MFA is temporarily unavailable.");
    }

    /** Checks whether the same authorized actor still owns the request's active cookie session. */
    public String sessionBinding(HTTP.Request request) {
        Session session = currentSession(request);
        if (session == null || session.mustChangePassword()) return null;
        String token = readSessionCookie(request);
        if (token == null) return null;
        Session resolved = resolveSession(token, getSourceIp(request), isLocalRequest(request), false);
        if (resolved == null || resolved.administrator() != session.administrator()
                || !resolved.username().equals(session.username()) || resolved.mustChangePassword()) return null;
        return hashToken(token);
    }

    public synchronized boolean stepUpMfaRequired(HTTP.Request request) {
        if (ownerSession(request) == null) return false;
        try {
            return ownerMfa.read() != null;
        } catch (IOException exception) {
            return true;
        }
    }

    /** Verifies credentials again without generating an unrelated login session. */
    public boolean verifyStepUp(HTTP.Request request, String password, String mfaCode) {
        Session session = currentSession(request);
        if (sessionBinding(request) == null || password == null || password.isEmpty()
                || password.length() > MAX_PASSWORD_CODE_UNITS) return false;
        if (session.administrator()) {
            return verifyOwnerStepUp(request, session, password, mfaCode);
        }
        try {
            List<Map<String, Object>> rows = database.querySystem(1, """
                    SELECT PassHash FROM Auth.Users
                    WHERE UserId = ? AND IsActive = 1 AND MustChangePassword = 0
                    """, session.userId());
            return !rows.isEmpty() && rows.get(0).get("PassHash") instanceof String storedHash
                    && verifyPassword(password, storedHash);
        } catch (Database.DatabaseException exception) {
            LOGGER.warning("Could not verify developer credentials for a privileged action.");
            return false;
        }
    }

    private synchronized boolean verifyOwnerStepUp(HTTP.Request request, Session session, String password, String mfaCode) {
        if (ownerSession(request) == null || !verifyOwnerPassword(password)) return false;
        try {
            OwnerMfa.State state = ownerMfa.read();
            if (state == null) return true;
            OwnerMfa.Factor verified = OwnerMfa.verify(state, normalizeCode(mfaCode), true, Instant.now());
            if (verified == null) return false;
            ownerMfa.write(verified.state());
            if (verified.recoveryUsed()) recordSecurity(request, null, session.username(), "OWNER_RECOVERY_CODE_USED", "SUCCESS", "owner");
            return true;
        } catch (IOException exception) {
            LOGGER.warning("Could not check owner MFA for a privileged action.");
            return false;
        }
    }

    private synchronized HTTP.Response handleSessions(HTTP.Request request) {
        Session session = currentSession(request);
        String binding = sessionBinding(request);
        if (binding == null) return unauthorized();
        if (session.administrator()) {
            if (ownerSession(request) == null) return unauthorized();
            Instant now = Instant.now();
            administratorSessions.entrySet().removeIf(entry -> ownerExpired(entry.getValue(), now));
            var sessions = administratorSessions.entrySet().stream()
                    .sorted(Comparator.comparing((Map.Entry<String, OwnerSession> e) -> e.getValue().issuedAt()).reversed())
                    .map(entry -> {
                        OwnerSession item = entry.getValue();
                        return sessionRow(item.id().toString(), item.issuedAt().toString(), item.lastSeenAt().toString(),
                                ownerAbsoluteExpiry(item).toString(), binding.equals(entry.getKey()));
                    }).toList();
            return noStore(HTTP.Response.json(Map.of("sessions", sessions, "idleMinutes", idleMinutes())));
        }
        try {
            var sessions = database.querySystem(100, """
                    SELECT TokenId, CONVERT(varchar(33), IssuedAt, 127) + 'Z' AS IssuedAt,
                        CONVERT(varchar(33), COALESCE(LastSeenAt, IssuedAt), 127) + 'Z' AS LastSeenAt,
                        CONVERT(varchar(33), CASE WHEN configured.AbsoluteExpiresAt < ExpiresAt
                            THEN configured.AbsoluteExpiresAt ELSE ExpiresAt END, 127) + 'Z' AS ExpiresAt,
                        CASE WHEN TokenHash = ? THEN 1 ELSE 0 END AS CurrentSession
                    FROM Auth.UserTokens
                    CROSS APPLY (VALUES (DATEADD(MINUTE, ?, IssuedAt))) AS configured(AbsoluteExpiresAt)
                    WHERE UserId = ? AND IsRevoked = 0 AND ExpiresAt > SYSUTCDATETIME()
                      AND configured.AbsoluteExpiresAt > SYSUTCDATETIME()
                      AND COALESCE(LastSeenAt, IssuedAt) > DATEADD(MINUTE, ?, SYSUTCDATETIME())
                    ORDER BY CurrentSession DESC, IssuedAt DESC
                    """, binding, absoluteMinutes(), session.userId(), -idleMinutes()).stream()
                    .map(row -> sessionRow(row.get("TokenId").toString(), row.get("IssuedAt").toString(),
                            row.get("LastSeenAt").toString(), row.get("ExpiresAt").toString(),
                            asBoolean(row.get("CurrentSession")))).toList();
            return noStore(HTTP.Response.json(Map.of("sessions", sessions, "idleMinutes", idleMinutes())));
        } catch (Database.DatabaseException exception) {
            return authError(503, "sessions_unavailable", "Jali could not read active sessions.");
        }
    }

    private static Map<String, Object> sessionRow(String id, String issuedAt, String lastSeenAt, String expiresAt, boolean current) {
        return Map.of("id", id, "issuedAt", issuedAt, "lastSeenAt", lastSeenAt, "expiresAt", expiresAt, "current", current);
    }

    private synchronized HTTP.Response handleRevokeSession(HTTP.Request request) throws HTTP.HttpException {
        Session session = currentSession(request);
        String binding = sessionBinding(request);
        if (binding == null) return unauthorized();
        if (!request.hasJsonContentType()) return jsonRequired();
        SessionRevocation input = request.json(SessionRevocation.class);
        UUID id = null;
        boolean all = input != null && Boolean.TRUE.equals(input.all());
        if (all ? input.id() != null : input == null || input.id() == null) {
            return authError(400, "invalid_session_selection", "Select one session or all sessions.");
        }
        if (!all) {
            try {
                id = UUID.fromString(input.id());
                if (!id.toString().equalsIgnoreCase(input.id())) throw new IllegalArgumentException();
            } catch (IllegalArgumentException exception) {
                return authError(400, "invalid_session_selection", "Select one session or all sessions.");
            }
        }
        boolean signedOut;
        if (session.administrator()) {
            OwnerSession current = ownerSession(request);
            if (current == null) return unauthorized();
            if (all) {
                administratorSessions.clear();
                clearPendingEnrollment();
            } else {
                UUID selected = id;
                administratorSessions.entrySet().removeIf(entry -> entry.getValue().id().equals(selected));
                if (pendingEnrollment != null && pendingEnrollment.sessionId().equals(selected)) clearPendingEnrollment();
            }
            signedOut = all || current.id().equals(id);
        } else {
            try {
                if (all) {
                    revokeAllDeveloperSessions(session.userId());
                    signedOut = true;
                } else {
                    int revoked = database.updateSystem("""
                            UPDATE Auth.UserTokens SET IsRevoked = 1
                            WHERE UserId = ? AND TokenId = ? AND IsRevoked = 0
                            """, session.userId(), id);
                    signedOut = revoked > 0 && sessionBinding(request) == null;
                }
            } catch (Database.DatabaseException exception) {
                return authError(503, "sessions_unavailable", "Jali could not revoke the selected session.");
            }
        }
        recordSecurity(request, session.userId(), session.username(), "SESSION_REVOKED", "SUCCESS", all ? "all" : "one");
        var response = noStore(HTTP.Response.json(Map.of("success", true, "signedOut", signedOut)));
        return signedOut ? response.withHeader("Set-Cookie", expiredCookie(request)) : response;
    }

    private static String expiredCookie(HTTP.Request request) {
        return SESSION_COOKIE_NAME + "=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0"
                + (request.isSecure() ? "; Secure" : "");
    }

    private void recordSecurity(HTTP.Request request, Integer actorId, String actorName, String action, String outcome, String scope) {
        AuditLog audit = auditLog;
        if (audit == null) return;
        audit.record(AuditLog.Severity.INFO, "SECURITY", action, actorId, actorName, null,
                "ACCOUNT", null, outcome, getSourceIp(request), AuditLog.correlationId(request), Map.of("scope", scope));
    }

    private record OwnerSession(UUID id, Session session, Instant issuedAt, Instant lastSeenAt) {}
    private record Enrollment(UUID sessionId, byte[] seed, Instant expiresAt) {}
    private record OwnerCredentials(String password, String mfaCode) {}
    private record Confirmation(String code) {}
    private record SessionRevocation(String id, Boolean all) {}


    // ========================================================
    // DEVELOPER AUTHENTICATION
    // ========================================================

    /**
     * Authenticates a developer against Auth.Users.
     *
     * Expected database columns:
     *
     * UserId
     * Username
     * PassHash
     * DisplayName
     * IsActive
     * MustChangePassword
     */
    private HTTP.Response authenticateDeveloper(
            HTTP.Request request,
            String username,
            String password,
            String sourceIp
    ) {

        // --------------------------------------------
        // DATABASE AVAILABILITY
        // --------------------------------------------

        if (!database.isSystemDatabaseConfigured()) {

            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "system_database_unavailable",
                            "message",
                            "Developer authentication is not available."
                    )
            );
        }


        // --------------------------------------------
        // USER LOOKUP
        // --------------------------------------------

        List<Map<String, Object>> users;


        try {

            users = database.querySystem(
                    1,
                    """
                    SELECT
                        UserId,
                        Username,
                        PassHash,
                        DisplayName,
                        IsActive,
                        MustChangePassword
                    FROM Auth.Users
                    WHERE Username = ?
                    """,
                    username
            );

        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Developer authentication database query failed.",
                    exception
            );


            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "authentication_unavailable"
                    )
            );
        }


        if (users.isEmpty()) {

            return unauthorized();
        }


        Map<String, Object> user =
                users.get(0);


        // --------------------------------------------
        // USER STATUS
        // --------------------------------------------

        if (!asBoolean(user.get("IsActive"))) {

            return unauthorized();
        }


        Object userIdValue =
                user.get("UserId");


        Object passwordHashValue =
                user.get("PassHash");


        if (!(userIdValue instanceof Number userIdNumber)
                || !(passwordHashValue instanceof String storedHash)) {

            return unauthorized();
        }


        int userId =
                userIdNumber.intValue();


        // --------------------------------------------
        // PASSWORD VERIFICATION
        // --------------------------------------------

        if (!verifyPassword(
                password,
                storedHash
        )) {

            return unauthorized();
        }


        // --------------------------------------------
        // USER INFORMATION
        // --------------------------------------------

        String displayName =
                user.get("DisplayName") == null

                        ? username

                        : user.get("DisplayName").toString();


        boolean mustChangePassword =
                asBoolean(
                        user.get("MustChangePassword")
                );


        // --------------------------------------------
        // CREATE SESSION TOKEN
        // --------------------------------------------

        String token =
                generateToken();


        String tokenHash =
                hashToken(token);


        UUID tokenId =
                UUID.randomUUID();


        int ttlMinutes = absoluteMinutes();


        // --------------------------------------------
        // DATABASE TOKEN REGISTRATION
        // --------------------------------------------

        try {

            int inserted =
                    database.updateSystem(
                            """
                            INSERT INTO Auth.UserTokens
                            (
                                TokenId,
                                TokenHash,
                                UserId,
                                IssuedAt,
                                ExpiresAt,
                                LastSeenAt,
                                SourceIp,
                                IsRevoked
                            )
                            VALUES
                            (
                                ?,
                                ?,
                                ?,
                                SYSUTCDATETIME(),
                                DATEADD(MINUTE, ?, SYSUTCDATETIME()),
                                SYSUTCDATETIME(),
                                ?,
                                0
                            )
                            """,
                            tokenId,
                            tokenHash,
                            userId,
                            ttlMinutes,
                            sourceIp
                    );


            if (inserted != 1) {

                throw new Database.DatabaseException(
                        "Unable to register authentication token."
                );
            }


        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Developer session registration failed.",
                    exception
            );


            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "session_creation_failed"
                    )
            );
        }


        // --------------------------------------------
        // CREATE SESSION OBJECT
        // --------------------------------------------

        Session session =
                new Session(
                        userId,
                        username,
                        displayName,
                        false,
                        mustChangePassword,
                        sourceIp,
                        Instant.now().plus(
                                ttlMinutes,
                                ChronoUnit.MINUTES
                        )
                );


        LOGGER.info(
                "Developer authentication succeeded for user ID: "
                + userId
        );


        return successfulLogin(
                request,
                token,
                session,
                ttlMinutes
        );
    }


    // ========================================================
    // SUCCESSFUL LOGIN
    // ========================================================

    /**
     * Creates a successful authentication response.
     *
     * The raw token is delivered through an HttpOnly cookie.
     *
     * It is never included in the JSON response.
     */
    private HTTP.Response successfulLogin(
            HTTP.Request request,
            String token,
            Session session,
            int ttlMinutes
    ) {

        Map<String, Object> user =
                new LinkedHashMap<>();


        user.put(
                "username",
                session.username()
        );


        user.put(
                "displayName",
                session.displayName()
        );


        user.put(
                "administrator",
                session.administrator()
        );


        user.put(
                "mustChangePassword",
                session.mustChangePassword()
        );


        if (session.userId() != null) {

            user.put(
                    "userId",
                    session.userId()
            );
        }


        Map<String, Object> response =
                new LinkedHashMap<>();


        response.put(
                "success",
                true
        );


        response.put(
                "user",
                user
        );


        response.put(
                "expiresAt",
                session.expiresAt().toString()
        );


        String cookie =
                createSessionCookie(
                        token,
                        ttlMinutes,
                        request.isSecure()
                );


        return noStore(HTTP.Response.json(
                200,
                response
        )).withHeader(
                "Set-Cookie",
                cookie
        );
    }


    // ========================================================
    // LOGOUT ENDPOINT
    // ========================================================

    /**
     * Handles POST /api/auth/logout.
     *
     * Revokes the current token and removes the browser cookie.
     */
    private HTTP.Response handleLogout(
            HTTP.Request request
    ) {
        invalidatePreviousBrowserSession(request);
        return noStore(HTTP.Response.json(Map.of("success", true, "message", "Logged out successfully.")))
                .withHeader("Set-Cookie", expiredCookie(request));
    }

    private synchronized void invalidatePreviousBrowserSession(HTTP.Request request) {
        String token =
                readSessionCookie(request);


        if (token != null) {

            String tokenHash =
                    hashToken(token);


            // ----------------------------------------
            // ADMINISTRATOR SESSION
            // ----------------------------------------

            OwnerSession owner = administratorSessions.remove(tokenHash);
            if (owner != null && pendingEnrollment != null && pendingEnrollment.sessionId().equals(owner.id())) {
                clearPendingEnrollment();
            }
            if (owner == null) {


                // ------------------------------------
                // DEVELOPER SESSION
                // ------------------------------------

                if (database.isSystemDatabaseConfigured()) {

                    try {

                        database.updateSystem(
                                """
                                UPDATE Auth.UserTokens
                                SET IsRevoked = 1
                                WHERE TokenHash = ?
                                  AND IsRevoked = 0
                                """,
                                tokenHash
                        );

                    } catch (Database.DatabaseException exception) {

                        LOGGER.log(
                                Level.WARNING,
                                "Developer token revocation failed.",
                                exception
                        );
                    }
                }
            }


            lastSeenUpdates.remove(tokenHash);
        }
    }


    // ========================================================
    // SESSION INFORMATION ENDPOINT
    // ========================================================

    /**
     * Handles GET /api/auth/me.
     *
     * Returns the current authenticated user's information.
     */
    private HTTP.Response handleSessionInformation(
            HTTP.Request request
    ) {

        Session session =
                currentSession(request);


        if (session == null) {

            return unauthorized();
        }


        Map<String, Object> user =
                new LinkedHashMap<>();


        user.put(
                "username",
                session.username()
        );


        user.put(
                "displayName",
                session.displayName()
        );


        user.put(
                "administrator",
                session.administrator()
        );


        user.put(
                "mustChangePassword",
                session.mustChangePassword()
        );


        if (session.userId() != null) {

            user.put(
                    "userId",
                    session.userId()
            );
        }


        return HTTP.Response.json(
                Map.of(
                        "authenticated",
                        true,
                        "user",
                        user,
                        "expiresAt",
                        session.expiresAt().toString()
                )
        );
    }


    /** A lightweight, same-panel check without returning identity or session data. */
    private HTTP.Response handleConnectionCheck(HTTP.Request request) {
        if (!isManagementRequest(request)) {
            return HTTP.Response.text(404, "Not found.");
        }
        return isAuthenticated(request) ? HTTP.Response.noContent() : unauthorized();
    }

    private boolean isManagementRequest(HTTP.Request request) {
        return request.localAddress().getPort() == panelPort && isLocalRequest(request);
    }

    // ========================================================
    // SESSION MIDDLEWARE
    // ========================================================

    /**
     * Resolves the session cookie when present.
     *
     * This middleware does not automatically reject
     * unauthenticated requests.
     *
     * Public routes must remain accessible.
     *
     * Protected routes can explicitly use:
     *
     * requireAuthentication()
     *
     * The resolved session is stored in the HTTP request
     * attributes.
     */
    private HTTP.Response attachSession(
            HTTP.Request request,
            HTTP.Handler next
    ) throws Exception {

        // Host cookies span ports. Resolve the Workbench cookie only on the panel
        // listener, including its Stage preview routes, before refreshing session activity.
        if (!isManagementRequest(request)) return next.handle(request);

        String token =
                readSessionCookie(request);


        if (token != null) {

            Session session =
                    resolveSession(
                            token,
                            getSourceIp(request),
                            true,
                            !isConnectionProbe(request)
                    );


            if (session != null) {

                request.setAttribute(
                        SESSION_ATTRIBUTE,
                        session
                );
            }
        }

        
        return next.handle(request);
    }


    // ========================================================
    // SESSION RESOLUTION
    // ========================================================

    /**
     * Resolves a raw session token.
     *
     * The token is hashed before looking it up.
     *
     * Administrator sessions are checked in memory.
     *
     * Developer sessions are checked in Auth.UserTokens.
     */
    private Session resolveSession(
            String token,
            String sourceIp,
            boolean local,
            boolean recordActivity
    ) {

        if (token == null || sourceIp == null || !running) {

            return null;
        }


        String tokenHash =
                hashToken(token);


        // --------------------------------------------
        // ADMINISTRATOR SESSION
        // --------------------------------------------

        OwnerSession administrator = administratorSessions.get(tokenHash);


        if (administrator != null) {

            if (!administrator.session().sourceIp().equals(sourceIp) || !local) return null;
            Instant now = Instant.now();
            if (recordActivity) {
                administrator = administratorSessions.computeIfPresent(tokenHash, (key, stored) ->
                        ownerExpired(stored, now) ? null : new OwnerSession(stored.id(), stored.session(), stored.issuedAt(),
                                now.isAfter(stored.lastSeenAt()) ? now : stored.lastSeenAt()));
                return administrator == null ? null : administrator.session();
            }
            if (!ownerExpired(administrator, now)) return administrator.session();
            administratorSessions.remove(tokenHash, administrator);
            return null;
        }


        // --------------------------------------------
        // DEVELOPER SESSION
        // --------------------------------------------

        if (!database.isSystemDatabaseConfigured()) {

            return null;
        }


        try {

            List<Map<String, Object>> rows =
                    database.querySystem(
                            1,
                            """
                            SELECT
                                t.UserId,
                                u.Username,
                                u.DisplayName,
                                u.MustChangePassword,
                                DATEDIFF_BIG(
                                    SECOND,
                                    SYSUTCDATETIME(),
                                    t.ExpiresAt
                                ) AS RemainingSeconds
                            FROM Auth.UserTokens t
                            INNER JOIN Auth.Users u
                                ON u.UserId = t.UserId
                            WHERE t.TokenHash = ?
                              AND t.SourceIp = ?
                              AND t.IsRevoked = 0
                              AND t.ExpiresAt > SYSUTCDATETIME()
                              AND t.IssuedAt > DATEADD(MINUTE, ?, SYSUTCDATETIME())
                              AND COALESCE(t.LastSeenAt, t.IssuedAt) > DATEADD(MINUTE, ?, SYSUTCDATETIME())
                              AND u.IsActive = 1
                            """,
                            tokenHash,
                            sourceIp,
                            -absoluteMinutes(),
                            -idleMinutes()
                    );


            if (rows.isEmpty()) {

                return null;
            }


            Map<String, Object> row =
                    rows.get(0);


            if (!(row.get("UserId") instanceof Number userId)) {

                return null;
            }


            long remainingSeconds =
                    row.get("RemainingSeconds") instanceof Number remaining

                            ? remaining.longValue()

                            : 0;


            if (remainingSeconds <= 0) {

                return null;
            }


            String username =
                    String.valueOf(row.get("Username"));


            String displayName =
                    row.get("DisplayName") == null

                            ? username

                            : String.valueOf(row.get("DisplayName"));


            boolean mustChangePassword =
                    asBoolean(
                            row.get("MustChangePassword")
                    );


            Session session =
                    new Session(
                            userId.intValue(),
                            username,
                            displayName,
                            false,
                            mustChangePassword,
                            sourceIp,
                            Instant.now().plusSeconds(
                                    remainingSeconds
                            )
                    );


            // A background connection probe should not count as user activity.
            if (recordActivity) {
                updateLastSeen(tokenHash);
            }


            return session;


        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Unable to resolve developer session.",
                    exception
            );

            return null;
        }
    }


    // ========================================================
    // LAST SEEN
    // ========================================================

    /**
     * Updates Auth.UserTokens.LastSeenAt.
     *
     * An update occurs at most once per minute per token.
     */
    private void updateLastSeen(
            String tokenHash
    ) {

        long now =
                System.currentTimeMillis();


        Long previous =
                lastSeenUpdates.putIfAbsent(
                        tokenHash,
                        now
                );


        if (previous != null && now - previous < LAST_SEEN_UPDATE_INTERVAL) {

            return;
        }


        if (previous != null && !lastSeenUpdates.replace(
                tokenHash,
                previous,
                now
        )) {

            return;
        }


        try {

            database.updateSystem(
                    """
                    UPDATE Auth.UserTokens
                    SET LastSeenAt = SYSUTCDATETIME()
                    WHERE TokenHash = ?
                      AND IsRevoked = 0
                    """,
                    tokenHash
            );

        } catch (Database.DatabaseException exception) {

            lastSeenUpdates.remove(tokenHash, now);

            LOGGER.log(
                    Level.WARNING,
                    "Unable to update authentication last-seen timestamp.",
                    exception
            );
        }
    }


    // ========================================================
    // PUBLIC SESSION API
    // ========================================================
    private static boolean isConnectionProbe(HTTP.Request request) {
        return CONNECTION_ROUTE.equals(request.path())
                || ConnectionPing.DISCOVERY_ROUTE.equals(request.path());
    }

    /** Resolves the session from a validated loopback WebSocket upgrade. */
    Session connectionProbeSession(String cookieHeader, InetAddress peer) {
        if (peer == null || !peer.isLoopbackAddress()) {
            return null;
        }
        return resolveSession(readSessionCookie(cookieHeader), stripScope(peer.getHostAddress()),
                true, false);
    }


    /**
     * Returns the session attached to an HTTP request.
     *
     * Returns null if the request is unauthenticated.
     */
    public Session currentSession(
            HTTP.Request request
    ) {

        if (request == null) {

            return null;
        }


        return request.attribute(
                SESSION_ATTRIBUTE,
                Session.class
        );
    }


    /**
     * Returns whether a request has an authenticated session.
     */
    public boolean isAuthenticated(
            HTTP.Request request
    ) {

        return currentSession(request) != null;
    }


    /**
     * Returns whether a request belongs to the main administrator.
     */
    public boolean isAdministrator(
            HTTP.Request request
    ) {

        Session session =
                currentSession(request);


        return session != null
                && session.administrator();
    }


    /**
     * Returns the HTTP middleware used by protected routes.
     *
     * Example:
     *
     * http.get(
     *     "/api/profile",
     *     request -> ...
     * );
     *
     * The global middleware resolves sessions, while this
     * middleware rejects requests without an identity.
     */
    public HTTP.Middleware requireAuthentication() {

        return (request, next) -> {

            Session session =
                    currentSession(request);


            if (session == null) {

                return HTTP.Response.json(
                        401,
                        Map.of(
                                "error",
                                "unauthorized",
                                "message",
                                "Authentication is required."
                        )
                );
            }


            return next.handle(request);
        };
    }


    /**
     * Middleware that accepts only the main administrator.
     *
     * This does not replace project-level authorization.
     */
    public HTTP.Middleware requireAdministrator() {

        return (request, next) -> {

            Session session =
                    currentSession(request);


            if (session == null
                    || !session.administrator()) {

                return HTTP.Response.json(
                        403,
                        Map.of(
                                "error",
                                "administrator_required"
                        )
                );
            }


            if (!isLocalRequest(request)) {

                return HTTP.Response.json(
                        403,
                        Map.of(
                                "error",
                                "local_administrator_required"
                        )
                );
            }


            return next.handle(request);
        };
    }


    // ========================================================
    // LOGOUT / REVOCATION API
    // ========================================================

    /**
     * Revokes all active sessions belonging to a developer.
     *
     * Useful when:
     *
     * - A user is disabled.
     * - A user's password is changed.
     * - An administrator revokes all access.
     *
     * @param userId target developer ID
     *
     * @return number of affected rows
     */
    public int revokeAllDeveloperSessions(
            int userId
    ) {

        ensureRunning();


        if (userId < 1) {

            throw new IllegalArgumentException(
                    "Invalid developer user ID."
            );
        }


        lastSeenUpdates.clear();


        return database.updateSystem(
                """
                UPDATE Auth.UserTokens
                SET IsRevoked = 1
                WHERE UserId = ?
                  AND IsRevoked = 0
                """,
                userId
        );
    }


    /**
     * Revokes an individual developer session.
     *
     * The caller must obtain the session identifier
     * through a privileged administrative workflow.
     */
    public int revokeDeveloperToken(
            String tokenHash
    ) {

        ensureRunning();


        if (tokenHash == null
                || !tokenHash.matches("[a-fA-F0-9]{64}")) {

            throw new IllegalArgumentException(
                    "Invalid token hash."
            );
        }


        lastSeenUpdates.remove(tokenHash);


        return database.updateSystem(
                """
                UPDATE Auth.UserTokens
                SET IsRevoked = 1
                WHERE TokenHash = ?
                  AND IsRevoked = 0
                """,
                tokenHash
        );
    }


    // ========================================================
    // IP ACCESS POLICY
    // ========================================================

    /**
     * Checks whether a client IP is allowed to attempt login.
     *
     * Policy:
     *
     * 1. Loopback connections are allowed.
     * 2. Explicit deny rules always override allow rules.
     * 3. ipMode=all permits addresses without a matching deny.
     * 4. ipMode=allowlist requires a matching allow rule.
     *
     * IP rules are loaded from Auth.IpRules.
     *
     * If the database is unavailable, remote access
     * is rejected.
     */
    private boolean isIpAllowed(
            String sourceIp
    ) {

        if (isLoopbackIp(sourceIp)) {

            return true;
        }


        if (!database.isSystemDatabaseConfigured()) {

            return false;
        }


        String mode =
                core.configuration().getSecurityProperty(
                        "ipMode",
                        "allowlist"
                );


        List<Map<String, Object>> rules;


        try {

            rules = database.querySystem(
                    1000,
                    """
                    SELECT Cidr, Mode
                    FROM Auth.IpRules
                    WHERE IsActive = 1
                    """
            );

        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Unable to load IP access rules.",
                    exception
            );

            return false;
        }


        boolean allowMatched = false;


        for (Map<String, Object> rule : rules) {

            String cidr =
                    rule.get("Cidr") == null
                            ? ""
                            : String.valueOf(rule.get("Cidr"));


            String ruleMode =
                    rule.get("Mode") == null
                            ? ""
                            : String.valueOf(rule.get("Mode"));


            if (!cidrMatches(sourceIp, cidr)) {

                continue;
            }


            if (ruleMode.equalsIgnoreCase("D")) {

                return false;
            }


            if (ruleMode.equalsIgnoreCase("A")) {

                allowMatched = true;
            }
        }


        if (mode.equalsIgnoreCase("all")) {

            return true;
        }


        if (mode.equalsIgnoreCase("allowlist")) {

            return allowMatched;
        }


        return false;
    }


    // ========================================================
    // CIDR MATCHING
    // ========================================================

    /**
     * Checks whether an IP address belongs to a CIDR range.
     *
     * Supports IPv4 and IPv6.
     *
     * Only numeric IP representations are accepted.
     *
     * No DNS resolution is performed for rule entries.
     */
    private static boolean cidrMatches(
            String sourceIp,
            String cidr
    ) {

        if (sourceIp == null
                || cidr == null
                || cidr.isBlank()) {

            return false;
        }


        try {

            String[] parts =
                    cidr.trim().split("/", -1);


            if (parts.length > 2) {

                return false;
            }


            String networkText =
                    stripScope(parts[0]);


            String addressText =
                    stripScope(sourceIp);


            if (!isNumericIpLiteral(networkText)
                    || !isNumericIpLiteral(addressText)) {

                return false;
            }


            InetAddress network =
                    InetAddress.getByName(networkText);


            InetAddress address =
                    InetAddress.getByName(addressText);


            byte[] networkBytes =
                    network.getAddress();


            byte[] addressBytes =
                    address.getAddress();


            if (networkBytes.length != addressBytes.length) {

                return false;
            }


            int maximumBits =
                    networkBytes.length * 8;


            int prefixBits =
                    parts.length == 2

                            ? Integer.parseInt(parts[1])

                            : maximumBits;


            if (prefixBits < 0
                    || prefixBits > maximumBits) {

                return false;
            }


            int fullBytes =
                    prefixBits / 8;


            int remainingBits =
                    prefixBits % 8;


            for (int i = 0; i < fullBytes; i++) {

                if (networkBytes[i] != addressBytes[i]) {

                    return false;
                }
            }


            if (remainingBits > 0) {

                int mask =
                        0xFF << (8 - remainingBits);


                if ((networkBytes[fullBytes] & mask)
                        != (addressBytes[fullBytes] & mask)) {

                    return false;
                }
            }


            return true;


        } catch (Exception exception) {

            return false;
        }
    }


    /**
     * Ensures a string looks like a numeric IP literal.
     */
    private static boolean isNumericIpLiteral(
            String value
    ) {

        if (value == null || value.isBlank()) {

            return false;
        }


        return value.matches("[0-9a-fA-F:.]+")
                && (value.contains(".") || value.contains(":"));
    }


    /**
     * Removes IPv6 interface scope identifiers.
     */
    private static String stripScope(
            String value
    ) {

        int index =
                value.indexOf('%');


        return index >= 0
                ? value.substring(0, index)
                : value;
    }


    // ========================================================
    // REQUEST ADDRESS HELPERS
    // ========================================================

    /**
     * Returns the client's actual socket IP.
     *
     * Forwarded headers such as X-Forwarded-For are
     * deliberately ignored.
     *
     * A trusted proxy integration can be implemented later.
     */
    private static String getSourceIp(
            HTTP.Request request
    ) {

        if (request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null) {

            return null;
        }


        return stripScope(
                request.remoteAddress()
                        .getAddress()
                        .getHostAddress()
        );
    }


    /**
     * Determines whether the connection originates
     * from a loopback address.
     */
    private static boolean isLocalRequest(
            HTTP.Request request
    ) {

        return request.remoteAddress() != null
                && request.remoteAddress().getAddress() != null
                && request.remoteAddress()
                        .getAddress()
                        .isLoopbackAddress();
    }


    /**
     * Checks whether an IP string is loopback.
     */
    private static boolean isLoopbackIp(
            String address
    ) {

        try {

            if (!isNumericIpLiteral(address)) {

                return false;
            }


            return InetAddress.getByName(
                    stripScope(address)
            ).isLoopbackAddress();


        } catch (Exception exception) {

            return false;
        }
    }


    // ========================================================
    // ADMINISTRATOR HOST VALIDATION
    // ========================================================

    /**
     * Validates the Host header for administrator login.
     *
     * Accepted:
     *
     * localhost
     * localhost:9090
     * 127.0.0.1
     * 127.0.0.1:9090
     * [::1]
     * [::1]:9090
     */
    private boolean isAllowedAdministratorHost(
            HTTP.Request request
    ) {

        String host =
                request.header("Host");


        if (host == null) {

            return false;
        }


        int port =
                core.configuration().getPanelInt(
                        "port",
                        9090
                );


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


    // ========================================================
    // COOKIE MANAGEMENT
    // ========================================================

    /**
     * Reads the Jali session cookie.
     */
    private static String readSessionCookie(
            HTTP.Request request
    ) {
        return readSessionCookie(String.join(";", request.headers().getOrDefault("Cookie", List.of())));
    }

    private static String readSessionCookie(String cookieHeader) {
        if (cookieHeader == null) {

            return null;
        }


        String found = null;
        for (String cookie : cookieHeader.split(";")) {

            String trimmed =
                    cookie.trim();


            int separator =
                    trimmed.indexOf('=');


            if (separator <= 0) {

                continue;
            }


            String name =
                    trimmed.substring(0, separator).trim();


            if (!name.equals(SESSION_COOKIE_NAME)) {

                continue;
            }


            String value =
                    trimmed.substring(separator + 1).trim();


            if (found != null || !value.matches("[A-Za-z0-9_-]{40,64}")) {

                return null;
            }


            found = value;
        }


        return found;
    }


    /**
     * Creates the authentication session cookie.
     *
     * Secure is added only when HTTPS is used.
     */
    private static String createSessionCookie(
            String token,
            int ttlMinutes,
            boolean secure
    ) {

        long maxAge =
                Math.multiplyExact(
                        (long) ttlMinutes,
                        60L
                );


        StringBuilder cookie =
                new StringBuilder();


        cookie.append(SESSION_COOKIE_NAME)
                .append("=")
                .append(token);


        cookie.append("; Path=/");

        cookie.append("; HttpOnly");

        cookie.append("; SameSite=Strict");

        cookie.append("; Max-Age=")
                .append(maxAge);


        if (secure) {

            cookie.append("; Secure");
        }


        return cookie.toString();
    }


    // ========================================================
    // TOKEN GENERATION
    // ========================================================

    /**
     * Generates a cryptographically secure session token.
     *
     * 32 random bytes provide 256 bits of entropy.
     */
    private static String generateToken() {

        byte[] random =
                new byte[TOKEN_BYTES];


        SECURE_RANDOM.nextBytes(random);


        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(random);
    }


    // ========================================================
    // TOKEN HASHING
    // ========================================================

    /**
     * Produces a SHA-256 hexadecimal token hash.
     *
     * Raw tokens must never be stored in Auth.UserTokens.
     */
    private static String hashToken(
            String token
    ) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");


            byte[] hash =
                    digest.digest(
                            token.getBytes(StandardCharsets.UTF_8)
                    );


            StringBuilder result =
                    new StringBuilder(hash.length * 2);


            for (byte value : hash) {

                result.append(
                        String.format(
                                "%02x",
                                value & 0xFF
                        )
                );
            }


            return result.toString();


        } catch (GeneralSecurityException exception) {

            throw new IllegalStateException(
                    "SHA-256 is unavailable.",
                    exception
            );
        }
    }


    // ========================================================
    // PASSWORD HASHING
    // ========================================================

    /** Returns the length error for a new password, or null when it meets the policy. */
    public static String newPasswordLengthError(CharSequence password) {
        if (password != null && password.length() > MAX_PASSWORD_CODE_UNITS) {
            return "Password exceeds the maximum length of " + MAX_PASSWORD_CODE_UNITS + " UTF-16 code units.";
        }
        if (password == null || Character.codePointCount(password, 0, password.length()) < MIN_NEW_PASSWORD_CODE_POINTS) {
            return "Password must contain at least " + MIN_NEW_PASSWORD_CODE_POINTS + " characters.";
        }
        return null;
    }

    /**
     * Hashes a new password using PBKDF2-HMAC-SHA256.
     *
     * Format:
     *
     * pbkdf2-sha256$310000$SALT$HASH
     *
     * This method is intended for the installer and
     * password-management subsystem.
     *
     * Example:
     *
     * String hash = Authentication.hashPassword(
     *     password.toCharArray()
     * );
     */
    public static String hashPassword(
            char[] password
    ) {

        String lengthError = newPasswordLengthError(password == null ? null : CharBuffer.wrap(password));
        if (lengthError != null) {
            throw new IllegalArgumentException(lengthError);
        }


        byte[] salt =
                new byte[PASSWORD_SALT_BYTES];


        SECURE_RANDOM.nextBytes(salt);


        PBEKeySpec specification =
                new PBEKeySpec(
                        password,
                        salt,
                        PASSWORD_ITERATIONS,
                        PASSWORD_KEY_BITS
                );


        try {

            SecretKeyFactory factory =
                    SecretKeyFactory.getInstance(
                            PASSWORD_ALGORITHM
                    );


            byte[] hash =
                    factory.generateSecret(specification)
                            .getEncoded();


            return PASSWORD_HASH_PREFIX
                    + "$"
                    + PASSWORD_ITERATIONS
                    + "$"
                    + Base64.getEncoder().encodeToString(salt)
                    + "$"
                    + Base64.getEncoder().encodeToString(hash);


        } catch (GeneralSecurityException exception) {

            throw new IllegalStateException(
                    "Password hashing is unavailable.",
                    exception
            );

        } finally {

            specification.clearPassword();
        }
    }


    // ========================================================
    // PASSWORD VERIFICATION
    // ========================================================

    /**
     * Verifies a password against a stored PBKDF2 hash.
     *
     * Uses constant-time comparison for the derived hash.
     *
     * Unsupported or malformed hashes fail closed.
     */
    public static boolean verifyPassword(
            String password,
            String storedHash
    ) {

        if (password == null
                || storedHash == null
                || storedHash.isBlank()) {

            return false;
        }


        String[] parts =
                storedHash.split("\\$", -1);


        if (parts.length != 4
                || !PASSWORD_HASH_PREFIX.equals(parts[0])) {

            return false;
        }


        try {

            int iterations =
                    Integer.parseInt(parts[1]);


            if (iterations < 100000
                    || iterations > 2000000) {

                return false;
            }


            byte[] salt =
                    Base64.getDecoder()
                            .decode(parts[2]);


            byte[] expectedHash =
                    Base64.getDecoder()
                            .decode(parts[3]);


            if (salt.length < 16
                    || salt.length > 64
                    || expectedHash.length != 32) {

                return false;
            }


            char[] passwordCharacters =
                    password.toCharArray();


            PBEKeySpec specification =
                    new PBEKeySpec(
                            passwordCharacters,
                            salt,
                            iterations,
                            PASSWORD_KEY_BITS
                    );


            try {

                SecretKeyFactory factory =
                        SecretKeyFactory.getInstance(
                                PASSWORD_ALGORITHM
                        );


                byte[] calculatedHash =
                        factory.generateSecret(specification)
                                .getEncoded();


                return MessageDigest.isEqual(
                        calculatedHash,
                        expectedHash
                );


            } finally {

                specification.clearPassword();

                Arrays.fill(
                        passwordCharacters,
                        '\0'
                );
            }


        } catch (IllegalArgumentException
                | GeneralSecurityException exception) {

            return false;
        }
    }


    // ========================================================
    // DATABASE VALUE HELPERS
    // ========================================================

    /**
     * Safely converts database BIT/BOOLEAN values to boolean.
     */
    private static boolean asBoolean(
            Object value
    ) {

        if (value instanceof Boolean result) {

            return result;
        }


        if (value instanceof Number number) {

            return number.intValue() != 0;
        }


        if (value instanceof String text) {

            return text.equalsIgnoreCase("true")
                    || text.equals("1");
        }


        return false;
    }


    // ========================================================
    // UNAUTHORIZED RESPONSE
    // ========================================================

    private static HTTP.Response unauthorized() {

        return noStore(HTTP.Response.json(
                401,
                Map.of(
                        "error",
                        "invalid_credentials",
                        "message",
                        "The credentials were not accepted."
                )
        ));
    }


    // ========================================================
    // RATE LIMITER
    // ========================================================

    /**
     * Thread-safe in-memory login attempt limiter.
     *
     * Tracks failed authentication attempts using
     * source IP and username.
     *
     * Successful authentication resets the corresponding
     * attempt counter.
     */
    private static final class AttemptLimiter {


        private final Map<String, AttemptWindow> attempts =
                new ConcurrentHashMap<>();


        /**
         * Returns the remaining lockout time.
         *
         * Zero means the login attempt is permitted.
         */
        private long retryAfterSeconds(
                String key,
                int maximumAttempts,
                int windowSeconds
        ) {

            AttemptWindow window =
                    attempts.get(key);


            if (window == null) {

                return 0;
            }


            return window.retryAfterSeconds(
                    maximumAttempts,
                    windowSeconds
            );
        }


        /**
         * Records a failed login attempt.
         */
        private void recordFailure(
                String key
        ) {

            attempts.computeIfAbsent(
                    key,
                    ignored -> new AttemptWindow()
            ).recordFailure();
        }


        /**
         * Resets attempts after successful authentication.
         */
        private void clear(
                String key
        ) {

            attempts.remove(key);
        }
    }


    // ========================================================
    // RATE LIMIT WINDOW
    // ========================================================

    private static final class AttemptWindow {


        private final Deque<Instant> failures =
                new ArrayDeque<>();


        private Instant lastAttempt =
                Instant.now();


        private synchronized void recordFailure() {

            Instant now =
                    Instant.now();


            failures.addLast(now);

            lastAttempt = now;
        }


        /**
         * Removes expired failures and calculates lockout.
         */
        private synchronized long retryAfterSeconds(
                int maximumAttempts,
                int windowSeconds
        ) {

            Instant now =
                    Instant.now();


            Instant cutoff =
                    now.minusSeconds(windowSeconds);


            while (!failures.isEmpty()
                    && failures.peekFirst().isBefore(cutoff)) {

                failures.removeFirst();
            }


            lastAttempt = now;


            if (failures.size() < maximumAttempts) {

                return 0;
            }


            Instant unlock =
                    failures.peekFirst()
                            .plusSeconds(windowSeconds);


            return Math.max(
                    1,
                    ChronoUnit.SECONDS.between(
                            now,
                            unlock
                    ) + 1
            );
        }
    }


    // ========================================================
    // PUBLIC SESSION MODEL
    // ========================================================

    /**
     * Represents an authenticated Jali identity.
     *
     * userId:
     * Null for the configuration-based administrator.
     *
     * administrator:
     * True only for the main administrator.
     *
     * mustChangePassword:
     * Indicates whether a developer must change their
     * password before accessing normal development features.
     *
     * sourceIp:
     * Original IP address bound to the session.
     */
    public record Session(

            Integer userId,

            String username,

            String displayName,

            boolean administrator,

            boolean mustChangePassword,

            String sourceIp,

            Instant expiresAt

    ) {}


    // ========================================================
    // LOGIN REQUEST
    // ========================================================

    /**
     * JSON login request.
     *
     * Jackson maps:
     *
     * {
     *     "username": "...",
     *     "password": "..."
     * }
     */
    public record LoginRequest(

            String username,

            String password,

            String mfaCode

    ) {}


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    /**
     * Returns whether authentication is running.
     */
    public boolean isRunning() {

        return running;
    }


    private void ensureRunning() {

        if (!running) {

            throw new IllegalStateException(
                    "Authentication subsystem is not running."
            );
        }
    }


    // ========================================================
    // SUBSYSTEM SHUTDOWN
    // ========================================================

    /**
     * Stops authentication.
     *
     * Developer tokens are not globally revoked during
     * application shutdown.
     *
     * Administrator sessions are cleared because they
     * only exist in memory.
     */
    @Override
    public synchronized void stop() {

        if (!running) {

            return;
        }


        LOGGER.info(
                "Stopping Jali Authentication subsystem."
        );


        // --------------------------------------------
        // REMOVE HTTP MIDDLEWARE
        // --------------------------------------------

        if (http != null) {

            http.removeMiddleware(sessionMiddleware);


            http.removeRoute(
                    "POST",
                    LOGIN_ROUTE
            );


            http.removeRoute(
                    "POST",
                    LOGOUT_ROUTE
            );


            http.removeRoute(
                    "GET",
                    SESSION_ROUTE
            );
            http.removeRoute("GET", CONNECTION_ROUTE);
            removeAccountRoutes();
        }


        // --------------------------------------------
        // CLEAR ADMINISTRATOR SESSIONS
        // --------------------------------------------

        administratorSessions.clear();
        clearPendingEnrollment();
        ownerMfa = null;


        // --------------------------------------------
        // CLEAR MEMORY
        // --------------------------------------------

        lastSeenUpdates.clear();


        attemptLimiter.attempts.clear();


        http = null;

        core = null;


        running = false;


        LOGGER.info(
                "Jali Authentication subsystem stopped."
        );
    }


    @Override
    public void close() {

        stop();
    }

}
