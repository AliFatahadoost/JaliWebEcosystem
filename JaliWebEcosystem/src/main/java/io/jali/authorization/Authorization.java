package io.jali.authorization;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;

import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.http.HTTP;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import java.util.logging.Level;
import java.util.logging.Logger;


/**
 * ============================================================
 * JALI AUTHORIZATION
 * ============================================================
 *
 * Central Role-Based Access Control (RBAC) subsystem.
 *
 * RESPONSIBILITIES:
 *
 * 1. Check project membership.
 * 2. Check role permissions.
 * 3. Resolve hierarchical permission codes.
 * 4. Support permission wildcards.
 * 5. Enforce project isolation.
 * 6. Provide global administrator overrides.
 * 7. Determine accessible projects.
 * 8. Determine visible project capabilities.
 * 9. Provide authorization middleware.
 * 10. Cache permissions briefly.
 * 11. Invalidate permissions after access changes.
 *
 *
 * DATABASE STRUCTURE:
 *
 * Projects.Projects
 *
 * Projects.Memberships
 *
 * Auth.Roles
 *
 * Auth.Permissions
 *
 * Auth.RolePermissions
 *
 *
 * PERMISSION FORMAT:
 *
 * proj:<PROJECT>:<MODULE>:<ACTION>
 *
 * Examples:
 *
 * proj:IFMS:db:read
 * proj:IFMS:db:write
 * proj:IFMS:ui:read
 * proj:IFMS:ui:write
 * proj:IFMS:ws:commit
 *
 *
 * WILDCARDS:
 *
 * proj:IFMS:db:*
 *
 * proj:IFMS:*:*
 *
 * proj:*:*
 *
 *
 * ACCESS CONTROL:
 *
 * Authentication determines the identity.
 *
 * Authorization determines the permissions.
 *
 * Project membership is independently required.
 *
 * Having a permission for IFMS does not automatically
 * grant access to another project.
 *
 *
 * MAIN ADMINISTRATOR:
 *
 * The configuration-based administrator bypasses
 * project RBAC entirely.
 *
 * Developer accounts do not receive this override.
 *
 *
 * SECURITY:
 *
 * All permission checks fail closed.
 *
 * Database failures never grant access.
 *
 * Permission cache duration: 5 seconds.
 *
 * Explicit invalidation should be performed whenever
 * memberships or role assignments change.
 *
 * ============================================================
 */
