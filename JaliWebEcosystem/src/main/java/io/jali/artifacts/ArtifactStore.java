package io.jali.artifacts;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jali.core.Core;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;

import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import java.time.Instant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import java.util.regex.Pattern;

import java.util.stream.Stream;

import java.util.logging.Logger;


/**
 * ============================================================
 * JALI ARTIFACT STORE
 * ============================================================
 *
 * Universal filesystem-based artifact and version management.
 *
 * RESPONSIBILITIES:
 *
 * 1. Store version-controlled project artifacts.
 * 2. Generate five-segment automatic version numbers.
 * 3. Create immutable artifact versions.
 * 4. Maintain active version pointers.
 * 5. Store artifact metadata.
 * 6. Store commit messages and mandatory purposes.
 * 7. Store author information.
 * 8. Store dependency declarations.
 * 9. Retrieve artifact versions.
 * 10. Retrieve artifact source files.
 * 11. List artifact versions.
 * 12. Activate previous versions.
 * 13. Validate artifact paths.
 * 14. Prevent filesystem path traversal.
 * 15. Prevent version overwriting.
 * 16. Coordinate concurrent commits.
 *
 *
 * SUPPORTED ARTIFACTS:
 *
 * PAGE
 * COMPONENT
 * TABLE
 * PROCEDURE
 * VIEW
 * FUNCTION
 * EASY_WEBSERVICE
 * JAVA_MODULE
 * JAVA_PACKAGE
 *
 *
 * STORAGE:
 *
 * All source files are stored under the project's STAGE
 * directory.
 *
 * Production artifacts are handled by the future promotion
 * subsystem.
 *
 *
 * VERSION FORMAT:
 *
 * v.<major>.<minor>.<patch>.<build>.<revision>
 *
 * Example:
 *
 * v.0.0.0.0.1
 * v.0.0.0.0.2
 * v.0.0.0.0.3
 *
 * Every segment is generated automatically.
 *
 *
 * IMMUTABILITY:
 *
 * Version directories are never modified through this API.
 *
 * ACTIVE is the only mutable artifact pointer.
 *
 * Committing a new version creates a new directory.
 *
 *
 * SOURCE OF TRUTH:
 *
 * The filesystem is the authoritative artifact store.
 *
 * The future ArtifactIndex subsystem will mirror artifact
 * metadata and dependencies into JaliSystemDB.
 *
 * The database index can be rebuilt from this filesystem.
 *
 *
 * IMPORTANT:
 *
 * ArtifactStore does not compile source files.
 *
 * It does not execute SQL.
 *
 * It does not resolve dependencies.
 *
 * It does not promote artifacts to production.
 *
 * Those responsibilities belong to higher-level subsystems.
 *
 * ============================================================
 */
