package io.jali.artifacts;

import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;
import io.jali.authentication.Authentication.Session;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ArtifactIndex
 *
 * Maintains the SQL Server metadata index for artifacts stored in the
 * project's filesystem.
 *
 * Architectural responsibilities:
 *
 * 1. Read artifact metadata from ArtifactStore.
 * 2. Synchronize version metadata into Artifacts.Versions.
 * 3. Synchronize dependency declarations into Artifacts.Dependencies.
 * 4. Rebuild the index for a project after restoration or recovery.
 * 5. Rebuild indexes across all registered projects.
 * 6. Compare filesystem metadata with SQL metadata to detect drift.
 *
 * IMPORTANT:
 *
 * The filesystem remains the source of truth.
 *
 * SQL Server only stores searchable/indexed metadata. It must not be used
 * to reconstruct artifact source files or overwrite filesystem versions.
 *
 * This class expects these SQL Server tables:
 *
 * Artifacts.Versions:
 *
 * Id
 * ProjectId
 * Kind
 * Name
 * Version
 * AuthorId
 * Message
 * Purpose
 * CreatedAt
 * IsActive
 * Status
 *
 * Unique(ProjectId, Kind, Name, Version)
 *
 * Artifacts.Dependencies:
 *
 * Id
 * FromVersionId
 * ToKind
 * ToName
 * ToVersion
 * IsResolved
 *
 * The project relationship is resolved through Projects.Projects.
 *
 * This class intentionally does not automatically rebuild indexes during
 * startup. Database migrations must run before indexing can take place.
 */
public final class ArtifactIndex implements Core.Subsystem {

    /*
     * ------------------------------------------------------------
     * Dependencies
     * ------------------------------------------------------------
     */

    private final Database database;
    private final ArtifactStore artifactStore;
    private final Projects projects;

    /*
     * ------------------------------------------------------------
     * Runtime state
     * ------------------------------------------------------------
     */

    private final AtomicBoolean running = new AtomicBoolean(false);

    /**
     * Prevents simultaneous index rebuilds for the same project inside
     * this application instance.
     */
    private final ConcurrentHashMap<String, Object> projectLocks =
            new ConcurrentHashMap<>();

    /**
     * Status used when a version has been successfully copied into
     * the SQL metadata index.
     *
     * Dependency health is calculated separately by DependencyGraph.
     */
    private static final String INDEXED_STATUS = "indexed";

    private static final int MAX_INDEX_ROWS = 100000;

    /*
     * ------------------------------------------------------------
     * Constructor
     * ------------------------------------------------------------
     */

    /**
     * Creates the artifact index service.
     *
     * @param database SQL Server database service
     * @param artifactStore filesystem artifact storage service
     * @param projects project registry
     */
    public ArtifactIndex(
            Database database,
            ArtifactStore artifactStore,
            Projects projects
    ) {
        this.database = Objects.requireNonNull(database);
        this.artifactStore = Objects.requireNonNull(artifactStore);
        this.projects = Objects.requireNonNull(projects);
    }

    /*
     * ------------------------------------------------------------
     * Core lifecycle
     * ------------------------------------------------------------
     */