public final class Authorization implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(Authorization.class.getName());


    private static final String PROJECTS_ROUTE =
            "/api/authorization/projects";


    private static final String PROJECT_PERMISSIONS_ROUTE =
            "/api/authorization/projects/{projectCode}/permissions";


    private static final long CACHE_TTL_NANOS =
            5_000_000_000L;


    private static final int MAX_CACHE_ENTRIES =
            10000;


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile boolean running = false;


    // ========================================================
    // SHARED INFRASTRUCTURE
    // ========================================================

    private final Database database;

    private final Authentication authentication;

    private Core core;

    private HTTP http;


    // ========================================================
    // PERMISSION CACHE
    // ========================================================

    /**
     * Cache entries are identified by:
     *
     * User ID + Project Code.
     *
     * Each entry contains:
     *
     * - Whether the user is a project member.
     * - The permission codes granted through their roles.
     * - Cache expiration.
     */
    private final Map<CacheKey, CacheEntry> permissionCache =
            new ConcurrentHashMap<>();


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates the Authorization subsystem.
     *
     * Database and Authentication must already be running
     * before this subsystem is started.
     *
     * @param database shared database subsystem
     * @param authentication shared authentication subsystem
     */
    public Authorization(
            Database database,
            Authentication authentication
    ) {

        if (database == null) {

            throw new IllegalArgumentException(
                    "Database subsystem is required."
            );
        }

        if (authentication == null) {

            throw new IllegalArgumentException(
                    "Authentication subsystem is required."
            );
        }

        this.database = database;

        this.authentication = authentication;
    }


    // ========================================================
    // SUBSYSTEM STARTUP
    // ========================================================

    /**
     * Initializes RBAC.
     *
     * Registers:
     *
     * GET /api/authorization/projects
     *
     * GET /api/authorization/projects/{projectCode}/permissions
     *
     * These endpoints require an authenticated session.
     */
    @Override
    public synchronized void start(
            Core core
    ) {

        if (running) {

            throw new IllegalStateException(
                    "Authorization subsystem is already running."
            );
        }

        if (core == null) {

            throw new IllegalArgumentException(
                    "Core cannot be null."
            );
        }

        if (!database.isRunning()) {

            throw new IllegalStateException(
                    "Database must be started before Authorization."
            );
        }

        if (!authentication.isRunning()) {

            throw new IllegalStateException(
                    "Authentication must be started before Authorization."
            );
        }


        this.core = core;

        this.http = core.http();


        try {

            // ----------------------------------------
            // ACCESSIBLE PROJECTS
            // ----------------------------------------

            http.get(
                    PROJECTS_ROUTE,
                    this::handleAccessibleProjects
            );


            // ----------------------------------------
            // PROJECT PERMISSIONS
            // ----------------------------------------

            http.get(
                    PROJECT_PERMISSIONS_ROUTE,
                    this::handleProjectPermissions
            );


            running = true;


            LOGGER.info(
                    "Authorization subsystem initialized."
            );


        } catch (RuntimeException exception) {

            http.removeRoute(
                    "GET",
                    PROJECTS_ROUTE
            );

            http.removeRoute(
                    "GET",
                    PROJECT_PERMISSIONS_ROUTE
            );

            this.http = null;

            this.core = null;

            throw exception;
        }
    }


    // ========================================================
    // PROJECT MEMBERSHIP
    // ========================================================

    /**
     * Checks whether a developer belongs to a project.
     *
     * A membership is required independently of the
     * permissions assigned through that membership.
     *
     * The main administrator always has project access.
     *
     * @param session authenticated session
     * @param projectCode project identifier
     */
    public boolean hasProjectAccess(
            Session session,
            String projectCode
    ) {

        if (session == null) {

            return false;
        }


        if (session.administrator()) {

            return true;
        }


        if (session.mustChangePassword()) {

            return false;
        }


        if (session.userId() == null) {

            return false;
        }


        try {

            PermissionSnapshot snapshot =
                    loadPermissionSnapshot(
                            session.userId(),
                            projectCode
                    );


            return snapshot.member;


        } catch (Exception exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Project membership verification failed.",
                    exception
            );

            return false;
        }
    }


    /**
     * Checks membership using a developer ID.
     *
     * Intended for internal administrative workflows.
     */
    public boolean hasProjectAccess(
            int userId,
            String projectCode
    ) {

        if (userId < 1) {

            return false;
        }


        try {

            return loadPermissionSnapshot(
                    userId,
                    projectCode
            ).member;


        } catch (Exception exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Unable to verify project membership.",
                    exception
            );

            return false;
        }
    }


    // ========================================================
    // PERMISSION CHECKING
    // ========================================================

    /**
     * Checks whether an authenticated session has
     * a particular permission inside a project.
     *
     * Example:
     *
     * hasPermission(
     *     session,
     *     "IFMS",
     *     "db:read"
     * );
     *
     * The permission is expanded internally to:
     *
     * proj:IFMS:db:read
     *
     * Project membership is checked automatically.
     */
    public boolean hasPermission(
            Session session,
            String projectCode,
            String permission
    ) {

        if (session == null) {

            return false;
        }


        // --------------------------------------------
        // ADMINISTRATOR OVERRIDE
        // --------------------------------------------

        if (session.administrator()) {

            return true;
        }


        // --------------------------------------------
        // PASSWORD CHANGE RESTRICTION
        // --------------------------------------------

        if (session.mustChangePassword()) {

            return false;
        }


        // --------------------------------------------
        // USER IDENTIFICATION
        // --------------------------------------------

        if (session.userId() == null) {

            return false;
        }


        return hasPermission(
                session.userId(),
                projectCode,
                permission
        );
    }


    /**
     * Checks a permission using a developer ID.
     *
     * This method does not grant administrator privileges.
     *
     * Permission inheritance and wildcard matching
     * are handled internally.
     */
    public boolean hasPermission(
            int userId,
            String projectCode,
            String permission
    ) {

        if (userId < 1) {

            return false;
        }


        String targetPermission;


        try {

            validateProjectCode(projectCode);

            targetPermission =
                    normalizeRequestedPermission(
                            projectCode,
                            permission
                    );

        } catch (IllegalArgumentException exception) {

            return false;
        }


        try {

            PermissionSnapshot snapshot =
                    loadPermissionSnapshot(
                            userId,
                            projectCode
                    );


            // A permission never replaces membership.

            if (!snapshot.member) {

                return false;
            }


            // ----------------------------------------
            // GRANT MATCHING
            // ----------------------------------------

            for (String grant : snapshot.permissions) {

                if (permissionMatches(
                        grant,
                        targetPermission
                )) {

                    return true;
                }
            }


            return false;


        } catch (Exception exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Permission verification failed.",
                    exception
            );

            return false;
        }
    }


    // ========================================================
    // PERMISSION MATCHING
    // ========================================================

    /**
     * Determines whether an assigned permission covers
     * a requested permission.
     *
     * Matching rules:
     *
     * Exact:
     *
     * proj:IFMS:db:read
     *
     *
     * Single-level wildcard:
     *
     * proj:IFMS:db:*
     *
     *
     * Broader wildcard:
     *
     * proj:IFMS:*:*
     *
     *
     * Global project wildcard:
     *
     * proj:*:*
     *
     *
     * Wildcards in the final segment match all remaining
     * permission segments.
     *
     * Wildcards in intermediate segments match one segment.
     */
    private static boolean permissionMatches(
            String grant,
            String requested
    ) {

        if (grant == null || requested == null) {

            return false;
        }


        String[] grantParts =
                grant.toLowerCase(Locale.ROOT).split(":");


        String[] requestedParts =
                requested.toLowerCase(Locale.ROOT).split(":");


        int grantLength =
                grantParts.length;


        int requestedLength =
                requestedParts.length;


        for (int i = 0; i < grantLength; i++) {

            String currentGrant =
                    grantParts[i];


            // ----------------------------------------
            // REST-OF-PATH WILDCARD
            // ----------------------------------------

            if (currentGrant.equals("**")) {

                // ** must be the final segment.

                return i == grantLength - 1
                        && requestedLength >= i;
            }


            // ----------------------------------------
            // FINAL WILDCARD
            // ----------------------------------------

            if (currentGrant.equals("*")
                    && i == grantLength - 1) {

                return requestedLength > i;
            }


            // ----------------------------------------
            // SEGMENT COUNT
            // ----------------------------------------

            if (i >= requestedLength) {

                return false;
            }


            // ----------------------------------------
            // SINGLE SEGMENT MATCH
            // ----------------------------------------

            if (!currentGrant.equals("*")
                    && !currentGrant.equals(
                            requestedParts[i]
                    )) {

                return false;
            }
        }


        return grantLength == requestedLength;
    }


    /**
     * Converts a short permission into a full project code.
     *
     * Example:
     *
     * db:read
     *
     * Becomes:
     *
     * proj:IFMS:db:read
     *
     * A full permission code is accepted only when it
     * explicitly identifies the requested project.
     */
    private static String normalizeRequestedPermission(
            String projectCode,
            String permission
    ) {

        if (permission == null
                || permission.isBlank()) {

            throw new IllegalArgumentException(
                    "Permission cannot be empty."
            );
        }


        String normalized =
                permission.trim();


        if (normalized.contains("*")) {

            throw new IllegalArgumentException(
                    "Requested permissions cannot contain wildcards."
            );
        }


        if (!normalized.matches(
                "[A-Za-z][A-Za-z0-9._-]*(?::[A-Za-z][A-Za-z0-9._-]*){0,7}"
        )) {

            throw new IllegalArgumentException(
                    "Invalid permission format."
            );
        }


        if (normalized.toLowerCase(Locale.ROOT)
                .startsWith("proj:")) {


            String expectedPrefix =
                    "proj:" + projectCode + ":";


            if (!normalized.regionMatches(
                    true,
                    0,
                    expectedPrefix,
                    0,
                    expectedPrefix.length()
            )) {

                throw new IllegalArgumentException(
                        "Permission belongs to another project."
                );
            }


            return normalized;
        }


        return "proj:"
                + projectCode
                + ":"
                + normalized;
    }


    // ========================================================
    // EFFECTIVE PROJECT PERMISSIONS
    // ========================================================

    /**
     * Returns all effective permission grants for a user
     * inside a particular project.
     *
     * The returned values are the actual assigned permission
     * patterns, including wildcards.
     *
     * Example:
     *
     * [
     *     "proj:IFMS:db:read",
     *     "proj:IFMS:db:write",
     *     "proj:IFMS:ws:*"
     * ]
     *
     * This does not expand wildcards into individual actions.
     */
    public Set<String> getProjectPermissions(
            Session session,
            String projectCode
    ) {

        if (session == null) {

            return Set.of();
        }


        if (session.administrator()) {

            return Set.of("*");
        }


        if (session.mustChangePassword()
                || session.userId() == null) {

            return Set.of();
        }


        try {

            PermissionSnapshot snapshot =
                    loadPermissionSnapshot(
                            session.userId(),
                            projectCode
                    );


            if (!snapshot.member) {

                return Set.of();
            }


            return snapshot.permissions;


        } catch (Exception exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Unable to load project permissions.",
                    exception
            );

            return Set.of();
        }
    }


    // ========================================================
    // ACCESSIBLE PROJECTS
    // ========================================================

    /**
     * Returns projects visible to an authenticated user.
     *
     * Main administrator:
     *
     * Receives all active projects.
     *
     * Developer:
     *
     * Receives only projects with an active membership.
     *
     * Project details are returned without database
     * credentials or internal filesystem paths.
     */
    public List<Map<String, Object>> getAccessibleProjects(
            Session session
    ) {

        if (session == null || session.mustChangePassword()) {

            return List.of();
        }


        if (!database.isSystemDatabaseConfigured()) {

            return List.of();
        }


        try {

            if (session.administrator()) {

                return database.querySystem(
                        10000,
                        """
                        SELECT
                            p.ProjectId,
                            p.Code,
                            p.Name,
                            p.ProdPort,
                            p.StagePort,
                            p.ProdContext,
                            p.StageContext,
                            p.RootPage,
                            p.DbName,
                            p.IsActive,
                            p.CreatedAt
                        FROM Projects.Projects p
                        WHERE p.IsActive = 1
                        ORDER BY p.Name
                        """
                );
            }


            if (session.userId() == null) {

                return List.of();
            }


            return database.querySystem(
                    10000,
                    """
                    SELECT DISTINCT
                        p.ProjectId,
                        p.Code,
                        p.Name,
                        p.ProdPort,
                        p.StagePort,
                        p.ProdContext,
                        p.StageContext,
                        p.RootPage,
                        p.DbName,
                        p.IsActive,
                        p.CreatedAt
                    FROM Projects.Projects p
                    INNER JOIN Projects.Memberships m
                        ON m.ProjectId = p.ProjectId
                    WHERE m.UserId = ?
                      AND m.IsActive = 1
                      AND p.IsActive = 1
                    ORDER BY p.Name
                    """,
                    session.userId()
            );


        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Unable to retrieve accessible projects.",
                    exception
            );

            throw exception;
        }
    }


    // ========================================================
    // PERMISSION SNAPSHOT
    // ========================================================

    /**
     * Loads and caches a user's membership and permissions.
     *
     * Membership is obtained independently of permission
     * assignments.
     *
     * LEFT JOIN is important here:
     *
     * A developer may be assigned to a project without
     * having any permissions yet.
     *
     * Such a user can see the project in their project list
     * but cannot use protected project functionality.
     */
    private PermissionSnapshot loadPermissionSnapshot(
            int userId,
            String projectCode
    ) {

        validateProjectCode(projectCode);


        CacheKey key =
                new CacheKey(
                        userId,
                        projectCode.toUpperCase(Locale.ROOT)
                );


        // --------------------------------------------
        // CACHE LOOKUP
        // --------------------------------------------

        long now =
                System.nanoTime();


        CacheEntry cached =
                permissionCache.get(key);


        if (cached != null
                && cached.expiresAtNanos > now) {

            return cached.snapshot;
        }


        // --------------------------------------------
        // DATABASE LOOKUP
        // --------------------------------------------

        List<Map<String, Object>> rows =
                database.querySystem(
                        5000,
                        """
                        SELECT DISTINCT
                            m.MembershipId,
                            permission.Code AS PermissionCode
                        FROM Projects.Memberships m

                        INNER JOIN Projects.Projects project
                            ON project.ProjectId = m.ProjectId

                        LEFT JOIN Auth.RolePermissions rp
                            ON rp.RoleId = m.RoleId

                        LEFT JOIN Auth.Permissions permission
                            ON permission.PermId = rp.PermId

                        WHERE m.UserId = ?
                          AND m.IsActive = 1
                          AND project.Code = ?
                          AND project.IsActive = 1
                        """,
                        userId,
                        projectCode
                );


        // --------------------------------------------
        // SNAPSHOT CONSTRUCTION
        // --------------------------------------------

        boolean member =
                !rows.isEmpty();


        Set<String> permissions =
                new LinkedHashSet<>();


        for (Map<String, Object> row : rows) {

            Object permission =
                    row.get("PermissionCode");


            if (permission == null) {

                continue;
            }


            String code =
                    String.valueOf(permission).trim();


            if (isValidStoredPermission(code)) {

                permissions.add(
                        code
                );
            }
        }


        PermissionSnapshot snapshot =
                new PermissionSnapshot(
                        member,
                        Collections.unmodifiableSet(permissions)
                );


        // --------------------------------------------
        // CACHE MANAGEMENT
        // --------------------------------------------

        if (permissionCache.size() >= MAX_CACHE_ENTRIES) {

            cleanupPermissionCache();

        }


        permissionCache.put(
                key,
                new CacheEntry(
                        snapshot,
                        System.nanoTime() + CACHE_TTL_NANOS
                )
        );


        return snapshot;
    }


    /**
     * Removes expired entries from the permission cache.
     */
    private void cleanupPermissionCache() {

        long now =
                System.nanoTime();


        permissionCache.entrySet().removeIf(
                entry -> entry.getValue().expiresAtNanos <= now
        );


        if (permissionCache.size() >= MAX_CACHE_ENTRIES) {

            permissionCache.clear();
        }
    }


    // ========================================================
    // CACHE INVALIDATION
    // ========================================================

    /**
     * Invalidates every cached permission belonging to a user.
     *
     * Call after:
     *
     * - Changing a user's project memberships.
     * - Changing assigned roles.
     * - Disabling a user.
     * - Removing access.
     */
    public void invalidateUser(
            int userId
    ) {

        permissionCache.keySet().removeIf(
                key -> key.userId == userId
        );
    }


    /**
     * Invalidates cached permissions for one project.
     *
     * Call after:
     *
     * - Project deletion.
     * - Project access restructuring.
     * - Project-related role changes.
     */
    public void invalidateProject(
            String projectCode
    ) {

        if (projectCode == null) {

            return;
        }


        String normalized =
                projectCode.toUpperCase(Locale.ROOT);


        permissionCache.keySet().removeIf(
                key -> key.projectCode.equals(normalized)
        );
    }


    /**
     * Clears the entire permission cache.
     *
     * Call after major role or permission modifications.
     */
    public void invalidateAll() {

        permissionCache.clear();
    }


    // ========================================================
    // PROJECT ACCESS MIDDLEWARE
    // ========================================================

    /**
     * Creates middleware that requires project membership.
     *
     * Example:
     *
     * http.get(
     *     "/api/projects/{projectCode}/info",
     *     ...
     * );
     *
     * Middleware:
     *
     * authorization.requireProjectAccess(
     *     request -> request.pathParam("projectCode")
     * );
     */
    public HTTP.Middleware requireProjectAccess(
            Function<HTTP.Request, String> projectResolver
    ) {

        if (projectResolver == null) {

            throw new IllegalArgumentException(
                    "Project resolver cannot be null."
            );
        }


        return (request, next) -> {


            // ----------------------------------------
            // AUTHENTICATION
            // ----------------------------------------

            Session session =
                    authentication.currentSession(request);


            if (session == null) {

                return unauthorized();
            }


            if (session.mustChangePassword()) {

                return passwordChangeRequired();
            }


            // ----------------------------------------
            // PROJECT RESOLUTION
            // ----------------------------------------

            String projectCode =
                    resolveProjectCode(
                            request,
                            projectResolver
                    );


            if (projectCode == null) {

                return HTTP.Response.json(
                        400,
                        Map.of(
                                "error",
                                "invalid_project"
                        )
                );
            }


            // ----------------------------------------
            // MEMBERSHIP
            // ----------------------------------------

            if (!hasProjectAccess(
                    session,
                    projectCode
            )) {

                return forbidden(
                        "project_access_denied"
                );
            }


            return next.handle(request);
        };
    }


    // ========================================================
    // PROJECT PERMISSION MIDDLEWARE
    // ========================================================

    /**
     * Creates middleware requiring a specific project
     * permission.
     *
     * Example:
     *
     * authorization.requireProjectPermission(
     *     request -> request.pathParam("projectCode"),
     *     "db:write"
     * );
     *
     * The permission is checked against the project's
     * effective grants.
     */
    public HTTP.Middleware requireProjectPermission(
            Function<HTTP.Request, String> projectResolver,
            String permission
    ) {

        if (projectResolver == null) {

            throw new IllegalArgumentException(
                    "Project resolver cannot be null."
            );
        }


        if (permission == null || permission.isBlank()) {

            throw new IllegalArgumentException(
                    "Permission is required."
            );
        }


        return (request, next) -> {


            // ----------------------------------------
            // AUTHENTICATION
            // ----------------------------------------

            Session session =
                    authentication.currentSession(request);


            if (session == null) {

                return unauthorized();
            }


            if (session.mustChangePassword()) {

                return passwordChangeRequired();
            }


            // ----------------------------------------
            // PROJECT RESOLUTION
            // ----------------------------------------

            String projectCode =
                    resolveProjectCode(
                            request,
                            projectResolver
                    );


            if (projectCode == null) {

                return HTTP.Response.json(
                        400,
                        Map.of(
                                "error",
                                "invalid_project"
                        )
                );
            }


            // ----------------------------------------
            // PERMISSION CHECK
            // ----------------------------------------

            if (!hasPermission(
                    session,
                    projectCode,
                    permission
            )) {

                return forbidden(
                        "permission_denied"
                );
            }


            return next.handle(request);
        };
    }


    // ========================================================
    // ADMINISTRATOR MIDDLEWARE
    // ========================================================

    /**
     * Creates middleware requiring the main administrator.
     *
     * Developer roles can never satisfy this requirement.
     *
     * Localhost restriction is also checked.
     */
    public HTTP.Middleware requireAdministrator() {

        return (request, next) -> {


            Session session =
                    authentication.currentSession(request);


            if (session == null
                    || !session.administrator()) {

                return forbidden(
                        "administrator_required"
                );
            }


            if (request.remoteAddress() == null
                    || request.remoteAddress().getAddress() == null
                    || !request.remoteAddress()
                            .getAddress()
                            .isLoopbackAddress()) {

                return forbidden(
                        "local_administrator_required"
                );
            }


            return next.handle(request);
        };
    }


    // ========================================================
    // PROJECT CODE RESOLUTION
    // ========================================================

    /**
     * Safely resolves and validates a project code
     * from an HTTP request.
     */
    private static String resolveProjectCode(
            HTTP.Request request,
            Function<HTTP.Request, String> resolver
    ) {

        try {

            String projectCode =
                    resolver.apply(request);


            validateProjectCode(projectCode);


            return projectCode;


        } catch (Exception exception) {

            return null;
        }
    }


    // ========================================================
    // ACCESSIBLE PROJECTS ENDPOINT
    // ========================================================

    /**
     * Handles GET /api/authorization/projects.
     *
     * Returns all active projects for the administrator,
     * or only projects with membership for a developer.
     */
    private HTTP.Response handleAccessibleProjects(
            HTTP.Request request
    ) {

        Session session =
                authentication.currentSession(request);


        if (session == null) {

            return unauthorized();
        }


        if (session.mustChangePassword()) {

            return passwordChangeRequired();
        }


        try {

            List<Map<String, Object>> projects =
                    getAccessibleProjects(session);


            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "projects",
                            projects
                    )
            );


        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Accessible projects request failed.",
                    exception
            );


            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "authorization_unavailable"
                    )
            );
        }
    }


    // ========================================================
    // PROJECT PERMISSIONS ENDPOINT
    // ========================================================

    /**
     * Handles:
     *
     * GET /api/authorization/projects/{projectCode}/permissions
     *
     * Returns effective permission grants.
     *
     * The administrator receives a wildcard indicator.
     */
    private HTTP.Response handleProjectPermissions(
            HTTP.Request request
    ) {

        Session session =
                authentication.currentSession(request);


        if (session == null) {

            return unauthorized();
        }


        if (session.mustChangePassword()) {

            return passwordChangeRequired();
        }


        String projectCode =
                request.pathParam("projectCode");


        try {

            validateProjectCode(projectCode);


            if (session.administrator()) {

                return HTTP.Response.json(
                        Map.of(
                                "success",
                                true,
                                "project",
                                projectCode,
                                "administrator",
                                true,
                                "permissions",
                                List.of("*")
                        )
                );
            }


            PermissionSnapshot snapshot =
                    loadPermissionSnapshot(
                            session.userId(),
                            projectCode
                    );


            if (!snapshot.member) {

                return forbidden(
                        "project_access_denied"
                );
            }


            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "project",
                            projectCode,
                            "administrator",
                            false,
                            "permissions",
                            snapshot.permissions
                    )
            );


        } catch (IllegalArgumentException exception) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_project"
                    )
            );

        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Project permission lookup failed.",
                    exception
            );


            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "authorization_unavailable"
                    )
            );
        }
    }


    // ========================================================
    // RESPONSE HELPERS
    // ========================================================

    private static HTTP.Response unauthorized() {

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


    private static HTTP.Response forbidden(
            String error
    ) {

        return HTTP.Response.json(
                403,
                Map.of(
                        "error",
                        error,
                        "message",
                        "You do not have permission to access this resource."
                )
        );
    }


    private static HTTP.Response passwordChangeRequired() {

        return HTTP.Response.json(
                403,
                Map.of(
                        "error",
                        "password_change_required",
                        "message",
                        "Change your password before accessing this resource."
                )
        );
    }


    // ========================================================
    // DATABASE PERMISSION VALIDATION
    // ========================================================

    /**
     * Validates a permission code loaded from the database.
     *
     * Stored permissions may contain wildcard segments.
     *
     * Examples:
     *
     * proj:IFMS:db:read
     * proj:IFMS:db:*
     * proj:IFMS:*:*
     * proj:*:*
     *
     * Malformed database values are ignored.
     */
    private static boolean isValidStoredPermission(
            String permission
    ) {

        if (permission == null
                || permission.isBlank()
                || permission.length() > 200) {

            return false;
        }


        String[] parts =
                permission.split(":", -1);


        if (parts.length < 2
                || parts.length > 10) {

            return false;
        }


        for (int i = 0; i < parts.length; i++) {

            String segment =
                    parts[i];


            if (segment.isBlank()) {

                return false;
            }


            if (segment.equals("*")) {

                continue;
            }


            if (segment.equals("**")) {

                if (i != parts.length - 1) {

                    return false;
                }

                continue;
            }


            if (!segment.matches(
                    "[A-Za-z][A-Za-z0-9._-]{0,63}"
            )) {

                return false;
            }
        }


        return true;
    }


    // ========================================================
    // PROJECT VALIDATION
    // ========================================================

    private static void validateProjectCode(
            String projectCode
    ) {

        if (projectCode == null
                || !projectCode.matches(
                        "[A-Za-z][A-Za-z0-9_]{2,30}"
                )) {

            throw new IllegalArgumentException(
                    "Invalid project code."
            );
        }
    }


    // ========================================================
    // CACHE DATA STRUCTURES
    // ========================================================

    private record CacheKey(

            int userId,

            String projectCode

    ) {}


    private record CacheEntry(

            PermissionSnapshot snapshot,

            long expiresAtNanos

    ) {}


    private record PermissionSnapshot(

            boolean member,

            Set<String> permissions

    ) {}


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    /**
     * Returns whether Authorization is running.
     */
    public boolean isRunning() {

        return running;
    }


    /**
     * Returns the current number of cached permission entries.
     */
    public int getCacheSize() {

        return permissionCache.size();
    }


    private void ensureRunning() {

        if (!running) {

            throw new IllegalStateException(
                    "Authorization subsystem is not running."
            );
        }
    }


    // ========================================================
    // SUBSYSTEM SHUTDOWN
    // ========================================================

    /**
     * Stops Authorization.
     *
     * Removes registered routes and clears permission caches.
     *
     * Authentication and Database are owned by Core and
     * are stopped independently.
     */
    @Override
    public synchronized void stop() {

        if (!running) {

            return;
        }


        LOGGER.info(
                "Stopping Jali Authorization subsystem."
        );


        if (http != null) {

            http.removeRoute(
                    "GET",
                    PROJECTS_ROUTE
            );

            http.removeRoute(
                    "GET",
                    PROJECT_PERMISSIONS_ROUTE
            );
        }


        invalidateAll();


        this.http = null;

        this.core = null;


        running = false;


        LOGGER.info(
                "Jali Authorization subsystem stopped."
        );
    }


    @Override
    public void close() {

        stop();
    }

}