public final class ArtifactStore implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(ArtifactStore.class.getName());

    private static final ObjectMapper JSON =
            new ObjectMapper();


    private static final String ACTIVE_FILE =
            "ACTIVE";


    private static final String METADATA_FILE =
            "meta.json";


    private static final int MAX_FILES_PER_VERSION =
            256;


    private static final long MAX_FILE_SIZE =
            10L * 1024L * 1024L;


    private static final long MAX_VERSION_SIZE =
            50L * 1024L * 1024L;


    private static final int MAX_MESSAGE_LENGTH =
            500;


    private static final int MAX_PURPOSE_LENGTH =
            16000;


    private static final int MAX_AUTHOR_LENGTH =
            128;


    private static final Pattern VERSION_PATTERN =
            Pattern.compile(
                    "^v\\.(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)$"
            );


    private static final Pattern PROJECT_CODE_PATTERN =
            Pattern.compile(
                    "^[A-Za-z][A-Za-z0-9_]{2,30}$"
            );


    private static final Pattern ARTIFACT_NAME_PATTERN =
            Pattern.compile(
                    "^[A-Za-z][A-Za-z0-9_-]{0,79}$"
            );


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile boolean running = false;


    // ========================================================
    // SHARED INFRASTRUCTURE
    // ========================================================

    private final Projects projects;

    private Core core;


    // ========================================================
    // FILESYSTEM LOCATIONS
    // ========================================================

    private Path homeDirectory;

    private Path projectsDirectory;


    // ========================================================
    // CONCURRENT COMMIT LOCKS
    // ========================================================

    /**
     * Each artifact has its own lock.
     *
     * Two developers can commit different artifacts
     * simultaneously.
     *
     * Two developers cannot simultaneously commit new
     * versions of the same artifact.
     */
    private final Map<String, ReentrantLock> artifactLocks =
            new ConcurrentHashMap<>();


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates ArtifactStore.
     *
     * Projects must be initialized before ArtifactStore.
     */
    public ArtifactStore(
            Projects projects
    ) {

        if (projects == null) {

            throw new IllegalArgumentException(
                    "Projects subsystem is required."
            );
        }

        this.projects = projects;
    }


    // ========================================================
    // SUBSYSTEM STARTUP
    // ========================================================

    /**
     * Initializes ArtifactStore.
     *
     * No artifact data is loaded into memory during startup.
     *
     * Artifact versions remain filesystem-based and are
     * accessed when requested.
     */
    @Override
    public synchronized void start(
            Core core
    ) throws IOException {

        if (running) {

            throw new IllegalStateException(
                    "ArtifactStore is already running."
            );
        }


        if (core == null) {

            throw new IllegalArgumentException(
                    "Core cannot be null."
            );
        }


        if (!projects.isRunning()) {

            throw new IllegalStateException(
                    "Projects must be started before ArtifactStore."
            );
        }


        this.core = core;


        homeDirectory =
                core.homeDirectory()
                        .toAbsolutePath()
                        .normalize();


        projectsDirectory =
                homeDirectory.resolve("projects")
                        .normalize();


        Files.createDirectories(projectsDirectory);


        if (!Files.isDirectory(projectsDirectory)
                || Files.isSymbolicLink(projectsDirectory)) {

            throw new IOException(
                    "Invalid Jali projects directory."
            );
        }


        running = true;


        LOGGER.info(
                "ArtifactStore initialized."
        );
    }


    // ========================================================
    // ARTIFACT TYPES
    // ========================================================

    /**
     * Defines all version-controlled artifact types.
     *
     * directory:
     *
     * Location relative to the project's stage directory.
     *
     * id:
     *
     * Machine-readable artifact identifier stored in metadata.
     */
    public enum ArtifactKind {


        PAGE(
                "page",
                "pages"
        ),


        COMPONENT(
                "component",
                "components"
        ),


        TABLE(
                "table",
                "db/tables"
        ),


        PROCEDURE(
                "procedure",
                "db/procedures"
        ),


        VIEW(
                "view",
                "db/views"
        ),


        FUNCTION(
                "function",
                "db/functions"
        ),

        DATABASE_SCRIPT(
                "db.script",
                "db/scripts"
        ),


        EASY_WEBSERVICE(
                "ws.easy",
                "webservices/easy"
        ),


        JAVA_MODULE(
                "ws.java",
                "webservices/java"
        ),

        JAVA_PACKAGE(
                "ws.package",
                "shared/java"
        ),

        JAVASCRIPT_LIBRARY(
                "shared.js",
                "shared/js"
        ),

        CSS_LIBRARY(
                "shared.css",
                "shared/css"
        );


        private final String id;

        private final String directory;


        ArtifactKind(
                String id,
                String directory
        ) {

            this.id = id;

            this.directory = directory;
        }


        public String id() {

            return id;
        }


        public String directory() {

            return directory;
        }


        /**
         * Resolves an artifact type from its metadata ID.
         */
        public static ArtifactKind fromId(
                String id
        ) {

            for (ArtifactKind kind : values()) {

                if (kind.id.equalsIgnoreCase(id)) {

                    return kind;
                }
            }


            throw new IllegalArgumentException(
                    "Unknown artifact type: " + id
            );
        }
    }


    // ========================================================
    // ARTIFACT DEPENDENCY
    // ========================================================

    /**
     * Represents a dependency pinned to a specific version.
     *
     * Example:
     *
     * A Home page uses:
     *
     * COMPONENT card v.0.0.0.0.3
     *
     * Another example:
     *
     * EASY_WEBSERVICE getUsers uses:
     *
     * PROCEDURE sp_GetUsers v.0.0.0.0.2
     *
     * Dependencies are recorded but not evaluated here.
     *
     * The future DependencyGraph subsystem will evaluate
     * changes and conflicts.
     */
    public record ArtifactDependency(

            ArtifactKind kind,

            String name,

            String version

    ) {}


    // ========================================================
    // COMMIT REQUEST
    // ========================================================

    /**
     * Contains all information required to create a version.
     *
     * message:
     * Mandatory commit description.
     *
     * purpose:
     * Mandatory explanation of the artifact's business
     * or technical purpose.
     *
     * authorId:
     * Developer ID, or null for the configuration-based admin.
     *
     * authorName:
     * Display name of the committing user.
     *
     * files:
     * Relative filenames mapped to file contents.
     *
     * dependencies:
     * Versions of artifacts referenced by this artifact.
     *
     *
     * The constructor defensively copies file contents.
     */
    public record CommitRequest(

            String message,

            String purpose,

            Integer authorId,

            String authorName,

            Map<String, byte[]> files,

            List<ArtifactDependency> dependencies

    ) {


        public CommitRequest {

            if (files == null) {

                files = Map.of();

            } else {

                Map<String, byte[]> copied =
                        new LinkedHashMap<>();


                files.forEach(
                        (name, content) -> {

                            copied.put(
                                    name,
                                    content == null
                                            ? null
                                            : content.clone()
                            );
                        }
                );


                files = Collections.unmodifiableMap(copied);
            }


            dependencies = normalizeDependencies(dependencies);
        }


        /**
         * Returns a defensive copy of the source files.
         */
        @Override
        public Map<String, byte[]> files() {

            Map<String, byte[]> copied =
                    new LinkedHashMap<>();


            files.forEach(
                    (name, content) -> copied.put(
                            name,
                            content == null
                                    ? null
                                    : content.clone()
                    )
            );


            return Collections.unmodifiableMap(copied);
        }
    }


    // ========================================================
    // ARTIFACT VERSION
    // ========================================================

    /**
     * Public metadata describing one committed version.
     *
     * Source file contents are retrieved separately.
     */
    public record ArtifactVersion(

            String projectCode,

            String artifact,

            String kind,

            String version,

            Integer authorId,

            String authorName,

            String message,

            String purpose,

            String createdAt,

            String parentVersion,

            List<ArtifactDependency> dependencies,

            List<String> files,

            boolean active

    ) {}


    // ========================================================
    // COMMIT
    // ========================================================

    /**
     * Commits a new immutable artifact version.
     *
     * The new version automatically becomes ACTIVE.
     *
     * No existing version directory is ever overwritten.
     *
     * Example:
     *
     * artifactStore.commit(
     *     "IFMS",
     *     ArtifactKind.PAGE,
     *     "Home",
     *     new CommitRequest(
     *         "Created homepage",
     *         "Main application landing page",
     *         5,
     *         "Ali",
     *         files,
     *         List.of()
     *     )
     * );
     *
     * @return the newly committed version
     */
    public ArtifactVersion commit(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            CommitRequest request
    ) {
        return commit(projectCode, kind, artifactName, request, true, null);
    }

    /** Publishes immutable source without changing what Stage runs. */
    public ArtifactVersion commitInactive(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            CommitRequest request
    ) {
        return commit(projectCode, kind, artifactName, request, false, null);
    }

    /** Publishes immutable source with the exact parent version it was edited or imported from. */
    public ArtifactVersion commitInactive(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            CommitRequest request,
            String parentVersion
    ) {
        VersionIdentifier.parse(parentVersion);
        return commit(projectCode, kind, artifactName, request, false, parentVersion);
    }

    private ArtifactVersion commit(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            CommitRequest request,
            boolean activate,
            String explicitParentVersion
    ) {

        ensureRunning();


        validateArtifactIdentity(
                projectCode,
                kind,
                artifactName
        );


        validateCommitRequest(request);


        ProjectInfo project =
                requireActiveProject(projectCode);


        String canonicalProjectCode =
                project.code();


        String artifactLockKey =
                canonicalProjectCode
                + "|"
                + kind.id()
                + "|"
                + artifactName;


        ReentrantLock lock =
                artifactLocks.computeIfAbsent(
                        artifactLockKey,
                        ignored -> new ReentrantLock()
                );


        lock.lock();


        Path temporaryDirectory = null;

        boolean versionPublished = false;


        try {

            // ----------------------------------------
            // ARTIFACT DIRECTORY
            // ----------------------------------------

            Path artifactDirectory =
                    resolveArtifactDirectory(
                            project,
                            kind,
                            artifactName
                    );


            createSafeDirectory(artifactDirectory);


            // ----------------------------------------
            // PARENT VERSION
            // ----------------------------------------

            String parentVersion = explicitParentVersion;
            if (parentVersion == null) {
                parentVersion = readActiveVersionName(artifactDirectory).orElse(null);
            } else {
                Path parentDirectory = artifactDirectory.resolve(parentVersion);
                ensureExistingSafeDirectory(parentDirectory);
                readMetadata(parentDirectory);
            }


            // ----------------------------------------
            // NEXT VERSION
            // ----------------------------------------

            String nextVersion =
                    calculateNextVersion(
                            artifactDirectory
                    );


            Path destination =
                    artifactDirectory.resolve(nextVersion);


            if (Files.exists(destination)) {

                throw new ArtifactException(
                        "version_collision",
                        "The generated artifact version already exists."
                );
            }


            // ----------------------------------------
            // TEMPORARY VERSION DIRECTORY
            // ----------------------------------------

            temporaryDirectory =
                    Files.createTempDirectory(
                            artifactDirectory,
                            ".commit-"
                    );


            // ----------------------------------------
            // WRITE SOURCE FILES
            // ----------------------------------------

            Map<String, byte[]> sourceFiles =
                    request.files();


            writeSourceFiles(
                    temporaryDirectory,
                    sourceFiles
            );


            // ----------------------------------------
            // METADATA
            // ----------------------------------------

            Instant createdAt =
                    Instant.now();


            Map<String, Object> metadata =
                    createMetadata(
                            project.code(),
                            kind,
                            artifactName,
                            nextVersion,
                            request,
                            parentVersion,
                            createdAt,
                            sourceFiles.keySet()
                    );


            writeMetadata(
                    temporaryDirectory.resolve(METADATA_FILE),
                    metadata
            );


            // ----------------------------------------
            // PUBLISH IMMUTABLE VERSION
            // ----------------------------------------

            publishVersionDirectory(
                    temporaryDirectory,
                    destination
            );


            versionPublished = true;

            temporaryDirectory = null;


            // ----------------------------------------
            // UPDATE ACTIVE POINTER
            // ----------------------------------------

            if (activate) {
                writeActivePointer(artifactDirectory, nextVersion);
            }


            // ----------------------------------------
            // RETURN COMMITTED VERSION
            // ----------------------------------------

            LOGGER.info(
                    "Committed artifact "
                    + project.code()
                    + "/"
                    + kind.id()
                    + "/"
                    + artifactName
                    + " "
                    + nextVersion
            );


            return getVersion(
                    project.code(),
                    kind,
                    artifactName,
                    nextVersion
            ).orElseThrow(
                    () -> new ArtifactException(
                            "version_read_failed",
                            "The committed version could not be retrieved."
                    )
            );


        } catch (ArtifactException exception) {

            throw exception;


        } catch (Exception exception) {

            LOGGER.severe(
                    "Artifact commit failed for "
                    + artifactName
                    + ": "
                    + exception.getClass().getSimpleName()
            );


            if (versionPublished && activate) {

                throw new ArtifactException(
                        "version_published_activation_failed",
                        "The new version was published, but its ACTIVE pointer "
                        + "could not be updated. The committed version has been preserved.",
                        exception
                );
            }


            throw new ArtifactException(
                    "artifact_commit_failed",
                    "Artifact commit failed.",
                    exception
            );


        } finally {

            // ----------------------------------------
            // TEMPORARY DIRECTORY CLEANUP
            // ----------------------------------------

            if (temporaryDirectory != null) {

                try {

                    deleteTree(temporaryDirectory);

                } catch (IOException exception) {

                    LOGGER.warning(
                            "Unable to remove temporary artifact directory."
                    );
                }
            }


            lock.unlock();
        }
    }


    // ========================================================
    // COMMIT VALIDATION
    // ========================================================

    /**
     * Validates mandatory commit information.
     */
    private static void validateCommitRequest(
            CommitRequest request
    ) {

        if (request == null) {

            throw new IllegalArgumentException(
                    "Commit request is required."
            );
        }


        // --------------------------------------------
        // COMMIT MESSAGE
        // --------------------------------------------

        if (request.message() == null
                || request.message().isBlank()
                || request.message().length() > MAX_MESSAGE_LENGTH) {

            throw new IllegalArgumentException(
                    "A valid commit message is required."
            );
        }


        // --------------------------------------------
        // PURPOSE
        // --------------------------------------------

        if (request.purpose() == null
                || request.purpose().isBlank()
                || request.purpose().length() > MAX_PURPOSE_LENGTH) {

            throw new IllegalArgumentException(
                    "Artifact purpose is mandatory."
            );
        }


        // --------------------------------------------
        // AUTHOR
        // --------------------------------------------

        if (request.authorId() != null
                && request.authorId() < 1) {

            throw new IllegalArgumentException(
                    "Invalid author ID."
            );
        }


        if (request.authorName() == null
                || request.authorName().isBlank()
                || request.authorName().length() > MAX_AUTHOR_LENGTH) {

            throw new IllegalArgumentException(
                    "Valid author information is required."
            );
        }


        // --------------------------------------------
        // SOURCE FILES
        // --------------------------------------------

        if (request.files().isEmpty()) {

            throw new IllegalArgumentException(
                    "An artifact version must contain at least one source file."
            );
        }


        if (request.files().size() > MAX_FILES_PER_VERSION) {

            throw new IllegalArgumentException(
                    "Too many files in one artifact version."
            );
        }


        // --------------------------------------------
        // DEPENDENCIES
        // --------------------------------------------

        validateDependencies(
                request.dependencies()
        );
    }


    // ========================================================
    // ARTIFACT IDENTITY VALIDATION
    // ========================================================

    private static void validateArtifactIdentity(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        if (projectCode == null
                || !PROJECT_CODE_PATTERN.matcher(projectCode).matches()) {

            throw new IllegalArgumentException(
                    "Invalid project code."
            );
        }


        if (kind == null) {

            throw new IllegalArgumentException(
                    "Artifact kind is required."
            );
        }


        if (artifactName == null
                || !ARTIFACT_NAME_PATTERN.matcher(artifactName).matches()) {

            throw new IllegalArgumentException(
                    "Invalid artifact name."
            );
        }
    }


    // ========================================================
    // DEPENDENCY VALIDATION
    // ========================================================

    /**
     * Removes repeated references to the same exact dependency before the
     * immutable metadata is written. Several source files can import or use
     * the same library/component; that is one graph edge, not several.
     *
     * A single artifact cannot be pinned to two versions of the same target.
     * That case remains an explicit validation error instead of silently
     * choosing one version.
     */
    private static List<ArtifactDependency> normalizeDependencies(
            List<ArtifactDependency> dependencies
    ) {
        if (dependencies == null || dependencies.isEmpty()) {
            return List.of();
        }

        Map<String, ArtifactDependency> byIdentity = new LinkedHashMap<>();
        for (ArtifactDependency dependency : dependencies) {
            if (dependency == null || dependency.kind() == null
                    || dependency.name() == null || dependency.version() == null) {
                // Preserve invalid values so validateDependencies() can report
                // the standard validation error instead of hiding malformed input.
                String invalidKey = "__invalid__" + byIdentity.size();
                byIdentity.put(invalidKey, dependency);
                continue;
            }

            String identity = dependency.kind().id() + "|"
                    + dependency.name().toLowerCase(java.util.Locale.ROOT);
            ArtifactDependency existing = byIdentity.get(identity);
            if (existing == null) {
                byIdentity.put(identity, dependency);
                continue;
            }
            if (!existing.version().equals(dependency.version())) {
                throw new IllegalArgumentException(
                        "Conflicting versions were declared for dependency "
                                + dependency.kind().id() + "/" + dependency.name()
                                + ": " + existing.version() + " and " + dependency.version() + "."
                );
            }
            // Exact repeated dependency: intentionally ignore it.
        }

        return java.util.Collections.unmodifiableList(
                new ArrayList<>(byIdentity.values())
        );
    }


    private static void validateDependencies(
            List<ArtifactDependency> dependencies
    ) {

        Set<String> unique =
                new LinkedHashSet<>();


        for (ArtifactDependency dependency : dependencies) {

            if (dependency == null
                    || dependency.kind() == null) {

                throw new IllegalArgumentException(
                        "Invalid artifact dependency."
                );
            }


            if (dependency.name() == null
                    || !ARTIFACT_NAME_PATTERN.matcher(
                            dependency.name()
                    ).matches()) {

                throw new IllegalArgumentException(
                        "Invalid dependency artifact name."
                );
            }


            VersionIdentifier.parse(
                    dependency.version()
            );


            String key =
                    dependency.kind().id()
                    + "|"
                    + dependency.name()
                    + "|"
                    + dependency.version();


            if (!unique.add(key)) {

                throw new IllegalArgumentException(
                        "Duplicate artifact dependency."
                );
            }
        }
    }


    // ========================================================
    // PROJECT VALIDATION
    // ========================================================

    /**
     * Verifies that the requested project exists
     * and is currently active.
     */
    private ProjectInfo requireActiveProject(
            String projectCode
    ) {

        Optional<ProjectInfo> project =
                projects.getProject(projectCode);


        if (project.isEmpty()) {

            throw new ArtifactException(
                    "project_not_found",
                    "The requested project does not exist or is inactive."
            );
        }


        return project.get();
    }


    // ========================================================
    // ARTIFACT DIRECTORY RESOLUTION
    // ========================================================

    /**
     * Returns:
     *
     * projects/IFMS/stage/pages/Home/
     *
     * or the corresponding artifact directory.
     *
     * All generated paths remain within the project
     * Stage directory.
     */
    private Path resolveArtifactDirectory(
            ProjectInfo project,
            ArtifactKind kind,
            String artifactName
    ) {

        Path projectDirectory =
                projectsDirectory.resolve(
                        project.code()
                ).normalize();


        Path stageDirectory =
                projectDirectory.resolve("stage")
                        .normalize();


        Path artifactTypeDirectory =
                stageDirectory.resolve(
                        kind.directory()
                ).normalize();

        // Older Jali builds stored reusable Java packages below
        // stage/webservices/packages. Move an artifact lazily into the new
        // shared/java location when it is first opened or committed, keeping
        // every immutable version and its ACTIVE pointer intact.
        if (kind == ArtifactKind.JAVA_PACKAGE) {
            Path legacyRoot = stageDirectory.resolve("webservices/packages").normalize();
            Path legacyArtifact = legacyRoot.resolve(artifactName).normalize();
            Path sharedArtifact = artifactTypeDirectory.resolve(artifactName).normalize();
            if (!sharedArtifact.startsWith(artifactTypeDirectory)
                    || !legacyArtifact.startsWith(legacyRoot)) {
                throw new ArtifactException("invalid_artifact_path", "Invalid Java package path.");
            }
            if (!Files.exists(sharedArtifact, LinkOption.NOFOLLOW_LINKS)
                    && Files.isDirectory(legacyArtifact, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isSymbolicLink(legacyArtifact)) {
                try {
                    Files.createDirectories(artifactTypeDirectory);
                    try {
                        Files.move(legacyArtifact, sharedArtifact, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException ignored) {
                        Files.move(legacyArtifact, sharedArtifact);
                    }
                } catch (IOException migrationFailure) {
                    throw new ArtifactException(
                            "legacy_package_migration_failed",
                            "The legacy Java package could not be moved into the shared folder.",
                            migrationFailure
                    );
                }
            }
        }

        Path artifactDirectory =
                artifactTypeDirectory.resolve(
                        artifactName
                ).normalize();


        if (!projectDirectory.startsWith(projectsDirectory)
                || !stageDirectory.startsWith(projectDirectory)
                || !artifactTypeDirectory.startsWith(stageDirectory)
                || !artifactDirectory.startsWith(artifactTypeDirectory)) {

            throw new ArtifactException(
                    "invalid_artifact_path",
                    "Artifact path escapes its permitted directory."
            );
        }


        return artifactDirectory;
    }


    // ========================================================
    // SAFE DIRECTORY CREATION
    // ========================================================

    /**
     * Creates a directory after checking for symbolic links.
     */
    private static void createSafeDirectory(
            Path directory
    ) throws IOException {

        Path current =
                directory.getRoot();


        for (Path segment : directory) {

            current = current.resolve(segment);


            if (Files.exists(
                    current,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS
            )) {

                if (Files.isSymbolicLink(current)
                        || !Files.isDirectory(current)) {

                    throw new IOException(
                            "Unsafe artifact directory component: "
                            + current
                    );
                }

            } else {

                Files.createDirectory(current);
            }
        }
    }


    // ========================================================
    // SOURCE FILE WRITING
    // ========================================================

    /**
     * Writes source files into the temporary version directory.
     *
     * File names are relative paths.
     *
     * Example:
     *
     * page.html
     * page.css
     * page.js
     *
     * or:
     *
     * src/UserModule.java
     * resources/config.json
     *
     * Absolute paths and traversal are rejected.
     */
    private static void writeSourceFiles(
            Path temporaryDirectory,
            Map<String, byte[]> files
    ) throws IOException {

        long totalBytes = 0;


        Set<String> normalizedNames =
                new LinkedHashSet<>();


        for (Map.Entry<String, byte[]> entry : files.entrySet()) {

            String relativeName =
                    validateRelativeFileName(
                            entry.getKey()
                    );


            String normalizedKey =
                    relativeName.toLowerCase(java.util.Locale.ROOT);


            if (!normalizedNames.add(normalizedKey)) {

                throw new IllegalArgumentException(
                        "Duplicate source filename."
                );
            }


            byte[] content =
                    entry.getValue();


            if (content == null) {

                throw new IllegalArgumentException(
                        "Source file content cannot be null."
                );
            }


            if (content.length > MAX_FILE_SIZE) {

                throw new IllegalArgumentException(
                        "Source file exceeds the 10 MB limit."
                );
            }


            totalBytes += content.length;


            if (totalBytes > MAX_VERSION_SIZE) {

                throw new IllegalArgumentException(
                        "Artifact version exceeds the 50 MB limit."
                );
            }


            Path destination =
                    temporaryDirectory.resolve(relativeName)
                            .normalize();


            if (!destination.startsWith(temporaryDirectory)) {

                throw new IOException(
                        "Source file escapes temporary artifact directory."
                );
            }


            Path parent =
                    destination.getParent();


            if (parent != null) {

                Files.createDirectories(parent);
            }


            Files.write(
                    destination,
                    content,
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE
            );
        }
    }


    // ========================================================
    // FILE NAME VALIDATION
    // ========================================================

    /**
     * Validates a relative source filename.
     *
     * Accepted:
     *
     * page.html
     * page.css
     * page.js
     * src/UserModule.java
     * resources/config.json
     *
     * Rejected:
     *
     * /etc/passwd
     * ../../config/panel.properties
     * C:\Windows\file.txt
     * ../outside.txt
     */
    private static String validateRelativeFileName(
            String name
    ) {

        if (name == null
                || name.isBlank()
                || name.length() > 400) {

            throw new IllegalArgumentException(
                    "Invalid source filename."
            );
        }


        if (name.startsWith("/")
                || name.startsWith("\\")
                || name.contains("\\")
                || name.contains(":")
                || name.indexOf('\0') >= 0) {

            throw new IllegalArgumentException(
                    "Absolute paths and invalid filename characters are forbidden."
            );
        }


        if (name.equals(METADATA_FILE)
                || name.equals(ACTIVE_FILE)) {

            throw new IllegalArgumentException(
                    "The filename is reserved by ArtifactStore."
            );
        }


        String[] segments =
                name.split("/", -1);


        for (String segment : segments) {

            if (segment.isBlank()
                    || segment.equals(".")
                    || segment.equals("..")) {

                throw new IllegalArgumentException(
                        "Invalid source path segment."
                );
            }


            if (!segment.matches(
                    "[\\p{L}\\p{N}._ -]+"
            )) {

                throw new IllegalArgumentException(
                        "Source filenames contain unsupported characters."
                );
            }
        }


        return name;
    }


    // ========================================================
    // METADATA GENERATION
    // ========================================================

    /**
     * Creates the standard artifact metadata object.
     *
     * Every artifact version uses the same metadata structure.
     */
    private static Map<String, Object> createMetadata(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version,
            CommitRequest request,
            String parentVersion,
            Instant createdAt,
            Set<String> files
    ) {

        Map<String, Object> metadata =
                new LinkedHashMap<>();


        metadata.put(
                "project",
                projectCode
        );


        metadata.put(
                "version",
                version
        );


        metadata.put(
                "artifact",
                artifactName
        );


        metadata.put(
                "kind",
                kind.id()
        );


        metadata.put(
                "authorId",
                request.authorId()
        );


        metadata.put(
                "authorName",
                request.authorName()
        );


        metadata.put(
                "message",
                request.message().trim()
        );


        metadata.put(
                "purpose",
                request.purpose().trim()
        );


        metadata.put(
                "createdAt",
                createdAt.toString()
        );


        metadata.put(
                "parentVersion",
                parentVersion
        );


        List<Map<String, String>> dependencyEntries =
                new ArrayList<>();


        for (ArtifactDependency dependency : request.dependencies()) {

            Map<String, String> item =
                    new LinkedHashMap<>();


            item.put(
                    "kind",
                    dependency.kind().id()
            );


            item.put(
                    "name",
                    dependency.name()
            );


            item.put(
                    "version",
                    dependency.version()
            );


            dependencyEntries.add(item);
        }


        metadata.put(
                "dependencies",
                dependencyEntries
        );


        metadata.put(
                "files",
                files.stream()
                        .sorted()
                        .toList()
        );


        return metadata;
    }


    // ========================================================
    // METADATA WRITING
    // ========================================================

    /**
     * Writes meta.json into a temporary version directory.
     */
    private static void writeMetadata(
            Path destination,
            Map<String, Object> metadata
    ) throws IOException {

        byte[] content =
                JSON.writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(metadata);


        Files.write(
                destination,
                content,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
        );
    }


    // ========================================================
    // IMMUTABLE VERSION PUBLICATION
    // ========================================================

    /**
     * Publishes a completed temporary version directory.
     *
     * Atomic move is preferred when supported.
     *
     * The destination must not already exist.
     */
    private static void publishVersionDirectory(
            Path temporaryDirectory,
            Path destination
    ) throws IOException {

        if (Files.exists(destination)) {

            throw new IOException(
                    "Version destination already exists."
            );
        }


        try {

            Files.move(
                    temporaryDirectory,
                    destination,
                    StandardCopyOption.ATOMIC_MOVE
            );

        } catch (AtomicMoveNotSupportedException exception) {

            Files.move(
                    temporaryDirectory,
                    destination
            );
        }
    }


    // ========================================================
    // ACTIVE POINTER WRITING
    // ========================================================

    /**
     * Replaces the ACTIVE pointer safely.
     *
     * The pointer contains only a version identifier.
     *
     * Example:
     *
     * v.0.0.0.0.3
     *
     * This is the only file directly inside an artifact
     * directory that is intentionally mutable.
     */
    private static void writeActivePointer(
            Path artifactDirectory,
            String version
    ) throws IOException {

        VersionIdentifier.parse(version);


        Path activeFile =
                artifactDirectory.resolve(ACTIVE_FILE);


        if (Files.isSymbolicLink(activeFile)) {

            throw new IOException(
                    "ACTIVE cannot be a symbolic link."
            );
        }


        if (Files.exists(activeFile)
                && !Files.isRegularFile(activeFile)) {

            throw new IOException(
                    "ACTIVE is not a regular file."
            );
        }


        Path temporary =
                Files.createTempFile(
                        artifactDirectory,
                        ".ACTIVE-",
                        ".tmp"
                );


        try {

            Files.writeString(
                    temporary,
                    version,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING
            );


            try {

                Files.move(
                        temporary,
                        activeFile,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );

            } catch (AtomicMoveNotSupportedException exception) {

                Files.move(
                        temporary,
                        activeFile,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }


        } finally {

            Files.deleteIfExists(temporary);
        }
    }


    // ========================================================
    // ACTIVE VERSION READING
    // ========================================================

    /**
     * Reads the current ACTIVE pointer.
     *
     * Returns empty when no version has been activated.
     */
    private static Optional<String> readActiveVersionName(
            Path artifactDirectory
    ) throws IOException {

        Path activeFile =
                artifactDirectory.resolve(ACTIVE_FILE);


        if (!Files.exists(activeFile)) {

            return Optional.empty();
        }


        if (Files.isSymbolicLink(activeFile)
                || !Files.isRegularFile(activeFile)) {

            throw new IOException(
                    "Invalid ACTIVE pointer."
            );
        }


        if (Files.size(activeFile) > 100) {

            throw new IOException(
                    "ACTIVE pointer contains invalid data."
            );
        }


        String version =
                Files.readString(
                        activeFile,
                        StandardCharsets.UTF_8
                ).trim();


        VersionIdentifier.parse(version);


        return Optional.of(version);
    }


    // ========================================================
    // NEXT VERSION GENERATION
    // ========================================================

    /**
     * Calculates the next automatic version.
     *
     * All five segments are automatic.
     *
     * First version:
     *
     * v.0.0.0.0.1
     *
     * Subsequent versions increment the revision.
     *
     * When a segment reaches Long.MAX_VALUE, the following
     * segment is incremented and lower segments reset.
     *
     * Existing committed directories determine the next
     * version, not the current ACTIVE pointer.
     *
     * Therefore, reverting ACTIVE does not reuse an old
     * version number.
     */
    private static String calculateNextVersion(
            Path artifactDirectory
    ) throws IOException {

        if (!Files.isDirectory(artifactDirectory)) {

            return "v.0.0.0.0.1";
        }


        VersionIdentifier highest =
                null;


        try (
                Stream<Path> paths =
                        Files.list(artifactDirectory)
        ) {

            for (Path path : paths.toList()) {

                if (!Files.isDirectory(path)
                        || Files.isSymbolicLink(path)) {

                    continue;
                }


                String name =
                        path.getFileName().toString();


                if (!VERSION_PATTERN.matcher(name).matches()) {

                    continue;
                }


                VersionIdentifier current =
                        VersionIdentifier.parse(name);


                if (highest == null
                        || current.compareTo(highest) > 0) {

                    highest = current;
                }
            }
        }


        if (highest == null) {

            return "v.0.0.0.0.1";
        }


        return highest.next().toString();
    }


    // ========================================================
    // VERSION MODEL
    // ========================================================

    /**
     * Internal representation of the five-segment version.
     *
     * Comparison is numeric, not alphabetical.
     *
     * v.0.0.0.0.10 is newer than v.0.0.0.0.9.
     */
    private record VersionIdentifier(

            long major,

            long minor,

            long patch,

            long build,

            long revision

    ) implements Comparable<VersionIdentifier> {


        private static VersionIdentifier parse(
                String value
        ) {

            if (value == null) {

                throw new IllegalArgumentException(
                        "Version cannot be null."
                );
            }


            var matcher =
                    VERSION_PATTERN.matcher(value);


            if (!matcher.matches()) {

                throw new IllegalArgumentException(
                        "Invalid artifact version: " + value
                );
            }


            try {

                return new VersionIdentifier(
                        Long.parseLong(matcher.group(1)),
                        Long.parseLong(matcher.group(2)),
                        Long.parseLong(matcher.group(3)),
                        Long.parseLong(matcher.group(4)),
                        Long.parseLong(matcher.group(5))
                );

            } catch (NumberFormatException exception) {

                throw new IllegalArgumentException(
                        "Artifact version segment is out of range.",
                        exception
                );
            }
        }


        /**
         * Generates the next version identifier.
         */
        private VersionIdentifier next() {

            if (revision < Long.MAX_VALUE) {

                return new VersionIdentifier(
                        major,
                        minor,
                        patch,
                        build,
                        revision + 1
                );
            }


            if (build < Long.MAX_VALUE) {

                return new VersionIdentifier(
                        major,
                        minor,
                        patch,
                        build + 1,
                        1
                );
            }


            if (patch < Long.MAX_VALUE) {

                return new VersionIdentifier(
                        major,
                        minor,
                        patch + 1,
                        0,
                        1
                );
            }


            if (minor < Long.MAX_VALUE) {

                return new VersionIdentifier(
                        major,
                        minor + 1,
                        0,
                        0,
                        1
                );
            }


            if (major < Long.MAX_VALUE) {

                return new VersionIdentifier(
                        major + 1,
                        0,
                        0,
                        0,
                        1
                );
            }


            throw new IllegalStateException(
                    "The artifact version space has been exhausted."
            );
        }


        @Override
        public int compareTo(
                VersionIdentifier other
        ) {

            int result =
                    Long.compare(major, other.major);


            if (result != 0) {

                return result;
            }


            result =
                    Long.compare(minor, other.minor);


            if (result != 0) {

                return result;
            }


            result =
                    Long.compare(patch, other.patch);


            if (result != 0) {

                return result;
            }


            result =
                    Long.compare(build, other.build);


            if (result != 0) {

                return result;
            }


            return Long.compare(
                    revision,
                    other.revision
            );
        }


        @Override
        public String toString() {

            return "v."
                    + major + "."
                    + minor + "."
                    + patch + "."
                    + build + "."
                    + revision;
        }
    }


    // ========================================================
    // ACTIVATE VERSION
    // ========================================================

    /**
     * Changes an artifact's ACTIVE pointer to an existing version.
     *
     * The committed version directory remains untouched.
     *
     * This is the basis of the future JaliVC
     * Set as Active functionality.
     */
    public void activateVersion(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version
    ) {

        ensureRunning();


        validateArtifactIdentity(
                projectCode,
                kind,
                artifactName
        );


        VersionIdentifier.parse(version);


        ProjectInfo project =
                requireActiveProject(projectCode);


        String lockKey =
                project.code()
                + "|"
                + kind.id()
                + "|"
                + artifactName;


        ReentrantLock lock =
                artifactLocks.computeIfAbsent(
                        lockKey,
                        ignored -> new ReentrantLock()
                );


        lock.lock();


        try {

            Path artifactDirectory =
                    resolveArtifactDirectory(
                            project,
                            kind,
                            artifactName
                    );


            ensureExistingSafeDirectory(
                    artifactDirectory
            );


            Path versionDirectory =
                    artifactDirectory.resolve(version);


            if (!Files.isDirectory(versionDirectory)
                    || Files.isSymbolicLink(versionDirectory)) {

                throw new ArtifactException(
                        "version_not_found",
                        "The requested artifact version does not exist."
                );
            }


            // Validate that the metadata is readable
            // before activating the version.

            readMetadata(versionDirectory);


            writeActivePointer(
                    artifactDirectory,
                    version
            );


            LOGGER.info(
                    "Activated artifact version: "
                    + project.code()
                    + "/"
                    + artifactName
                    + "/"
                    + version
            );


        } catch (ArtifactException exception) {

            throw exception;

        } catch (Exception exception) {

            throw new ArtifactException(
                    "activation_failed",
                    "Unable to activate artifact version.",
                    exception
            );

        } finally {

            lock.unlock();
        }
    }


    /**
     * Removes an artifact ACTIVE pointer only when it still points at the
     * expected version. This is used for compensating a failed Stage DB DDL
     * transaction when the artifact had no previous active version.
     *
     * The immutable version directory is never deleted. The operation shares
     * the same per-artifact lock used by activateVersion so a concurrent
     * activation cannot be accidentally cleared.
     */
    public void clearActiveVersion(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String expectedVersion
    ) {
        ensureRunning();
        validateArtifactIdentity(projectCode, kind, artifactName);
        VersionIdentifier.parse(expectedVersion);

        ProjectInfo project = requireActiveProject(projectCode);
        String lockKey = project.code() + "|" + kind.id() + "|" + artifactName;
        ReentrantLock lock = artifactLocks.computeIfAbsent(
                lockKey,
                ignored -> new ReentrantLock()
        );

        lock.lock();
        try {
            Path artifactDirectory = resolveArtifactDirectory(project, kind, artifactName);
            ensureExistingSafeDirectory(artifactDirectory);
            Path activeFile = artifactDirectory.resolve(ACTIVE_FILE);
            if (Files.isSymbolicLink(activeFile)) {
                throw new IOException("ACTIVE cannot be a symbolic link.");
            }
            Optional<String> current = readActiveVersionName(artifactDirectory);
            if (current.isEmpty()) {
                return;
            }
            if (!current.get().equals(expectedVersion)) {
                throw new ArtifactException(
                        "active_version_changed",
                        "The artifact ACTIVE pointer changed; refusing to clear a different version."
                );
            }
            Files.deleteIfExists(activeFile);
            LOGGER.info("Cleared artifact ACTIVE pointer after compensation: "
                    + project.code() + "/" + artifactName + "/" + expectedVersion);
        } catch (ArtifactException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ArtifactException(
                    "active_pointer_clear_failed",
                    "Unable to clear the expected artifact ACTIVE pointer.",
                    exception
            );
        } finally {
            lock.unlock();
        }
    }


    // ========================================================
    // ACTIVE VERSION RETRIEVAL
    // ========================================================

    /**
     * Returns the active version identifier.
     *
     * Returns Optional.empty() when the artifact has
     * never been committed.
     */
    public Optional<String> getActiveVersion(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        ensureRunning();


        validateArtifactIdentity(
                projectCode,
                kind,
                artifactName
        );


        ProjectInfo project =
                requireActiveProject(projectCode);


        Path artifactDirectory =
                resolveArtifactDirectory(
                        project,
                        kind,
                        artifactName
                );


        try {

            // A newly-created database object has no artifact directory yet.
            // Treat that state as "never versioned" instead of converting the
            // normal first-create path into active_version_read_failed.
            if (!Files.exists(artifactDirectory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                Path safeAncestor = artifactDirectory.getParent();
                while (safeAncestor != null
                        && !Files.exists(safeAncestor, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    safeAncestor = safeAncestor.getParent();
                }
                if (safeAncestor == null) {
                    throw new IOException("Artifact parent directory does not exist.");
                }
                ensureExistingSafeDirectory(safeAncestor);
                return Optional.empty();
            }

            ensureExistingSafeDirectory(artifactDirectory);


            Optional<String> active =
                    readActiveVersionName(
                            artifactDirectory
                    );


            if (active.isEmpty()) {

                return Optional.empty();
            }


            Path versionDirectory =
                    artifactDirectory.resolve(
                            active.get()
                    );


            if (!Files.isDirectory(versionDirectory)
                    || Files.isSymbolicLink(versionDirectory)) {

                throw new ArtifactException(
                        "active_version_missing",
                        "ACTIVE references a missing artifact version."
                );
            }


            readMetadata(versionDirectory);


            return active;


        } catch (ArtifactException exception) {

            throw exception;

        } catch (IOException exception) {

            throw new ArtifactException(
                    "active_version_read_failed",
                    "Unable to read active artifact version.",
                    exception
            );
        }
    }


    /**
     * Returns complete metadata for the active version.
     */
    public Optional<ArtifactVersion> getActiveArtifact(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        Optional<String> active =
                getActiveVersion(
                        projectCode,
                        kind,
                        artifactName
                );


        if (active.isEmpty()) {

            return Optional.empty();
        }


        return getVersion(
                projectCode,
                kind,
                artifactName,
                active.get()
        );
    }


    // ========================================================
    // VERSION RETRIEVAL
    // ========================================================

    /**
     * Reads metadata for a specific artifact version.
     */
    public Optional<ArtifactVersion> getVersion(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version
    ) {

        ensureRunning();


        validateArtifactIdentity(
                projectCode,
                kind,
                artifactName
        );


        VersionIdentifier.parse(version);


        ProjectInfo project =
                requireActiveProject(projectCode);


        Path artifactDirectory =
                resolveArtifactDirectory(
                        project,
                        kind,
                        artifactName
                );


        Path versionDirectory =
                artifactDirectory.resolve(version);


        if (!Files.isDirectory(versionDirectory)
                || Files.isSymbolicLink(versionDirectory)) {

            return Optional.empty();
        }


        try {

            Map<String, Object> metadata =
                    readMetadata(versionDirectory);


            validateMetadataIdentity(
                    metadata,
                    project.code(),
                    kind,
                    artifactName,
                    version
            );


            String active =
                    readActiveVersionName(
                            artifactDirectory
                    ).orElse(null);


            return Optional.of(
                    toArtifactVersion(
                            project.code(),
                            kind,
                            metadata,
                            versionDirectory,
                            version.equals(active)
                    )
            );


        } catch (Exception exception) {

            throw new ArtifactException(
                    "version_read_failed",
                    "Unable to read artifact version metadata.",
                    exception
            );
        }
    }


    // ========================================================
    // VERSION LISTING
    // ========================================================

    /**
     * Lists all committed versions of an artifact.
     *
     * Results are ordered newest first.
     */
    public List<ArtifactVersion> listVersions(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        ensureRunning();


        validateArtifactIdentity(
                projectCode,
                kind,
                artifactName
        );


        ProjectInfo project =
                requireActiveProject(projectCode);


        Path artifactDirectory =
                resolveArtifactDirectory(
                        project,
                        kind,
                        artifactName
                );


        if (!Files.isDirectory(artifactDirectory)) {

            return List.of();
        }


        try {

            ensureExistingSafeDirectory(
                    artifactDirectory
            );


            String active =
                    readActiveVersionName(
                            artifactDirectory
                    ).orElse(null);


            List<Path> versionDirectories =
                    new ArrayList<>();


            try (
                    Stream<Path> paths =
                            Files.list(artifactDirectory)
            ) {

                for (Path path : paths.toList()) {

                    if (!Files.isDirectory(path)
                            || Files.isSymbolicLink(path)) {

                        continue;
                    }


                    String name =
                            path.getFileName().toString();


                    if (VERSION_PATTERN.matcher(name).matches()) {

                        versionDirectories.add(path);
                    }
                }
            }


            versionDirectories.sort(
                    (first, second) -> {

                        VersionIdentifier a =
                                VersionIdentifier.parse(
                                        first.getFileName().toString()
                                );


                        VersionIdentifier b =
                                VersionIdentifier.parse(
                                        second.getFileName().toString()
                                );


                        return b.compareTo(a);
                    }
            );


            List<ArtifactVersion> result =
                    new ArrayList<>();


            for (Path directory : versionDirectories) {

                String version =
                        directory.getFileName().toString();


                Map<String, Object> metadata =
                        readMetadata(directory);


                validateMetadataIdentity(
                        metadata,
                        project.code(),
                        kind,
                        artifactName,
                        version
                );


                result.add(
                        toArtifactVersion(
                                project.code(),
                                kind,
                                metadata,
                                directory,
                                version.equals(active)
                        )
                );
            }


            return Collections.unmodifiableList(result);


        } catch (Exception exception) {

            throw new ArtifactException(
                    "version_listing_failed",
                    "Unable to list artifact versions.",
                    exception
            );
        }
    }


    // ========================================================
    // ARTIFACT LISTING
    // ========================================================

    /**
     * Lists artifact names of a particular type.
     *
     * Example:
     *
     * listArtifacts("IFMS", ArtifactKind.PAGE)
     *
     * Result:
     *
     * Home
     * Dashboard
     * Login
     */
    public List<String> listArtifacts(
            String projectCode,
            ArtifactKind kind
    ) {

        ensureRunning();


        if (kind == null) {

            throw new IllegalArgumentException(
                    "Artifact kind is required."
            );
        }


        ProjectInfo project =
                requireActiveProject(projectCode);


        Path stageDirectory = projectsDirectory.resolve(project.code())
                .resolve("stage").normalize();
        Path kindDirectory = stageDirectory.resolve(kind.directory()).normalize();
        List<Path> listingDirectories = new ArrayList<>();
        if (kind == ArtifactKind.JAVA_PACKAGE) {
            listingDirectories.add(kindDirectory);
            listingDirectories.add(stageDirectory.resolve("webservices/packages").normalize());
        } else {
            listingDirectories.add(kindDirectory);
        }

        if (!kindDirectory.startsWith(projectsDirectory)
                || listingDirectories.stream().anyMatch(path -> !path.startsWith(stageDirectory))) {

            throw new ArtifactException(
                    "invalid_artifact_directory",
                    "Invalid artifact directory."
            );
        }


        if (listingDirectories.stream().noneMatch(path -> Files.isDirectory(path))) {
            return List.of();
        }

        try {
            List<String> names = new ArrayList<>();
            for (Path listingDirectory : listingDirectories) {
                if (!Files.isDirectory(listingDirectory, LinkOption.NOFOLLOW_LINKS)) continue;
                ensureExistingSafeDirectory(listingDirectory);
                try (Stream<Path> paths = Files.list(listingDirectory)) {
                    for (Path path : paths.toList()) {
                        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                                || Files.isSymbolicLink(path)) continue;
                        String name = path.getFileName().toString();
                        if (ARTIFACT_NAME_PATTERN.matcher(name).matches() && !names.contains(name)) {
                            names.add(name);
                        }
                    }
                }
            }


            names.sort(String.CASE_INSENSITIVE_ORDER);


            return Collections.unmodifiableList(names);


        } catch (IOException exception) {

            throw new ArtifactException(
                    "artifact_listing_failed",
                    "Unable to list artifacts.",
                    exception
            );
        }
    }


    // ========================================================
    // SOURCE FILE RETRIEVAL
    // ========================================================

    /**
     * Retrieves all source files from a committed version.
     *
     * Returned keys are relative paths.
     *
     * Example:
     *
     * {
     *     "page.html": byte[],
     *     "page.css": byte[],
     *     "page.js": byte[]
     * }
     *
     * Metadata files are intentionally excluded.
     */
    public Map<String, byte[]> readFiles(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version
    ) {

        ensureRunning();


        Optional<ArtifactVersion> artifact =
                getVersion(
                        projectCode,
                        kind,
                        artifactName,
                        version
                );


        if (artifact.isEmpty()) {

            throw new ArtifactException(
                    "version_not_found",
                    "The requested artifact version does not exist."
            );
        }


        ProjectInfo project =
                requireActiveProject(projectCode);


        Path directory =
                resolveArtifactDirectory(
                        project,
                        kind,
                        artifactName
                ).resolve(version);


        try {

            Map<String, byte[]> files =
                    new LinkedHashMap<>();


            long totalBytes = 0;


            try (
                    Stream<Path> paths =
                            Files.walk(directory)
            ) {

                for (Path path : paths.toList()) {

                    if (path.equals(directory)) {

                        continue;
                    }


                    if (Files.isSymbolicLink(path)) {

                        throw new IOException(
                                "Symbolic links are not allowed in artifact versions."
                        );
                    }


                    if (!Files.isRegularFile(path)) {

                        continue;
                    }


                    String relative =
                            directory.relativize(path)
                                    .toString()
                                    .replace(
                                            path.getFileSystem()
                                                    .getSeparator(),
                                            "/"
                                    );


                    if (relative.equals(METADATA_FILE)) {

                        continue;
                    }


                    validateRelativeFileName(relative);


                    long size =
                            Files.size(path);


                    if (size > MAX_FILE_SIZE) {

                        throw new IOException(
                                "Artifact file exceeds the maximum size."
                        );
                    }


                    totalBytes += size;


                    if (totalBytes > MAX_VERSION_SIZE) {

                        throw new IOException(
                                "Artifact version exceeds the maximum size."
                        );
                    }


                    files.put(
                            relative,
                            Files.readAllBytes(path)
                    );
                }
            }


            return Collections.unmodifiableMap(files);


        } catch (Exception exception) {

            throw new ArtifactException(
                    "artifact_files_read_failed",
                    "Unable to read artifact files.",
                    exception
            );
        }
    }


    // ========================================================
    // ACTIVE SOURCE RETRIEVAL
    // ========================================================

    /**
     * Retrieves files belonging to the current ACTIVE version.
     */
    public Map<String, byte[]> readActiveFiles(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        Optional<String> version =
                getActiveVersion(
                        projectCode,
                        kind,
                        artifactName
                );


        if (version.isEmpty()) {

            throw new ArtifactException(
                    "active_version_not_found",
                    "Artifact has no active version."
            );
        }


        return readFiles(
                projectCode,
                kind,
                artifactName,
                version.get()
        );
    }


    // ========================================================
    // METADATA READING
    // ========================================================

    /**
     * Reads meta.json.
     *
     * Rejects symbolic links and malformed metadata.
     */
    private static Map<String, Object> readMetadata(
            Path versionDirectory
    ) throws IOException {

        if (Files.isSymbolicLink(versionDirectory)
                || !Files.isDirectory(versionDirectory)) {

            throw new IOException(
                    "Invalid artifact version directory."
            );
        }


        Path metadataFile =
                versionDirectory.resolve(METADATA_FILE);


        if (Files.isSymbolicLink(metadataFile)
                || !Files.isRegularFile(metadataFile)) {

            throw new IOException(
                    "Artifact metadata is missing."
            );
        }


        if (Files.size(metadataFile) > 1024 * 1024) {

            throw new IOException(
                    "Artifact metadata exceeds the maximum size."
            );
        }


        return JSON.readValue(
                metadataFile.toFile(),
                new TypeReference<Map<String, Object>>() {}
        );
    }


    // ========================================================
    // METADATA IDENTITY VALIDATION
    // ========================================================

    /**
     * Ensures metadata belongs to the expected artifact.
     *
     * This prevents a different artifact's metadata from
     * being accidentally accepted from the filesystem.
     */
    private static void validateMetadataIdentity(
            Map<String, Object> metadata,
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version
    ) {

        if (!projectCode.equals(
                String.valueOf(metadata.get("project"))
        )) {

            throw new ArtifactException(
                    "metadata_project_mismatch",
                    "Artifact project metadata does not match."
            );
        }


        if (!artifactName.equals(
                String.valueOf(metadata.get("artifact"))
        )) {

            throw new ArtifactException(
                    "metadata_artifact_mismatch",
                    "Artifact metadata does not match."
            );
        }


        if (!kind.id().equals(
                String.valueOf(metadata.get("kind"))
        )) {

            throw new ArtifactException(
                    "metadata_kind_mismatch",
                    "Artifact type metadata does not match."
            );
        }


        if (!version.equals(
                String.valueOf(metadata.get("version"))
        )) {

            throw new ArtifactException(
                    "metadata_version_mismatch",
                    "Artifact version metadata does not match."
            );
        }
    }


    // ========================================================
    // METADATA CONVERSION
    // ========================================================

    /**
     * Converts metadata into the public ArtifactVersion model.
     */
    private static ArtifactVersion toArtifactVersion(
            String projectCode,
            ArtifactKind kind,
            Map<String, Object> metadata,
            Path versionDirectory,
            boolean active
    ) throws IOException {

        Integer authorId = null;


        Object authorIdValue =
                metadata.get("authorId");


        if (authorIdValue instanceof Number number) {

            authorId = number.intValue();
        }


        String parentVersion =
                metadata.get("parentVersion") == null

                        ? null

                        : String.valueOf(
                                metadata.get("parentVersion")
                        );


        List<ArtifactDependency> dependencies =
                readDependencies(
                        metadata.get("dependencies")
                );


        List<String> files =
                listVersionFiles(versionDirectory);


        return new ArtifactVersion(
                projectCode,
                String.valueOf(metadata.get("artifact")),
                kind.id(),
                String.valueOf(metadata.get("version")),
                authorId,
                String.valueOf(metadata.get("authorName")),
                String.valueOf(metadata.get("message")),
                String.valueOf(metadata.get("purpose")),
                String.valueOf(metadata.get("createdAt")),
                parentVersion,
                dependencies,
                files,
                active
        );
    }


    // ========================================================
    // METADATA DEPENDENCIES
    // ========================================================

    /**
     * Reads dependency declarations from metadata.
     */
    private static List<ArtifactDependency> readDependencies(
            Object value
    ) {

        if (!(value instanceof List<?> entries)) {

            return List.of();
        }


        List<ArtifactDependency> result =
                new ArrayList<>();


        for (Object entry : entries) {

            if (!(entry instanceof Map<?, ?> map)) {

                continue;
            }


            Object kind =
                    map.get("kind");


            Object name =
                    map.get("name");


            Object version =
                    map.get("version");


            if (kind == null
                    || name == null
                    || version == null) {

                continue;
            }


            ArtifactKind artifactKind =
                    ArtifactKind.fromId(
                            String.valueOf(kind)
                    );


            result.add(
                    new ArtifactDependency(
                            artifactKind,
                            String.valueOf(name),
                            String.valueOf(version)
                    )
            );
        }


        return Collections.unmodifiableList(result);
    }


    // ========================================================
    // VERSION FILE LISTING
    // ========================================================

    /**
     * Returns all relative source filenames in a version.
     */
    private static List<String> listVersionFiles(
            Path versionDirectory
    ) throws IOException {

        List<String> result =
                new ArrayList<>();


        try (
                Stream<Path> paths =
                        Files.walk(versionDirectory)
        ) {

            for (Path path : paths.toList()) {

                if (path.equals(versionDirectory)) {

                    continue;
                }


                if (Files.isSymbolicLink(path)) {

                    throw new IOException(
                            "Symbolic link found in artifact version."
                    );
                }


                if (!Files.isRegularFile(path)) {

                    continue;
                }


                String relative =
                        versionDirectory.relativize(path)
                                .toString()
                                .replace(
                                        path.getFileSystem()
                                                .getSeparator(),
                                        "/"
                                );


                if (!relative.equals(METADATA_FILE)) {

                    result.add(relative);
                }
            }
        }


        result.sort(String.CASE_INSENSITIVE_ORDER);


        return Collections.unmodifiableList(result);
    }


    // ========================================================
    // EXISTING DIRECTORY VALIDATION
    // ========================================================

    /**
     * Validates an existing directory and its ancestors.
     *
     * Symbolic links are rejected.
     */
    private static void ensureExistingSafeDirectory(
            Path directory
    ) throws IOException {

        if (!Files.isDirectory(directory)
                || Files.isSymbolicLink(directory)) {

            throw new IOException(
                    "Artifact directory does not exist or is unsafe."
            );
        }


        Path current =
                directory;


        while (current != null) {

            if (Files.exists(
                    current,
                    java.nio.file.LinkOption.NOFOLLOW_LINKS
            )) {

                if (Files.isSymbolicLink(current)) {

                    throw new IOException(
                            "Symbolic links are not permitted in artifact paths."
                    );
                }
            }


            current = current.getParent();
        }
    }


    // ========================================================
    // TEMPORARY TREE DELETION
    // ========================================================

    /**
     * Deletes temporary directories.
     *
     * Does not follow symbolic links.
     *
     * Used only for incomplete version publication.
     */
    private static void deleteTree(
            Path root
    ) throws IOException {

        if (root == null || !Files.exists(
                root,
                java.nio.file.LinkOption.NOFOLLOW_LINKS
        )) {

            return;
        }


        if (Files.isSymbolicLink(root)) {

            Files.deleteIfExists(root);

            return;
        }


        try (
                Stream<Path> paths =
                        Files.walk(root)
        ) {

            for (Path path : paths.sorted(
                    Comparator.reverseOrder()
            ).toList()) {

                Files.deleteIfExists(path);
            }
        }
    }


    // ========================================================
    // VERSION EXISTENCE
    // ========================================================

    /**
     * Checks whether a committed artifact version exists.
     */
    public boolean versionExists(
            String projectCode,
            ArtifactKind kind,
            String artifactName,
            String version
    ) {

        ensureRunning();


        VersionIdentifier.parse(version);


        return getVersion(
                projectCode,
                kind,
                artifactName,
                version
        ).isPresent();
    }


    // ========================================================
    // COMMIT HISTORY INFORMATION
    // ========================================================

    /**
     * Returns the number of committed versions belonging
     * to one artifact.
     */
    public int getVersionCount(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        return listVersions(
                projectCode,
                kind,
                artifactName
        ).size();
    }


    /**
     * Returns the currently active version's metadata.
     */
    public Optional<ArtifactVersion> getCurrentVersion(
            String projectCode,
            ArtifactKind kind,
            String artifactName
    ) {

        return getActiveArtifact(
                projectCode,
                kind,
                artifactName
        );
    }


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    /**
     * Returns whether ArtifactStore is running.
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


    private void ensureRunning() {

        if (!running) {

            throw new IllegalStateException(
                    "ArtifactStore is not running."
            );
        }
    }


    // ========================================================
    // SUBSYSTEM SHUTDOWN
    // ========================================================

    /**
     * Stops ArtifactStore.
     *
     * Committed artifact files are never deleted.
     *
     * Only in-memory coordination resources are released.
     */
    @Override
    public synchronized void stop() {

        if (!running) {

            return;
        }


        LOGGER.info(
                "Stopping Jali ArtifactStore."
        );


        running = false;


        artifactLocks.clear();


        core = null;


        LOGGER.info(
                "Jali ArtifactStore stopped."
        );
    }


    @Override
    public void close() {

        stop();
    }


    // ========================================================
    // ARTIFACT EXCEPTION
    // ========================================================

    /**
     * Represents an artifact storage failure.
     *
     * code:
     *
     * Machine-readable error identifier.
     *
     * message:
     *
     * Human-readable description.
     */
    public static final class ArtifactException
            extends RuntimeException {


        private final String code;


        public ArtifactException(
                String code,
                String message
        ) {

            super(message);

            this.code = code;
        }


        public ArtifactException(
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

}