    /**
     * Starts the subsystem.
     *
     * Index rebuilding is intentionally not performed here because the
     * database migration subsystem must create the required tables first.
     */
    @Override
    public void start(Core core) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
    }

    /**
     * Stops the subsystem.
     */
    @Override
    public void stop() {
        running.set(false);
        projectLocks.clear();
    }

    /**
     * Returns whether the subsystem is running.
     */
    public boolean isRunning() {
        return running.get();
    }

    /*
     * ------------------------------------------------------------
     * Full project indexing
     * ------------------------------------------------------------
     */

    /**
     * Rebuilds the entire SQL metadata index for one project.
     *
     * The method first reads all artifact metadata from the filesystem.
     * Only after the filesystem snapshot has been collected does it begin
     * modifying the SQL index.
     *
     * Existing version IDs are preserved and metadata is synchronized in place
     * because deployment history holds foreign keys to those version IDs.
     *
     * @param projectCode project identifier
     * @return indexing report
     */
    public IndexReport rebuildProjectIndex(String projectCode) {

        ensureRunning();

        String code = normalizeProjectCode(projectCode);

        Object lock = projectLocks.computeIfAbsent(
                code,
                ignored -> new Object()
        );

        synchronized (lock) {

            /*
             * Phase 1:
             * Read the filesystem and build an in-memory snapshot.
             *
             * The filesystem is authoritative. We never use existing
             * SQL metadata to determine which versions should exist.
             */
            List<VersionSnapshot> snapshots =
                    collectProjectSnapshot(code);

            /*
             * Phase 2:
             * Synchronize the SQL index without deleting version rows.
             * DeploymentArtifacts keeps foreign keys to version IDs, so a
             * destructive delete/reinsert rebuild would break deployment
             * history. Existing rows are updated in place; missing versions
             * are inserted while preserving stable IDs.
             */
            return database.transactionSystem(transaction -> {

                List<Map<String, Object>> projectRows =
                        transaction.query(
                                1,
                                """
                                SELECT ProjectId
                                FROM Projects.Projects
                                WHERE Code = ?
                                """,
                                code
                        );

                if (projectRows.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Project does not exist in Projects.Projects: "
                                    + code
                    );
                }

                int projectId = toInt(
                        getColumn(projectRows.get(0), "ProjectId")
                );

                // Keep version IDs stable: deployed artifacts reference them.
                List<Map<String, Object>> existingRows = transaction.query(
                        MAX_INDEX_ROWS,
                        """
                        SELECT Id, Kind, Name, Version
                        FROM Artifacts.Versions
                        WHERE ProjectId = ?
                        """,
                        projectId
                );
                Map<String, Long> existingIds = new HashMap<>();
                for (Map<String, Object> row : existingRows) {
                    String key = indexKey(
                            String.valueOf(getColumn(row, "Kind")),
                            String.valueOf(getColumn(row, "Name")),
                            String.valueOf(getColumn(row, "Version")));
                    existingIds.put(key, toLong(getColumn(row, "Id")));
                }

                int versionCount = 0;
                int dependencyCount = 0;

                /*
                 * Upsert every version from the filesystem. Existing IDs are
                 * retained because deployment history points to those IDs.
                 */
                for (VersionSnapshot snapshot : snapshots) {

                    ArtifactStore.ArtifactVersion version =
                            snapshot.version();

                    String versionKey = indexKey(snapshot.kindId(), snapshot.artifactName(), version.version());
                    Long existingId = existingIds.get(versionKey);
                    long versionId;

                    if (existingId == null) {
                        transaction.update(
                                """
                                INSERT INTO Artifacts.Versions
                                (
                                    ProjectId, Kind, Name, Version, AuthorId,
                                    Message, Purpose, CreatedAt, IsActive, Status
                                )
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                                """,
                                projectId,
                                snapshot.kindId(),
                                snapshot.artifactName(),
                                version.version(),
                                version.authorId(),
                                version.message(),
                                version.purpose(),
                                Timestamp.from(Instant.parse(version.createdAt())),
                                version.active(),
                                INDEXED_STATUS
                        );
                        List<Map<String, Object>> versionRows = transaction.query(
                                1,
                                """
                                SELECT Id
                                FROM Artifacts.Versions
                                WHERE ProjectId = ? AND Kind = ? AND Name = ? AND Version = ?
                                """,
                                projectId, snapshot.kindId(), snapshot.artifactName(), version.version());
                        if (versionRows.isEmpty()) {
                            throw new IllegalStateException("Could not retrieve indexed version ID: "
                                    + snapshot.artifactName() + " " + version.version());
                        }
                        versionId = toLong(getColumn(versionRows.get(0), "Id"));
                        existingIds.put(versionKey, versionId);
                    } else {
                        versionId = existingId;
                        transaction.update(
                                """
                                UPDATE Artifacts.Versions
                                SET AuthorId = ?, Message = ?, Purpose = ?, CreatedAt = ?,
                                    IsActive = ?, Status = ?
                                WHERE Id = ? AND ProjectId = ?
                                """,
                                version.authorId(),
                                version.message(),
                                version.purpose(),
                                Timestamp.from(Instant.parse(version.createdAt())),
                                version.active(),
                                INDEXED_STATUS,
                                versionId,
                                projectId
                        );
                    }

                    // Rebuild dependencies for this version only. Previous
                    // deployed versions retain their existing dependency rows.
                    transaction.update(
                            "DELETE FROM Artifacts.Dependencies WHERE FromVersionId = ?",
                            versionId);

                    /*
                     * Recreate dependency declarations.
                     *
                     * IsResolved means the referenced version physically
                     * exists in the filesystem. It does not mean that the
                     * referenced version is currently active.
                     */
                    for (DependencySnapshot dependency :
                            snapshot.dependencies()) {

                        transaction.update(
                                """
                                INSERT INTO Artifacts.Dependencies
                                (
                                    FromVersionId,
                                    ToKind,
                                    ToName,
                                    ToVersion,
                                    IsResolved
                                )
                                VALUES (?, ?, ?, ?, ?)
                                """,
                                versionId,
                                dependency.kindId(),
                                dependency.name(),
                                dependency.version(),
                                dependency.resolved()
                        );

                        dependencyCount++;
                    }

                    versionCount++;
                }

                return new IndexReport(
                        code,
                        versionCount,
                        dependencyCount,
                        Instant.now()
                );
            });
        }
    }

    /**
     * Alias for rebuildProjectIndex.
     *
     * Provides a more natural name for callers that do not need to
     * distinguish a full rebuild from an incremental synchronization.
     */
    public IndexReport synchronizeProject(String projectCode) {
        return rebuildProjectIndex(projectCode);
    }

    private static String indexKey(String kind, String name, String version) {
        return String.valueOf(kind) + "\u001f" + String.valueOf(name) + "\u001f" + String.valueOf(version);
    }

    /*
     * ------------------------------------------------------------
     * All-project indexing
     * ------------------------------------------------------------
     */

    /**
     * Rebuilds the SQL metadata index for every registered project.
     *
     * Each project is indexed independently. A failure in one project
     * does not prevent the remaining projects from being processed.
     *
     * @return reports for successful project rebuilds
     */
    public List<IndexReport> rebuildAllIndexes(Session session) {

        ensureRunning();
        Objects.requireNonNull(session, "Authentication session is required.");

        List<IndexReport> reports = new ArrayList<>();

        List<ProjectInfo> registeredProjects = projects.listProjects(session);

        for (ProjectInfo project : registeredProjects) {

            try {
                IndexReport report = rebuildProjectIndex(project.code());
                reports.add(report);

            } catch (Exception exception) {

                reports.add(
                        IndexReport.failed(
                                project.code(),
                                exception.getMessage()
                        )
                );
            }
        }

        return Collections.unmodifiableList(reports);
    }

    /*
     * ------------------------------------------------------------
     * Filesystem snapshot collection
     * ------------------------------------------------------------
     */

    /**
     * Reads all artifact versions belonging to a project.
     *
     * This method never reads SQL Server. It constructs the expected
     * index entirely from filesystem metadata.
     */
    private List<VersionSnapshot> collectProjectSnapshot(
            String projectCode
    ) {

        List<VersionSnapshot> snapshots = new ArrayList<>();

        for (ArtifactStore.ArtifactKind kind :
                ArtifactStore.ArtifactKind.values()) {

            List<String> artifactNames =
                    artifactStore.listArtifacts(projectCode, kind);

            if (artifactNames == null) {
                continue;
            }

            for (String artifactName : artifactNames) {

                if (artifactName == null || artifactName.isBlank()) {
                    continue;
                }

                List<ArtifactStore.ArtifactVersion> versions =
                        artifactStore.listVersions(
                                projectCode,
                                kind,
                                artifactName
                        );

                if (versions == null) {
                    continue;
                }

                for (ArtifactStore.ArtifactVersion version : versions) {

                    if (version == null) {
                        continue;
                    }

                    List<DependencySnapshot> dependencies =
                            collectDependencies(
                                    projectCode,
                                    version.dependencies()
                            );

                    snapshots.add(
                            new VersionSnapshot(
                                    kind.id(),
                                    artifactName,
                                    version,
                                    dependencies
                            )
                    );
                }
            }
        }

        return snapshots;
    }

    /**
     * Converts an artifact's declared dependencies into index records.
     *
     * A dependency is considered resolved when the exact referenced
     * artifact version exists in the filesystem.
     */
    private List<DependencySnapshot> collectDependencies(
            String projectCode,
            List<ArtifactStore.ArtifactDependency> dependencies
    ) {

        if (dependencies == null || dependencies.isEmpty()) {
            return List.of();
        }

        List<DependencySnapshot> result = new ArrayList<>();

        for (ArtifactStore.ArtifactDependency dependency : dependencies) {

            if (dependency == null) {
                continue;
            }

            String kindId = getDependencyKindId(dependency);

            String name = dependency.name();
            String version = dependency.version();

            boolean resolved = false;

            try {

                ArtifactStore.ArtifactKind kind =
                        ArtifactStore.ArtifactKind.fromId(kindId);

                resolved = artifactStore.versionExists(
                        projectCode,
                        kind,
                        name,
                        version
                );

            } catch (Exception ignored) {

                /*
                 * An invalid or unavailable dependency is still indexed.
                 * IsResolved remains false so the dependency can be
                 * identified and investigated later.
                 */
                resolved = false;
            }

            result.add(
                    new DependencySnapshot(
                            kindId,
                            name,
                            version,
                            resolved
                    )
            );
        }

        return Collections.unmodifiableList(result);
    }

    /**
     * Resolves the identifier of a dependency kind.
     *
     * ArtifactDependency stores its kind as an artifact kind value.
     * This method keeps the database representation consistent with
     * ArtifactKind.id().
     */
    private String getDependencyKindId(
            ArtifactStore.ArtifactDependency dependency
    ) {

        Object kind = dependency.kind();

        if (kind instanceof ArtifactStore.ArtifactKind artifactKind) {
            return artifactKind.id();
        }

        return Objects.toString(kind, "");
    }

    /*
     * ------------------------------------------------------------
     * Index statistics
     * ------------------------------------------------------------
     */

    /**
     * Returns the number of indexed artifact versions for one project.
     */
    public int getIndexedVersionCount(String projectCode) {

        ensureRunning();

        String code = normalizeProjectCode(projectCode);

        List<Map<String, Object>> projectRows =
                database.querySystem(
                        1,
                        """
                        SELECT ProjectId
                        FROM Projects.Projects
                        WHERE Code = ?
                        """,
                        code
                );

        if (projectRows.isEmpty()) {
            throw new IllegalArgumentException(
                    "Unknown project: " + code
            );
        }

        int projectId = toInt(
                getColumn(projectRows.get(0), "ProjectId")
        );

        List<Map<String, Object>> rows =
                database.querySystem(
                        1,
                        """
                        SELECT COUNT(*) AS Total
                        FROM Artifacts.Versions
                        WHERE ProjectId = ?
                        """,
                        projectId
                );

        if (rows.isEmpty()) {
            return 0;
        }

        return toInt(getColumn(rows.get(0), "Total"));
    }

    /**
     * Returns the total indexed dependency count for one project.
     */
    public int getIndexedDependencyCount(String projectCode) {

        ensureRunning();

        String code = normalizeProjectCode(projectCode);

        List<Map<String, Object>> rows =
                database.querySystem(
                        1,
                        """
                        SELECT COUNT(*) AS Total
                        FROM Artifacts.Dependencies d
                        INNER JOIN Artifacts.Versions v
                            ON v.Id = d.FromVersionId
                        INNER JOIN Projects.Projects p
                            ON p.ProjectId = v.ProjectId
                        WHERE p.Code = ?
                        """,
                        code
                );

        if (rows.isEmpty()) {
            return 0;
        }

        return toInt(getColumn(rows.get(0), "Total"));
    }

    /**
     * Returns basic index statistics for one project.
     */
    public IndexStatistics getStatistics(String projectCode) {

        String code = normalizeProjectCode(projectCode);

        return new IndexStatistics(
                code,
                getIndexedVersionCount(code),
                getIndexedDependencyCount(code)
        );
    }

    /*
     * ------------------------------------------------------------
     * Filesystem / SQL drift detection
     * ------------------------------------------------------------
     */

    /**
     * Compares the filesystem state with the SQL metadata index.
     *
     * Detects:
     *
     * - Versions that exist in the filesystem but not in SQL.
     * - Versions that exist in SQL but not in the filesystem.
     * - Active-version mismatches.
     *
     * This method does not modify either storage layer.
     */
    public DriftReport getDriftReport(String projectCode) {

        ensureRunning();

        String code = normalizeProjectCode(projectCode);

        List<VersionSnapshot> filesystemSnapshot =
                collectProjectSnapshot(code);

        List<Map<String, Object>> projectRows =
                database.querySystem(
                        1,
                        """
                        SELECT ProjectId
                        FROM Projects.Projects
                        WHERE Code = ?
                        """,
                        code
                );

        if (projectRows.isEmpty()) {
            throw new IllegalArgumentException(
                    "Unknown project: " + code
            );
        }

        int projectId = toInt(
                getColumn(projectRows.get(0), "ProjectId")
        );

        List<Map<String, Object>> indexedRows =
                database.querySystem(
                        MAX_INDEX_ROWS,
                        """
                        SELECT Kind, Name, Version, IsActive
                        FROM Artifacts.Versions
                        WHERE ProjectId = ?
                        """,
                        projectId
                );

        Map<VersionKey, Boolean> filesystemVersions =
                new HashMap<>();

        for (VersionSnapshot snapshot : filesystemSnapshot) {

            ArtifactStore.ArtifactVersion version =
                    snapshot.version();

            filesystemVersions.put(
                    new VersionKey(
                            snapshot.kindId(),
                            snapshot.artifactName(),
                            version.version()
                    ),
                    version.active()
            );
        }

        Map<VersionKey, Boolean> indexedVersions =
                new HashMap<>();

        for (Map<String, Object> row : indexedRows) {

            VersionKey key = new VersionKey(
                    Objects.toString(getColumn(row, "Kind"), ""),
                    Objects.toString(getColumn(row, "Name"), ""),
                    Objects.toString(getColumn(row, "Version"), "")
            );

            indexedVersions.put(
                    key,
                    toBoolean(getColumn(row, "IsActive"))
            );
        }

        Set<VersionKey> missingFromIndex = new HashSet<>();
        Set<VersionKey> missingFromFilesystem = new HashSet<>();
        Set<VersionKey> activeVersionMismatches = new HashSet<>();

        /*
         * Filesystem versions missing from SQL.
         */
        for (Map.Entry<VersionKey, Boolean> entry :
                filesystemVersions.entrySet()) {

            VersionKey key = entry.getKey();

            if (!indexedVersions.containsKey(key)) {
                missingFromIndex.add(key);
                continue;
            }

            /*
             * The version exists in both locations, but its active flag
             * differs.
             */
            if (!Objects.equals(
                    entry.getValue(),
                    indexedVersions.get(key)
            )) {
                activeVersionMismatches.add(key);
            }
        }

        /*
         * SQL records that no longer have a corresponding filesystem
         * version.
         */
        for (VersionKey key : indexedVersions.keySet()) {

            if (!filesystemVersions.containsKey(key)) {
                missingFromFilesystem.add(key);
            }
        }

        return new DriftReport(
                code,
                missingFromIndex,
                missingFromFilesystem,
                activeVersionMismatches,
                Instant.now()
        );
    }

    /**
     * Indicates whether the SQL metadata index matches the filesystem
     * for the checks performed by getDriftReport().
     */
    public boolean isIndexConsistent(String projectCode) {

        DriftReport report = getDriftReport(projectCode);

        return report.isConsistent();
    }

    /*
     * ------------------------------------------------------------
     * Utility methods
     * ------------------------------------------------------------
     */

    /**
     * Ensures the subsystem has been started.
     */
    private void ensureRunning() {

        if (!running.get()) {
            throw new IllegalStateException(
                    "ArtifactIndex has not been started."
            );
        }
    }

    /**
     * Normalizes and validates project identifiers.
     */
    private String normalizeProjectCode(String projectCode) {

        if (projectCode == null || projectCode.isBlank()) {
            throw new IllegalArgumentException(
                    "Project code cannot be empty."
            );
        }

        return projectCode.trim().toUpperCase();
    }

    /**
     * Retrieves a SQL result value without depending on the casing
     * chosen by the JDBC driver for column labels.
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

    private static long toLong(Object value) {

        if (value instanceof Number number) {
            return number.longValue();
        }

        if (value == null) {
            return 0L;
        }

        return Long.parseLong(value.toString());
    }

    private static boolean toBoolean(Object value) {

        if (value instanceof Boolean bool) {
            return bool;
        }

        if (value instanceof Number number) {
            return number.intValue() != 0;
        }

        if (value == null) {
            return false;
        }

        return Boolean.parseBoolean(value.toString());
    }

    /*
     * ------------------------------------------------------------
     * Internal snapshot records
     * ------------------------------------------------------------
     */

    /**
     * Filesystem representation of one artifact version and all its
     * declared dependencies.
     */
    private record VersionSnapshot(
            String kindId,
            String artifactName,
            ArtifactStore.ArtifactVersion version,
            List<DependencySnapshot> dependencies
    ) {
    }

    /**
     * Filesystem representation of one declared dependency.
     */
    private record DependencySnapshot(
            String kindId,
            String name,
            String version,
            boolean resolved
    ) {
    }

    /*
     * ------------------------------------------------------------
     * Public result records
     * ------------------------------------------------------------
     */

    /**
     * Identifies an artifact version independently of its SQL identity.
     */
    public record VersionKey(
            String kind,
            String name,
            String version
    ) {
    }

    /**
     * Result of an indexing operation.
     */
    public record IndexReport(
            String projectCode,
            int indexedVersions,
            int indexedDependencies,
            Instant completedAt,
            boolean successful,
            String error
    ) {

        public IndexReport(
                String projectCode,
                int indexedVersions,
                int indexedDependencies,
                Instant completedAt
        ) {
            this(
                    projectCode,
                    indexedVersions,
                    indexedDependencies,
                    completedAt,
                    true,
                    null
            );
        }

        public static IndexReport failed(
                String projectCode,
                String error
        ) {
            return new IndexReport(
                    projectCode,
                    0,
                    0,
                    Instant.now(),
                    false,
                    error
            );
        }
    }

    /**
     * Summary of the SQL metadata index for one project.
     */
    public record IndexStatistics(
            String projectCode,
            int indexedVersions,
            int indexedDependencies
    ) {
    }

    /**
     * Differences discovered between filesystem metadata and SQL.
     */
    public record DriftReport(
            String projectCode,
            Set<VersionKey> missingFromIndex,
            Set<VersionKey> missingFromFilesystem,
            Set<VersionKey> activeVersionMismatches,
            Instant checkedAt
    ) {

        public DriftReport {
            missingFromIndex =
                    Collections.unmodifiableSet(
                            new HashSet<>(missingFromIndex)
                    );

            missingFromFilesystem =
                    Collections.unmodifiableSet(
                            new HashSet<>(missingFromFilesystem)
                    );

            activeVersionMismatches =
                    Collections.unmodifiableSet(
                            new HashSet<>(activeVersionMismatches)
                    );
        }

        public boolean isConsistent() {

            return missingFromIndex.isEmpty()
                    && missingFromFilesystem.isEmpty()
                    && activeVersionMismatches.isEmpty();
        }

        public int totalDifferences() {

            return missingFromIndex.size()
                    + missingFromFilesystem.size()
                    + activeVersionMismatches.size();
        }
    }
}