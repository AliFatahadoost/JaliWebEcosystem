package io.jali.database;

import io.jali.core.Core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/**
 * DatabaseMigrations
 *
 * Manages versioned SQL Server schema migrations for Jali.
 *
 * Responsibilities:
 *
 * 1. Maintain the database migration history.
 * 2. Determine which migrations have already been applied.
 * 3. Execute pending migrations in version order.
 * 4. Calculate and verify migration checksums.
 * 5. Prevent an already-applied migration from being silently changed.
 * 6. Provide migration status and validation reports.
 *
 * Design rules:
 *
 * - Migrations are append-only.
 * - Existing migrations must never be silently rewritten.
 * - New schema changes require a new migration version.
 * - Migration history is stored inside JaliSystemDB.
 * - Each migration is executed only once after successful registration.
 * - Database schemas and tables use SQL Server syntax.
 *
 * IMPORTANT:
 *
 * This class does not automatically execute migrations when started.
 * The application must explicitly call migrate() after the database
 * connection has been initialized.
 */
public final class DatabaseMigrations implements Core.Subsystem {

    /*
     * ------------------------------------------------------------
     * Dependencies
     * ------------------------------------------------------------
     */

    private final Database database;

    /*
     * ------------------------------------------------------------
     * Runtime state
     * ------------------------------------------------------------
     */

    private final AtomicBoolean running = new AtomicBoolean(false);

    private final Object migrationLock = new Object();

    /*
     * ------------------------------------------------------------
     * Migration definitions
     * ------------------------------------------------------------
     */

    private static final List<Migration> MIGRATIONS =
            createMigrations();

    /*
     * ------------------------------------------------------------
     * Constructor
     * ------------------------------------------------------------
     */

    /**
     * Creates the database migration manager.
     *
     * @param database initialized database service
     */
    public DatabaseMigrations(Database database) {

        this.database = Objects.requireNonNull(
                database,
                "Database service cannot be null."
        );
    }

    /*
     * ------------------------------------------------------------
     * Core lifecycle
     * ------------------------------------------------------------
     */

    /**
     * Starts the migration subsystem.
     *
     * Migrations are not automatically executed here. This prevents
     * schema operations from running before the application has
     * completed its database configuration and connection setup.
     */
    @Override
    public void start(Core core) {

        if (!running.compareAndSet(false, true)) {
            return;
        }
    }

    /**
     * Stops the migration subsystem.
     */
    @Override
    public void stop() {

        running.set(false);
    }

    /**
     * Returns whether the subsystem is running.
     */
    public boolean isRunning() {

        return running.get();
    }

    /*
     * ------------------------------------------------------------
     * Migration execution
     * ------------------------------------------------------------
     */

    /**
     * Executes all pending migrations.
     *
     * Migrations are executed in ascending version order.
     *
     * Already-applied migrations are skipped after their checksums
     * have been validated.
     *
     * @return migration execution report
     */
    public MigrationReport migrate() {

        return migrateTo(Integer.MAX_VALUE);
    }

    /**
     * Executes pending migrations up to a specified version.
     *
     * This is useful when an installation needs to stop at a particular
     * schema version.
     *
     * @param targetVersion maximum migration version to execute
     * @return migration execution report
     */
    public MigrationReport migrateTo(int targetVersion) {

        ensureRunning();

        if (targetVersion < 1) {
            throw new IllegalArgumentException(
                    "Target migration version must be positive."
            );
        }

        synchronized (migrationLock) {

            /*
             * The history table must exist before migration status
             * can be read.
             */
            ensureMigrationHistoryTable();

            Map<Integer, AppliedMigration> applied =
                    loadAppliedMigrations(true);

            List<Integer> newlyApplied = new ArrayList<>();
            List<Integer> alreadyApplied = new ArrayList<>();

            for (Migration migration : MIGRATIONS) {

                if (migration.version() > targetVersion) {
                    break;
                }

                AppliedMigration existing =
                        applied.get(migration.version());

                String expectedChecksum =
                        calculateChecksum(migration);

                /*
                 * The migration already exists in the history table.
                 * Verify that the source definition has not changed.
                 */
                if (existing != null) {

                    if (!existing.checksum().equalsIgnoreCase(
                            expectedChecksum
                    )) {

                        throw new IllegalStateException(
                                "Migration checksum mismatch for version "
                                        + migration.version()
                                        + ". The migration may have been "
                                        + "modified after being applied."
                        );
                    }

                    alreadyApplied.add(migration.version());
                    continue;
                }

                /*
                 * Execute the migration.
                 *
                 * Migration statements are designed to be idempotent.
                 * If a failure occurs before the history entry is written,
                 * executing the migration again should be safe.
                 */
                applyMigration(migration, expectedChecksum);

                newlyApplied.add(migration.version());
            }

            return new MigrationReport(
                    newlyApplied,
                    alreadyApplied,
                    Instant.now(),
                    targetVersion
            );
        }
    }

    /**
     * Executes one migration and records it in migration history.
     *
     * The history record is inserted only after all migration statements
     * finish successfully.
     */
    private void applyMigration(
            Migration migration,
            String checksum
    ) {

        for (String statement : migration.statements()) {

            if (statement == null || statement.isBlank()) {
                continue;
            }

            database.executeMigration(statement);
        }

        database.updateMigration(
                """
                INSERT INTO [System].[SchemaMigrations]
                (
                    Version,
                    Name,
                    Checksum,
                    AppliedAt
                )
                VALUES (?, ?, ?, ?)
                """,
                migration.version(),
                migration.name(),
                checksum,
                Timestamp.from(Instant.now())
        );
    }

    /*
     * ------------------------------------------------------------
     * Migration history
     * ------------------------------------------------------------
     */

    /**
     * Creates the migration history schema and table when necessary.
     *
     * This is the only database structure created outside the regular
     * migration sequence because the migration engine needs a place
     * to record which migrations have already executed.
     */
    private void ensureMigrationHistoryTable() {

        database.executeMigration(
                """
                IF SCHEMA_ID(N'System') IS NULL
                BEGIN
                    EXEC(N'CREATE SCHEMA [System]');
                END;
                """
        );

        database.executeMigration(
                """
                IF OBJECT_ID(
                    N'[System].[SchemaMigrations]',
                    N'U'
                ) IS NULL
                BEGIN
                    CREATE TABLE [System].[SchemaMigrations]
                    (
                        Version INT NOT NULL,
                        Name NVARCHAR(200) NOT NULL,
                        Checksum CHAR(64) NOT NULL,
                        AppliedAt DATETIME2(3) NOT NULL,

                        CONSTRAINT PK_SchemaMigrations
                            PRIMARY KEY (Version)
                    );
                END;
                """
        );
    }

    /**
     * Loads all applied migrations from SQL Server.
     */
    private Map<Integer, AppliedMigration> loadAppliedMigrations(boolean applying) {

        String history = """
                SELECT Version, Name, Checksum, AppliedAt
                FROM [System].[SchemaMigrations]
                ORDER BY Version ASC
                """;
        List<Map<String, Object>> rows;
        if (applying) {
            rows = database.queryMigration(10000, history);
        } else {
            try {
                rows = database.querySystem(10000, history);
            } catch (Database.DatabaseException exception) {
                // A fresh database has no history table. Status must never create it.
                if (exception.getCause() instanceof java.sql.SQLException sql && sql.getErrorCode() == 208) {
                    return new LinkedHashMap<>();
                }
                throw exception;
            }
        }

        Map<Integer, AppliedMigration> result =
                new LinkedHashMap<>();

        for (Map<String, Object> row : rows) {

            int version = toInt(getColumn(row, "Version"));

            String name = Objects.toString(
                    getColumn(row, "Name"),
                    ""
            );

            String checksum = Objects.toString(
                    getColumn(row, "Checksum"),
                    ""
            );

            Object appliedAt = getColumn(row, "AppliedAt");

            Instant timestamp = toInstant(appliedAt);

            result.put(
                    version,
                    new AppliedMigration(
                            version,
                            name,
                            checksum,
                            timestamp
                    )
            );
        }

        return result;
    }

    /**
     * Returns the applied migration history.
     */
    public List<AppliedMigration> getAppliedMigrations() {

        ensureRunning();

        synchronized (migrationLock) {

            List<AppliedMigration> result =
                    new ArrayList<>(
                            loadAppliedMigrations(false).values()
                    );

            result.sort(
                    Comparator.comparingInt(
                            AppliedMigration::version
                    )
            );

            return Collections.unmodifiableList(result);
        }
    }

    /**
     * Returns migration definitions that have not yet been applied.
     *
     * Existing checksums are also validated.
     */
    public List<MigrationInfo> getPendingMigrations() {

        ensureRunning();

        synchronized (migrationLock) {

            Map<Integer, AppliedMigration> applied =
                    loadAppliedMigrations(false);

            List<MigrationInfo> pending = new ArrayList<>();

            for (Migration migration : MIGRATIONS) {

                AppliedMigration existing =
                        applied.get(migration.version());

                String checksum = calculateChecksum(migration);

                if (existing == null) {

                    pending.add(
                            new MigrationInfo(
                                    migration.version(),
                                    migration.name(),
                                    checksum,
                                    false,
                                    false
                            )
                    );

                } else {

                    boolean checksumMatches =
                            existing.checksum().equalsIgnoreCase(
                                    checksum
                            );

                    if (!checksumMatches) {

                        throw new IllegalStateException(
                                "Migration checksum mismatch for version "
                                        + migration.version()
                        );
                    }
                }
            }

            return Collections.unmodifiableList(pending);
        }
    }

    /*
     * ------------------------------------------------------------
     * Migration validation
     * ------------------------------------------------------------
     */

    /**
     * Validates migration history against the current migration
     * definitions.
     *
     * Detects:
     *
     * - Applied migrations that no longer exist in source code.
     * - Applied migrations whose checksum has changed.
     * - Migration version gaps.
     *
     * This method does not execute migrations.
     */
    public ValidationReport validateMigrationHistory() {

        ensureRunning();

        synchronized (migrationLock) {

            Map<Integer, AppliedMigration> applied =
                    loadAppliedMigrations(false);

            Map<Integer, Migration> definitions =
                    new LinkedHashMap<>();

            for (Migration migration : MIGRATIONS) {
                definitions.put(
                        migration.version(),
                        migration
                );
            }

            List<Integer> missingDefinitions = new ArrayList<>();
            List<Integer> checksumMismatches = new ArrayList<>();

            for (AppliedMigration existing : applied.values()) {

                Migration definition =
                        definitions.get(existing.version());

                if (definition == null) {

                    missingDefinitions.add(existing.version());
                    continue;
                }

                String expected =
                        calculateChecksum(definition);

                if (!expected.equalsIgnoreCase(
                        existing.checksum()
                )) {

                    checksumMismatches.add(existing.version());
                }
            }

            List<Integer> versionGaps =
                    findVersionGaps(applied);

            return new ValidationReport(
                    missingDefinitions,
                    checksumMismatches,
                    versionGaps,
                    Instant.now()
            );
        }
    }

