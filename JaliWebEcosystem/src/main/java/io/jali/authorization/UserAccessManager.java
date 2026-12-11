package io.jali.authorization;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;
import io.jali.projects.Projects;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Administrative developer-account and project-access management.
 *
 * <p>The main administrator remains configuration-backed and local-only.
 * This service manages only database-backed developer identities. Project
 * membership and role grants are written to the existing Auth/Projects RBAC
 * tables; Authorization remains the enforcement authority for protected
 * project APIs.</p>
 *
 * <p>Users are deactivated instead of physically deleted. This preserves
 * references held by audit and deployment history while revoking their
 * active sessions immediately.</p>
 *
 * <p>All administrative routes require the authenticated local main
 * administrator and a same-origin local-panel request. No client-supplied
 * user ID or role assignment is trusted without a corresponding database
 * check.</p>
 */
public final class UserAccessManager implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(UserAccessManager.class.getName());

    private static final Pattern USERNAME_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{2,79}");

    private static final Pattern ROLE_NAME_PATTERN =
            Pattern.compile("[A-Za-z][A-Za-z0-9 _.-]{1,79}");

    private static final int MAX_PERMISSION_CODES = 100;
    private static final String PROJECT_ACCESS_ROLE_PREFIX = "JALI_PROJECT_ACCESS_P";

    private static final String USERS_ROUTE = "/api/admin/users";
    private static final String USER_ROUTE = "/api/admin/users/{userId}";
    private static final String USER_PASSWORD_ROUTE = "/api/admin/users/{userId}/password";
    private static final String ROLES_ROUTE = "/api/admin/access/roles";
    private static final String ROLE_ROUTE = "/api/admin/access/roles/{roleId}";
    private static final String PROJECT_MEMBERS_ROUTE = "/api/admin/projects/{projectCode}/members";
    private static final String PROJECT_MEMBER_ROUTE = "/api/admin/projects/{projectCode}/members/{userId}";
    private static final String SELF_PASSWORD_ROUTE = "/api/auth/change-password";

    private final Database database;
    private final Authentication authentication;
    private final Authorization authorization;
    private final Projects projects;
    private final AuditLog auditLog;

    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile Core core;
    private volatile HTTP http;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    public UserAccessManager(
            Database database,
            Authentication authentication,
            Authorization authorization,
            Projects projects,
            AuditLog auditLog
    ) {
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.auditLog = Objects.requireNonNull(auditLog, "AuditLog is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (!database.isRunning() || !authentication.isRunning()
                || !authorization.isRunning() || !projects.isRunning()
                || !auditLog.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "Database, Authentication, Authorization, Projects and AuditLog "
                            + "must be started before UserAccessManager."
            );
        }

        this.core = core;
        HTTP shared = core.http();
        List<RouteRegistration> added = new ArrayList<>();
        try {
            register(shared, added, "GET", USERS_ROUTE, this::handleListUsers);
            register(shared, added, "POST", USERS_ROUTE, this::handleCreateUser);
            register(shared, added, "GET", USER_ROUTE, this::handleGetUser);
            register(shared, added, "PUT", USER_ROUTE, this::handleUpdateUser);
            register(shared, added, "POST", USER_PASSWORD_ROUTE, this::handleResetUserPassword);

            register(shared, added, "GET", ROLES_ROUTE, this::handleListRoles);
            register(shared, added, "POST", ROLES_ROUTE, this::handleCreateRole);
            register(shared, added, "PUT", ROLE_ROUTE, this::handleUpdateRole);

            register(shared, added, "GET", PROJECT_MEMBERS_ROUTE, this::handleListProjectMembers);
            register(shared, added, "PUT", PROJECT_MEMBER_ROUTE, this::handleSetProjectMember);
            register(shared, added, "DELETE", PROJECT_MEMBER_ROUTE, this::handleRemoveProjectMember);

            register(shared, added, "POST", SELF_PASSWORD_ROUTE, this::handleChangeOwnPassword);

            this.http = shared;
            this.registeredRoutes = List.copyOf(added);
            LOGGER.info("Developer user and project access management registered.");
        } catch (RuntimeException exception) {
            removeRoutes(shared, added);
            this.http = null;
            this.core = null;
            this.registeredRoutes = List.of();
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
            removeRoutes(shared, registeredRoutes);
        }
        registeredRoutes = List.of();
        core = null;
    }

    public boolean isRunning() {
        return running.get();
    }

    // ---------------------------------------------------------------------
    // Developer accounts
    // ---------------------------------------------------------------------

    private HTTP.Response handleListUsers(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        try {
            List<Map<String, Object>> rows = database.querySystem(
                    10000,
                    """
                    SELECT
                        u.UserId,
                        u.Username,
                        u.DisplayName,
                        u.IsActive,
                        u.MustChangePassword,
                        u.CreatedAt,
                        u.UpdatedAt,
                        u.LastLoginAt,
                        (SELECT COUNT(*)
                         FROM Projects.Memberships m
                         WHERE m.UserId = u.UserId AND m.IsActive = 1) AS ProjectCount,
                        (SELECT COUNT(*)
                         FROM Auth.UserTokens t
                         WHERE t.UserId = u.UserId
                           AND t.IsRevoked = 0
                           AND t.ExpiresAt > SYSUTCDATETIME()) AS ActiveSessionCount
                    FROM Auth.Users u
                    ORDER BY u.Username
                    """
            );
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "users", rows,
                    "count", rows.size()
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Could not list developer accounts.", exception);
            return serviceUnavailable("users_unavailable", "Developer accounts could not be loaded.");
        }
    }

    private HTTP.Response handleCreateUser(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);

        CreateUserInput input;
        try {
            input = request.json(CreateUserInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_user_request", "A valid JSON developer-account request is required.");
        }
        if (input == null) return badRequest("invalid_user_request", "A developer-account request is required.");

        String username = trim(input.username());
        String displayName = trim(input.displayName());
        if (username == null || !USERNAME_PATTERN.matcher(username).matches()) {
            return badRequest("invalid_username", "Username must be 3–80 characters and contain only letters, numbers, dots, underscores or hyphens.");
        }
        if (displayName == null || displayName.length() > 120) {
            return badRequest("invalid_display_name", "Display name is required and must not exceed 120 characters.");
        }
        String lengthError = Authentication.newPasswordLengthError(input.password());
        if (lengthError != null) {
            return badRequest("invalid_password", lengthError);
        }

        try {
            List<Map<String, Object>> duplicate = database.querySystem(
                    1,
                    "SELECT UserId FROM Auth.Users WHERE Username = ?",
                    username
            );
            if (!duplicate.isEmpty()) {
                return conflict("username_already_exists", "That username is already registered.");
            }

            char[] password = input.password().toCharArray();
            String hash;
            try {
                hash = Authentication.hashPassword(password);
            } finally {
                java.util.Arrays.fill(password, '\0');
            }

            List<Map<String, Object>> inserted = database.querySystem(
                    1,
                    """
                    INSERT INTO Auth.Users
                    (
                        Username, DisplayName, PassHash,
                        MustChangePassword, IsActive, CreatedAt
                    )
                    OUTPUT INSERTED.UserId AS UserId
                    VALUES (?, ?, ?, ?, 1, SYSUTCDATETIME())
                    """,
                    username,
                    displayName,
                    hash,
                    Boolean.TRUE.equals(input.mustChangePassword()) ? 1 : 0
            );
            if (inserted.isEmpty()) {
                return serviceUnavailable("user_creation_failed", "SQL Server did not return the new user ID.");
            }

            int userId = number(inserted.get(0).get("UserId"), -1);
            recordSecurity(actor, request, "DEVELOPER_USER_CREATED", "SUCCESS",
                    Map.of("targetUserId", userId, "username", username));

            return HTTP.Response.json(201, Map.of(
                    "success", true,
                    "userId", userId,
                    "username", username,
                    "displayName", displayName,
                    "isActive", true,
                    "mustChangePassword", Boolean.TRUE.equals(input.mustChangePassword()),
                    "message", "Developer account created. Assign project access before the developer can work."
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Developer-account creation failed.", exception);
            if (isUniqueConstraintFailure(exception)) {
                return conflict("username_already_exists", "That username is already registered.");
            }
            recordSecurity(actor, request, "DEVELOPER_USER_CREATED", "FAILED",
                    Map.of("username", username));
            return serviceUnavailable("user_creation_failed", "The developer account could not be created.");
        }
    }

    private HTTP.Response handleGetUser(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        int userId = pathId(request, "userId");
        if (userId < 1) return badRequest("invalid_user_id", "A valid user ID is required.");

        try {
            List<Map<String, Object>> rows = database.querySystem(
                    1,
                    """
                    SELECT UserId, Username, DisplayName, IsActive,
                           MustChangePassword, CreatedAt, UpdatedAt, LastLoginAt
                    FROM Auth.Users
                    WHERE UserId = ?
                    """,
                    userId
            );
            if (rows.isEmpty()) return notFound("user_not_found", "The developer account does not exist.");

            List<Map<String, Object>> permissionRows = database.querySystem(
                    5000,
                    """
                    SELECT
                        p.Code AS ProjectCode,
                        p.Name AS ProjectName,
                        m.RoleId,
                        r.RoleName,
                        m.IsActive,
                        m.CreatedAt,
                        permission.Code AS PermissionCode
                    FROM Projects.Memberships m
                    INNER JOIN Projects.Projects p ON p.ProjectId = m.ProjectId
                    INNER JOIN Auth.Roles r ON r.RoleId = m.RoleId
                    LEFT JOIN Auth.RolePermissions rp ON rp.RoleId = m.RoleId
                    LEFT JOIN Auth.Permissions permission ON permission.PermId = rp.PermId
                    WHERE m.UserId = ?
                    ORDER BY p.Name, permission.Code
                    """,
                    userId
            );

            Map<String, Map<String, Object>> grouped = new LinkedHashMap<>();
            Map<String, LinkedHashSet<String>> grantsByProject = new LinkedHashMap<>();
            for (Map<String, Object> row : permissionRows) {
                String code = String.valueOf(row.get("ProjectCode"));
                Map<String, Object> membership = grouped.get(code);
                if (membership == null) {
                    membership = new LinkedHashMap<>();
                    membership.put("ProjectCode", row.get("ProjectCode"));
                    membership.put("ProjectName", row.get("ProjectName"));
                    membership.put("RoleId", row.get("RoleId"));
                    membership.put("RoleName", row.get("RoleName"));
                    membership.put("IsActive", row.get("IsActive"));
                    membership.put("CreatedAt", row.get("CreatedAt"));
                    grouped.put(code, membership);
                    grantsByProject.put(code, new LinkedHashSet<>());
                }
                Object permissionCode = row.get("PermissionCode");
                if (permissionCode != null) grantsByProject.get(code).add(String.valueOf(permissionCode));
            }
            List<Map<String, Object>> memberships = new ArrayList<>();
            for (Map.Entry<String, Map<String, Object>> entry : grouped.entrySet()) {
                Map<String, Object> membership = entry.getValue();
                membership.put("permissions", List.copyOf(grantsByProject.get(entry.getKey())));
                memberships.add(membership);
            }

            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "user", rows.get(0),
                    "memberships", memberships
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Could not load developer-account details.", exception);
            return serviceUnavailable("user_detail_unavailable", "Developer-account details could not be loaded.");
        }
    }

    private HTTP.Response handleUpdateUser(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        int userId = pathId(request, "userId");
        if (userId < 1) return badRequest("invalid_user_id", "A valid user ID is required.");

        UpdateUserInput input;
        try {
            input = request.json(UpdateUserInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_user_request", "A valid JSON user update is required.");
        }
        if (input == null) return badRequest("invalid_user_request", "A user update is required.");
        String displayName = trim(input.displayName());
        if (displayName == null || displayName.length() > 120) {
            return badRequest("invalid_display_name", "Display name is required and must not exceed 120 characters.");
        }

        boolean active = !Boolean.FALSE.equals(input.isActive());
        try {
            int affected = database.updateSystem(
                    """
                    UPDATE Auth.Users
                    SET DisplayName = ?,
                        IsActive = ?,
                        UpdatedAt = SYSUTCDATETIME()
                    WHERE UserId = ?
                    """,
                    displayName,
                    active ? 1 : 0,
                    userId
            );
            if (affected != 1) return notFound("user_not_found", "The developer account does not exist.");
            if (!active) authentication.revokeAllDeveloperSessions(userId);

            recordSecurity(actor, request, active ? "DEVELOPER_USER_UPDATED" : "DEVELOPER_USER_DEACTIVATED",
                    "SUCCESS", Map.of("targetUserId", userId, "isActive", active));
            authorization.invalidateUser(userId);
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "userId", userId,
                    "displayName", displayName,
                    "isActive", active,
                    "sessionsRevoked", !active
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Developer-account update failed.", exception);
            return serviceUnavailable("user_update_failed", "The developer account could not be updated.");
        }
    }

    private HTTP.Response handleResetUserPassword(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        int userId = pathId(request, "userId");
        if (userId < 1) return badRequest("invalid_user_id", "A valid user ID is required.");

        ResetPasswordInput input;
        try {
            input = request.json(ResetPasswordInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_password_request", "A valid password-reset request is required.");
        }
        String lengthError = Authentication.newPasswordLengthError(input == null ? null : input.password());
        if (lengthError != null) {
            return badRequest("invalid_password", lengthError);
        }

        try {
            if (database.querySystem(1, "SELECT UserId FROM Auth.Users WHERE UserId = ?", userId).isEmpty()) {
                return notFound("user_not_found", "The developer account does not exist.");
            }
            char[] password = input.password().toCharArray();
            String hash;
            try {
                hash = Authentication.hashPassword(password);
            } finally {
                java.util.Arrays.fill(password, '\0');
            }
            database.transactionSystem(transaction -> {
                transaction.update(
                        """
                        UPDATE Auth.Users
                        SET PassHash = ?, MustChangePassword = ?, UpdatedAt = SYSUTCDATETIME()
                        WHERE UserId = ?
                        """,
                        hash,
                        Boolean.TRUE.equals(input.mustChangePassword()) ? 1 : 0,
                        userId
                );
                transaction.update(
                        "UPDATE Auth.UserTokens SET IsRevoked = 1 WHERE UserId = ? AND IsRevoked = 0",
                        userId
                );
                return null;
            });
            authentication.revokeAllDeveloperSessions(userId);
            authorization.invalidateUser(userId);
            recordSecurity(actor, request, "DEVELOPER_PASSWORD_RESET", "SUCCESS",
                    Map.of("targetUserId", userId));
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "userId", userId,
                    "sessionsRevoked", true,
                    "mustChangePassword", Boolean.TRUE.equals(input.mustChangePassword()),
                    "message", "Password reset. The developer must sign in again."
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Developer password reset failed.", exception);
            return serviceUnavailable("password_reset_failed", "The developer password could not be reset.");
        }
    }

    // ---------------------------------------------------------------------
    // Roles and permission catalog
    // ---------------------------------------------------------------------

    private HTTP.Response handleListRoles(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        try {
            List<Map<String, Object>> roleRows = database.querySystem(
                    1000,
                    "SELECT RoleId, RoleName, Description, IsSystemRole, CreatedAt FROM Auth.Roles WHERE RoleName NOT LIKE N'JALI_PROJECT_ACCESS_P%' ORDER BY IsSystemRole DESC, RoleName"
            );
            List<Map<String, Object>> permissionRows = database.querySystem(
                    1000,
                    "SELECT PermId, Code, Description FROM Auth.Permissions ORDER BY Code"
            );
            List<Map<String, Object>> roles = new ArrayList<>();
            for (Map<String, Object> row : roleRows) {
                int roleId = number(row.get("RoleId"), -1);
                List<Map<String, Object>> grants = database.querySystem(
                        1000,
                        """
                        SELECT p.Code, p.Description
                        FROM Auth.RolePermissions rp
                        INNER JOIN Auth.Permissions p ON p.PermId = rp.PermId
                        WHERE rp.RoleId = ?
                        ORDER BY p.Code
                        """,
                        roleId
                );
                Map<String, Object> role = new LinkedHashMap<>(row);
                role.put("permissions", grants.stream().map(g -> g.get("Code")).toList());
                roles.add(role);
            }
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "roles", roles,
                    "permissions", permissionRows
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Could not load RBAC roles and permission catalog.", exception);
            return serviceUnavailable("roles_unavailable", "Roles and permissions could not be loaded.");
        }
    }

    private HTTP.Response handleCreateRole(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        RoleInput input;
        try {
            input = request.json(RoleInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_role_request", "A valid role request is required.");
        }
        if (input == null) return badRequest("invalid_role_request", "A role definition is required.");
        String name = trim(input.roleName());
        String description = trim(input.description());
        if (name == null || !ROLE_NAME_PATTERN.matcher(name).matches()) {
            return badRequest("invalid_role_name", "Role name must be 2–80 characters and begin with a letter.");
        }
        if (description != null && description.length() > 500) {
            return badRequest("invalid_role_description", "Role description cannot exceed 500 characters.");
        }
        try {
            List<Integer> permissionIds = resolvePermissionIds(input.permissionCodes());
            return createRole(actor, request, name, description, permissionIds);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_role_permissions", exception.getMessage());
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Role creation failed.", exception);
            if (isUniqueConstraintFailure(exception)) return conflict("role_already_exists", "A role with that name already exists.");
            return serviceUnavailable("role_creation_failed", "The role could not be created.");
        }
    }

    private HTTP.Response createRole(
            Session actor,
            HTTP.Request request,
            String name,
            String description,
            List<Integer> permissionIds
    ) {
        int roleId = database.transactionSystem(transaction -> {
            List<Map<String, Object>> inserted = transaction.query(
                    1,
                    """
                    INSERT INTO Auth.Roles(RoleName, Description, IsSystemRole, CreatedAt)
                    OUTPUT INSERTED.RoleId AS RoleId
                    VALUES (?, ?, 0, SYSUTCDATETIME())
                    """,
                    name,
                    description
            );
            if (inserted.isEmpty()) throw new IllegalStateException("SQL Server did not return the new RoleId.");
            int id = number(inserted.get(0).get("RoleId"), -1);
            for (Integer permissionId : permissionIds) {
                transaction.update(
                        "INSERT INTO Auth.RolePermissions(RoleId, PermId, GrantedAt) VALUES (?, ?, SYSUTCDATETIME())",
                        id,
                        permissionId
                );
            }
            return id;
        });
        authorization.invalidateAll();
        recordSecurity(actor, request, "PROJECT_ROLE_CREATED", "SUCCESS",
                Map.of("roleId", roleId, "roleName", name, "permissionCount", permissionIds.size()));
        return HTTP.Response.json(201, Map.of(
                "success", true,
                "roleId", roleId,
                "roleName", name,
                "permissionCount", permissionIds.size()
        ));
    }

    private HTTP.Response handleUpdateRole(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        int roleId = pathId(request, "roleId");
        if (roleId < 1) return badRequest("invalid_role_id", "A valid role ID is required.");
        RoleInput input;
        try {
            input = request.json(RoleInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_role_request", "A valid role update is required.");
        }
        if (input == null) return badRequest("invalid_role_request", "A role update is required.");
        String name = trim(input.roleName());
        String description = trim(input.description());
        if (name == null || !ROLE_NAME_PATTERN.matcher(name).matches()) {
            return badRequest("invalid_role_name", "Role name must be 2–80 characters and begin with a letter.");
        }
        if (description != null && description.length() > 500) {
            return badRequest("invalid_role_description", "Role description cannot exceed 500 characters.");
        }
        try {
            List<Integer> permissionIds = resolvePermissionIds(input.permissionCodes());
            database.transactionSystem(transaction -> {
                List<Map<String, Object>> roleRows = transaction.query(
                        1,
                        "SELECT IsSystemRole FROM Auth.Roles WHERE RoleId = ?",
                        roleId
                );
                if (roleRows.isEmpty()) throw new MissingRecordException("role_not_found");
                if (asBoolean(roleRows.get(0).get("IsSystemRole"))) throw new ProtectedRoleException();
                transaction.update(
                        "UPDATE Auth.Roles SET RoleName = ?, Description = ? WHERE RoleId = ? AND IsSystemRole = 0",
                        name,
                        description,
                        roleId
                );
                transaction.update("DELETE FROM Auth.RolePermissions WHERE RoleId = ?", roleId);
                for (Integer permissionId : permissionIds) {
                    transaction.update(
                            "INSERT INTO Auth.RolePermissions(RoleId, PermId, GrantedAt) VALUES (?, ?, SYSUTCDATETIME())",
                            roleId,
                            permissionId
                    );
                }
                return null;
            });
            authorization.invalidateAll();
            recordSecurity(actor, request, "PROJECT_ROLE_UPDATED", "SUCCESS",
                    Map.of("roleId", roleId, "roleName", name, "permissionCount", permissionIds.size()));
            return HTTP.Response.json(200, Map.of("success", true, "roleId", roleId, "roleName", name, "permissionCount", permissionIds.size()));
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_role_permissions", exception.getMessage());
        } catch (MissingRecordException exception) {
            return notFound("role_not_found", "The role does not exist.");
        } catch (ProtectedRoleException exception) {
            return conflict("system_role_read_only", "Built-in system roles cannot be modified. Create a custom role instead.");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Role update failed.", exception);
            if (isUniqueConstraintFailure(exception)) return conflict("role_already_exists", "A role with that name already exists.");
            return serviceUnavailable("role_update_failed", "The role could not be updated.");
        }
    }

    private List<Integer> resolvePermissionIds(List<String> codes) {
        if (codes == null) return List.of();
        if (codes.size() > MAX_PERMISSION_CODES) {
            throw new IllegalArgumentException("A role cannot contain more than " + MAX_PERMISSION_CODES + " permissions.");
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String code : codes) {
            if (code == null || code.isBlank() || code.length() > 180) {
                throw new IllegalArgumentException("Every permission must be a valid catalog entry.");
            }
            String normalized = code.trim();
            if (!normalized.matches("proj:[A-Za-z0-9_*.-]+:[A-Za-z][A-Za-z0-9._-]*:[A-Za-z][A-Za-z0-9._-]*")) {
                throw new IllegalArgumentException("Invalid permission code: " + normalized);
            }
            unique.add(normalized);
        }
        if (unique.isEmpty()) return List.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(unique.size(), "?"));
        List<Object> parameters = new ArrayList<>(unique);
        List<Map<String, Object>> rows = database.querySystem(
                1000,
                "SELECT PermId, Code FROM Auth.Permissions WHERE Code IN (" + placeholders + ")",
                parameters.toArray()
        );
        if (rows.size() != unique.size()) {
            Set<String> found = new LinkedHashSet<>();
            for (Map<String, Object> row : rows) found.add(String.valueOf(row.get("Code")));
            unique.removeAll(found);
            throw new IllegalArgumentException("Unknown permission code(s): " + String.join(", ", unique));
        }
        List<Integer> ids = new ArrayList<>();
        for (Map<String, Object> row : rows) ids.add(number(row.get("PermId"), -1));
        return List.copyOf(ids);
    }

    // ---------------------------------------------------------------------
    // Project membership assignment
    // ---------------------------------------------------------------------

    private HTTP.Response handleListProjectMembers(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        String projectCode = safeProjectCode(request.pathParam("projectCode"));
        if (projectCode == null) return badRequest("invalid_project_code", "A valid project code is required.");
        try {
            List<Map<String, Object>> projectRows = database.querySystem(
                    1,
                    "SELECT ProjectId, Code, Name FROM Projects.Projects WHERE Code = ? AND IsActive = 1",
                    projectCode
            );
            if (projectRows.isEmpty()) return notFound("project_not_found", "The project does not exist or is archived.");
            int projectId = number(projectRows.get(0).get("ProjectId"), -1);
            List<Map<String, Object>> members = database.querySystem(
                    10000,
                    """
                    SELECT
                        u.UserId,
                        u.Username,
                        u.DisplayName,
                        u.IsActive AS UserIsActive,
                        m.RoleId,
                        r.RoleName,
                        m.IsActive AS MembershipIsActive,
                        m.CreatedAt AS MembershipCreatedAt
                    FROM Auth.Users u
                    LEFT JOIN Projects.Memberships m
                        ON m.UserId = u.UserId AND m.ProjectId = ?
                    LEFT JOIN Auth.Roles r ON r.RoleId = m.RoleId
                    ORDER BY u.Username
                    """,
                    projectId
            );
            List<Map<String, Object>> roles = database.querySystem(
                    1000,
                    "SELECT RoleId, RoleName, Description, IsSystemRole FROM Auth.Roles WHERE RoleName NOT LIKE N'JALI_PROJECT_ACCESS_P%' ORDER BY IsSystemRole DESC, RoleName"
            );
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "project", projectRows.get(0),
                    "members", members,
                    "roles", roles
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Could not list project members.", exception);
            return serviceUnavailable("project_members_unavailable", "Project access assignments could not be loaded.");
        }
    }

    private HTTP.Response handleSetProjectMember(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        String projectCode = safeProjectCode(request.pathParam("projectCode"));
        int userId = pathId(request, "userId");
        if (projectCode == null || userId < 1) return badRequest("invalid_membership", "A valid project code and user ID are required.");

        MembershipInput input;
        try {
            input = request.json(MembershipInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_membership", "A valid project access profile is required.");
        }
        if (input == null) return badRequest("invalid_membership", "A project access profile is required.");

        // The current database schema intentionally stores one membership role
        // per user/project. For independent project profiles, Jali creates a
        // private managed role for this exact user/project pair and assigns
        // that role to the existing membership row. No schema migration is
        // required, and no grants can bleed into another project.
        if (input.permissionCodes() != null) {
            return handleSetProjectPermissionProfile(request, actor, projectCode, userId, input);
        }

        if (input.roleId() == null || input.roleId() < 1) {
            return badRequest("invalid_role", "Select a reusable role or send a project permission profile.");
        }
        boolean active = !Boolean.FALSE.equals(input.isActive());

        try {
            MembershipResult result = database.transactionSystem(transaction -> {
                List<Map<String, Object>> projectRows = transaction.query(
                        1,
                        "SELECT ProjectId FROM Projects.Projects WHERE Code = ? AND IsActive = 1",
                        projectCode
                );
                if (projectRows.isEmpty()) throw new MissingRecordException("project_not_found");
                int projectId = number(projectRows.get(0).get("ProjectId"), -1);

                List<Map<String, Object>> userRows = transaction.query(
                        1,
                        "SELECT UserId, Username, IsActive FROM Auth.Users WHERE UserId = ?",
                        userId
                );
                if (userRows.isEmpty()) throw new MissingRecordException("user_not_found");
                if (!asBoolean(userRows.get(0).get("IsActive"))) throw new InactiveUserException();

                List<Map<String, Object>> roleRows = transaction.query(
                        1,
                        "SELECT RoleId, RoleName FROM Auth.Roles WHERE RoleId = ? AND RoleName NOT LIKE N'JALI_PROJECT_ACCESS_P%'",
                        input.roleId()
                );
                if (roleRows.isEmpty()) throw new MissingRecordException("role_not_found");

                List<Map<String, Object>> existing = transaction.query(
                        1,
                        "SELECT MembershipId FROM Projects.Memberships WHERE ProjectId = ? AND UserId = ?",
                        projectId,
                        userId
                );
                if (existing.isEmpty()) {
                    transaction.update(
                            """
                            INSERT INTO Projects.Memberships
                                (ProjectId, UserId, RoleId, IsActive, CreatedAt, CreatedBy)
                            VALUES (?, ?, ?, ?, SYSUTCDATETIME(), ?)
                            """,
                            projectId, userId, input.roleId(), active ? 1 : 0, actor.userId()
                    );
                } else {
                    transaction.update(
                            "UPDATE Projects.Memberships SET RoleId = ?, IsActive = ? WHERE ProjectId = ? AND UserId = ?",
                            input.roleId(), active ? 1 : 0, projectId, userId
                    );
                }
                return new MembershipResult(
                        projectId, projectCode, userId,
                        String.valueOf(userRows.get(0).get("Username")),
                        number(roleRows.get(0).get("RoleId"), input.roleId()),
                        String.valueOf(roleRows.get(0).get("RoleName")), active
                );
            });
            authorization.invalidateUser(userId);
            recordSecurity(actor, request, "PROJECT_MEMBERSHIP_UPDATED", "SUCCESS",
                    Map.of("projectCode", result.projectCode(), "targetUserId", userId,
                            "roleId", result.roleId(), "roleName", result.roleName(), "isActive", active));
            return HTTP.Response.json(200, Map.of(
                    "success", true, "projectCode", result.projectCode(), "userId", result.userId(),
                    "username", result.username(), "roleId", result.roleId(),
                    "roleName", result.roleName(), "isActive", result.active()
            ));
        } catch (MissingRecordException exception) {
            return notFound(exception.code, switch (exception.code) {
                case "project_not_found" -> "The project does not exist or is archived.";
                case "user_not_found" -> "The developer account does not exist.";
                default -> "The selected role does not exist.";
            });
        } catch (InactiveUserException exception) {
            return conflict("user_inactive", "Reactivate this developer account before granting project access.");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Project membership update failed.", exception);
            return serviceUnavailable("membership_update_failed", "Project access could not be updated.");
        }
    }

    private HTTP.Response handleSetProjectPermissionProfile(
            HTTP.Request request,
            Session actor,
            String projectCode,
            int userId,
            MembershipInput input
    ) {
        boolean active = !Boolean.FALSE.equals(input.isActive());
        List<Integer> permissionIds;
        try {
            List<String> codes = input.permissionCodes();
            if (codes == null || codes.isEmpty()) {
                return badRequest("empty_project_access", "Select at least one permission or remove the project membership.");
            }
            for (String code : codes) {
                if (code == null || !code.trim().matches("(?i)proj:\\*:[a-z][a-z0-9._-]*:[a-z][a-z0-9._-]*")) {
                    return badRequest("invalid_project_permission", "Project profiles must use registered project-wide permission codes (proj:*:module:action)." );
                }
            }
            permissionIds = resolvePermissionIds(codes);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_project_permissions", exception.getMessage());
        }

        try {
            ProjectProfileResult result = database.transactionSystem(transaction -> {
                List<Map<String, Object>> projectRows = transaction.query(
                        1,
                        "SELECT ProjectId FROM Projects.Projects WHERE Code = ? AND IsActive = 1",
                        projectCode
                );
                if (projectRows.isEmpty()) throw new MissingRecordException("project_not_found");
                int projectId = number(projectRows.get(0).get("ProjectId"), -1);

                List<Map<String, Object>> userRows = transaction.query(
                        1,
                        "SELECT UserId, Username, IsActive FROM Auth.Users WHERE UserId = ?",
                        userId
                );
                if (userRows.isEmpty()) throw new MissingRecordException("user_not_found");
                if (!asBoolean(userRows.get(0).get("IsActive"))) throw new InactiveUserException();

                String roleName = PROJECT_ACCESS_ROLE_PREFIX + projectId + "_U" + userId;
                List<Map<String, Object>> roleRows = transaction.query(
                        1,
                        "SELECT RoleId FROM Auth.Roles WHERE RoleName = ? AND IsSystemRole = 1",
                        roleName
                );
                int roleId;
                if (roleRows.isEmpty()) {
                    List<Map<String, Object>> inserted = transaction.query(
                            1,
                            """
                            INSERT INTO Auth.Roles(RoleName, Description, IsSystemRole, CreatedAt)
                            OUTPUT INSERTED.RoleId AS RoleId
                            VALUES (?, ?, 1, SYSUTCDATETIME())
                            """,
                            roleName,
                            "Jali-managed project-specific access profile for " + projectCode + " / user " + userId
                    );
                    if (inserted.isEmpty()) throw new IllegalStateException("SQL Server did not return the managed role ID.");
                    roleId = number(inserted.get(0).get("RoleId"), -1);
                } else {
                    roleId = number(roleRows.get(0).get("RoleId"), -1);
                }

                transaction.update("DELETE FROM Auth.RolePermissions WHERE RoleId = ?", roleId);
                for (Integer permissionId : permissionIds) {
                    transaction.update(
                            "INSERT INTO Auth.RolePermissions(RoleId, PermId, GrantedAt) VALUES (?, ?, SYSUTCDATETIME())",
                            roleId, permissionId
                    );
                }

                List<Map<String, Object>> memberships = transaction.query(
                        1,
                        "SELECT MembershipId FROM Projects.Memberships WHERE ProjectId = ? AND UserId = ?",
                        projectId, userId
                );
                if (memberships.isEmpty()) {
                    transaction.update(
                            """
                            INSERT INTO Projects.Memberships
                                (ProjectId, UserId, RoleId, IsActive, CreatedAt, CreatedBy)
                            VALUES (?, ?, ?, ?, SYSUTCDATETIME(), ?)
                            """,
                            projectId, userId, roleId, active ? 1 : 0, actor.userId()
                    );
                } else {
                    transaction.update(
                            "UPDATE Projects.Memberships SET RoleId = ?, IsActive = ? WHERE ProjectId = ? AND UserId = ?",
                            roleId, active ? 1 : 0, projectId, userId
                    );
                }
                return new ProjectProfileResult(projectId, roleId, roleName,
                        String.valueOf(userRows.get(0).get("Username")), permissionIds.size(), active);
            });

            authorization.invalidateUser(userId);
            recordSecurity(actor, request, "PROJECT_PERMISSION_PROFILE_UPDATED", "SUCCESS",
                    Map.of("projectCode", projectCode, "targetUserId", userId,
                            "roleId", result.roleId(), "permissionCount", result.permissionCount(),
                            "isActive", result.active()));
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "projectCode", projectCode,
                    "userId", userId,
                    "username", result.username(),
                    "roleId", result.roleId(),
                    "profileName", result.roleName(),
                    "permissionCount", result.permissionCount(),
                    "isActive", result.active(),
                    "message", "Project-specific permissions saved. This profile is isolated to this user and project."
            ));
        } catch (MissingRecordException exception) {
            return notFound(exception.code, switch (exception.code) {
                case "project_not_found" -> "The project does not exist or is archived.";
                case "user_not_found" -> "The developer account does not exist.";
                default -> "The requested project record does not exist.";
            });
        } catch (InactiveUserException exception) {
            return conflict("user_inactive", "Reactivate this developer account before granting project access.");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Project-specific access profile update failed.", exception);
            if (isUniqueConstraintFailure(exception)) {
                return conflict("project_access_profile_conflict", "The project access profile changed concurrently. Refresh and retry.");
            }
            return serviceUnavailable("project_access_profile_failed", "The project-specific permissions could not be saved.");
        }
    }

    private HTTP.Response handleRemoveProjectMember(HTTP.Request request) {
        Session actor = requireAdministrator(request);
        if (actor == null) return authorizationFailure(request);
        String projectCode = safeProjectCode(request.pathParam("projectCode"));
        int userId = pathId(request, "userId");
        if (projectCode == null || userId < 1) return badRequest("invalid_membership", "A valid project code and user ID are required.");
        try {
            int affected = database.updateSystem(
                    """
                    UPDATE m
                    SET IsActive = 0
                    FROM Projects.Memberships m
                    INNER JOIN Projects.Projects p ON p.ProjectId = m.ProjectId
                    WHERE p.Code = ? AND m.UserId = ? AND m.IsActive = 1
                    """,
                    projectCode,
                    userId
            );
            authorization.invalidateUser(userId);
            recordSecurity(actor, request, "PROJECT_MEMBERSHIP_REMOVED", "SUCCESS",
                    Map.of("projectCode", projectCode, "targetUserId", userId));
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "projectCode", projectCode,
                    "userId", userId,
                    "membershipDeactivated", affected == 1
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Project membership removal failed.", exception);
            return serviceUnavailable("membership_remove_failed", "Project access could not be removed.");
        }
    }

    // ---------------------------------------------------------------------
    // Self-service password changes
    // ---------------------------------------------------------------------

    private HTTP.Response handleChangeOwnPassword(HTTP.Request request) {
        Session session = authentication.currentSession(request);
        if (session == null) return unauthorized();
        if (!isLocalPanelRequest(request)) return forbidden("local_panel_required");

        ChangeOwnPasswordInput input;
        try {
            input = request.json(ChangeOwnPasswordInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_password_request", "A valid current and new password are required.");
        }
        if (input == null || input.currentPassword() == null) {
            return badRequest("invalid_password", "Current password is required.");
        }
        String lengthError = Authentication.newPasswordLengthError(input.newPassword());
        if (lengthError != null) {
            return badRequest("invalid_password", lengthError);
        }
        if (!input.newPassword().equals(input.confirmPassword())) {
            return badRequest("password_confirmation_mismatch", "New password confirmation does not match.");
        }

        try {
            if (session.administrator()) {
                char[] newPassword = input.newPassword().toCharArray();
                boolean changed;
                try {
                    changed = authentication.changeAdministratorPassword(request, input.currentPassword(), newPassword);
                } finally {
                    java.util.Arrays.fill(newPassword, '\0');
                }
                if (!changed) {
                    return HTTP.Response.json(403, Map.of("error", "current_password_incorrect", "message", "Current password is incorrect."));
                }
                recordSecurity(session, request, "MAIN_ADMIN_PASSWORD_CHANGED", "SUCCESS", Map.of());
                return HTTP.Response.json(200, Map.of(
                        "success", true,
                        "passwordChanged", true,
                        "reloginRequired", true,
                        "message", "Local administrator password changed. Sign in again with the new password."
                ));
            }

            if (session.userId() == null) return unauthorized();
            List<Map<String, Object>> rows = database.querySystem(
                    1,
                    "SELECT PassHash FROM Auth.Users WHERE UserId = ? AND IsActive = 1",
                    session.userId()
            );
            if (rows.isEmpty()) return unauthorized();
            Object stored = rows.get(0).get("PassHash");
            if (!(stored instanceof String storedHash)
                    || !Authentication.verifyPassword(input.currentPassword(), storedHash)) {
                return HTTP.Response.json(403, Map.of("error", "current_password_incorrect", "message", "Current password is incorrect."));
            }
            char[] newPassword = input.newPassword().toCharArray();
            String newHash;
            try {
                newHash = Authentication.hashPassword(newPassword);
            } finally {
                java.util.Arrays.fill(newPassword, '\0');
            }
            database.transactionSystem(transaction -> {
                transaction.update(
                        "UPDATE Auth.Users SET PassHash = ?, MustChangePassword = 0, UpdatedAt = SYSUTCDATETIME() WHERE UserId = ?",
                        newHash,
                        session.userId()
                );
                transaction.update(
                        "UPDATE Auth.UserTokens SET IsRevoked = 1 WHERE UserId = ? AND IsRevoked = 0",
                        session.userId()
                );
                return null;
            });
            authorization.invalidateUser(session.userId());
            recordSecurity(session, request, "DEVELOPER_PASSWORD_CHANGED", "SUCCESS", Map.of());
            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "passwordChanged", true,
                    "reloginRequired", true,
                    "message", "Password changed. Sign in again with the new password."
            ));
        } catch (IOException exception) {
            LOGGER.log(Level.SEVERE, "Could not persist the local administrator password.", exception);
            return serviceUnavailable("password_change_failed", "The new password could not be saved.");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Self-service password change failed.", exception);
            return serviceUnavailable("password_change_failed", "The password could not be changed.");
        }
    }

    // ---------------------------------------------------------------------
    // Local administrator guard and helpers
    // ---------------------------------------------------------------------

    private Session requireAdministrator(HTTP.Request request) {
        if (!isLocalPanelRequest(request)) return null;
        Session session = authentication.currentSession(request);
        return session != null && session.administrator() ? session : null;
    }

    private boolean isLocalPanelRequest(HTTP.Request request) {
        if (request == null || request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null
                || request.localAddress() == null) return false;
        InetAddress peer = request.remoteAddress().getAddress();
        if (!peer.isLoopbackAddress()) return false;

        int panelPort = core.configuration().getPanelInt("port", 9090);
        if (request.localAddress().getPort() != panelPort) return false;
        if (!isLocalHostHeader(request.header("Host"), panelPort)) return false;

        String originHeader = request.header("Origin");
        if (originHeader == null || originHeader.isBlank()) return true;
        try {
            URI origin = URI.create(originHeader);
            if (origin.getHost() == null || origin.getUserInfo() != null
                    || (origin.getPath() != null && !origin.getPath().isEmpty())
                    || origin.getQuery() != null || origin.getFragment() != null) return false;
            String expectedScheme = request.isSecure() ? "https" : "http";
            if (!expectedScheme.equalsIgnoreCase(origin.getScheme())) return false;
            int originPort = origin.getPort() < 0
                    ? ("https".equalsIgnoreCase(expectedScheme) ? 443 : 80)
                    : origin.getPort();
            return originPort == panelPort && isLocalHost(origin.getHost());
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static boolean isLocalHostHeader(String hostHeader, int panelPort) {
        if (hostHeader == null || hostHeader.isBlank()) return false;
        String host = hostHeader.trim().toLowerCase();
        return host.equals("localhost") || host.equals("localhost:" + panelPort)
                || host.equals("127.0.0.1") || host.equals("127.0.0.1:" + panelPort)
                || host.equals("[::1]") || host.equals("[::1]:" + panelPort)
                || host.equals("::1") || host.equals("::1:" + panelPort);
    }

    private static boolean isLocalHost(String host) {
        String value = host.toLowerCase();
        return value.equals("localhost") || value.equals("127.0.0.1")
                || value.equals("::1");
    }

    private HTTP.Response authorizationFailure(HTTP.Request request) {
        if (!isLocalPanelRequest(request)) return forbidden("local_panel_required");
        Session session = authentication.currentSession(request);
        return session == null ? unauthorized() : forbidden("administrator_required");
    }

    private static int pathId(HTTP.Request request, String name) {
        try {
            return Integer.parseInt(request.pathParam(name));
        } catch (RuntimeException exception) {
            return -1;
        }
    }

    private static String safeProjectCode(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        return normalized.matches("[A-Za-z][A-Za-z0-9_]{2,30}") ? normalized : null;
    }

    private static String trim(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private static int number(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static boolean asBoolean(Object value) {
        if (value instanceof Boolean bool) return bool;
        if (value instanceof Number number) return number.intValue() != 0;
        return value != null && Boolean.parseBoolean(String.valueOf(value));
    }

    private void recordSecurity(
            Session actor,
            HTTP.Request request,
            String action,
            String outcome,
            Map<String, Object> details
    ) {
        try {
            String sourceIp = request.remoteAddress() == null
                    || request.remoteAddress().getAddress() == null
                    ? null
                    : request.remoteAddress().getAddress().getHostAddress();
            String projectCode = Objects.toString(details.get("projectCode"), null);
            Object targetUserId = details.get("targetUserId");
            Object roleId = details.get("roleId");
            String resourceType;
            String resourceId;
            if (targetUserId != null) {
                resourceType = projectCode == null ? "ACCOUNT" : "PROJECT_MEMBERSHIP";
                resourceId = targetUserId.toString();
            } else if (roleId != null) {
                resourceType = "ROLE";
                resourceId = roleId.toString();
            } else {
                resourceType = "ACCOUNT";
                resourceId = Objects.toString(details.getOrDefault("username", actor.username()), null);
            }
            auditLog.record(
                    AuditLog.Severity.INFO,
                    "SECURITY",
                    action,
                    actor.userId(),
                    actor.displayName(),
                    projectCode,
                    resourceType,
                    resourceId,
                    outcome,
                    sourceIp,
                    AuditLog.correlationId(request),
                    details
            );
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Could not queue an administrative audit event.", exception);
        }
    }

    private static boolean isUniqueConstraintFailure(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null) return false;
        String lower = message.toLowerCase();
        return lower.contains("duplicate") || lower.contains("unique") || lower.contains("2627") || lower.contains("2601");
    }

    private static void register(
            HTTP shared,
            List<RouteRegistration> added,
            String method,
            String path,
            HTTP.Handler handler
    ) {
        shared.route(method, path, handler);
        added.add(new RouteRegistration(method, path));
    }

    private static void removeRoutes(HTTP shared, List<RouteRegistration> routes) {
        for (int i = routes.size() - 1; i >= 0; i--) {
            RouteRegistration route = routes.get(i);
            shared.removeRoute(route.method(), route.path());
        }
    }

    private static HTTP.Response unauthorized() {
        return HTTP.Response.json(401, Map.of("error", "unauthorized"));
    }

    private static HTTP.Response forbidden(String code) {
        return HTTP.Response.json(403, Map.of("error", code));
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of("error", code, "message", message));
    }

    private static HTTP.Response notFound(String code, String message) {
        return HTTP.Response.json(404, Map.of("error", code, "message", message));
    }

    private static HTTP.Response conflict(String code, String message) {
        return HTTP.Response.json(409, Map.of("error", code, "message", message));
    }

    private static HTTP.Response serviceUnavailable(String code, String message) {
        return HTTP.Response.json(503, Map.of("error", code, "message", message));
    }

    // ---------------------------------------------------------------------
    // Request/response models
    // ---------------------------------------------------------------------

    public record CreateUserInput(String username, String displayName, String password, Boolean mustChangePassword) {}
    public record UpdateUserInput(String displayName, Boolean isActive) {}
    public record ResetPasswordInput(String password, Boolean mustChangePassword) {}
    public record RoleInput(String roleName, String description, List<String> permissionCodes) {}
    public record MembershipInput(Integer roleId, Boolean isActive, List<String> permissionCodes) {}
    public record ChangeOwnPasswordInput(String currentPassword, String newPassword, String confirmPassword) {}

    private record RouteRegistration(String method, String path) {}
    private record MembershipResult(int projectId, String projectCode, int userId,
                                    String username, int roleId, String roleName, boolean active) {}
    private record ProjectProfileResult(int projectId, int roleId, String roleName,
                                        String username, int permissionCount, boolean active) {}

    private static final class MissingRecordException extends RuntimeException {
        private final String code;
        private MissingRecordException(String code) { this.code = code; }
    }
    private static final class ProtectedRoleException extends RuntimeException {}
    private static final class InactiveUserException extends RuntimeException {}
}
