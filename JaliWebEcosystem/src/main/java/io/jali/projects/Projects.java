package io.jali.projects;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;

import io.jali.authorization.Authorization;

import io.jali.core.Core;

import io.jali.database.Database;

import io.jali.http.HTTP;

import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import java.sql.SQLException;
import java.time.Instant;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.util.stream.Stream;

import java.util.logging.Level;
import java.util.logging.Logger;


/**
 * ============================================================
 * JALI PROJECTS
 * ============================================================
 *
 * Central project management subsystem.
 *
 * RESPONSIBILITIES:
 *
 * 1. Create projects.
 * 2. Initialize project directories.
 * 3. Create production databases.
 * 4. Create stage databases.
 * 5. Register project database pools.
 * 6. Validate project ports and contexts.
 * 7. Maintain the project route registry.
 * 8. Resolve incoming project requests.
 * 9. Load existing projects.
 * 10. Archive projects.
 * 11. Remove project memberships when archiving.
 * 12. Provide project information to the panel.
 * 13. Enforce project access through Authorization.
 *
 *
 * PROJECT STRUCTURE:
 *
 * jali-home/
 *
 *     projects/
 *
 *         IFMS/
 *
 *             project.json
 *
 *             config/
 *
 *             stage/
 *
 *             production/
 *
 *             writable/
 *
 *             backups/
 *
 *             docs/
 *
 *
 * DATABASE STRUCTURE:
 *
 * IFMSDB
 *     Production
 *
 * stage_IFMSDB
 *     Stage
 *
 *
 * ROUTING:
 *
 * One port can host multiple projects.
 *
 * Their contexts must be unique.
 *
 * Example:
 *
 * 9091 /myApp/
 * 9091 /shop/
 * 9091 /inventory/
 *
 *
 * A project has two independently registered routes:
 *
 * Production:
 * /myApp/
 *
 * Stage:
 * /stage/myApp/
 *
 *
 * CREATION:
 *
 * Project creation coordinates filesystem and database
 * operations.
 *
 * If creation fails, Jali attempts to roll back the
 * resources created during that operation.
 *
 *
 * DELETION:
 *
 * Projects are soft-deleted first.
 *
 * Their directories are moved into:
 *
 * projects/_trash/
 *
 * Their database memberships are removed.
 *
 * Their SQL Server databases are NOT automatically dropped.
 *
 * This protects project data against accidental deletion.
 *
 *
 * IMPORTANT:
 *
 * This subsystem does not implement artifact versioning,
 * project rendering, deployment or stage promotion.
 *
 * Those responsibilities belong to other subsystems.
 *
 * ============================================================
 */