    /**
     * Finds missing versions in the applied migration sequence.
     */
    private List<Integer> findVersionGaps(
            Map<Integer, AppliedMigration> applied
    ) {

        if (applied.isEmpty()) {
            return List.of();
        }

        List<Integer> versions =
                new ArrayList<>(applied.keySet());

        Collections.sort(versions);

        List<Integer> gaps = new ArrayList<>();

        int maximumVersion = versions.get(versions.size() - 1);

        for (int version = 1; version <= maximumVersion; version++) {

            if (!applied.containsKey(version)) {
                gaps.add(version);
            }
        }

        return Collections.unmodifiableList(gaps);
    }

    /**
     * Returns the current migration status.
     */
    public MigrationStatus getStatus() {

        ensureRunning();

        synchronized (migrationLock) {

            Map<Integer, AppliedMigration> applied =
                    loadAppliedMigrations(false);

            int latestApplied = 0;

            for (Integer version : applied.keySet()) {
                latestApplied = Math.max(latestApplied, version);
            }

            int latestAvailable =
                    MIGRATIONS.stream()
                            .mapToInt(Migration::version)
                            .max()
                            .orElse(0);

            int pending = 0;

            for (Migration migration : MIGRATIONS) {

                if (!applied.containsKey(migration.version())) {
                    pending++;
                }
            }

            return new MigrationStatus(
                    applied.size(),
                    pending,
                    latestApplied,
                    latestAvailable,
                    pending == 0
            );
        }
    }

    /*
     * ------------------------------------------------------------
     * Migration definitions
     * ------------------------------------------------------------
     */

    /**
     * Defines the migrations shipped with this version of Jali.
     *
     * IMPORTANT:
     *
     * Once a migration has been applied to a database, its SQL statements
     * must not be modified. New changes must be added as new migrations.
     */
    private static List<Migration> createMigrations() {

        List<Migration> migrations = new ArrayList<>();

        /*
         * --------------------------------------------------------
         * Migration 1
         *
         * Create the primary Jali SQL schemas.
         * --------------------------------------------------------
         */

        migrations.add(
                new Migration(
                        1,
                        "Create Jali database schemas",
                        List.of(
                                """
                                IF SCHEMA_ID(N'Auth') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [Auth]');
                                END;
                                """,

                                """
                                IF SCHEMA_ID(N'Projects') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [Projects]');
                                END;
                                """,

                                """
                                IF SCHEMA_ID(N'Artifacts') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [Artifacts]');
                                END;
                                """,

                                """
                                IF SCHEMA_ID(N'Security') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [Security]');
                                END;
                                """,

                                """
                                IF SCHEMA_ID(N'Audit') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [Audit]');
                                END;
                                """,

                                """
                                IF SCHEMA_ID(N'Deployments') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [Deployments]');
                                END;
                                """,

                                """
                                IF SCHEMA_ID(N'WebServices') IS NULL
                                BEGIN
                                    EXEC(N'CREATE SCHEMA [WebServices]');
                                END;
                                """
                        )
                )
        );

        /*
         * --------------------------------------------------------
         * Migration 2
         *
         * Artifact version index.
         *
         * The filesystem remains the source of truth.
         * These tables only mirror searchable metadata.
         * --------------------------------------------------------
         */

        migrations.add(
                new Migration(
                        2,
                        "Create artifact version index",
                        List.of(

                                /*
                                 * Artifact versions.
                                 */
                                """
                                IF OBJECT_ID(
                                    N'[Artifacts].[Versions]',
                                    N'U'
                                ) IS NULL
                                BEGIN
                                    CREATE TABLE [Artifacts].[Versions]
                                    (
                                        Id BIGINT IDENTITY(1,1) NOT NULL,

                                        ProjectId INT NOT NULL,

                                        Kind NVARCHAR(30) NOT NULL,
                                        Name NVARCHAR(120) NOT NULL,
                                        Version NVARCHAR(60) NOT NULL,

                                        AuthorId INT NULL,

                                        Message NVARCHAR(500) NOT NULL,
                                        Purpose NVARCHAR(MAX) NOT NULL,

                                        CreatedAt DATETIME2(3) NOT NULL,

                                        IsActive BIT NOT NULL
                                            CONSTRAINT DF_ArtifactVersions_IsActive
                                            DEFAULT (0),

                                        Status NVARCHAR(20) NOT NULL
                                            CONSTRAINT DF_ArtifactVersions_Status
                                            DEFAULT (N'indexed'),

                                        CONSTRAINT PK_ArtifactVersions
                                            PRIMARY KEY (Id),

                                        CONSTRAINT UQ_ArtifactVersions_Identity
                                            UNIQUE
                                            (
                                                ProjectId,
                                                Kind,
                                                Name,
                                                Version
                                            )
                                    );
                                END;
                                """,

                                /*
                                 * Declared dependencies for each version.
                                 */
                                """
                                IF OBJECT_ID(
                                    N'[Artifacts].[Dependencies]',
                                    N'U'
                                ) IS NULL
                                BEGIN
                                    CREATE TABLE [Artifacts].[Dependencies]
                                    (
                                        Id BIGINT IDENTITY(1,1) NOT NULL,

                                        FromVersionId BIGINT NOT NULL,

                                        ToKind NVARCHAR(30) NOT NULL,
                                        ToName NVARCHAR(120) NOT NULL,
                                        ToVersion NVARCHAR(60) NOT NULL,

                                        IsResolved BIT NOT NULL
                                            CONSTRAINT DF_ArtifactDependencies_IsResolved
                                            DEFAULT (0),

                                        CONSTRAINT PK_ArtifactDependencies
                                            PRIMARY KEY (Id),

                                        CONSTRAINT FK_ArtifactDependencies_Versions
                                            FOREIGN KEY (FromVersionId)
                                            REFERENCES [Artifacts].[Versions](Id)
                                            ON DELETE CASCADE
                                    );
                                END;
                                """,

                                /*
                                 * Search versions by project and artifact identity.
                                 */
                                """
                                IF NOT EXISTS
                                (
                                    SELECT 1
                                    FROM sys.indexes
                                    WHERE name = N'IX_ArtifactVersions_ProjectArtifact'
                                      AND object_id = OBJECT_ID(
                                          N'[Artifacts].[Versions]'
                                      )
                                )
                                BEGIN
                                    CREATE INDEX IX_ArtifactVersions_ProjectArtifact
                                    ON [Artifacts].[Versions]
                                    (
                                        ProjectId,
                                        Kind,
                                        Name
                                    )
                                    INCLUDE
                                    (
                                        Version,
                                        IsActive,
                                        Status,
                                        CreatedAt
                                    );
                                END;
                                """,

                                /*
                                 * Find active versions quickly.
                                 */
                                """
                                IF NOT EXISTS
                                (
                                    SELECT 1
                                    FROM sys.indexes
                                    WHERE name = N'IX_ArtifactVersions_Active'
                                      AND object_id = OBJECT_ID(
                                          N'[Artifacts].[Versions]'
                                      )
                                )
                                BEGIN
                                    CREATE INDEX IX_ArtifactVersions_Active
                                    ON [Artifacts].[Versions]
                                    (
                                        ProjectId,
                                        IsActive
                                    )
                                    INCLUDE
                                    (
                                        Kind,
                                        Name,
                                        Version
                                    );
                                END;
                                """,

                                /*
                                 * Find outgoing dependencies for a version.
                                 */
                                """
                                IF NOT EXISTS
                                (
                                    SELECT 1
                                    FROM sys.indexes
                                    WHERE name = N'IX_ArtifactDependencies_FromVersion'
                                      AND object_id = OBJECT_ID(
                                          N'[Artifacts].[Dependencies]'
                                      )
                                )
                                BEGIN
                                    CREATE INDEX IX_ArtifactDependencies_FromVersion
                                    ON [Artifacts].[Dependencies]
                                    (
                                        FromVersionId
                                    );
                                END;
                                """
                        )
                )
        );
        
        /*
        * --------------------------------------------------------
        * Migration 3
        *
        * Create audit event storage.
        *
        * Stores administrative, security, authentication,
        * project and version-control activity.
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       3,
                       "Create audit event storage",
                       List.of(

                               /*
                                * Ensure the Audit schema exists.
                                */
                               """
                               IF SCHEMA_ID(N'Audit') IS NULL
                               BEGIN
                                   EXEC(N'CREATE SCHEMA [Audit]');
                               END;
                               """,

                               /*
                                * Main audit event table.
                                *
                                * ActorId is deliberately nullable.
                                * System events and failed login attempts
                                * may not have an authenticated user.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Audit].[Events]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Audit].[Events]
                                   (
                                       EventId BIGINT IDENTITY(1,1) NOT NULL,

                                       EventTime DATETIME2(3) NOT NULL,

                                       Severity NVARCHAR(16) NOT NULL,
                                       Category NVARCHAR(40) NOT NULL,
                                       Action NVARCHAR(120) NOT NULL,

                                       ActorId INT NULL,
                                       ActorName NVARCHAR(120) NULL,

                                       ProjectCode NVARCHAR(31) NULL,

                                       ResourceType NVARCHAR(40) NULL,
                                       ResourceId NVARCHAR(200) NULL,

                                       Outcome NVARCHAR(20) NOT NULL,

                                       ClientIp NVARCHAR(45) NULL,
                                       CorrelationId NVARCHAR(64) NULL,

                                       DetailsJson NVARCHAR(MAX) NOT NULL
                                           CONSTRAINT DF_AuditEvents_DetailsJson
                                           DEFAULT (N'{}'),

                                       CONSTRAINT PK_AuditEvents
                                           PRIMARY KEY (EventId),

                                       CONSTRAINT CK_AuditEvents_Severity
                                           CHECK
                                           (
                                               Severity IN
                                               (
                                                   N'INFO',
                                                   N'NOTICE',
                                                   N'WARNING',
                                                   N'ERROR',
                                                   N'CRITICAL'
                                               )
                                           )
                                   );
                               END;
                               """,

                               /*
                                * General chronological audit history.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_AuditEvents_EventTime'
                                     AND object_id = OBJECT_ID(
                                         N'[Audit].[Events]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_AuditEvents_EventTime
                                   ON [Audit].[Events]
                                   (
                                       EventTime DESC,
                                       EventId DESC
                                   )
                                   INCLUDE
                                   (
                                       Severity,
                                       Category,
                                       Action,
                                       ActorId,
                                       ProjectCode,
                                       Outcome
                                   );
                               END;
                               """,

                               /*
                                * Project-specific audit history.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_AuditEvents_Project'
                                     AND object_id = OBJECT_ID(
                                         N'[Audit].[Events]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_AuditEvents_Project
                                   ON [Audit].[Events]
                                   (
                                       ProjectCode,
                                       EventTime DESC,
                                       EventId DESC
                                   )
                                   INCLUDE
                                   (
                                       Severity,
                                       Category,
                                       Action,
                                       ActorId,
                                       Outcome
                                   )
                                   WHERE ProjectCode IS NOT NULL;
                               END;
                               """,

                               /*
                                * Find activity performed by a particular user.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_AuditEvents_Actor'
                                     AND object_id = OBJECT_ID(
                                         N'[Audit].[Events]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_AuditEvents_Actor
                                   ON [Audit].[Events]
                                   (
                                       ActorId,
                                       EventTime DESC,
                                       EventId DESC
                                   )
                                   INCLUDE
                                   (
                                       Category,
                                       Action,
                                       ProjectCode,
                                       Outcome
                                   )
                                   WHERE ActorId IS NOT NULL;
                               END;
                               """,

                               /*
                                * Category-based audit searches.
                                *
                                * Examples:
                                * SECURITY
                                * PROJECT
                                * VERSION_CONTROL
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_AuditEvents_Category'
                                     AND object_id = OBJECT_ID(
                                         N'[Audit].[Events]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_AuditEvents_Category
                                   ON [Audit].[Events]
                                   (
                                       Category,
                                       EventTime DESC,
                                       EventId DESC
                                   )
                                   INCLUDE
                                   (
                                       Severity,
                                       Action,
                                       ActorId,
                                       ProjectCode,
                                       Outcome
                                   );
                               END;
                               """
                       )
               )
        );
       
        /*
        * --------------------------------------------------------
        * Migration 4
        *
        * Authentication and authorization database structures.
        *
        * Creates:
        * - Developer accounts
        * - Persistent authentication tokens
        * - Roles
        * - Permissions
        * - Role-permission assignments
        * - Project memberships
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       4,
                       "Create authentication and authorization tables",
                       List.of(

                               /*
                                * ------------------------------------------------
                                * Auth.Users
                                * ------------------------------------------------
                                *
                                * Stores developer accounts.
                                *
                                * The local main administrator is not stored here.
                                * The main administrator remains configuration-based.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Auth].[Users]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Auth].[Users]
                                   (
                                       UserId INT IDENTITY(1,1) NOT NULL,

                                       Username NVARCHAR(80) NOT NULL,
                                       DisplayName NVARCHAR(120) NOT NULL,

                                       PassHash NVARCHAR(512) NOT NULL,

                                       MustChangePassword BIT NOT NULL
                                           CONSTRAINT DF_AuthUsers_MustChangePassword
                                           DEFAULT (0),

                                       IsActive BIT NOT NULL
                                           CONSTRAINT DF_AuthUsers_IsActive
                                           DEFAULT (1),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_AuthUsers_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       UpdatedAt DATETIME2(3) NULL,
                                       LastLoginAt DATETIME2(3) NULL,

                                       CONSTRAINT PK_AuthUsers
                                           PRIMARY KEY (UserId),

                                       CONSTRAINT UQ_AuthUsers_Username
                                           UNIQUE (Username)
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Auth.UserTokens
                                * ------------------------------------------------
                                *
                                * Stores hashes of opaque authentication tokens.
                                *
                                * Raw tokens must never be stored in this table.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Auth].[UserTokens]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Auth].[UserTokens]
                                   (
                                       TokenId UNIQUEIDENTIFIER NOT NULL,

                                       UserId INT NOT NULL,

                                       TokenHash CHAR(64) NOT NULL,

                                       IssuedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_UserTokens_IssuedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       ExpiresAt DATETIME2(3) NOT NULL,

                                       LastSeenAt DATETIME2(3) NULL,

                                       IsRevoked BIT NOT NULL
                                           CONSTRAINT DF_UserTokens_IsRevoked
                                           DEFAULT (0),

                                       SourceIp NVARCHAR(45) NULL,

                                       UserAgent NVARCHAR(500) NULL,

                                       CONSTRAINT PK_AuthUserTokens
                                           PRIMARY KEY (TokenId),

                                       CONSTRAINT FK_UserTokens_Users
                                           FOREIGN KEY (UserId)
                                           REFERENCES [Auth].[Users](UserId),

                                       CONSTRAINT UQ_UserTokens_TokenHash
                                           UNIQUE (TokenHash)
                                   );
                               END;
                               """,

                               /*
                                * Efficient token lookup and user session management.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_UserTokens_UserId'
                                     AND object_id = OBJECT_ID(
                                         N'[Auth].[UserTokens]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_UserTokens_UserId
                                   ON [Auth].[UserTokens]
                                   (
                                       UserId,
                                       ExpiresAt
                                   )
                                   INCLUDE
                                   (
                                       IsRevoked,
                                       LastSeenAt
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Auth.Roles
                                * ------------------------------------------------
                                *
                                * Defines assignable roles.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Auth].[Roles]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Auth].[Roles]
                                   (
                                       RoleId INT IDENTITY(1,1) NOT NULL,

                                       RoleName NVARCHAR(80) NOT NULL,

                                       Description NVARCHAR(500) NULL,

                                       IsSystemRole BIT NOT NULL
                                           CONSTRAINT DF_AuthRoles_IsSystemRole
                                           DEFAULT (0),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_AuthRoles_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CONSTRAINT PK_AuthRoles
                                           PRIMARY KEY (RoleId),

                                       CONSTRAINT UQ_AuthRoles_RoleName
                                           UNIQUE (RoleName)
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Auth.Permissions
                                * ------------------------------------------------
                                *
                                * Stores individual permission codes.
                                *
                                * Examples:
                                * proj:IFMS:db:read
                                * proj:IFMS:db:write
                                * proj:IFMS:vc:read
                                * proj:IFMS:vc:commit
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Auth].[Permissions]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Auth].[Permissions]
                                   (
                                       PermId INT IDENTITY(1,1) NOT NULL,

                                       Code NVARCHAR(180) NOT NULL,

                                       Description NVARCHAR(500) NULL,

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_AuthPermissions_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CONSTRAINT PK_AuthPermissions
                                           PRIMARY KEY (PermId),

                                       CONSTRAINT UQ_AuthPermissions_Code
                                           UNIQUE (Code)
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Auth.RolePermissions
                                * ------------------------------------------------
                                *
                                * Defines which permissions belong to each role.
                                *
                                * A role can have multiple permissions.
                                * A permission can belong to multiple roles.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Auth].[RolePermissions]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Auth].[RolePermissions]
                                   (
                                       RoleId INT NOT NULL,
                                       PermId INT NOT NULL,

                                       GrantedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_RolePermissions_GrantedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CONSTRAINT PK_AuthRolePermissions
                                           PRIMARY KEY
                                           (
                                               RoleId,
                                               PermId
                                           ),

                                       CONSTRAINT FK_RolePermissions_Roles
                                           FOREIGN KEY (RoleId)
                                           REFERENCES [Auth].[Roles](RoleId)
                                           ON DELETE CASCADE,

                                       CONSTRAINT FK_RolePermissions_Permissions
                                           FOREIGN KEY (PermId)
                                           REFERENCES [Auth].[Permissions](PermId)
                                           ON DELETE CASCADE
                                   );
                               END;
                               """,

                               /*
                                * Reverse lookup: find all roles containing a permission.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_RolePermissions_Permission'
                                     AND object_id = OBJECT_ID(
                                         N'[Auth].[RolePermissions]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_RolePermissions_Permission
                                   ON [Auth].[RolePermissions]
                                   (
                                       PermId,
                                       RoleId
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Projects.Memberships
                                * ------------------------------------------------
                                *
                                * Connects developers to projects.
                                *
                                * Project membership is distinct from global
                                * authentication and authorization definitions.
                                *
                                * The ProjectId foreign key will be added when
                                * the Projects.Projects registry table is created
                                * in a later migration.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Projects].[Memberships]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Projects].[Memberships]
                                   (
                                       MembershipId BIGINT IDENTITY(1,1) NOT NULL,

                                       ProjectId INT NOT NULL,
                                       UserId INT NOT NULL,
                                       RoleId INT NOT NULL,

                                       IsActive BIT NOT NULL
                                           CONSTRAINT DF_ProjectMemberships_IsActive
                                           DEFAULT (1),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_ProjectMemberships_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CreatedBy INT NULL,

                                       CONSTRAINT PK_ProjectMemberships
                                           PRIMARY KEY (MembershipId),

                                       CONSTRAINT FK_ProjectMemberships_Users
                                           FOREIGN KEY (UserId)
                                           REFERENCES [Auth].[Users](UserId),

                                       CONSTRAINT FK_ProjectMemberships_Roles
                                           FOREIGN KEY (RoleId)
                                           REFERENCES [Auth].[Roles](RoleId),

                                       CONSTRAINT UQ_ProjectMemberships_ProjectUser
                                           UNIQUE (ProjectId, UserId)
                                   );
                               END;
                               """,

                               /*
                                * Efficient membership lookup by developer.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_ProjectMemberships_User'
                                     AND object_id = OBJECT_ID(
                                         N'[Projects].[Memberships]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_ProjectMemberships_User
                                   ON [Projects].[Memberships]
                                   (
                                       UserId,
                                       IsActive
                                   )
                                   INCLUDE
                                   (
                                       ProjectId,
                                       RoleId
                                   );
                               END;
                               """,

                               /*
                                * Efficient membership lookup by project.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_ProjectMemberships_Project'
                                     AND object_id = OBJECT_ID(
                                         N'[Projects].[Memberships]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_ProjectMemberships_Project
                                   ON [Projects].[Memberships]
                                   (
                                       ProjectId,
                                       IsActive
                                   )
                                   INCLUDE
                                   (
                                       UserId,
                                       RoleId
                                   );
                               END;
                               """
                       )
               )
        );
        
        /*
        * --------------------------------------------------------
        * Migration 5
        *
        * Create the central project registry.
        *
        * Creates:
        * - Projects.Projects
        * - Project-to-artifact relationships
        * - Project-to-membership relationships
        * - Port/context uniqueness constraints
        * - Project lookup indexes
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       5,
                       "Create project registry and relationships",
                       List.of(

                               /*
                                * ------------------------------------------------
                                * Projects.Projects
                                * ------------------------------------------------
                                *
                                * Central registry for all Jali projects.
                                *
                                * The filesystem remains the source of truth
                                * for project files and runtime configuration.
                                *
                                * This table stores project identity and
                                * searchable operational metadata.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Projects].[Projects]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Projects].[Projects]
                                   (
                                       ProjectId INT IDENTITY(1,1) NOT NULL,

                                       Code NVARCHAR(31) NOT NULL,
                                       Name NVARCHAR(120) NOT NULL,
                                       Description NVARCHAR(1000) NULL,

                                       RootPage NVARCHAR(120) NOT NULL
                                           CONSTRAINT DF_Projects_RootPage
                                           DEFAULT (N'Home'),

                                       ProdPort INT NOT NULL,
                                       StagePort INT NOT NULL,

                                       ProdContext NVARCHAR(200) NOT NULL,
                                       StageContext NVARCHAR(200) NOT NULL,

                                       DbName NVARCHAR(128) NOT NULL,
                                       IsActive BIT NOT NULL
                                           CONSTRAINT DF_Projects_IsActive
                                           DEFAULT (1),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_Projects_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CreatedBy INT NULL,

                                       UpdatedAt DATETIME2(3) NULL,

                                       ArchivedAt DATETIME2(3) NULL,
                                       ArchivedBy INT NULL,

                                       CONSTRAINT PK_Projects
                                           PRIMARY KEY (ProjectId),

                                       CONSTRAINT UQ_Projects_Code
                                           UNIQUE (Code),

                                       CONSTRAINT CK_Projects_Code
                                           CHECK
                                           (
                                               LEN(Code) BETWEEN 3 AND 31
                                               AND Code COLLATE Latin1_General_100_BIN2
                                                   LIKE N'[A-Za-z]%'
                                               AND Code COLLATE Latin1_General_100_BIN2
                                                   NOT LIKE N'%[^A-Za-z0-9_]%'
                                           ),

                                       CONSTRAINT CK_Projects_ProdPort
                                           CHECK
                                           (
                                               ProdPort BETWEEN 1 AND 65535
                                           ),

                                       CONSTRAINT CK_Projects_StagePort
                                           CHECK
                                           (
                                               StagePort BETWEEN 1 AND 65535
                                           ),

                                       CONSTRAINT CK_Projects_ProdContext
                                           CHECK
                                           (
                                               LEFT(ProdContext, 1) = N'/'
                                           ),

                                       CONSTRAINT CK_Projects_StageContext
                                           CHECK
                                           (
                                               StageContext LIKE N'/stage/%'
                                           ),

                                       CONSTRAINT UQ_Projects_DbName
                                           UNIQUE (DbName)
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Project production route uniqueness
                                * ------------------------------------------------
                                *
                                * Different projects may share a port.
                                * Their production contexts must be different.
                                *
                                * Example:
                                *
                                * Port 8080 /store
                                * Port 8080 /admin
                                *
                                * Both are permitted.
                                *
                                * Duplicate port/context combinations are not.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'UX_Projects_ProductionRoute'
                                     AND object_id = OBJECT_ID(
                                         N'[Projects].[Projects]'
                                     )
                               )
                               BEGIN
                                   CREATE UNIQUE INDEX UX_Projects_ProductionRoute
                                   ON [Projects].[Projects]
                                   (
                                       ProdPort,
                                       ProdContext
                                   )
                                   WHERE IsActive = 1;
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Project stage route uniqueness
                                * ------------------------------------------------
                                *
                                * Stage routes have their own port/context
                                * uniqueness rules.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'UX_Projects_StageRoute'
                                     AND object_id = OBJECT_ID(
                                         N'[Projects].[Projects]'
                                     )
                               )
                               BEGIN
                                   CREATE UNIQUE INDEX UX_Projects_StageRoute
                                   ON [Projects].[Projects]
                                   (
                                       StagePort,
                                       StageContext
                                   )
                                   WHERE IsActive = 1;
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Project lookup index
                                * ------------------------------------------------
                                *
                                * Helps retrieve active and archived projects.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_Projects_ActiveStatus'
                                     AND object_id = OBJECT_ID(
                                         N'[Projects].[Projects]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_Projects_ActiveStatus
                                   ON [Projects].[Projects]
                                   (
                                       IsActive,
                                       CreatedAt DESC
                                   )
                                   INCLUDE
                                   (
                                       Code,
                                       Name,
                                       ProdPort,
                                       StagePort
                                   );
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Membership -> Project relationship
                                * ------------------------------------------------
                                *
                                * Migration 4 created Memberships before the
                                * project registry existed.
                                *
                                * Now that Projects.Projects exists, the missing
                                * foreign key can safely be introduced.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.foreign_keys
                                   WHERE name = N'FK_ProjectMemberships_Projects'
                                     AND parent_object_id = OBJECT_ID(
                                         N'[Projects].[Memberships]'
                                     )
                               )
                               BEGIN
                                   ALTER TABLE [Projects].[Memberships]
                                   ADD CONSTRAINT FK_ProjectMemberships_Projects
                                       FOREIGN KEY (ProjectId)
                                       REFERENCES [Projects].[Projects](ProjectId)
                                       ON DELETE CASCADE;
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * Artifact versions -> Project relationship
                                * ------------------------------------------------
                                *
                                * Every indexed artifact version belongs to
                                * exactly one project.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.foreign_keys
                                   WHERE name = N'FK_ArtifactVersions_Projects'
                                     AND parent_object_id = OBJECT_ID(
                                         N'[Artifacts].[Versions]'
                                     )
                               )
                               BEGIN
                                   ALTER TABLE [Artifacts].[Versions]
                                   ADD CONSTRAINT FK_ArtifactVersions_Projects
                                       FOREIGN KEY (ProjectId)
                                       REFERENCES [Projects].[Projects](ProjectId)
                                       ON DELETE CASCADE;
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * CreatedBy relationship
                                * ------------------------------------------------
                                *
                                * CreatedBy is nullable because the initial
                                * administrator is configuration-based and
                                * does not necessarily have an Auth.Users row.
                                *
                                * The relationship is added without forcing
                                * every project creation to have a developer ID.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.foreign_keys
                                   WHERE name = N'FK_Projects_CreatedBy'
                                     AND parent_object_id = OBJECT_ID(
                                         N'[Projects].[Projects]'
                                     )
                               )
                               BEGIN
                                   ALTER TABLE [Projects].[Projects]
                                   ADD CONSTRAINT FK_Projects_CreatedBy
                                       FOREIGN KEY (CreatedBy)
                                       REFERENCES [Auth].[Users](UserId);
                               END;
                               """,

                               /*
                                * ------------------------------------------------
                                * ArchivedBy relationship
                                * ------------------------------------------------
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.foreign_keys
                                   WHERE name = N'FK_Projects_ArchivedBy'
                                     AND parent_object_id = OBJECT_ID(
                                         N'[Projects].[Projects]'
                                     )
                               )
                               BEGIN
                                   ALTER TABLE [Projects].[Projects]
                                   ADD CONSTRAINT FK_Projects_ArchivedBy
                                       FOREIGN KEY (ArchivedBy)
                                       REFERENCES [Auth].[Users](UserId);
                               END;
                               """
                       )
               )
        );
       
       /*
        * --------------------------------------------------------
        * Migration 6
        *
        * Seed default roles, permissions and role assignments.
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       6,
                       "Seed default roles and permissions",
                       List.of(

                               /*
                                * Default roles.
                                */
                               """
                               INSERT INTO [Auth].[Roles]
                               (
                                   RoleName,
                                   Description,
                                   IsSystemRole
                               )
                               SELECT
                                   seed.RoleName,
                                   seed.Description,
                                   1
                               FROM
                               (
                                   VALUES
                                       (N'Owner', N'Full project ownership permissions.'),
                                       (N'ProjectAdministrator', N'Manages project configuration and access.'),
                                       (N'Developer', N'Develops and commits project artifacts.'),
                                       (N'Reviewer', N'Reviews project artifacts and dependencies.'),
                                       (N'DatabaseAdministrator', N'Manages project databases.'),
                                       (N'DeploymentManager', N'Manages staging and production deployments.'),
                                       (N'SecurityAdministrator', N'Manages project security and permissions.'),
                                       (N'ReadOnly', N'Can inspect project resources without modifying them.')
                               ) AS seed(RoleName, Description)
                               WHERE NOT EXISTS
                               (
                                   SELECT 1
                                   FROM [Auth].[Roles] existing
                                   WHERE existing.RoleName = seed.RoleName
                               );
                               """,

                               /*
                                * Default project permissions.
                                *
                                * The project wildcard allows the same permission
                                * to apply to different project codes.
                                */
                               """
                               INSERT INTO [Auth].[Permissions]
                               (
                                   Code,
                                   Description
                               )
                               SELECT
                                   seed.Code,
                                   seed.Description
                               FROM
                               (
                                   VALUES
                                       (N'proj:*:db:read', N'Read project database objects.'),
                                       (N'proj:*:db:write', N'Modify project database objects.'),
                                       (N'proj:*:db:execute', N'Execute permitted project database operations.'),

                                       (N'proj:*:vc:read', N'Read version-control history and artifacts.'),
                                       (N'proj:*:vc:commit', N'Create artifact versions.'),
                                       (N'proj:*:vc:activate', N'Activate artifact versions.'),
                                       (N'proj:*:vc:acknowledge', N'Acknowledge dependency conflicts.'),
                                       (N'proj:*:vc:manage', N'Manage project version-control operations.'),

                                       (N'proj:*:deploy:read', N'Read deployment history and status.'),
                                       (N'proj:*:deploy:stage', N'Deploy to staging.'),
                                       (N'proj:*:deploy:production', N'Deploy to production.'),
                                       (N'proj:*:deploy:rollback', N'Rollback deployments.'),
                                       (N'proj:*:deploy:approve', N'Approve deployment operations.'),

                                       (N'proj:*:webservice:read', N'Read web-service definitions.'),
                                       (N'proj:*:webservice:write', N'Modify web-service definitions.'),

                                       (N'proj:*:component:read', N'Read component definitions.'),
                                       (N'proj:*:component:write', N'Modify component definitions.'),

                                       (N'proj:*:config:read', N'Read project configuration.'),
                                       (N'proj:*:config:write', N'Modify project configuration.'),

                                       (N'proj:*:members:read', N'View project memberships.'),
                                       (N'proj:*:members:manage', N'Manage project memberships.'),

                                       (N'proj:*:server:read', N'View project server information.'),
                                       (N'proj:*:server:manage', N'Manage project server bindings.')
                               ) AS seed(Code, Description)
                               WHERE NOT EXISTS
                               (
                                   SELECT 1
                                   FROM [Auth].[Permissions] existing
                                   WHERE existing.Code = seed.Code
                               );
                               """,

                               /*
                                * Owner and ProjectAdministrator receive all
                                * permissions currently registered.
                                */
                               """
                               INSERT INTO [Auth].[RolePermissions]
                               (
                                   RoleId,
                                   PermId
                               )
                               SELECT
                                   r.RoleId,
                                   p.PermId
                               FROM [Auth].[Roles] r
                               CROSS JOIN [Auth].[Permissions] p
                               WHERE r.RoleName IN
                               (
                                   N'Owner',
                                   N'ProjectAdministrator'
                               )
                               AND NOT EXISTS
                               (
                                   SELECT 1
                                   FROM [Auth].[RolePermissions] existing
                                   WHERE existing.RoleId = r.RoleId
                                     AND existing.PermId = p.PermId
                               );
                               """,

                               /*
                                * Developer permissions.
                                */
                               """
                               INSERT INTO [Auth].[RolePermissions]
                               (
                                   RoleId,
                                   PermId
                               )
                               SELECT
                                   r.RoleId,
                                   p.PermId
                               FROM
                               (
                                   VALUES
                                       (N'Developer', N'proj:*:db:read'),
                                       (N'Developer', N'proj:*:vc:read'),
                                       (N'Developer', N'proj:*:vc:commit'),
                                       (N'Developer', N'proj:*:webservice:read'),
                                       (N'Developer', N'proj:*:webservice:write'),
                                       (N'Developer', N'proj:*:component:read'),
                                       (N'Developer', N'proj:*:component:write'),
                                       (N'Developer', N'proj:*:config:read'),
                                       (N'Developer', N'proj:*:deploy:read'),

                                       (N'Reviewer', N'proj:*:db:read'),
                                       (N'Reviewer', N'proj:*:vc:read'),
                                       (N'Reviewer', N'proj:*:deploy:read'),
                                       (N'Reviewer', N'proj:*:webservice:read'),
                                       (N'Reviewer', N'proj:*:component:read'),
                                       (N'Reviewer', N'proj:*:config:read'),

                                       (N'DatabaseAdministrator', N'proj:*:db:read'),
                                       (N'DatabaseAdministrator', N'proj:*:db:write'),
                                       (N'DatabaseAdministrator', N'proj:*:db:execute'),

                                       (N'DeploymentManager', N'proj:*:vc:read'),
                                       (N'DeploymentManager', N'proj:*:db:read'),
                                       (N'DeploymentManager', N'proj:*:deploy:read'),
                                       (N'DeploymentManager', N'proj:*:deploy:stage'),
                                       (N'DeploymentManager', N'proj:*:deploy:production'),
                                       (N'DeploymentManager', N'proj:*:deploy:rollback'),
                                       (N'DeploymentManager', N'proj:*:deploy:approve'),

                                       (N'SecurityAdministrator', N'proj:*:members:read'),
                                       (N'SecurityAdministrator', N'proj:*:members:manage'),
                                       (N'SecurityAdministrator', N'proj:*:config:read'),

                                       (N'ReadOnly', N'proj:*:db:read'),
                                       (N'ReadOnly', N'proj:*:vc:read'),
                                       (N'ReadOnly', N'proj:*:deploy:read'),
                                       (N'ReadOnly', N'proj:*:webservice:read'),
                                       (N'ReadOnly', N'proj:*:component:read'),
                                       (N'ReadOnly', N'proj:*:config:read'),
                                       (N'ReadOnly', N'proj:*:members:read'),
                                       (N'ReadOnly', N'proj:*:server:read')
                               ) AS assignment(RoleName, Code)
                               INNER JOIN [Auth].[Roles] r
                                   ON r.RoleName = assignment.RoleName
                               INNER JOIN [Auth].[Permissions] p
                                   ON p.Code = assignment.Code
                               WHERE NOT EXISTS
                               (
                                   SELECT 1
                                   FROM [Auth].[RolePermissions] existing
                                   WHERE existing.RoleId = r.RoleId
                                     AND existing.PermId = p.PermId
                               );
                               """
                       )
               )
       );
       /*
        * --------------------------------------------------------
        * Migration 7
        *
        * Security rules and terminal execution controls.
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       7,
                       "Create security control tables",
                       List.of(

                               /*
                                * IP allow/deny rules consumed by Authentication.java.
                                * Mode A = allow; Mode D = deny.
                                */
                                """
                                IF OBJECT_ID(
                                    N'[Auth].[IpRules]',
                                    N'U'
                                ) IS NULL
                                BEGIN
                                    CREATE TABLE [Auth].[IpRules]
                                    (
                                        RuleId BIGINT IDENTITY(1,1) NOT NULL,
                                        Cidr NVARCHAR(64) NOT NULL,
                                        Mode NCHAR(1) NOT NULL,
                                        IsActive BIT NOT NULL
                                            CONSTRAINT DF_AuthIpRules_IsActive
                                            DEFAULT (1),
                                        Reason NVARCHAR(500) NULL,
                                        CreatedBy INT NULL,
                                        CreatedAt DATETIME2(3) NOT NULL
                                            CONSTRAINT DF_AuthIpRules_CreatedAt
                                            DEFAULT (SYSUTCDATETIME()),
                                        CONSTRAINT PK_AuthIpRules
                                            PRIMARY KEY (RuleId),
                                        CONSTRAINT CK_AuthIpRules_Mode
                                            CHECK (Mode IN (N'A', N'D')),
                                        CONSTRAINT FK_AuthIpRules_CreatedBy
                                            FOREIGN KEY (CreatedBy)
                                            REFERENCES [Auth].[Users](UserId)
                                    );
                                END;
                                """,

                                """
                                IF NOT EXISTS
                                (
                                    SELECT 1
                                    FROM sys.indexes
                                    WHERE name = N'IX_AuthIpRules_Cidr'
                                      AND object_id = OBJECT_ID(
                                          N'[Auth].[IpRules]'
                                      )
                                )
                                BEGIN
                                    CREATE INDEX IX_AuthIpRules_Cidr
                                    ON [Auth].[IpRules]
                                    (
                                        IsActive,
                                        Cidr,
                                        Mode
                                    );
                                END;
                                """,

                                /*
                                * Login-attempt history.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Security].[LoginAttempts]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Security].[LoginAttempts]
                                   (
                                       AttemptId BIGINT IDENTITY(1,1) NOT NULL,

                                       Username NVARCHAR(80) NULL,
                                       ClientIp NVARCHAR(45) NULL,

                                       Succeeded BIT NOT NULL,

                                       FailureReason NVARCHAR(200) NULL,

                                       AttemptedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_LoginAttempts_AttemptedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CorrelationId NVARCHAR(64) NULL,

                                       CONSTRAINT PK_LoginAttempts
                                           PRIMARY KEY (AttemptId)
                                   );
                               END;
                               """,

                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_LoginAttempts_Username'
                                     AND object_id = OBJECT_ID(
                                         N'[Security].[LoginAttempts]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_LoginAttempts_Username
                                   ON [Security].[LoginAttempts]
                                   (
                                       Username,
                                       AttemptedAt DESC
                                   );
                               END;
                               """,

                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_LoginAttempts_ClientIp'
                                     AND object_id = OBJECT_ID(
                                         N'[Security].[LoginAttempts]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_LoginAttempts_ClientIp
                                   ON [Security].[LoginAttempts]
                                   (
                                       ClientIp,
                                       AttemptedAt DESC
                                   );
                               END;
                               """,

                               /*
                                * Terminal command allowlist.
                                *
                                * Commands must be registered here before
                                * terminal execution services can accept them.
                                *
                                * ExecutablePath should point to a trusted
                                * executable, not an arbitrary user-supplied path.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Security].[TerminalCommandAllowlist]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Security].[TerminalCommandAllowlist]
                                   (
                                       RuleId INT IDENTITY(1,1) NOT NULL,

                                       CommandCode NVARCHAR(80) NOT NULL,
                                       DisplayName NVARCHAR(120) NOT NULL,

                                       ExecutablePath NVARCHAR(500) NOT NULL,

                                       ArgumentsPattern NVARCHAR(1000) NULL,

                                       RequiresAdministrator BIT NOT NULL
                                           CONSTRAINT DF_TerminalAllowlist_RequiresAdmin
                                           DEFAULT (0),

                                       IsEnabled BIT NOT NULL
                                           CONSTRAINT DF_TerminalAllowlist_IsEnabled
                                           DEFAULT (0),

                                       Description NVARCHAR(500) NULL,

                                       CreatedBy INT NULL,

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_TerminalAllowlist_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       UpdatedAt DATETIME2(3) NULL,

                                       CONSTRAINT PK_TerminalCommandAllowlist
                                           PRIMARY KEY (RuleId),

                                       CONSTRAINT UQ_TerminalCommandAllowlist_Code
                                           UNIQUE (CommandCode),

                                       CONSTRAINT FK_TerminalAllowlist_CreatedBy
                                           FOREIGN KEY (CreatedBy)
                                           REFERENCES [Auth].[Users](UserId)
                                   );
                               END;
                               """,

                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_TerminalAllowlist_Enabled'
                                     AND object_id = OBJECT_ID(
                                         N'[Security].[TerminalCommandAllowlist]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_TerminalAllowlist_Enabled
                                   ON [Security].[TerminalCommandAllowlist]
                                   (
                                       IsEnabled,
                                       CommandCode
                                   );
                               END;
                               """
                       )
               )
       );
       /*
        * --------------------------------------------------------
        * Migration 8
        *
        * Deployment lifecycle and release management.
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       8,
                       "Create deployment management tables",
                       List.of(

                               /*
                                * Main deployment record.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Deployments].[Deployments]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Deployments].[Deployments]
                                   (
                                       DeploymentId BIGINT IDENTITY(1,1) NOT NULL,

                                       ProjectId INT NOT NULL,

                                       DeploymentCode NVARCHAR(80) NOT NULL,

                                       TargetEnvironment NVARCHAR(20) NOT NULL,

                                       TargetVersion NVARCHAR(60) NULL,

                                       Status NVARCHAR(24) NOT NULL
                                           CONSTRAINT DF_Deployments_Status
                                           DEFAULT (N'PENDING'),

                                       RequestedBy INT NULL,
                                       ApprovedBy INT NULL,

                                       RequestedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_Deployments_RequestedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       StartedAt DATETIME2(3) NULL,
                                       CompletedAt DATETIME2(3) NULL,

                                       RollbackOfDeploymentId BIGINT NULL,

                                       ErrorSummary NVARCHAR(2000) NULL,

                                       CONSTRAINT PK_Deployments
                                           PRIMARY KEY (DeploymentId),

                                       CONSTRAINT UQ_Deployments_ProjectCode
                                           UNIQUE (ProjectId, DeploymentCode),

                                       CONSTRAINT CK_Deployments_Environment
                                           CHECK
                                           (
                                               TargetEnvironment IN
                                               (
                                                   N'STAGE',
                                                   N'PRODUCTION'
                                               )
                                           ),

                                       CONSTRAINT CK_Deployments_Status
                                           CHECK
                                           (
                                               Status IN
                                               (
                                                   N'PENDING',
                                                   N'APPROVED',
                                                   N'RUNNING',
                                                   N'SUCCEEDED',
                                                   N'FAILED',
                                                   N'ROLLED_BACK',
                                                   N'CANCELLED'
                                               )
                                           ),

                                       CONSTRAINT FK_Deployments_Project
                                           FOREIGN KEY (ProjectId)
                                           REFERENCES [Projects].[Projects](ProjectId),

                                       CONSTRAINT FK_Deployments_RequestedBy
                                           FOREIGN KEY (RequestedBy)
                                           REFERENCES [Auth].[Users](UserId),

                                       CONSTRAINT FK_Deployments_ApprovedBy
                                           FOREIGN KEY (ApprovedBy)
                                           REFERENCES [Auth].[Users](UserId),

                                       CONSTRAINT FK_Deployments_Rollback
                                           FOREIGN KEY (RollbackOfDeploymentId)
                                           REFERENCES [Deployments].[Deployments](DeploymentId)
                                   );
                               END;
                               """,

                               /*
                                * Deployment execution steps.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Deployments].[DeploymentSteps]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Deployments].[DeploymentSteps]
                                   (
                                       StepId BIGINT IDENTITY(1,1) NOT NULL,

                                       DeploymentId BIGINT NOT NULL,

                                       StepOrder INT NOT NULL,
                                       StepCode NVARCHAR(80) NOT NULL,
                                       StepName NVARCHAR(160) NOT NULL,

                                       Status NVARCHAR(20) NOT NULL
                                           CONSTRAINT DF_DeploymentSteps_Status
                                           DEFAULT (N'PENDING'),

                                       StartedAt DATETIME2(3) NULL,
                                       CompletedAt DATETIME2(3) NULL,

                                       OutputSummary NVARCHAR(4000) NULL,
                                       ErrorSummary NVARCHAR(4000) NULL,

                                       CONSTRAINT PK_DeploymentSteps
                                           PRIMARY KEY (StepId),

                                       CONSTRAINT UQ_DeploymentSteps_Order
                                           UNIQUE (DeploymentId, StepOrder),

                                       CONSTRAINT FK_DeploymentSteps_Deployment
                                           FOREIGN KEY (DeploymentId)
                                           REFERENCES [Deployments].[Deployments](DeploymentId)
                                           ON DELETE CASCADE
                                   );
                               END;
                               """,

                               /*
                                * Artifact versions included in a deployment.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Deployments].[DeploymentArtifacts]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Deployments].[DeploymentArtifacts]
                                   (
                                       DeploymentArtifactId BIGINT IDENTITY(1,1) NOT NULL,

                                       DeploymentId BIGINT NOT NULL,
                                       ArtifactVersionId BIGINT NOT NULL,

                                       IsRequired BIT NOT NULL
                                           CONSTRAINT DF_DeploymentArtifacts_IsRequired
                                           DEFAULT (1),

                                       CONSTRAINT PK_DeploymentArtifacts
                                           PRIMARY KEY (DeploymentArtifactId),

                                       CONSTRAINT UQ_DeploymentArtifacts_Item
                                           UNIQUE
                                           (
                                               DeploymentId,
                                               ArtifactVersionId
                                           ),

                                       CONSTRAINT FK_DeploymentArtifacts_Deployment
                                           FOREIGN KEY (DeploymentId)
                                           REFERENCES [Deployments].[Deployments](DeploymentId)
                                           ON DELETE CASCADE,

                                       CONSTRAINT FK_DeploymentArtifacts_Version
                                           FOREIGN KEY (ArtifactVersionId)
                                           REFERENCES [Artifacts].[Versions](Id)
                                   );
                               END;
                               """,

                               /*
                                * Approval history.
                                *
                                * Multiple decisions can be retained for one
                                * deployment rather than overwriting old decisions.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Deployments].[DeploymentApprovals]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Deployments].[DeploymentApprovals]
                                   (
                                       ApprovalId BIGINT IDENTITY(1,1) NOT NULL,

                                       DeploymentId BIGINT NOT NULL,

                                       ApproverId INT NULL,

                                       Decision NVARCHAR(20) NOT NULL,

                                       Reason NVARCHAR(1000) NULL,

                                       DecidedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_DeploymentApprovals_DecidedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CONSTRAINT PK_DeploymentApprovals
                                           PRIMARY KEY (ApprovalId),

                                       CONSTRAINT CK_DeploymentApprovals_Decision
                                           CHECK
                                           (
                                               Decision IN
                                               (
                                                   N'APPROVED',
                                                   N'REJECTED',
                                                   N'REVOKED'
                                               )
                                           ),

                                       CONSTRAINT FK_DeploymentApprovals_Deployment
                                           FOREIGN KEY (DeploymentId)
                                           REFERENCES [Deployments].[Deployments](DeploymentId)
                                           ON DELETE CASCADE,

                                       CONSTRAINT FK_DeploymentApprovals_User
                                           FOREIGN KEY (ApproverId)
                                           REFERENCES [Auth].[Users](UserId)
                                   );
                               END;
                               """,

                               /*
                                * Deployment search by project and time.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_Deployments_ProjectTime'
                                     AND object_id = OBJECT_ID(
                                         N'[Deployments].[Deployments]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_Deployments_ProjectTime
                                   ON [Deployments].[Deployments]
                                   (
                                       ProjectId,
                                       RequestedAt DESC
                                   )
                                   INCLUDE
                                   (
                                       TargetEnvironment,
                                       Status,
                                       TargetVersion
                                   );
                               END;
                               """,

                               /*
                                * Find active and pending deployments.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_Deployments_Status'
                                     AND object_id = OBJECT_ID(
                                         N'[Deployments].[Deployments]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_Deployments_Status
                                   ON [Deployments].[Deployments]
                                   (
                                       Status,
                                       RequestedAt DESC
                                   )
                                   INCLUDE
                                   (
                                       ProjectId,
                                       TargetEnvironment
                                   );
                               END;
                               """
                       )
               )
       );
       /*
        * --------------------------------------------------------
        * Migration 9
        *
        * Web-service registry and endpoint management.
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       9,
                       "Create web service management tables",
                       List.of(

                               /*
                                * Registered web services.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[WebServices].[Services]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [WebServices].[Services]
                                   (
                                       ServiceId BIGINT IDENTITY(1,1) NOT NULL,

                                       ProjectId INT NOT NULL,

                                       Code NVARCHAR(80) NOT NULL,
                                       Name NVARCHAR(160) NOT NULL,

                                       ServiceType NVARCHAR(20) NOT NULL,

                                       BasePath NVARCHAR(300) NOT NULL,

                                       ActiveVersion NVARCHAR(60) NULL,

                                       AuthenticationMode NVARCHAR(30) NOT NULL
                                           CONSTRAINT DF_WebServices_AuthenticationMode
                                           DEFAULT (N'SESSION'),

                                       IsEnabled BIT NOT NULL
                                           CONSTRAINT DF_WebServices_IsEnabled
                                           DEFAULT (1),

                                       CreatedBy INT NULL,

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_WebServices_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       UpdatedAt DATETIME2(3) NULL,

                                       CONSTRAINT PK_WebServices_Services
                                           PRIMARY KEY (ServiceId),

                                       CONSTRAINT UQ_WebServices_ProjectCode
                                           UNIQUE (ProjectId, Code),

                                       CONSTRAINT CK_WebServices_ServiceType
                                           CHECK
                                           (
                                               ServiceType IN
                                               (
                                                   N'EASY',
                                                   N'JAVA'
                                               )
                                           ),

                                       CONSTRAINT FK_WebServices_Project
                                           FOREIGN KEY (ProjectId)
                                           REFERENCES [Projects].[Projects](ProjectId)
                                           ON DELETE CASCADE,

                                       CONSTRAINT FK_WebServices_CreatedBy
                                           FOREIGN KEY (CreatedBy)
                                           REFERENCES [Auth].[Users](UserId)
                                   );
                               END;
                               """,

                               /*
                                * HTTP endpoints belonging to a service.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[WebServices].[Endpoints]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [WebServices].[Endpoints]
                                   (
                                       EndpointId BIGINT IDENTITY(1,1) NOT NULL,

                                       ServiceId BIGINT NOT NULL,

                                       HttpMethod NVARCHAR(10) NOT NULL,
                                       RoutePath NVARCHAR(300) NOT NULL,

                                       HandlerType NVARCHAR(30) NOT NULL,
                                       HandlerName NVARCHAR(160) NOT NULL,

                                       IsEnabled BIT NOT NULL
                                           CONSTRAINT DF_WebServiceEndpoints_IsEnabled
                                           DEFAULT (1),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_WebServiceEndpoints_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       UpdatedAt DATETIME2(3) NULL,

                                       CONSTRAINT PK_WebServiceEndpoints
                                           PRIMARY KEY (EndpointId),

                                       CONSTRAINT UQ_WebServiceEndpoints_Route
                                           UNIQUE
                                           (
                                               ServiceId,
                                               HttpMethod,
                                               RoutePath
                                           ),

                                       CONSTRAINT CK_WebServiceEndpoints_Method
                                           CHECK
                                           (
                                               HttpMethod IN
                                               (
                                                   N'GET',
                                                   N'POST',
                                                   N'PUT',
                                                   N'PATCH',
                                                   N'DELETE',
                                                   N'HEAD',
                                                   N'OPTIONS'
                                               )
                                           ),

                                       CONSTRAINT FK_WebServiceEndpoints_Service
                                           FOREIGN KEY (ServiceId)
                                           REFERENCES [WebServices].[Services](ServiceId)
                                           ON DELETE CASCADE
                                   );
                               END;
                               """,

                               /*
                                * Endpoint permission policies.
                                *
                                * PermissionCode is stored as text so endpoint
                                * policies can refer to permission codes without
                                * requiring every possible code to be pre-seeded.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[WebServices].[AccessPolicies]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [WebServices].[AccessPolicies]
                                   (
                                       PolicyId BIGINT IDENTITY(1,1) NOT NULL,

                                       EndpointId BIGINT NOT NULL,

                                       PermissionCode NVARCHAR(180) NOT NULL,

                                       IsRequired BIT NOT NULL
                                           CONSTRAINT DF_WebServicePolicies_IsRequired
                                           DEFAULT (1),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_WebServicePolicies_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CONSTRAINT PK_WebServiceAccessPolicies
                                           PRIMARY KEY (PolicyId),

                                       CONSTRAINT UQ_WebServiceAccessPolicies_Item
                                           UNIQUE
                                           (
                                               EndpointId,
                                               PermissionCode
                                           ),

                                       CONSTRAINT FK_WebServicePolicies_Endpoint
                                           FOREIGN KEY (EndpointId)
                                           REFERENCES [WebServices].[Endpoints](EndpointId)
                                           ON DELETE CASCADE
                                   );
                               END;
                               """,

                               /*
                                * Efficient service lookup by project.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_WebServices_Project'
                                     AND object_id = OBJECT_ID(
                                         N'[WebServices].[Services]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_WebServices_Project
                                   ON [WebServices].[Services]
                                   (
                                       ProjectId,
                                       IsEnabled
                                   )
                                   INCLUDE
                                   (
                                       Code,
                                       Name,
                                       ServiceType,
                                       BasePath
                                   );
                               END;
                               """,

                               /*
                                * Efficient endpoint routing lookup.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_WebServiceEndpoints_Service'
                                     AND object_id = OBJECT_ID(
                                         N'[WebServices].[Endpoints]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_WebServiceEndpoints_Service
                                   ON [WebServices].[Endpoints]
                                   (
                                       ServiceId,
                                       IsEnabled,
                                       HttpMethod
                                   )
                                   INCLUDE
                                   (
                                       RoutePath,
                                       HandlerType,
                                       HandlerName
                                   );
                               END;
                               """
                       )
               )
       );
       /*
        * --------------------------------------------------------
        * Migration 10
        *
        * Server inventory, project bindings, health checks
        * and terminal command execution history.
        * --------------------------------------------------------
        */

       migrations.add(
               new Migration(
                       10,
                       "Create server management tables",
                       List.of(

                               /*
                                * Server management schema.
                                */
                               """
                               IF SCHEMA_ID(N'Servers') IS NULL
                               BEGIN
                                   EXEC(N'CREATE SCHEMA [Servers]');
                               END;
                               """,

                               /*
                                * Managed server nodes.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Servers].[Nodes]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Servers].[Nodes]
                                   (
                                       NodeId INT IDENTITY(1,1) NOT NULL,

                                       NodeCode NVARCHAR(80) NOT NULL,
                                       Name NVARCHAR(160) NOT NULL,

                                       HostAddress NVARCHAR(255) NOT NULL,
                                       Port INT NOT NULL,

                                       Transport NVARCHAR(20) NOT NULL,

                                       OperatingSystem NVARCHAR(80) NULL,

                                       Username NVARCHAR(120) NULL,

                                       CredentialReference NVARCHAR(500) NULL,

                                       IsEnabled BIT NOT NULL
                                           CONSTRAINT DF_ServerNodes_IsEnabled
                                           DEFAULT (1),

                                       CreatedBy INT NULL,

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_ServerNodes_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       UpdatedAt DATETIME2(3) NULL,

                                       CONSTRAINT PK_ServerNodes
                                           PRIMARY KEY (NodeId),

                                       CONSTRAINT UQ_ServerNodes_Code
                                           UNIQUE (NodeCode),

                                       CONSTRAINT CK_ServerNodes_Port
                                           CHECK (Port BETWEEN 1 AND 65535),

                                       CONSTRAINT CK_ServerNodes_Transport
                                           CHECK
                                           (
                                               Transport IN
                                               (
                                                   N'LOCAL',
                                                   N'SSH',
                                                   N'HTTPS'
                                               )
                                           ),

                                       CONSTRAINT FK_ServerNodes_CreatedBy
                                           FOREIGN KEY (CreatedBy)
                                           REFERENCES [Auth].[Users](UserId)
                                   );
                               END;
                               """,

                               /*
                                * Associate project environments with server nodes.
                                *
                                * Multiple nodes may be associated with the same
                                * project environment, which permits future
                                * multi-server deployments.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Servers].[ProjectBindings]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Servers].[ProjectBindings]
                                   (
                                       BindingId BIGINT IDENTITY(1,1) NOT NULL,

                                       ProjectId INT NOT NULL,
                                       NodeId INT NOT NULL,

                                       Environment NVARCHAR(20) NOT NULL,

                                       IsPrimary BIT NOT NULL
                                           CONSTRAINT DF_ServerProjectBindings_IsPrimary
                                           DEFAULT (0),

                                       IsEnabled BIT NOT NULL
                                           CONSTRAINT DF_ServerProjectBindings_IsEnabled
                                           DEFAULT (1),

                                       CreatedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_ServerProjectBindings_CreatedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       CONSTRAINT PK_ServerProjectBindings
                                           PRIMARY KEY (BindingId),

                                       CONSTRAINT UQ_ServerProjectBindings_Node
                                           UNIQUE
                                           (
                                               ProjectId,
                                               NodeId,
                                               Environment
                                           ),

                                       CONSTRAINT CK_ServerProjectBindings_Environment
                                           CHECK
                                           (
                                               Environment IN
                                               (
                                                   N'STAGE',
                                                   N'PRODUCTION',
                                                   N'BUILD'
                                               )
                                           ),

                                       CONSTRAINT FK_ServerProjectBindings_Project
                                           FOREIGN KEY (ProjectId)
                                           REFERENCES [Projects].[Projects](ProjectId)
                                           ON DELETE CASCADE,

                                       CONSTRAINT FK_ServerProjectBindings_Node
                                           FOREIGN KEY (NodeId)
                                           REFERENCES [Servers].[Nodes](NodeId)
                                   );
                               END;
                               """,

                               /*
                                * Server health-check history.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Servers].[HealthChecks]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Servers].[HealthChecks]
                                   (
                                       HealthCheckId BIGINT IDENTITY(1,1) NOT NULL,

                                       NodeId INT NOT NULL,

                                       CheckedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_ServerHealthChecks_CheckedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       Status NVARCHAR(20) NOT NULL,

                                       LatencyMilliseconds BIGINT NULL,

                                       DetailsJson NVARCHAR(MAX) NULL,

                                       CONSTRAINT PK_ServerHealthChecks
                                           PRIMARY KEY (HealthCheckId),

                                       CONSTRAINT CK_ServerHealthChecks_Status
                                           CHECK
                                           (
                                               Status IN
                                               (
                                                   N'HEALTHY',
                                                   N'DEGRADED',
                                                   N'UNAVAILABLE',
                                                   N'UNKNOWN'
                                               )
                                           ),

                                       CONSTRAINT FK_ServerHealthChecks_Node
                                           FOREIGN KEY (NodeId)
                                           REFERENCES [Servers].[Nodes](NodeId)
                                           ON DELETE CASCADE
                                   );
                               END;
                               """,

                               /*
                                * Terminal command execution history.
                                *
                                * Allowlist RuleId identifies the approved command.
                                * The command text itself is not supplied by the
                                * caller as arbitrary executable SQL or shell text.
                                */
                               """
                               IF OBJECT_ID(
                                   N'[Servers].[CommandRuns]',
                                   N'U'
                               ) IS NULL
                               BEGIN
                                   CREATE TABLE [Servers].[CommandRuns]
                                   (
                                       CommandRunId BIGINT IDENTITY(1,1) NOT NULL,

                                       NodeId INT NOT NULL,
                                       RuleId INT NOT NULL,

                                       RequestedBy INT NULL,
                                       ApprovedBy INT NULL,

                                       Status NVARCHAR(20) NOT NULL
                                           CONSTRAINT DF_ServerCommandRuns_Status
                                           DEFAULT (N'PENDING'),

                                       RequestedAt DATETIME2(3) NOT NULL
                                           CONSTRAINT DF_ServerCommandRuns_RequestedAt
                                           DEFAULT (SYSUTCDATETIME()),

                                       StartedAt DATETIME2(3) NULL,
                                       CompletedAt DATETIME2(3) NULL,

                                       ExitCode INT NULL,

                                       OutputSummary NVARCHAR(4000) NULL,
                                       ErrorSummary NVARCHAR(4000) NULL,

                                       CONSTRAINT PK_ServerCommandRuns
                                           PRIMARY KEY (CommandRunId),

                                       CONSTRAINT CK_ServerCommandRuns_Status
                                           CHECK
                                           (
                                               Status IN
                                               (
                                                   N'PENDING',
                                                   N'APPROVED',
                                                   N'RUNNING',
                                                   N'SUCCEEDED',
                                                   N'FAILED',
                                                   N'REJECTED',
                                                   N'CANCELLED'
                                               )
                                           ),

                                       CONSTRAINT FK_ServerCommandRuns_Node
                                           FOREIGN KEY (NodeId)
                                           REFERENCES [Servers].[Nodes](NodeId),

                                       CONSTRAINT FK_ServerCommandRuns_Allowlist
                                           FOREIGN KEY (RuleId)
                                           REFERENCES [Security].[TerminalCommandAllowlist](RuleId),

                                       CONSTRAINT FK_ServerCommandRuns_RequestedBy
                                           FOREIGN KEY (RequestedBy)
                                           REFERENCES [Auth].[Users](UserId),

                                       CONSTRAINT FK_ServerCommandRuns_ApprovedBy
                                           FOREIGN KEY (ApprovedBy)
                                           REFERENCES [Auth].[Users](UserId)
                                   );
                               END;
                               """,

                               /*
                                * Find the latest health status of a server.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_ServerHealthChecks_NodeTime'
                                     AND object_id = OBJECT_ID(
                                         N'[Servers].[HealthChecks]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_ServerHealthChecks_NodeTime
                                   ON [Servers].[HealthChecks]
                                   (
                                       NodeId,
                                       CheckedAt DESC
                                   )
                                   INCLUDE
                                   (
                                       Status,
                                       LatencyMilliseconds
                                   );
                               END;
                               """,

                               /*
                                * Find command history for a node.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_ServerCommandRuns_NodeTime'
                                     AND object_id = OBJECT_ID(
                                         N'[Servers].[CommandRuns]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_ServerCommandRuns_NodeTime
                                   ON [Servers].[CommandRuns]
                                   (
                                       NodeId,
                                       RequestedAt DESC
                                   )
                                   INCLUDE
                                   (
                                       Status,
                                       RuleId,
                                       RequestedBy
                                   );
                               END;
                               """,

                               /*
                                * Find project server bindings.
                                */
                               """
                               IF NOT EXISTS
                               (
                                   SELECT 1
                                   FROM sys.indexes
                                   WHERE name = N'IX_ServerProjectBindings_Project'
                                     AND object_id = OBJECT_ID(
                                         N'[Servers].[ProjectBindings]'
                                     )
                               )
                               BEGIN
                                   CREATE INDEX IX_ServerProjectBindings_Project
                                   ON [Servers].[ProjectBindings]
                                   (
                                       ProjectId,
                                       Environment,
                                       IsEnabled
                                   )
                                   INCLUDE
                                   (
                                       NodeId,
                                       IsPrimary
                                   );
                               END;
                               """
                       )
               )
       );
       
        /*
        * --------------------------------------------------------
        * Migration 11
        *
        * Project File Explorer permissions.
        * --------------------------------------------------------
        */
       migrations.add(
               new Migration(
                       11,
                       "Add project file explorer permissions",
                       List.of(
                               """
                               INSERT INTO [Auth].[Permissions] (Code, Description)
                               SELECT seed.Code, seed.Description
                               FROM
                               (
                                   VALUES
                                       (N'proj:*:files:read', N'Browse and download project files.'),
                                       (N'proj:*:files:write', N'Upload and manage files in the project writable folder.')
                               ) AS seed(Code, Description)
                               WHERE NOT EXISTS
                               (
                                   SELECT 1
                                   FROM [Auth].[Permissions] existing
                                   WHERE existing.Code = seed.Code
                               );
                               """,
                               """
                               INSERT INTO [Auth].[RolePermissions] (RoleId, PermId)
                               SELECT r.RoleId, p.PermId
                               FROM [Auth].[Roles] r
                               CROSS JOIN [Auth].[Permissions] p
                               WHERE r.RoleName IN (N'Owner', N'ProjectAdministrator')
                                 AND p.Code IN (N'proj:*:files:read', N'proj:*:files:write')
                                 AND NOT EXISTS
                                 (
                                     SELECT 1
                                     FROM [Auth].[RolePermissions] existing
                                     WHERE existing.RoleId = r.RoleId
                                       AND existing.PermId = p.PermId
                                 );
                               """,
                               """
                               INSERT INTO [Auth].[RolePermissions] (RoleId, PermId)
                               SELECT r.RoleId, p.PermId
                               FROM
                               (
                                   VALUES
                                       (N'Developer', N'proj:*:files:read'),
                                       (N'Developer', N'proj:*:files:write'),
                                       (N'Reviewer', N'proj:*:files:read'),
                                       (N'ReadOnly', N'proj:*:files:read'),
                                       (N'DatabaseAdministrator', N'proj:*:files:read'),
                                       (N'DeploymentManager', N'proj:*:files:read'),
                                       (N'SecurityAdministrator', N'proj:*:files:read')
                               ) AS seed(RoleName, PermissionCode)
                               INNER JOIN [Auth].[Roles] r ON r.RoleName = seed.RoleName
                               INNER JOIN [Auth].[Permissions] p ON p.Code = seed.PermissionCode
                               WHERE NOT EXISTS
                               (
                                   SELECT 1
                                   FROM [Auth].[RolePermissions] existing
                                   WHERE existing.RoleId = r.RoleId
                                     AND existing.PermId = p.PermId
                               );
                               """
                       )
               )
       );

       migrations.sort(
                Comparator.comparingInt(Migration::version)
        );

        validateDefinitions(migrations);

        return Collections.unmodifiableList(migrations);
    }

    /**
     * Validates migration definitions before the application can use them.
     */
    private static void validateDefinitions(
            List<Migration> migrations
    ) {

        int expectedVersion = 1;

        for (Migration migration : migrations) {

            if (migration.version() != expectedVersion) {

                throw new IllegalStateException(
                        "Migration version sequence contains a gap. "
                                + "Expected "
                                + expectedVersion
                                + " but found "
                                + migration.version()
                );
            }

            if (migration.name() == null
                    || migration.name().isBlank()) {

                throw new IllegalStateException(
                        "Migration name cannot be empty: "
                                + migration.version()
                );
            }

            if (migration.statements() == null
                    || migration.statements().isEmpty()) {

                throw new IllegalStateException(
                        "Migration has no SQL statements: "
                                + migration.version()
                );
            }

            expectedVersion++;
        }
    }

    /*
     * ------------------------------------------------------------
     * Checksum calculation
     * ------------------------------------------------------------
     */

    /**
     * Calculates a SHA-256 checksum for a migration definition.
     *
     * Any change to its name or SQL statements changes the checksum.
     */
    private static String calculateChecksum(Migration migration) {

        StringBuilder content = new StringBuilder();

        content.append(migration.version())
                .append('\n')
                .append(migration.name())
                .append('\n');

        for (String statement : migration.statements()) {

            content.append(statement)
                    .append('\n');
        }

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    content.toString().getBytes(
                            StandardCharsets.UTF_8
                    )
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(
                    "SHA-256 is not available.",
                    exception
            );
        }
    }

    /*
     * ------------------------------------------------------------
     * Utility methods
     * ------------------------------------------------------------
     */

    /**
     * Ensures the migration service is started.
     */
    private void ensureRunning() {

        if (!running.get()) {

            throw new IllegalStateException(
                    "DatabaseMigrations has not been started."
            );
        }
    }

    /**
     * Retrieves a SQL result value without depending on JDBC column
     * label casing.
     */
    private static Object getColumn(
            Map<String, Object> row,
            String columnName
    ) {

        if (row == null || columnName == null) {
            return null;
        }

        if (row.containsKey(columnName)) {
            return row.get(columnName);
        }

        for (Map.Entry<String, Object> entry : row.entrySet()) {

            if (entry.getKey() != null
                    && entry.getKey().equalsIgnoreCase(columnName)) {

                return entry.getValue();
            }
        }

        return null;
    }

    private static int toInt(Object value) {

        if (value instanceof Number number) {
            return number.intValue();
        }

        if (value == null) {
            return 0;
        }

        return Integer.parseInt(value.toString());
    }

    private static Instant toInstant(Object value) {

        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }

        if (value instanceof java.util.Date date) {
            return date.toInstant();
        }

        if (value instanceof Instant instant) {
            return instant;
        }

        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toInstant(ZoneOffset.UTC);
        }

        if (value == null) {
            return Instant.EPOCH;
        }

        String text = value.toString().trim();

        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ignored) {
            return LocalDateTime.parse(text)
                    .toInstant(ZoneOffset.UTC);
        }
    }

    /*
     * ------------------------------------------------------------
     * Internal migration definition
     * ------------------------------------------------------------
     */

    /**
     * Immutable definition of one schema migration.
     */
    private record Migration(
            int version,
            String name,
            List<String> statements
    ) {

        private Migration {

            statements = List.copyOf(statements);
        }
    }

    /*
     * ------------------------------------------------------------
     * Public result models
     * ------------------------------------------------------------
     */

    /**
     * A migration that has already been applied to SQL Server.
     */
    public record AppliedMigration(
            int version,
            String name,
            String checksum,
            Instant appliedAt
    ) {
    }

    /**
     * Describes a migration that has not yet been applied.
     */
    public record MigrationInfo(
            int version,
            String name,
            String checksum,
            boolean applied,
            boolean checksumValid
    ) {
    }

    /**
     * Result of executing pending migrations.
     */
    public record MigrationReport(
            List<Integer> newlyApplied,
            List<Integer> alreadyApplied,
            Instant completedAt,
            int targetVersion
    ) {

        public MigrationReport {

            newlyApplied =
                    Collections.unmodifiableList(
                            new ArrayList<>(newlyApplied)
                    );

            alreadyApplied =
                    Collections.unmodifiableList(
                            new ArrayList<>(alreadyApplied)
                    );
        }

        public int newlyAppliedCount() {
            return newlyApplied.size();
        }

        public int alreadyAppliedCount() {
            return alreadyApplied.size();
        }

        public int totalProcessed() {
            return newlyApplied.size() + alreadyApplied.size();
        }
    }

    /**
     * Result of migration-history validation.
     */
    public record ValidationReport(
            List<Integer> missingDefinitions,
            List<Integer> checksumMismatches,
            List<Integer> versionGaps,
            Instant checkedAt
    ) {

        public ValidationReport {

            missingDefinitions =
                    Collections.unmodifiableList(
                            new ArrayList<>(missingDefinitions)
                    );

            checksumMismatches =
                    Collections.unmodifiableList(
                            new ArrayList<>(checksumMismatches)
                    );

            versionGaps =
                    Collections.unmodifiableList(
                            new ArrayList<>(versionGaps)
                    );
        }

        public boolean isValid() {

            return missingDefinitions.isEmpty()
                    && checksumMismatches.isEmpty()
                    && versionGaps.isEmpty();
        }
    }

    /**
     * Summary of the migration state of the SQL database.
     */
    public record MigrationStatus(
            int appliedCount,
            int pendingCount,
            int latestAppliedVersion,
            int latestAvailableVersion,
            boolean upToDate
    ) {
    }
}