public final class Projects implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(Projects.class.getName());

    private static final ObjectMapper JSON =
            new ObjectMapper();

    private static final int MAX_PROJECTS_QUERY_ROWS =
            10000;

    private static final Pattern DATABASE_NAME_PATTERN =
            Pattern.compile("(?i)(;databaseName=)[^;]*");


    // ========================================================
    // API ROUTES
    // ========================================================

    private static final String PROJECTS_ROUTE =
            "/api/projects";

    private static final String PROJECT_ROUTE =
            "/api/projects/{projectCode}";

    private static final String PROJECT_ROOT_PAGE_ROUTE =
            "/api/projects/{projectCode}/root-page";


    // ========================================================
    // PROJECT CONFIGURATION
    // ========================================================

    private static final String PROJECT_DATABASE_SUFFIX =
            "DB";

    private static final String STAGE_DATABASE_PREFIX =
            "stage_";


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile boolean running = false;


    // ========================================================
    // SHARED INFRASTRUCTURE
    // ========================================================

    private final Database database;

    private final Authentication authentication;

    private final Authorization authorization;

    private Core core;

    private HTTP http;


    // ========================================================
    // FILESYSTEM LOCATIONS
    // ========================================================

    private Path homeDirectory;

    private Path projectsDirectory;

    private Path trashDirectory;


    // ========================================================
    // ROUTE REGISTRY
    // ========================================================

    /**
     * Active production and stage route bindings.
     *
     * CopyOnWriteArrayList allows safe concurrent reads
     * while projects are created or archived.
     */
    private final CopyOnWriteArrayList<RouteBinding> routeBindings =
            new CopyOnWriteArrayList<>();


    // ========================================================
    // PROJECT OPERATION LOCK
    // ========================================================

    /**
     * Serializes project creation, deletion and registry reload.
     *
     * Prevents simultaneous project operations from creating
     * conflicting routes or filesystem resources.
     */
    private final ReentrantLock projectLock =
            new ReentrantLock();


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates the Projects subsystem.
     *
     * Required dependencies:
     *
     * Database
     * Authentication
     * Authorization
     *
     * Initialization order:
     *
     * Database
     * Authentication
     * Authorization
     * Projects
     */
    public Projects(
            Database database,
            Authentication authentication,
            Authorization authorization
    ) {

        if (database == null
                || authentication == null
                || authorization == null) {

            throw new IllegalArgumentException(
                    "Projects requires Database, Authentication "
                    + "and Authorization."
            );
        }

        this.database = database;

        this.authentication = authentication;

        this.authorization = authorization;
    }


    // ========================================================
    // SUBSYSTEM STARTUP
    // ========================================================

    /**
     * Initializes the Projects subsystem.
     *
     * Creates project and trash directories.
     *
     * Registers project management endpoints.
     *
     * Attempts to load existing active projects.
     *
     * If system database migrations have not yet been
     * installed, registry loading is deferred.
     */
    @Override
    public synchronized void start(
            Core core
    ) throws Exception {

        if (running) {

            throw new IllegalStateException(
                    "Projects subsystem is already running."
            );
        }


        if (core == null) {

            throw new IllegalArgumentException(
                    "Core cannot be null."
            );
        }


        if (!database.isRunning()
                || !authentication.isRunning()
                || !authorization.isRunning()) {

            throw new IllegalStateException(
                    "Database, Authentication and Authorization "
                    + "must be started before Projects."
            );
        }


        this.core = core;

        this.http = core.http();


        // --------------------------------------------
        // FILESYSTEM
        // --------------------------------------------

        homeDirectory =
                core.homeDirectory()
                        .toAbsolutePath()
                        .normalize();


        projectsDirectory =
                homeDirectory.resolve("projects")
                        .normalize();


        trashDirectory =
                projectsDirectory.resolve("_trash")
                        .normalize();


        Files.createDirectories(projectsDirectory);

        Files.createDirectories(trashDirectory);


        // --------------------------------------------
        // REGISTER ENDPOINTS
        // --------------------------------------------

        try {

            http.get(
                    PROJECTS_ROUTE,
                    this::handleListProjects
            );


            http.post(
                    PROJECTS_ROUTE,
                    this::handleCreateProject
            );


            http.get(
                    PROJECT_ROUTE,
                    this::handleGetProject
            );


            http.delete(
                    PROJECT_ROUTE,
                    this::handleDeleteProject
            );

            http.patch(
                    PROJECT_ROOT_PAGE_ROUTE,
                    this::handleSetRootPage
            );

            running = true;


        } catch (RuntimeException exception) {

            http.removeRoute(
                    "GET",
                    PROJECTS_ROUTE
            );

            http.removeRoute(
                    "POST",
                    PROJECTS_ROUTE
            );

            http.removeRoute(
                    "GET",
                    PROJECT_ROUTE
            );

            http.removeRoute(
                    "DELETE",
                    PROJECT_ROUTE
            );

            http.removeRoute(
                    "PATCH",
                    PROJECT_ROOT_PAGE_ROUTE
            );

            this.core = null;

            this.http = null;

            throw exception;
        }


        // --------------------------------------------
        // LOAD EXISTING PROJECTS
        // --------------------------------------------

        if (database.isSystemDatabaseConfigured()) {

            try {

                reloadRegistry();

            } catch (Exception exception) {

                LOGGER.log(
                        Level.WARNING,
                        "Existing project registry could not be loaded. "
                        + "System database migrations may not be installed yet.",
                        exception
                );
            }
        }


        LOGGER.info(
                "Projects subsystem initialized."
        );
    }


    // ========================================================
    // PROJECT CREATION
    // ========================================================

    /**
     * Creates a new Jali project.
     *
     * This operation coordinates:
     *
     * 1. Project validation.
     * 2. Database uniqueness validation.
     * 3. Port/context validation.
     * 4. Production database creation.
     * 5. Stage database creation.
     * 6. Database pool registration.
     * 7. Project filesystem creation.
     * 8. System database registration.
     * 9. Route registry registration.
     *
     * If creation fails, created resources are rolled back
     * where possible.
     *
     * @param definition project creation information
     *
     * @return created project
     */
    public ProjectInfo createProject(
            ProjectDefinition definition
    ) {

        ensureRunning();

        projectLock.lock();


        boolean productionDatabaseCreated = false;

        boolean stageDatabaseCreated = false;

        boolean poolsRegistered = false;
        boolean registeringBindings = false;

        Path createdDirectory = null;


        String code = null;

        String productionDatabase = null;

        String stageDatabase = null;


        try {

            // ----------------------------------------
            // DEFINITION
            // ----------------------------------------

            ProjectDefinition project =
                    validateDefinition(definition);


            code = project.code();


            productionDatabase =
                    code + PROJECT_DATABASE_SUFFIX;


            stageDatabase =
                    STAGE_DATABASE_PREFIX
                    + productionDatabase;


            // ----------------------------------------
            // SYSTEM DATABASE
            // ----------------------------------------

            if (!database.isSystemDatabaseConfigured()) {

                throw new ProjectException(
                        "system_database_unavailable",
                        "The system database must be configured first."
                );
            }


            // ----------------------------------------
            // PROJECT NAME VALIDATION
            // ----------------------------------------

            ensureProjectDoesNotExist(code);


            // ----------------------------------------
            // PORT AND CONTEXT VALIDATION
            // ----------------------------------------

            validatePanelPortConflicts(project);

            validateContextAvailability(project);


            // ----------------------------------------
            // DATABASE NAME VALIDATION
            // ----------------------------------------

            ensureDatabaseNamesAvailable(
                    productionDatabase,
                    stageDatabase
            );


            // ----------------------------------------
            // CREATE PRODUCTION DATABASE
            // ----------------------------------------

            createSqlDatabase(
                    productionDatabase
            );

            productionDatabaseCreated = true;


            // ----------------------------------------
            // CREATE STAGE DATABASE
            // ----------------------------------------

            createSqlDatabase(
                    stageDatabase
            );

            stageDatabaseCreated = true;


            // ----------------------------------------
            // CREATE SECURITY SCHEMA
            // ----------------------------------------

            createSecuritySchema(
                    productionDatabase
            );

            createSecuritySchema(
                    stageDatabase
            );


            // ----------------------------------------
            // REGISTER CONNECTION POOLS
            // ----------------------------------------

            registerDatabasePools(
                    code,
                    productionDatabase,
                    stageDatabase
            );

            poolsRegistered = true;


            // ----------------------------------------
            // FILESYSTEM
            // ----------------------------------------

            createdDirectory =
                    createProjectFilesystem(
                            project,
                            productionDatabase,
                            stageDatabase
                    );


            // ----------------------------------------
            // SYSTEM DATABASE REGISTRATION
            // ----------------------------------------

            Instant createdAt = Instant.now();

            // Final references for the transaction lambda.
            final String registeredCode = project.code();

            final String registeredProductionDatabase =
                    productionDatabase;

            final ProjectDefinition registeredProject = project;


            ProjectInfo registered =
                    database.transactionSystem(
                            transaction -> {

                                transaction.update(
                                        """
                                        INSERT INTO Projects.Projects
                                        (
                                            Code,
                                            Name,
                                            ProdPort,
                                            StagePort,
                                            ProdContext,
                                            StageContext,
                                            RootPage,
                                            DbName,
                                            IsActive,
                                            CreatedAt
                                        )
                                        VALUES
                                        (
                                            ?, ?, ?, ?, ?, ?, ?, ?, 1, ?
                                        )
                                        """,
                                        registeredCode,
                                        registeredProject.name(),
                                        registeredProject.prodPort(),
                                        registeredProject.stagePort(),
                                        registeredProject.prodContext(),
                                        registeredProject.stageContext(),
                                        registeredProject.rootPage(),
                                        registeredProductionDatabase,
                                        java.sql.Timestamp.from(createdAt)
                                );


                                List<Map<String, Object>> rows =
                                        transaction.query(
                                                1,
                                                """
                                                SELECT ProjectId
                                                FROM Projects.Projects
                                                WHERE Code = ?
                                                  AND IsActive = 1
                                                """,
                                                registeredCode
                                        );


                                if (rows.isEmpty()
                                        || !(rows.get(0).get("ProjectId")
                                                instanceof Number id)) {

                                    throw new ProjectException(
                                            "project_registration_failed",
                                            "Unable to retrieve the created project ID."
                                    );
                                }


                                return new ProjectInfo(
                                        id.intValue(),
                                        registeredCode,
                                        registeredProject.name(),
                                        registeredProject.prodPort(),
                                        registeredProject.stagePort(),
                                        registeredProject.prodContext(),
                                        registeredProject.stageContext(),
                                        registeredProject.rootPage(),
                                        registeredProductionDatabase,
                                        true,
                                        createdAt.toString()
                                );
                            }
                    );


            // ----------------------------------------
            // REGISTER ROUTES
            // ----------------------------------------

            registeringBindings = true;
            registerProjectBindings(registered);


            LOGGER.info(
                    "Project created successfully: " + code
            );


            return registered;


        } catch (Exception exception) {


            // ----------------------------------------
            // ROLLBACK ROUTES
            // ----------------------------------------

            if (registeringBindings) {

                removeProjectBindings(code);
            }


            // ----------------------------------------
            // ROLLBACK CONNECTION POOLS
            // ----------------------------------------

            if (poolsRegistered && code != null) {

                database.removeProjectDatabases(code);
            }


            // ----------------------------------------
            // ROLLBACK FILESYSTEM
            // ----------------------------------------

            if (createdDirectory != null) {

                try {

                    deleteTree(createdDirectory);

                } catch (Exception cleanupException) {

                    exception.addSuppressed(cleanupException);
                }
            }


            // ----------------------------------------
            // ROLLBACK DATABASES
            // ----------------------------------------

            if (stageDatabaseCreated) {

                try {

                    dropSqlDatabase(stageDatabase);

                } catch (Exception cleanupException) {

                    exception.addSuppressed(cleanupException);
                }
            }


            if (productionDatabaseCreated) {

                try {

                    dropSqlDatabase(productionDatabase);

                } catch (Exception cleanupException) {

                    exception.addSuppressed(cleanupException);
                }
            }


            LOGGER.log(
                    Level.SEVERE,
                    "Project creation failed: " + code,
                    exception
            );


            if (exception instanceof ProjectException projectException) {

                throw projectException;
            }


            throw new ProjectException(
                    "project_creation_failed",
                    "Project creation failed. Created resources were rolled back where possible.",
                    exception
            );


        } finally {

            projectLock.unlock();
        }
    }


    // ========================================================
    // PROJECT DEFINITION VALIDATION
    // ========================================================

    /**
     * Validates and normalizes a project definition.
     */
    private ProjectDefinition validateDefinition(
            ProjectDefinition definition
    ) {

        if (definition == null) {

            throw new IllegalArgumentException(
                    "Project definition is required."
            );
        }


        // --------------------------------------------
        // PROJECT CODE
        // --------------------------------------------

        String code =
                definition.code() == null
                        ? ""
                        : definition.code().trim();


        if (!code.matches(
                "[A-Za-z][A-Za-z0-9_]{2,30}"
        )) {

            throw new IllegalArgumentException(
                    "Project code must contain 3 to 31 "
                    + "letters, digits or underscores and start with a letter."
            );
        }


        // --------------------------------------------
        // PROJECT NAME
        // --------------------------------------------

        String name =
                definition.name() == null
                        ? ""
                        : definition.name().trim();


        if (name.isBlank()
                || name.length() > 120
                || name.indexOf('\n') >= 0
                || name.indexOf('\r') >= 0
                || name.indexOf('\0') >= 0) {

            throw new IllegalArgumentException(
                    "Invalid project name."
            );
        }


        // --------------------------------------------
        // PORTS
        // --------------------------------------------

        validatePort(
                definition.prodPort()
        );

        validatePort(
                definition.stagePort()
        );


        // --------------------------------------------
        // CONTEXTS
        // --------------------------------------------

        String prodContext =
                normalizeContext(
                        definition.prodContext()
                );


        String stageContext =
                normalizeContext(
                        definition.stageContext()
                );


        if (!stageContext.startsWith("/stage/")) {

            throw new IllegalArgumentException(
                    "Stage context must start with /stage/."
            );
        }


        if (prodContext.equals("/stage/")
                || prodContext.startsWith("/stage/")) {

            throw new IllegalArgumentException(
                    "Production contexts cannot use the reserved /stage/ prefix."
            );
        }


        if (definition.prodPort() == definition.stagePort()
                && prodContext.equalsIgnoreCase(stageContext)) {

            throw new IllegalArgumentException(
                    "Production and stage contexts cannot be identical."
            );
        }


        // --------------------------------------------
        // ROOT PAGE
        // --------------------------------------------

        String rootPage =
                definition.rootPage() == null
                        || definition.rootPage().isBlank()

                        ? "Home"

                        : definition.rootPage().trim();


        if (!rootPage.matches(
                "[A-Za-z][A-Za-z0-9_-]{0,79}"
        )) {

            throw new IllegalArgumentException(
                    "Invalid root page name."
            );
        }


        return new ProjectDefinition(
                code,
                name,
                definition.prodPort(),
                definition.stagePort(),
                prodContext,
                stageContext,
                rootPage
        );
    }


    // ========================================================
    // PORT VALIDATION
    // ========================================================

    private void validatePort(
            int port
    ) {

        if (port < 1 || port > 65535) {

            throw new IllegalArgumentException(
                    "Project port must be between 1 and 65535."
            );
        }
    }


    /**
     * Ensures project ports do not conflict with panel listeners.
     *
     * The project cannot share the HTTP panel port.
     *
     * It also cannot share the configured HTTPS panel port.
     */
    private void validatePanelPortConflicts(
            ProjectDefinition project
    ) {

        int panelPort =
                core.configuration().getPanelInt(
                        "port",
                        9090
                );


        if (project.prodPort() == panelPort
                || project.stagePort() == panelPort) {

            throw new IllegalArgumentException(
                    "Project ports cannot use the management panel port."
            );
        }


        boolean httpsEnabled =
                core.configuration().getPanelBoolean(
                        "https.enabled",
                        false
                );


        if (httpsEnabled) {

            int httpsPort =
                    core.configuration().getPanelInt(
                            "https.port",
                            9443
                    );


            if (project.prodPort() == httpsPort
                    || project.stagePort() == httpsPort) {

                throw new IllegalArgumentException(
                        "Project ports cannot use the management HTTPS port."
                );
            }
        }
    }


    // ========================================================
    // CONTEXT NORMALIZATION
    // ========================================================

    /**
     * Normalizes contexts to:
     *
     * /myApp/
     *
     * /
     *
     * Rejects traversal, encoded separators and unsupported
     * path characters.
     */
    private static String normalizeContext(
            String context
    ) {

        if (context == null || context.isBlank()) {

            throw new IllegalArgumentException(
                    "Project context cannot be empty."
            );
        }


        String normalized =
                context.trim();


        if (!normalized.startsWith("/")) {

            throw new IllegalArgumentException(
                    "Project context must start with /."
            );
        }


        if (normalized.equals("/")) {

            return "/";
        }


        if (normalized.contains("//")
                || normalized.contains("\\")
                || normalized.contains("%")
                || normalized.contains("?")
                || normalized.contains("#")
                || normalized.indexOf('\0') >= 0) {

            throw new IllegalArgumentException(
                    "Invalid project context."
            );
        }


        if (!normalized.matches(
                "/[A-Za-z0-9._/-]+/?"
        )) {

            throw new IllegalArgumentException(
                    "Project context contains unsupported characters."
            );
        }


        String withoutTrailingSlash =
                normalized.endsWith("/")

                        ? normalized.substring(
                                0,
                                normalized.length() - 1
                        )

                        : normalized;


        for (String segment :
                withoutTrailingSlash.substring(1).split("/")) {

            if (segment.isBlank()
                    || segment.equals(".")
                    || segment.equals("..")) {

                throw new IllegalArgumentException(
                        "Invalid project context segment."
                );
            }
        }


        return withoutTrailingSlash + "/";
    }


    // ========================================================
    // PROJECT UNIQUENESS
    // ========================================================

    private void ensureProjectDoesNotExist(
            String code
    ) {

        List<Map<String, Object>> rows =
                database.querySystem(
                        1,
                        """
                        SELECT ProjectId
                        FROM Projects.Projects
                        WHERE Code = ?
                        """,
                        code
                );


        if (!rows.isEmpty()) {

            throw new ProjectException(
                    "project_already_exists",
                    "A project with this code already exists."
            );
        }


        Path directory =
                projectsDirectory.resolve(code);


        if (Files.exists(directory)) {

            throw new ProjectException(
                    "project_directory_exists",
                    "A project directory with this code already exists."
            );
        }
    }


    // ========================================================
    // DATABASE NAME VALIDATION
    // ========================================================

    private void ensureDatabaseNamesAvailable(
            String productionDatabase,
            String stageDatabase
    ) {

        List<Map<String, Object>> existing =
                database.querySystem(
                        10,
                        """
                        SELECT name
                        FROM sys.databases
                        WHERE name IN (?, ?)
                        """,
                        productionDatabase,
                        stageDatabase
                );


        if (!existing.isEmpty()) {

            throw new ProjectException(
                    "database_name_conflict",
                    "One or more generated database names are already in use."
            );
        }
    }


    // ========================================================
    // CONTEXT AVAILABILITY
    // ========================================================

    /**
     * Validates each project binding against all active projects.
     *
     * Context uniqueness is evaluated using:
     *
     * (Port, Context)
     *
     * A root context is unique on its port because the
     * tuple (port, /) can only occur once.
     *
     * Multiple projects can use the same port when their
     * contexts differ.
     */
    private void validateContextAvailability(
            ProjectDefinition project
    ) {

        List<Map<String, Object>> existing =
                database.querySystem(
                        MAX_PROJECTS_QUERY_ROWS,
                        """
                        SELECT
                            Code,
                            ProdPort,
                            StagePort,
                            ProdContext,
                            StageContext
                        FROM Projects.Projects
                        WHERE IsActive = 1
                        """
                );


        List<RouteCandidate> requested =
                List.of(

                        new RouteCandidate(
                                project.prodPort(),
                                project.prodContext()
                        ),

                        new RouteCandidate(
                                project.stagePort(),
                                project.stageContext()
                        )

                );


        for (Map<String, Object> row : existing) {

            String existingCode =
                    String.valueOf(row.get("Code"));


            RouteCandidate existingProduction =
                    new RouteCandidate(
                            asInt(row.get("ProdPort")),
                            String.valueOf(row.get("ProdContext"))
                    );


            RouteCandidate existingStage =
                    new RouteCandidate(
                            asInt(row.get("StagePort")),
                            String.valueOf(row.get("StageContext"))
                    );


            for (RouteCandidate candidate : requested) {

                if (sameBinding(
                        candidate,
                        existingProduction
                ) || sameBinding(
                        candidate,
                        existingStage
                )) {

                    throw new ProjectException(
                            "context_conflict",
                            "The requested port and context are already used by project "
                            + existingCode + "."
                    );
                }
            }
        }


        // Also check the in-memory route registry.

        for (RouteBinding binding : routeBindings) {

            for (RouteCandidate candidate : requested) {

                if (sameBinding(
                        candidate,
                        new RouteCandidate(
                                binding.port(),
                                binding.contextPath()
                        )
                )) {

                    throw new ProjectException(
                            "context_conflict",
                            "The requested route is already registered."
                    );
                }
            }
        }
    }


    private static boolean sameBinding(
            RouteCandidate first,
            RouteCandidate second
    ) {

        return first.port() == second.port()
                && first.context().equalsIgnoreCase(
                        second.context()
                );
    }


    // ========================================================
    // SQL DATABASE CREATION
    // ========================================================

    /**
     * Creates a SQL Server database.
     *
     * Database identifiers are derived from validated
     * project codes and safely quoted.
     */
    private void createSqlDatabase(
            String databaseName
    ) {

        validateDatabaseIdentifier(databaseName);


        String sql =
                "CREATE DATABASE "
                + quoteIdentifier(databaseName);


        try {
            database.executeSystem(sql);
        } catch (Database.DatabaseException exception) {
            // SQL Server error 262 is CREATE DATABASE permission denied.
            if (exception.getCause() instanceof SQLException sqlFailure && sqlFailure.getErrorCode() == 262) {
                throw new ProjectException("project_database_permission_required",
                        "Ask the SQL Server administrator to allow the configured Jali login to create the Stage and Production databases for this project.",
                        exception);
            }
            throw exception;
        }

        LOGGER.info(
                "Created SQL Server database: " + databaseName
        );
    }


    // ========================================================
    // SECURITY SCHEMA INITIALIZATION
    // ========================================================

    /**
     * Initializes the reserved security schema.
     *
     * The schema is created in both project databases.
     *
     * Future migrations will create tables and procedures
     * inside this schema.
     */
    private void createSecuritySchema(
            String databaseName
    ) {

        validateDatabaseIdentifier(databaseName);


        String sql =
                "EXEC "
                + quoteIdentifier(databaseName)
                + ".sys.sp_executesql "
                + "N'IF SCHEMA_ID(N''security'') IS NULL "
                + "EXEC(N''CREATE SCHEMA [security]'')'";


        database.executeSystem(sql);
    }


    // ========================================================
    // DATABASE POOL REGISTRATION
    // ========================================================

    /**
     * Registers independent production and stage pools.
     *
     * Both use the configured SQL Server credentials.
     *
     * The database name is changed in the JDBC URL.
     *
     * Project connection credentials may be separated
     * in a future project-specific database configuration.
     */
    private void registerDatabasePools(
            String projectCode,
            String productionDatabase,
            String stageDatabase
    ) {

        String baseUrl =
                core.configuration().getPanelProperty(
                        "systemDb.url",
                        ""
                );


        String username =
                core.configuration().getPanelProperty(
                        "systemDb.user",
                        ""
                );


        String password =
                core.configuration().getPanelProperty(
                        "systemDb.pass",
                        ""
                );


        if (baseUrl.isBlank()
                || username.isBlank()) {

            throw new ProjectException(
                    "database_configuration_incomplete",
                    "The SQL Server connection configuration is incomplete."
            );
        }


        String productionUrl =
                databaseUrlFor(
                        baseUrl,
                        productionDatabase
                );


        String stageUrl =
                databaseUrlFor(
                        baseUrl,
                        stageDatabase
                );


        Database.DatabaseConfig productionConfig =
                new Database.DatabaseConfig(
                        productionUrl,
                        username,
                        password
                );


        Database.DatabaseConfig stageConfig =
                new Database.DatabaseConfig(
                        stageUrl,
                        username,
                        password
                );


        database.registerProjectDatabases(
                projectCode,
                productionConfig,
                stageConfig
        );
    }


    // ========================================================
    // JDBC URL GENERATION
    // ========================================================

    /**
     * Generates a JDBC URL targeting a particular database.
     *
     * An existing databaseName property is replaced.
     *
     * Otherwise, a new property is appended.
     *
     * The original SQL Server host, encryption settings
     * and other connection properties are preserved.
     */
    private static String databaseUrlFor(
            String baseUrl,
            String databaseName
    ) {

        validateDatabaseIdentifier(databaseName);


        if (baseUrl == null
                || !baseUrl.toLowerCase().startsWith(
                        "jdbc:sqlserver://"
                )) {

            throw new IllegalArgumentException(
                    "Invalid SQL Server JDBC URL."
            );
        }


        Matcher matcher =
                DATABASE_NAME_PATTERN.matcher(baseUrl);


        if (matcher.find()) {

            return matcher.replaceFirst(
                    Matcher.quoteReplacement(
                            matcher.group(1) + databaseName
                    )
            );
        }


        String separator =
                baseUrl.endsWith(";")
                        ? ""
                        : ";";


        return baseUrl
                + separator
                + "databaseName="
                + databaseName;
    }


    // ========================================================
    // IDENTIFIER VALIDATION
    // ========================================================

    private static void validateDatabaseIdentifier(
            String identifier
    ) {

        if (identifier == null
                || !identifier.matches(
                        "[A-Za-z][A-Za-z0-9_]{2,50}"
                )) {

            throw new IllegalArgumentException(
                    "Invalid SQL Server database identifier."
            );
        }
    }


    private static String quoteIdentifier(
            String identifier
    ) {

        validateDatabaseIdentifier(identifier);


        return "["
                + identifier.replace("]", "]]")
                + "]";
    }


    // ========================================================
    // DATABASE DELETION
    // ========================================================

    /**
     * Permanently drops a SQL Server database.
     *
     * This method is intended only for controlled
     * rollback or a future explicit purge operation.
     *
     * It must never be used during ordinary project archiving.
     */
    private void dropSqlDatabase(
            String databaseName
    ) {

        validateDatabaseIdentifier(databaseName);


        String quoted =
                quoteIdentifier(databaseName);


        database.executeSystem(
                "ALTER DATABASE "
                + quoted
                + " SET SINGLE_USER WITH ROLLBACK IMMEDIATE"
        );


        database.executeSystem(
                "DROP DATABASE " + quoted
        );


        LOGGER.warning(
                "Dropped SQL Server database: " + databaseName
        );
    }


    // ========================================================
    // PROJECT FILESYSTEM CREATION
    // ========================================================

    /**
     * Creates the complete initial project filesystem.
     *
     * Returns the root project directory.
     */
    private Path createProjectFilesystem(
            ProjectDefinition project,
            String productionDatabase,
            String stageDatabase
    ) throws IOException {

        Path projectDirectory =
                projectsDirectory.resolve(
                        project.code()
                ).normalize();


        if (!projectDirectory.startsWith(projectsDirectory)) {

            throw new IOException(
                    "Invalid project directory."
            );
        }


        if (Files.exists(projectDirectory)) {

            throw new IOException(
                    "Project directory already exists."
            );
        }


        Files.createDirectories(projectDirectory);


        boolean completed = false;


        try {


            // ----------------------------------------
            // PROJECT CONFIGURATION
            // ----------------------------------------

            Path config =
                    projectDirectory.resolve("config");


            createDirectory(config);


            // ----------------------------------------
            // STAGE STRUCTURE
            // ----------------------------------------

            Path stage =
                    projectDirectory.resolve("stage");


            createDirectory(stage.resolve("pages"));

            createDirectory(stage.resolve("components"));

            createDirectory(
                    stage.resolve("webservices")
                            .resolve("easy")
            );

            createDirectory(
                    stage.resolve("webservices")
                            .resolve("java")
            );

            createDirectory(
                    stage.resolve("db")
                            .resolve("tables")
            );

            createDirectory(
                    stage.resolve("db")
                            .resolve("procedures")
            );

            createDirectory(
                    stage.resolve("db")
                            .resolve("views")
            );


            // ----------------------------------------
            // PRODUCTION STRUCTURE
            // ----------------------------------------

            Path production =
                    projectDirectory.resolve("production");


            createDirectory(
                    production.resolve("pages")
            );

            createDirectory(
                    production.resolve("components")
            );

            createDirectory(
                    production.resolve("webservices")
                            .resolve("easy")
            );

            createDirectory(
                    production.resolve("webservices")
                            .resolve("java")
            );

            createDirectory(
                    production.resolve("lib")
            );

            createDirectory(
                    production.resolve("db")
            );


            // ----------------------------------------
            // OTHER DIRECTORIES
            // ----------------------------------------

            createDirectory(
                    projectDirectory.resolve("writable")
            );

            createDirectory(
                    projectDirectory.resolve("backups")
            );

            createDirectory(
                    projectDirectory.resolve("docs")
            );


            // ----------------------------------------
            // PROJECT.JSON
            // ----------------------------------------

            Map<String, Object> projectMetadata =
                    new LinkedHashMap<>();


            projectMetadata.put(
                    "code",
                    project.code()
            );

            projectMetadata.put(
                    "name",
                    project.name()
            );

            projectMetadata.put(
                    "prodPort",
                    project.prodPort()
            );

            projectMetadata.put(
                    "stagePort",
                    project.stagePort()
            );

            projectMetadata.put(
                    "prodContext",
                    project.prodContext()
            );

            projectMetadata.put(
                    "stageContext",
                    project.stageContext()
            );

            projectMetadata.put(
                    "rootPage",
                    project.rootPage()
            );

            projectMetadata.put(
                    "dbName",
                    productionDatabase
            );

            projectMetadata.put(
                    "stageDbName",
                    stageDatabase
            );

            projectMetadata.put(
                    "createdAt",
                    Instant.now().toString()
            );

            projectMetadata.put(
                    "schemaVersion",
                    1
            );


            writeJson(
                    projectDirectory.resolve("project.json"),
                    projectMetadata
            );


            // ----------------------------------------
            // APP.PROPERTIES
            // ----------------------------------------

            Properties appProperties =
                    new Properties();


            appProperties.setProperty(
                    "app.code",
                    project.code()
            );

            appProperties.setProperty(
                    "app.name",
                    project.name()
            );

            appProperties.setProperty(
                    "app.rootPage",
                    project.rootPage()
            );

            appProperties.setProperty(
                    "app.database.production",
                    productionDatabase
            );

            appProperties.setProperty(
                    "app.database.stage",
                    stageDatabase
            );

            appProperties.setProperty(
                    "app.context.production",
                    project.prodContext()
            );

            appProperties.setProperty(
                    "app.context.stage",
                    project.stageContext()
            );


            Path appPropertiesFile =
                    config.resolve("app.properties");


            try (
                    var output = Files.newOutputStream(
                            appPropertiesFile,
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE
                    )
            ) {

                appProperties.store(
                        output,
                        "Jali Project Configuration"
                );
            }


            // Use explicit mutable maps because Map.of
            // does not accept null values.

            Map<String, Object> errorConfiguration =
                    new LinkedHashMap<>();


            errorConfiguration.put(
                    "403",
                    Map.of(
                            "page",
                            "Custom403",
                            "message",
                            "You don't have access to this area."
                    )
            );

            errorConfiguration.put(
                    "404",
                    createErrorPageConfiguration(
                            null,
                            "Not found."
                    )
            );

            errorConfiguration.put(
                    "500",
                    createErrorPageConfiguration(
                            null,
                            "Something went wrong."
                    )
            );


            writeJson(
                    config.resolve("errors.json"),
                    errorConfiguration
            );


            // ----------------------------------------
            // GLOBALS.JSON
            // ----------------------------------------

            Map<String, Object> globals =
                    Map.of(
                            "scopes",
                            Map.of(
                                    "project",
                                    Map.of(
                                            "$projectName",
                                            project.name()
                                    ),

                                    "css",
                                    Map.of(),

                                    "html",
                                    Map.of(),

                                    "js",
                                    Map.of()
                            )
                    );


            writeJson(
                    config.resolve("globals.json"),
                    globals
            );


            // ----------------------------------------
            // PRODUCTION DB APPLIED INDEX
            // ----------------------------------------

            Map<String, Object> applied =
                    Map.of(
                            "version",
                            1,
                            "artifacts",
                            Map.of()
                    );


            writeJson(
                    production.resolve("db")
                            .resolve("_applied.json"),
                    applied
            );


            completed = true;


        } finally {

            if (!completed) {

                deleteTree(projectDirectory);
            }
        }


        LOGGER.info(
                "Created project filesystem: " + projectDirectory
        );


        return projectDirectory;
    }


    // ========================================================
    // ERROR PAGE CONFIGURATION
    // ========================================================

    private static Map<String, Object> createErrorPageConfiguration(
            String page,
            String message
    ) {

        Map<String, Object> result =
                new LinkedHashMap<>();


        result.put("page", page);

        result.put("message", message);


        return result;
    }


    // ========================================================
    // DIRECTORY CREATION
    // ========================================================

    private static void createDirectory(
            Path directory
    ) throws IOException {

        Files.createDirectories(directory);


        if (!Files.isDirectory(directory)) {

            throw new IOException(
                    "Unable to create directory: " + directory
            );
        }
    }


    // ========================================================
    // JSON FILE WRITING
    // ========================================================

    /**
     * Creates a JSON file without replacing an existing file.
     *
     * A temporary file is used before final placement.
     */
    private static void writeJson(
            Path destination,
            Object value
    ) throws IOException {

        byte[] content =
                JSON.writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(value);


        writeNewFile(
                destination,
                new String(
                        content,
                        StandardCharsets.UTF_8
                )
        );
    }


    // ========================================================
    // SAFE FILE WRITING
    // ========================================================

    private static void writeNewFile(
            Path destination,
            String content
    ) throws IOException {

        Path temporary =
                Files.createTempFile(
                        destination.getParent(),
                        "jali-project-",
                        ".tmp"
                );


        try {

            Files.writeString(
                    temporary,
                    content,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING
            );


            try {

                Files.move(
                        temporary,
                        destination,
                        StandardCopyOption.ATOMIC_MOVE
                );

            } catch (AtomicMoveNotSupportedException exception) {

                Files.move(
                        temporary,
                        destination
                );
            }


        } finally {

            Files.deleteIfExists(temporary);
        }
    }


    // ========================================================
    // PROJECT RETRIEVAL
    // ========================================================

    /**
     * Returns one active project.
     *
     * @param code project code
     */
    public Optional<ProjectInfo> getProject(
            String code
    ) {

        ensureRunning();

        validateProjectCode(code);


        List<Map<String, Object>> rows =
                database.querySystem(
                        1,
                        """
                        SELECT
                            ProjectId,
                            Code,
                            Name,
                            ProdPort,
                            StagePort,
                            ProdContext,
                            StageContext,
                            RootPage,
                            DbName,
                            IsActive,
                            CreatedAt
                        FROM Projects.Projects
                        WHERE Code = ?
                          AND IsActive = 1
                        """,
                        code
                );


        if (rows.isEmpty()) {

            return Optional.empty();
        }


        return Optional.of(
                toProjectInfo(rows.get(0))
        );
    }


    // ========================================================
    // PROJECT LISTING
    // ========================================================

    /**
     * Returns projects accessible by an authenticated session.
     *
     * Main administrator:
     * All active projects.
     *
     * Developer:
     * Only projects with membership.
     */
    public List<ProjectInfo> listProjects(
            Session session
    ) {

        ensureRunning();


        if (session == null
                || session.mustChangePassword()) {

            return List.of();
        }


        List<Map<String, Object>> rows;


        if (session.administrator()) {

            rows = database.querySystem(
                    MAX_PROJECTS_QUERY_ROWS,
                    """
                    SELECT
                        ProjectId,
                        Code,
                        Name,
                        ProdPort,
                        StagePort,
                        ProdContext,
                        StageContext,
                        RootPage,
                        DbName,
                        IsActive,
                        CreatedAt
                    FROM Projects.Projects
                    WHERE IsActive = 1
                    ORDER BY Name
                    """
            );

        } else {

            List<Map<String, Object>> accessible =
                    authorization.getAccessibleProjects(session);


            rows = accessible;
        }


        List<ProjectInfo> result =
                new ArrayList<>();


        for (Map<String, Object> row : rows) {

            result.add(
                    toProjectInfo(row)
            );
        }


        return Collections.unmodifiableList(result);
    }


    // ========================================================
    // DATABASE ROW CONVERSION
    // ========================================================

    private static ProjectInfo toProjectInfo(
            Map<String, Object> row
    ) {

        return new ProjectInfo(
                asInt(row.get("ProjectId")),
                String.valueOf(row.get("Code")),
                String.valueOf(row.get("Name")),
                asInt(row.get("ProdPort")),
                asInt(row.get("StagePort")),
                String.valueOf(row.get("ProdContext")),
                String.valueOf(row.get("StageContext")),
                String.valueOf(row.get("RootPage")),
                String.valueOf(row.get("DbName")),
                asBoolean(row.get("IsActive")),
                row.get("CreatedAt") == null
                        ? null
                        : row.get("CreatedAt").toString()
        );
    }


    private static int asInt(
            Object value
    ) {

        if (value instanceof Number number) {

            return number.intValue();
        }

        throw new IllegalArgumentException(
                "Expected numeric database value."
        );
    }


    private static boolean asBoolean(
            Object value
    ) {

        if (value instanceof Boolean result) {

            return result;
        }

        if (value instanceof Number number) {

            return number.intValue() != 0;
        }

        return value != null
                && "true".equalsIgnoreCase(
                        value.toString()
                );
    }


    /**
     * Permanently rolls back a project created by a failed import operation.
     * This is intentionally separate from normal project archiving: it
     * removes the newly-created project databases as well as its metadata.
     * Call only while the project is still in the import transaction's
     * ownership and before it is exposed to developers.
     */
    public void rollbackProjectCreation(ProjectInfo project) {
        ensureRunning();
        if (project == null) return;
        projectLock.lock();
        try {
            validateProjectCode(project.code());
            Path root = projectsDirectory.resolve(project.code()).toAbsolutePath().normalize();
            if (!root.startsWith(projectsDirectory.toAbsolutePath().normalize())
                    || root.equals(projectsDirectory.toAbsolutePath().normalize())
                    || Files.isSymbolicLink(root)) {
                throw new ProjectException("project_rollback_path_invalid",
                        "The project directory cannot be safely rolled back.");
            }

            // Stop routing and release pooled connections before dropping DBs.
            removeProjectBindings(project.code());
            database.removeProjectDatabases(project.code());

            database.transactionSystem(transaction -> {
                List<Map<String, Object>> rows = transaction.query(1,
                        "SELECT ProjectId FROM Projects.Projects WHERE Code = ?", project.code());
                if (!rows.isEmpty()) {
                    Object rawId = rows.get(0).get("ProjectId");
                    int actualId = rawId instanceof Number n ? n.intValue() : -1;
                    if (actualId != project.projectId()) {
                        throw new ProjectException("project_rollback_identity_mismatch",
                                "The project identity changed; refusing to remove an unrelated project.");
                    }
                    transaction.update("""
                            DELETE dependency
                            FROM Artifacts.Dependencies dependency
                            INNER JOIN Artifacts.Versions version
                                ON version.Id = dependency.FromVersionId
                            WHERE version.ProjectId = ?
                            """, project.projectId());
                    transaction.update("DELETE FROM Artifacts.Versions WHERE ProjectId = ?", project.projectId());
                    transaction.update("DELETE FROM Projects.Memberships WHERE ProjectId = ?", project.projectId());
                    transaction.update("DELETE FROM Projects.Projects WHERE ProjectId = ?", project.projectId());
                }
                return null;
            });

            String productionDatabase = project.databaseName();
            String stageDatabase = STAGE_DATABASE_PREFIX + productionDatabase;
            try { dropSqlDatabase(stageDatabase); }
            catch (RuntimeException exception) {
                LOGGER.log(Level.SEVERE, "Could not drop imported Stage database during rollback: " + stageDatabase, exception);
                throw exception;
            }
            try { dropSqlDatabase(productionDatabase); }
            catch (RuntimeException exception) {
                LOGGER.log(Level.SEVERE, "Could not drop imported Production database during rollback: " + productionDatabase, exception);
                throw exception;
            }

            try {
                deleteTree(root);
            } catch (IOException exception) {
                throw new ProjectException("project_rollback_filesystem_failed",
                        "The project databases were removed, but its directory could not be deleted.", exception);
            }
            LOGGER.info("Rolled back newly created project after failed import: " + project.code());
        } finally {
            projectLock.unlock();
        }
    }


    // ========================================================
    // PROJECT ARCHIVING
    // ========================================================

    /**
     * Soft-deletes a project.
     *
     * Actions:
     *
     * 1. Move project directory to _trash.
     * 2. Mark project inactive.
     * 3. Remove project memberships.
     * 4. Remove project routes.
     * 5. Close project database pools.
     *
     * SQL Server databases remain intact.
     *
     * This makes project deletion reversible at the
     * filesystem and database level.
     */
    public ProjectInfo archiveProject(
            String projectCode
    ) {

        ensureRunning();

        projectLock.lock();


        try {

            validateProjectCode(projectCode);


            ProjectInfo project =
                    getProject(projectCode).orElseThrow(
                            () -> new ProjectException(
                                    "project_not_found",
                                    "Project does not exist or is already archived."
                            )
                    );


            Path source =
                    projectsDirectory.resolve(projectCode)
                            .normalize();


            if (!source.startsWith(projectsDirectory)
                    || Files.isSymbolicLink(source)
                    || !Files.isDirectory(source)) {

                throw new ProjectException(
                        "project_directory_invalid",
                        "Project directory is missing or invalid."
                );
            }


            Files.createDirectories(trashDirectory);


            Path destination =
                    trashDirectory.resolve(
                            projectCode
                            + "-"
                            + Instant.now().toEpochMilli()
                    );


            // ----------------------------------------
            // MOVE DIRECTORY FIRST
            // ----------------------------------------

            moveDirectory(
                    source,
                    destination
            );


            try {


                // ------------------------------------
                // DATABASE TRANSACTION
                // ------------------------------------

                database.transactionSystem(
                        transaction -> {


                            transaction.update(
                                    """
                                    DELETE FROM Projects.Memberships
                                    WHERE ProjectId =
                                    (
                                        SELECT ProjectId
                                        FROM Projects.Projects
                                        WHERE Code = ?
                                    )
                                    """,
                                    projectCode
                            );


                            int updated =
                                    transaction.update(
                                            """
                                            UPDATE Projects.Projects
                                            SET IsActive = 0
                                            WHERE Code = ?
                                              AND IsActive = 1
                                            """,
                                            projectCode
                                    );


                            if (updated != 1) {

                                throw new ProjectException(
                                        "project_archive_failed",
                                        "Unable to archive project."
                                );
                            }


                            return null;
                        }
                );


            } catch (Exception exception) {


                // ------------------------------------
                // RESTORE DIRECTORY ON DB FAILURE
                // ------------------------------------

                try {

                    moveDirectory(
                            destination,
                            source
                    );

                } catch (Exception restoreException) {

                    exception.addSuppressed(
                            restoreException
                    );
                }


                throw exception;
            }


            // ----------------------------------------
            // REMOVE ROUTES
            // ----------------------------------------

            removeProjectBindings(projectCode);


            // ----------------------------------------
            // RELEASE CONNECTION POOLS
            // ----------------------------------------

            database.removeProjectDatabases(projectCode);


            LOGGER.warning(
                    "Project archived: " + projectCode
            );


            return new ProjectInfo(
                    project.projectId(),
                    project.code(),
                    project.name(),
                    project.prodPort(),
                    project.stagePort(),
                    project.prodContext(),
                    project.stageContext(),
                    project.rootPage(),
                    project.databaseName(),
                    false,
                    project.createdAt()
            );


        } catch (ProjectException exception) {

            throw exception;

        } catch (Exception exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Project archival failed: " + projectCode,
                    exception
            );


            throw new ProjectException(
                    "project_archive_failed",
                    "Unable to archive project.",
                    exception
            );


        } finally {

            projectLock.unlock();
        }
    }


    // ========================================================
    // DIRECTORY MOVEMENT
    // ========================================================

    /**
     * Moves a project directory.
     *
     * Atomic move is preferred when supported.
     */
    private static void moveDirectory(
            Path source,
            Path destination
    ) throws IOException {

        try {

            Files.move(
                    source,
                    destination,
                    StandardCopyOption.ATOMIC_MOVE
            );

        } catch (AtomicMoveNotSupportedException exception) {

            Files.move(
                    source,
                    destination
            );
        }
    }


    // ========================================================
    // TREE DELETION
    // ========================================================

    /**
     * Deletes a directory tree.
     *
     * Used for failed project creation rollback.
     *
     * Symlinks are deleted as links and are never followed.
     */
    private static void deleteTree(
            Path root
    ) throws IOException {

        if (root == null || !Files.exists(root)) {

            return;
        }


        try (
                Stream<Path> paths = Files.walk(root)
        ) {

            for (Path path :
                    paths.sorted(
                            Comparator.reverseOrder()
                    ).toList()) {

                Files.deleteIfExists(path);
            }
        }
    }


    // ========================================================
    // ROUTE REGISTRY
    // ========================================================

    /**
     * Registers production and stage bindings for a project.
     */
    private void registerProjectBindings(
            ProjectInfo project
    ) {

        removeProjectBindings(project.code());


        routeBindings.add(
                new RouteBinding(
                        project.projectId(),
                        project.code(),
                        Database.Environment.PRODUCTION,
                        project.prodPort(),
                        project.prodContext()
                )
        );


        routeBindings.add(
                new RouteBinding(
                        project.projectId(),
                        project.code(),
                        Database.Environment.STAGE,
                        project.stagePort(),
                        project.stageContext()
                )
        );
    }


    /**
     * Removes both environment bindings for a project.
     */
    private void removeProjectBindings(
            String projectCode
    ) {

        routeBindings.removeIf(
                binding -> binding.projectCode()
                        .equalsIgnoreCase(projectCode)
        );
    }


    // ========================================================
    // ROUTE RESOLUTION
    // ========================================================

    /**
     * Resolves an incoming request to a project environment.
     *
     * Routing uses:
     *
     * Incoming port
     * Incoming URI path
     *
     * The most specific matching context wins.
     *
     * Example:
     *
     * Port: 9091
     * Path: /myApp/dashboard
     *
     * Result:
     * IFMS / PRODUCTION
     *
     *
     * Port: 9091
     * Path: /stage/myApp/dashboard
     *
     * Result:
     * IFMS / STAGE
     */
    public Optional<RouteBinding> resolveRoute(
            int port,
            String requestPath
    ) {

        if (port < 1
                || requestPath == null
                || !requestPath.startsWith("/")) {

            return Optional.empty();
        }


        RouteBinding bestMatch = null;


        for (RouteBinding binding : routeBindings) {

            if (binding.port() != port) {

                continue;
            }


            if (!contextMatches(
                    binding.contextPath(),
                    requestPath
            )) {

                continue;
            }


            if (bestMatch == null
                    || binding.contextPath().length()
                            > bestMatch.contextPath().length()) {

                bestMatch = binding;
            }
        }


        return Optional.ofNullable(bestMatch);
    }


    /**
     * Tests whether a path belongs to a context.
     *
     * The trailing slash prevents:
     *
     * /app/
     *
     * from accidentally matching:
     *
     * /application/
     */
    private static boolean contextMatches(
            String context,
            String path
    ) {

        if (context.equals("/")) {

            return path.startsWith("/");
        }


        if (path.equals(
                context.substring(
                        0,
                        context.length() - 1
                )
        )) {

            return true;
        }


        return path.startsWith(context);
    }


    /**
     * Returns all registered project route bindings.
     */
    public List<RouteBinding> getRouteBindings() {

        return Collections.unmodifiableList(
                new ArrayList<>(routeBindings)
        );
    }


    // ========================================================
    // REGISTRY RELOAD
    // ========================================================

    /**
     * Reloads active projects from JaliSystemDB.
     *
     * Used during startup and after database migrations.
     *
     * Existing routes are replaced with the current
     * active project definitions.
     *
     * Database pool registration is attempted for every
     * active project.
     */
    public void reloadRegistry() {

        ensureRunning();

        projectLock.lock();


        try {

            if (!database.isSystemDatabaseConfigured()) {

                routeBindings.clear();

                return;
            }


            List<Map<String, Object>> projects =
                    database.querySystem(
                            MAX_PROJECTS_QUERY_ROWS,
                            """
                            SELECT
                                ProjectId,
                                Code,
                                Name,
                                ProdPort,
                                StagePort,
                                ProdContext,
                                StageContext,
                                RootPage,
                                DbName,
                                IsActive,
                                CreatedAt
                            FROM Projects.Projects
                            WHERE IsActive = 1
                            """
                    );


            routeBindings.clear();


            for (Map<String, Object> row : projects) {

                ProjectInfo project =
                        toProjectInfo(row);


                registerProjectBindings(project);


                // ------------------------------------
                // DATABASE POOLS
                // ------------------------------------

                if (database.isProjectRegistered(
                        project.code()
                )) {

                    continue;
                }


                String productionDatabase =
                        project.databaseName();


                String stageDatabase =
                        STAGE_DATABASE_PREFIX
                        + productionDatabase;


                try {

                    registerDatabasePools(
                            project.code(),
                            productionDatabase,
                            stageDatabase
                    );


                } catch (Exception exception) {

                    LOGGER.log(
                            Level.WARNING,
                            "Database pools could not be restored for project: "
                            + project.code(),
                            exception
                    );
                }
            }


            LOGGER.info(
                    "Project registry reloaded. Active projects: "
                    + projects.size()
            );


        } finally {

            projectLock.unlock();
        }
    }


    // ========================================================
    // PROJECT REQUEST ENDPOINTS
    // ========================================================

    /**
     * GET /api/projects
     *
     * Returns projects visible to the authenticated user.
     */
    private HTTP.Response handleListProjects(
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


        if (!database.isSystemDatabaseConfigured()) {

            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "system_database_unavailable"
                    )
            );
        }


        try {

            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "projects",
                            listProjects(session)
                    )
            );


        } catch (Database.DatabaseException exception) {

            LOGGER.log(
                    Level.SEVERE,
                    "Project listing failed.",
                    exception
            );


            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "project_listing_failed"
                    )
            );
        }
    }


    // ========================================================
    // GET PROJECT ENDPOINT
    // ========================================================

    /**
     * GET /api/projects/{projectCode}
     *
     * Returns project information if the current
     * user belongs to the project.
     */
    private HTTP.Response handleGetProject(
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


        String code =
                request.pathParam("projectCode");


        try {

            validateProjectCode(code);


            Optional<ProjectInfo> project =
                    getProject(code);


            if (project.isEmpty()) {

                return HTTP.Response.json(
                        404,
                        Map.of(
                                "error",
                                "project_not_found"
                        )
                );
            }


            if (!authorization.hasProjectAccess(
                    session,
                    code
            )) {

                return forbidden();
            }


            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "project",
                            project.get()
                    )
            );


        } catch (IllegalArgumentException exception) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_project_code"
                    )
            );


        } catch (Database.DatabaseException exception) {

            return HTTP.Response.json(
                    503,
                    Map.of(
                            "error",
                            "project_unavailable"
                    )
            );
        }
    }


    // ========================================================
    // CREATE PROJECT ENDPOINT
    // ========================================================

    /**
     * POST /api/projects
     *
     * Main administrator only.
     *
     * Expected JSON:
     *
     * {
     *     "code": "IFMS",
     *     "name": "Inventory Management System",
     *     "prodPort": 9091,
     *     "stagePort": 9091,
     *     "prodContext": "/myApp/",
     *     "stageContext": "/stage/myApp/",
     *     "rootPage": "Home"
     * }
     */
    private HTTP.Response handleCreateProject(
            HTTP.Request request
    ) throws IOException {

        Session session =
                authentication.currentSession(request);


        if (session == null) {

            return unauthorized();
        }


        if (!session.administrator()) {

            return forbidden();
        }


        if (!isLocalRequest(request)) {

            return forbidden();
        }


        ProjectCreateRequest input;


        try {

            input = request.json(
                    ProjectCreateRequest.class
            );

        } catch (HTTP.HttpException exception) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_request"
                    )
            );
        }


        try {

            ProjectDefinition definition =
                    new ProjectDefinition(
                            input.code(),
                            input.name(),
                            input.prodPort(),
                            input.stagePort(),
                            input.prodContext(),
                            input.stageContext(),
                            input.rootPage()
                    );


            ProjectInfo project =
                    createProject(definition);


            return HTTP.Response.json(
                    201,
                    Map.of(
                            "success",
                            true,
                            "project",
                            project
                    )
            );


        } catch (IllegalArgumentException exception) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_project_definition",
                            "message",
                            exception.getMessage()
                    )
            );


        } catch (ProjectException exception) {

            if ("project_database_permission_required".equals(exception.code())) {
                return HTTP.Response.json(409, Map.of(
                        "error", exception.code(), "message", exception.getMessage()));
            }
            return HTTP.Response.json(
                    409,
                    Map.of(
                            "error",
                            exception.code()
                    )
            );
        }
    }


    // ========================================================
    // DELETE PROJECT ENDPOINT
    // ========================================================

    /**
     * DELETE /api/projects/{projectCode}
     *
     * Main administrator only.
     *
     * Performs soft deletion.
     *
     * SQL Server databases remain untouched.
     */
    private HTTP.Response handleDeleteProject(
            HTTP.Request request
    ) {

        Session session =
                authentication.currentSession(request);


        if (session == null) {

            return unauthorized();
        }


        if (!session.administrator()
                || !isLocalRequest(request)) {

            return forbidden();
        }


        String code =
                request.pathParam("projectCode");


        try {

            ProjectInfo archived =
                    archiveProject(code);


            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "message",
                            "Project archived successfully.",
                            "project",
                            archived
                    )
            );


        } catch (ProjectException exception) {

            return HTTP.Response.json(
                    409,
                    Map.of(
                            "error",
                            exception.code()
                    )
            );
        }
    }


    /** PATCH /api/projects/{projectCode}/root-page — updates the selected root Page. */
    private HTTP.Response handleSetRootPage(HTTP.Request request) {
        Session session = authentication.currentSession(request);
        if (session == null) return unauthorized();
        if (session.mustChangePassword()) return passwordChangeRequired();

        String code = request.pathParam("projectCode");
        if (!authorization.hasPermission(session, code, "config:write")
                && !authorization.hasPermission(session, code, "component:write")) return forbidden();
        try {
            Map<?, ?> payload = request.json(Map.class);
            Object rawName = payload == null ? null : payload.get("rootPage");
            String rootPage = rawName == null ? "" : String.valueOf(rawName).trim();
            if (!rootPage.matches("[A-Za-z][A-Za-z0-9_-]{0,79}")) {
                return HTTP.Response.json(400, Map.of(
                        "success", false,
                        "error", "invalid_root_page",
                        "message", "Root Page must be a valid Page artifact name."
                ));
            }
            ProjectInfo updated = updateRootPage(code, rootPage);
            return HTTP.Response.json(Map.of(
                    "success", true,
                    "project", updated,
                    "message", "Project root Page updated."
            ));
        } catch (ProjectException exception) {
            return HTTP.Response.json(404, Map.of("success", false, "error", exception.code(), "message", exception.getMessage()));
        } catch (Exception exception) {
            LOGGER.log(Level.WARNING, "Unable to update the project's root Page.", exception);
            return HTTP.Response.json(500, Map.of(
                    "success", false, "error", "root_page_update_failed",
                    "message", "The project root Page could not be updated."
            ));
        }
    }

    /** Updates the project-level root Page pointer in SQL Server and project configuration. */
    public ProjectInfo updateRootPage(String projectCode, String rootPage) {
        ensureRunning();
        validateProjectCode(projectCode);
        if (rootPage == null || !rootPage.matches("[A-Za-z][A-Za-z0-9_-]{0,79}")) {
            throw new IllegalArgumentException("Invalid root Page name.");
        }
        projectLock.lock();
        try {
            ProjectInfo current = getProject(projectCode).orElseThrow(() ->
                    new ProjectException("project_not_found", "Project does not exist."));
            int changed = database.transactionSystem(transaction -> transaction.update(
                    "UPDATE Projects.Projects SET RootPage = ? WHERE Code = ? AND IsActive = 1",
                    rootPage, projectCode));
            if (changed != 1) throw new ProjectException("root_page_update_failed", "Project root Page was not updated.");

            Path projectDirectory = projectsDirectory.resolve(projectCode).normalize();
            if (!projectDirectory.startsWith(projectsDirectory)
                    || Files.isSymbolicLink(projectDirectory)
                    || !Files.isDirectory(projectDirectory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new ProjectException("project_directory_invalid", "Project directory is missing or unsafe.");
            }
            Path metadataFile = projectDirectory.resolve("project.json");
            if (!Files.isRegularFile(metadataFile, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(metadataFile)) {
                throw new ProjectException("project_metadata_missing", "Project metadata file is missing or unsafe.");
            }
            Map<String, Object> metadata = JSON.readValue(
                    Files.readAllBytes(metadataFile), new com.fasterxml.jackson.core.type.TypeReference<>() { });
            metadata.put("rootPage", rootPage);
            replaceFileAtomically(metadataFile, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(metadata));

            Path appConfig = projectDirectory.resolve("config").resolve("app.properties").normalize();
            if (appConfig.startsWith(projectDirectory) && Files.isRegularFile(appConfig, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && !Files.isSymbolicLink(appConfig)) {
                Properties properties = new Properties();
                try (var input = Files.newInputStream(appConfig)) { properties.load(input); }
                properties.setProperty("app.rootPage", rootPage);
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                properties.store(bytes, "Jali project configuration");
                replaceFileAtomically(appConfig, bytes.toByteArray());
            }
            return getProject(projectCode).orElseThrow(() ->
                    new ProjectException("project_not_found", "Project no longer exists."));
        } catch (ProjectException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ProjectException("root_page_update_failed", "Could not persist the project root Page.", exception);
        } finally {
            projectLock.unlock();
        }
    }

    private static void replaceFileAtomically(Path destination, byte[] content) throws IOException {
        Path temporary = destination.resolveSibling(destination.getFileName() + ".jali-tmp");
        if (Files.isSymbolicLink(temporary)) throw new IOException("Temporary configuration path is unsafe.");
        Files.write(temporary, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        try {
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    // ========================================================
    // REQUEST ADDRESS VALIDATION
    // ========================================================

    private static boolean isLocalRequest(
            HTTP.Request request
    ) {

        return request.remoteAddress() != null
                && request.remoteAddress().getAddress() != null
                && request.remoteAddress()
                        .getAddress()
                        .isLoopbackAddress();
    }


    // ========================================================
    // RESPONSE HELPERS
    // ========================================================

    private static HTTP.Response unauthorized() {

        return HTTP.Response.json(
                401,
                Map.of(
                        "error",
                        "unauthorized"
                )
        );
    }


    private static HTTP.Response forbidden() {

        return HTTP.Response.json(
                403,
                Map.of(
                        "error",
                        "forbidden"
                )
        );
    }


    private static HTTP.Response passwordChangeRequired() {

        return HTTP.Response.json(
                403,
                Map.of(
                        "error",
                        "password_change_required"
                )
        );
    }


    // ========================================================
    // PROJECT DEFINITION
    // ========================================================

    /**
     * Describes a new project before creation.
     *
     * Database names are generated automatically.
     *
     * Project ID is assigned by JaliSystemDB.
     */
    public record ProjectDefinition(

            String code,

            String name,

            int prodPort,

            int stagePort,

            String prodContext,

            String stageContext,

            String rootPage

    ) {}


    // ========================================================
    // PROJECT CREATE REQUEST
    // ========================================================

    /**
     * HTTP request representation used by the panel.
     */
    public record ProjectCreateRequest(

            String code,

            String name,

            int prodPort,

            int stagePort,

            String prodContext,

            String stageContext,

            String rootPage

    ) {}


    // ========================================================
    // PROJECT INFORMATION
    // ========================================================

    /**
     * Public project information.
     *
     * Database passwords and internal connection details
     * are deliberately excluded.
     */
    public record ProjectInfo(

            int projectId,

            String code,

            String name,

            int prodPort,

            int stagePort,

            String prodContext,

            String stageContext,

            String rootPage,

            String databaseName,

            boolean active,

            String createdAt

    ) {}


    // ========================================================
    // PROJECT ROUTE BINDING
    // ========================================================

    /**
     * Describes one production or stage route.
     *
     * A project generates two RouteBinding instances.
     */
    public record RouteBinding(

            int projectId,

            String projectCode,

            Database.Environment environment,

            int port,

            String contextPath

    ) {}


    // ========================================================
    // INTERNAL ROUTE CANDIDATE
    // ========================================================

    private record RouteCandidate(

            int port,

            String context

    ) {}


    // ========================================================
    // PROJECT EXCEPTION
    // ========================================================

    /**
     * Represents a project management failure.
     *
     * The code is safe to return to the panel.
     *
     * Internal SQL and filesystem details are kept
     * in the exception cause.
     */
    public static final class ProjectException
            extends RuntimeException {


        private final String code;


        public ProjectException(
                String code,
                String message
        ) {

            super(message);

            this.code = code;
        }


        public ProjectException(
                String code,
                String message,
                Throwable cause
        ) {

            super(message, cause);

            this.code = code;
        }


        public String code() {

            return code;
        }
    }


    // ========================================================
    // APPLICATION INFORMATION
    // ========================================================

    /**
     * Returns whether the subsystem is running.
     */
    public boolean isRunning() {

        return running;
    }


    /**
     * Returns the projects directory.
     */
    public Path getProjectsDirectory() {

        return projectsDirectory;
    }


    /**
     * Returns the trash directory.
     */
    public Path getTrashDirectory() {

        return trashDirectory;
    }


    /**
     * Returns the current number of registered routes.
     *
     * Each active project normally contributes two routes.
     */
    public int getRegisteredRouteCount() {

        return routeBindings.size();
    }


    // ========================================================
    // PROJECT CODE VALIDATION
    // ========================================================

    private static void validateProjectCode(
            String code
    ) {

        if (code == null
                || !code.matches(
                        "[A-Za-z][A-Za-z0-9_]{2,30}"
                )) {

            throw new IllegalArgumentException(
                    "Invalid project code."
            );
        }
    }


    // ========================================================
    // STATE VALIDATION
    // ========================================================

    private void ensureRunning() {

        if (!running) {

            throw new IllegalStateException(
                    "Projects subsystem is not running."
            );
        }
    }


    // ========================================================
    // SUBSYSTEM SHUTDOWN
    // ========================================================

    /**
     * Stops the Projects subsystem.
     *
     * Active project directories and SQL databases
     * are preserved.
     *
     * Project routes are cleared.
     *
     * Project database pools are released.
     */
    @Override
    public synchronized void stop() {

        if (!running) {

            return;
        }


        LOGGER.info(
                "Stopping Jali Projects subsystem."
        );


        // --------------------------------------------
        // REMOVE HTTP ROUTES
        // --------------------------------------------

        if (http != null) {

            http.removeRoute(
                    "GET",
                    PROJECTS_ROUTE
            );

            http.removeRoute(
                    "POST",
                    PROJECTS_ROUTE
            );

            http.removeRoute(
                    "GET",
                    PROJECT_ROUTE
            );

            http.removeRoute(
                    "DELETE",
                    PROJECT_ROUTE
            );
        }


        // --------------------------------------------
        // RELEASE PROJECT DATABASE POOLS
        // --------------------------------------------

        for (String projectCode : database.getRegisteredProjects()) {

            database.removeProjectDatabases(projectCode);
        }


        // --------------------------------------------
        // CLEAR ROUTES
        // --------------------------------------------

        routeBindings.clear();


        // --------------------------------------------
        // CLEAR REFERENCES
        // --------------------------------------------

        http = null;

        core = null;


        running = false;


        LOGGER.info(
                "Jali Projects subsystem stopped."
        );
    }


    @Override
    public void close() {

        stop();
    }

}
