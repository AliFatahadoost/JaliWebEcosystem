package io.jali.artifacts;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;

import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardOpenOption;

import java.time.Instant;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import java.util.logging.Level;
import java.util.logging.Logger;


/**
 * ============================================================
 * JALI DEPENDENCY GRAPH
 * ============================================================
 *
 * Central artifact dependency and conflict detection engine.
 *
 * RESPONSIBILITIES:
 *
 * 1. Scan project artifacts.
 * 2. Build an artifact dependency graph.
 * 3. Track exact dependency version references.
 * 4. Detect outdated dependencies.
 * 5. Detect missing artifacts.
 * 6. Detect missing dependency versions.
 * 7. Mark affected artifacts as DIRTY.
 * 8. Mark missing dependencies as BLOCKED.
 * 9. Support developer conflict acknowledgements.
 * 10. Record acknowledgement justifications.
 * 11. Identify affected dependent artifacts.
 * 12. Traverse dependency relationships.
 * 13. Determine promotion readiness.
 * 14. Provide dependency information to JaliVC.
 *
 *
 * GRAPH STRUCTURE:
 *
 * An edge represents a dependency from one artifact version
 * to another artifact version.
 *
 * Example:
 *
 * Home v.0.0.0.0.3
 *       |
 *       +---- card v.0.0.0.0.2
 *
 * getUsers v.0.0.0.0.1
 *       |
 *       +---- sp_GetUsers v.0.0.0.0.4
 *
 *
 * DEPENDENCY VERSIONING:
 *
 * Dependencies are pinned to exact artifact versions.
 *
 * A dependency does not automatically change when its
 * target artifact receives a new version.
 *
 *
 * STATUSES:
 *
 * CLEAN:
 * The dependency references the currently active version.
 *
 * DIRTY:
 * The dependency references an older existing version.
 *
 * BLOCKED:
 * The referenced artifact or required version is missing.
 *
 * ACKNOWLEDGED:
 * A developer reviewed and explicitly accepted the
 * dependency version mismatch.
 *
 *
 * ACKNOWLEDGEMENTS:
 *
 * Stored independently from immutable artifact versions.
 *
 * Location:
 *
 * projects/<project>/config/
 *     dependency-acknowledgements.json
 *
 * An acknowledgement applies only to the exact dependency
 * state that was reviewed.
 *
 * If the target's active version changes again, the
 * acknowledgement no longer resolves the new conflict.
 *
 *
 * SOURCE OF TRUTH:
 *
 * Artifact metadata on the filesystem is authoritative.
 *
 * DependencyGraph reconstructs its graph from ArtifactStore.
 *
 * It does not modify artifact source files or meta.json.
 *
 *
 * IMPORTANT:
 *
 * This subsystem never executes procedures, tests Java
 * modules, evaluates SQL compatibility or attempts to
 * determine whether a change is behaviorally compatible.
 *
 * It only detects declared dependency changes.
 *
 * ============================================================
 */
public final class DependencyGraph
        implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(DependencyGraph.class.getName());


    private static final ObjectMapper JSON =
            new ObjectMapper();


    private static final String ACKNOWLEDGEMENTS_FILE =
            "dependency-acknowledgements.json";


    private static final int MAX_ACKNOWLEDGEMENT_FILE_SIZE =
            5 * 1024 * 1024;


    private static final String GRAPH_ROUTE =
            "/api/projects/{projectCode}/dependencies";


    private static final String ACKNOWLEDGE_ROUTE =
            "/api/projects/{projectCode}/dependencies/acknowledge";


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile boolean running = false;


    // ========================================================
    // SHARED INFRASTRUCTURE
    // ========================================================

    private final ArtifactStore artifactStore;

    private final Projects projects;

    private final Authentication authentication;

    private final Authorization authorization;


    private Core core;

    private HTTP http;


    // ========================================================
    // PROJECT ACKNOWLEDGEMENT LOCKS
    // ========================================================

    /**
     * Serializes acknowledgement file modifications.
     *
     * Different projects can acknowledge conflicts
     * independently.
     */
    private final Map<String, ReentrantLock> projectLocks =
            new ConcurrentHashMap<>();


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates DependencyGraph.
     *
     * Required dependencies:
     *
     * Projects
     * ArtifactStore
     * Authentication
     * Authorization
     *
     * Initialization order:
     *
     * Database
     * Authentication
     * Authorization
     * Projects
     * ArtifactStore
     * DependencyGraph
     */
    public DependencyGraph(
            ArtifactStore artifactStore,
            Projects projects,
            Authentication authentication,
            Authorization authorization
    ) {

        if (artifactStore == null
                || projects == null
                || authentication == null
                || authorization == null) {

            throw new IllegalArgumentException(
                    "DependencyGraph requires ArtifactStore, Projects, "
                    + "Authentication and Authorization."
            );
        }


        this.artifactStore = artifactStore;

        this.projects = projects;

        this.authentication = authentication;

        this.authorization = authorization;
    }


    // ========================================================
    // SUBSYSTEM STARTUP
    // ========================================================

    /**
     * Initializes the dependency graph subsystem.
     *
     * Registers:
     *
     * GET /api/projects/{projectCode}/dependencies
     *
     * POST /api/projects/{projectCode}/dependencies/acknowledge
     *
     * Graphs are generated when requested instead of
     * maintaining an independently editable database index.
     */
    @Override
    public synchronized void start(
            Core core
    ) {

        if (running) {

            throw new IllegalStateException(
                    "DependencyGraph is already running."
            );
        }


        if (core == null) {

            throw new IllegalArgumentException(
                    "Core cannot be null."
            );
        }


        if (!projects.isRunning()
                || !artifactStore.isRunning()
                || !authentication.isRunning()
                || !authorization.isRunning()) {

            throw new IllegalStateException(
                    "Projects, ArtifactStore, Authentication and "
                    + "Authorization must be running first."
            );
        }


        this.core = core;

        this.http = core.http();


        try {

            http.get(
                    GRAPH_ROUTE,
                    this::handleGraphRequest
            );


            http.post(
                    ACKNOWLEDGE_ROUTE,
                    this::handleAcknowledgeRequest
            );


            running = true;


            LOGGER.info(
                    "DependencyGraph initialized."
            );


        } catch (RuntimeException exception) {

            http.removeRoute(
                    "GET",
                    GRAPH_ROUTE
            );

            http.removeRoute(
                    "POST",
                    ACKNOWLEDGE_ROUTE
            );


            this.http = null;

            this.core = null;


            throw exception;
        }
    }


    // ========================================================
    // DEPENDENCY STATUS
    // ========================================================

    /**
     * Represents the current dependency state.
     */
    public enum Status {


        /**
         * All required dependencies match their expected
         * active versions.
         */
        CLEAN,


        /**
         * A dependency still exists, but its active version
         * is different from the version referenced by the
         * dependent artifact.
         */
        DIRTY,


        /**
         * A referenced artifact or required version
         * is missing.
         *
         * The dependent artifact cannot be safely promoted.
         */
        BLOCKED,


        /**
         * A developer explicitly reviewed and acknowledged
         * the exact version mismatch.
         */
        ACKNOWLEDGED

    }


    // ========================================================
    // ARTIFACT IDENTITY
    // ========================================================

    /**
     * Identifies an artifact independently of its version.
     */
    public record ArtifactIdentity(

            ArtifactStore.ArtifactKind kind,

            String name

    ) {}


    // ========================================================
    // GRAPH NODE
    // ========================================================

    /**
     * Represents an artifact currently known to the
     * dependency graph.
     *
     * activeVersion:
     * Current ACTIVE version, or null if no active version
     * exists.
     *
     * status:
     * Aggregated status of the artifact's outgoing dependencies.
     */
    public record ArtifactNode(

            ArtifactStore.ArtifactKind kind,

            String name,

            String activeVersion,

            Status status

    ) {}


    // ========================================================
    // DEPENDENCY EDGE
    // ========================================================

    /**
     * Represents a dependency between two artifact versions.
     *
     * source:
     * Artifact containing the dependency declaration.
     *
     * target:
     * Artifact referenced by that declaration.
     *
     * pinnedVersion:
     * Dependency version recorded in source metadata.
     *
     * observedActiveVersion:
     * Target's currently active version.
     *
     * status:
     * Current dependency state.
     *
     * reason:
     * Machine-readable explanation of a conflict.
     */
    public record DependencyEdge(

            ArtifactStore.ArtifactKind sourceKind,

            String sourceName,

            String sourceVersion,

            ArtifactStore.ArtifactKind targetKind,

            String targetName,

            String pinnedVersion,

            String observedActiveVersion,

            Status status,

            String reason,

            Acknowledgement acknowledgement

    ) {}


    // ========================================================
    // ACKNOWLEDGEMENT MODEL
    // ========================================================

    /**
     * Records an explicit developer acknowledgement.
     *
     * The acknowledgement does not change the original
     * artifact dependency.
     *
     * It records that a developer reviewed the mismatch
     * between a pinned version and an observed active version.
     *
     * acknowledgedByUserId:
     * Developer ID, or null for the main administrator.
     */
    public record Acknowledgement(

            String sourceKind,

            String sourceName,

            String sourceVersion,

            String targetKind,

            String targetName,

            String pinnedVersion,

            String observedActiveVersion,

            String justification,

            Integer acknowledgedByUserId,

            String acknowledgedByName,

            String acknowledgedAt

    ) {}


    // ========================================================
    // GRAPH SNAPSHOT
    // ========================================================

    /**
     * Complete dependency graph snapshot for one project.
     *
     * nodes:
     * Known project artifacts.
     *
     * edges:
     * Declared dependency relationships.
     *
     * conflicts:
     * DIRTY or BLOCKED relationships.
     *
     * ACKNOWLEDGED edges are not considered unresolved
     * conflicts.
     */
    public record GraphSnapshot(

            String projectCode,

            String generatedAt,

            int artifactCount,

            int dependencyCount,

            int dirtyCount,

            int blockedCount,

            int acknowledgedCount,

            List<ArtifactNode> nodes,

            List<DependencyEdge> edges,

            List<DependencyEdge> conflicts

    ) {

        public GraphSnapshot {

            nodes = List.copyOf(nodes);

            edges = List.copyOf(edges);

            conflicts = List.copyOf(conflicts);
        }
    }


    // ========================================================
    // ACKNOWLEDGEMENT REQUEST
    // ========================================================

    /**
     * HTTP representation of a conflict acknowledgement.
     *
     * The user identifies the exact dependent artifact,
     * dependency target and justification.
     */
    public record AcknowledgeRequest(

            String sourceKind,

            String sourceName,

            String sourceVersion,

            String targetKind,

            String targetName,

            String pinnedVersion,

            String justification

    ) {}


    // ========================================================
    // ANALYZE PROJECT
    // ========================================================

    /**
     * Reconstructs a project's dependency graph.
     *
     * The filesystem is scanned through ArtifactStore.
     *
     * Every artifact type is inspected.
     *
     * Only the currently active version of each artifact
     * contributes dependency declarations to the live graph.
     *
     * Previous versions remain available in ArtifactStore
     * for history and comparison.
     */
    public GraphSnapshot analyzeProject(
            String projectCode
    ) {

        ensureRunning();


        ProjectInfo project =
                requireActiveProject(projectCode);


        try {

            return buildGraph(project);

        } catch (IOException exception) {

            throw new DependencyGraphException(
                    "graph_read_failed",
                    "Unable to reconstruct the project dependency graph.",
                    exception
            );
        }
    }


    // ========================================================
    // GRAPH CONSTRUCTION
    // ========================================================

    /**
     * Builds the complete graph from committed artifact metadata.
     */
    private GraphSnapshot buildGraph(
            ProjectInfo project
    ) throws IOException {


        // --------------------------------------------
        // LOAD ACKNOWLEDGEMENTS
        // --------------------------------------------

        Map<String, Acknowledgement> acknowledgements =
                loadAcknowledgements(project);


        // --------------------------------------------
        // DISCOVER ARTIFACTS
        // --------------------------------------------

        Map<ArtifactIdentity, NodeBuilder> discovered =
                new LinkedHashMap<>();


        for (ArtifactStore.ArtifactKind kind :
                ArtifactStore.ArtifactKind.values()) {


            List<String> names =
                    artifactStore.listArtifacts(
                            project.code(),
                            kind
                    );


            for (String name : names) {

                ArtifactIdentity identity =
                        new ArtifactIdentity(
                                kind,
                                name
                        );


                NodeBuilder node =
                        new NodeBuilder(
                                kind,
                                name
                        );


                // ------------------------------------
                // ACTIVE VERSION
                // ------------------------------------

                Optional<ArtifactStore.ArtifactVersion> active =
                        artifactStore.getActiveArtifact(
                                project.code(),
                                kind,
                                name
                        );


                if (active.isPresent()) {

                    ArtifactStore.ArtifactVersion version =
                            active.get();


                    node.activeVersion =
                            version.version();


                    node.dependencies =
                            version.dependencies();


                    node.status = Status.CLEAN;

                } else {

                    node.activeVersion = null;

                    node.dependencies = List.of();

                    node.status = Status.BLOCKED;
                }


                discovered.put(
                        identity,
                        node
                );
            }
        }


        // --------------------------------------------
        // BUILD DEPENDENCY EDGES
        // --------------------------------------------

        List<DependencyEdge> edges =
                new ArrayList<>();


        for (NodeBuilder source : discovered.values()) {

            if (source.activeVersion == null) {

                continue;
            }


            Set<String> seenDependencyEdges = new HashSet<>();
            for (ArtifactStore.ArtifactDependency dependency :
                    source.dependencies) {

                // Older project versions may contain the same edge more than
                // once (for example, repeated imports from multiple source
                // files). The graph represents relationships, so count one
                // exact kind/name/version edge only once.
                if (dependency == null || dependency.kind() == null
                        || dependency.name() == null || dependency.version() == null) {
                    continue;
                }
                String dependencyKey = dependency.kind().id() + "|"
                        + dependency.name().toLowerCase(java.util.Locale.ROOT)
                        + "|" + dependency.version();
                if (!seenDependencyEdges.add(dependencyKey)) {
                    continue;
                }

                ArtifactIdentity targetIdentity =
                        new ArtifactIdentity(
                                dependency.kind(),
                                dependency.name()
                        );


                NodeBuilder target =
                        discovered.get(targetIdentity);


                String observedVersion =
                        target == null

                                ? null

                                : target.activeVersion;


                Status edgeStatus;

                String reason = null;

                Acknowledgement acknowledgement = null;


                // ------------------------------------
                // TARGET DOES NOT EXIST
                // ------------------------------------

                if (target == null) {

                    edgeStatus = Status.BLOCKED;

                    reason = "target_artifact_missing";
                }


                // ------------------------------------
                // TARGET EXISTS BUT HAS NO ACTIVE VERSION
                // ------------------------------------

                else if (target.activeVersion == null) {

                    edgeStatus = Status.BLOCKED;

                    reason = "target_has_no_active_version";
                }


                // ------------------------------------
                // EXPECTED VERSION EXISTS
                // ------------------------------------

                else if (dependency.version().equals(
                        target.activeVersion
                )) {

                    edgeStatus = Status.CLEAN;
                }


                // ------------------------------------
                // VERSION MISMATCH
                // ------------------------------------

                else {

                    boolean pinnedVersionExists =
                            artifactStore.versionExists(
                                    project.code(),
                                    dependency.kind(),
                                    dependency.name(),
                                    dependency.version()
                            );


                    if (!pinnedVersionExists) {

                        edgeStatus = Status.BLOCKED;

                        reason = "pinned_version_missing";

                    } else {

                        String acknowledgementKey =
                                acknowledgementKey(
                                        source.kind.id(),
                                        source.name,
                                        source.activeVersion,
                                        dependency.kind().id(),
                                        dependency.name(),
                                        dependency.version(),
                                        observedVersion
                                );


                        acknowledgement =
                                acknowledgements.get(
                                        acknowledgementKey
                                );


                        if (acknowledgement != null) {

                            edgeStatus = Status.ACKNOWLEDGED;

                            reason = "version_mismatch_acknowledged";

                        } else {

                            edgeStatus = Status.DIRTY;

                            reason = "dependency_version_changed";
                        }
                    }
                }


                // ------------------------------------
                // CREATE EDGE
                // ------------------------------------

                DependencyEdge edge =
                        new DependencyEdge(
                                source.kind,
                                source.name,
                                source.activeVersion,
                                dependency.kind(),
                                dependency.name(),
                                dependency.version(),
                                observedVersion,
                                edgeStatus,
                                reason,
                                acknowledgement
                        );


                edges.add(edge);


                // ------------------------------------
                // UPDATE SOURCE STATUS
                // ------------------------------------

                source.status =
                        mergeStatus(
                                source.status,
                                edgeStatus
                        );
            }
        }


        // --------------------------------------------
        // CREATE NODE RESULTS
        // --------------------------------------------

        List<ArtifactNode> nodes =
                new ArrayList<>();


        for (NodeBuilder builder : discovered.values()) {

            nodes.add(
                    new ArtifactNode(
                            builder.kind,
                            builder.name,
                            builder.activeVersion,
                            builder.status
                    )
            );
        }


        // --------------------------------------------
        // COLLECT UNRESOLVED CONFLICTS
        // --------------------------------------------

        List<DependencyEdge> conflicts =
                edges.stream()
                        .filter(
                                edge ->
                                        edge.status() == Status.DIRTY
                                        || edge.status() == Status.BLOCKED
                        )
                        .toList();


        // --------------------------------------------
        // COUNTS
        // --------------------------------------------

        int dirtyCount =
                (int) edges.stream()
                        .filter(edge -> edge.status() == Status.DIRTY)
                        .count();


        int blockedCount =
                (int) edges.stream()
                        .filter(edge -> edge.status() == Status.BLOCKED)
                        .count();


        int acknowledgedCount =
                (int) edges.stream()
                        .filter(edge -> edge.status() == Status.ACKNOWLEDGED)
                        .count();


        return new GraphSnapshot(
                project.code(),
                Instant.now().toString(),
                nodes.size(),
                edges.size(),
                dirtyCount,
                blockedCount,
                acknowledgedCount,
                nodes,
                edges,
                conflicts
        );
    }


    // ========================================================
    // STATUS AGGREGATION
    // ========================================================

    /**
     * Combines multiple dependency states into one artifact state.
     *
     * Priority:
     *
     * BLOCKED > DIRTY > ACKNOWLEDGED > CLEAN
     *
     * An artifact with at least one blocked dependency
     * is always BLOCKED.
     */
    private static Status mergeStatus(
            Status current,
            Status incoming
    ) {

        if (current == Status.BLOCKED
                || incoming == Status.BLOCKED) {

            return Status.BLOCKED;
        }


        if (current == Status.DIRTY
                || incoming == Status.DIRTY) {

            return Status.DIRTY;
        }


        if (current == Status.ACKNOWLEDGED
                || incoming == Status.ACKNOWLEDGED) {

            return Status.ACKNOWLEDGED;
        }


        return Status.CLEAN;
    }


    // ========================================================
    // GET PROJECT DEPENDENCIES
    // ========================================================

    /**
     * Returns direct dependencies of an artifact's ACTIVE version.
     */
    public List<DependencyEdge> getDependencies(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName
    ) {

        validateArtifactIdentity(
                kind,
                artifactName
        );


        GraphSnapshot graph =
                analyzeProject(projectCode);


        return graph.edges().stream()
                .filter(
                        edge ->
                                edge.sourceKind() == kind
                                && edge.sourceName().equals(artifactName)
                )
                .toList();
    }


    // ========================================================
    // GET ARTIFACT DEPENDENTS
    // ========================================================

    /**
     * Returns artifacts that directly depend on a particular
     * target artifact.
     *
     * Example:
     *
     * getDependents(IFMS, PROCEDURE, sp_GetUsers)
     *
     * May return:
     *
     * getUsers EASY_WEBSERVICE
     *
     * This is especially useful when a procedure changes.
     */
    public List<DependencyEdge> getDependents(
            String projectCode,
            ArtifactStore.ArtifactKind targetKind,
            String targetName
    ) {

        validateArtifactIdentity(
                targetKind,
                targetName
        );


        GraphSnapshot graph =
                analyzeProject(projectCode);


        return graph.edges().stream()
                .filter(
                        edge ->
                                edge.targetKind() == targetKind
                                && edge.targetName().equals(targetName)
                )
                .toList();
    }


    // ========================================================
    // TRANSITIVE DEPENDENCIES
    // ========================================================

    /**
     * Returns every artifact transitively required by an
     * artifact's currently active version.
     *
     * Example:
     *
     * Home
     *   -> getUsers
     *       -> sp_GetUsers
     *           -> Users table
     *
     * Returned artifacts are unique.
     *
     * Cycles do not cause infinite traversal.
     */
    public List<ArtifactNode> getTransitiveDependencies(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName
    ) {

        validateArtifactIdentity(
                kind,
                artifactName
        );


        GraphSnapshot graph =
                analyzeProject(projectCode);


        Map<ArtifactIdentity, ArtifactNode> nodes =
                nodeMap(graph);


        Map<ArtifactIdentity, List<ArtifactIdentity>> adjacency =
                dependencyMap(graph);


        ArtifactIdentity start =
                new ArtifactIdentity(
                        kind,
                        artifactName
                );


        Set<ArtifactIdentity> visited =
                new LinkedHashSet<>();


        Deque<ArtifactIdentity> queue =
                new ArrayDeque<>();


        queue.add(start);


        while (!queue.isEmpty()) {

            ArtifactIdentity current =
                    queue.removeFirst();


            for (ArtifactIdentity dependency :
                    adjacency.getOrDefault(
                            current,
                            List.of()
                    )) {

                if (visited.add(dependency)) {

                    queue.addLast(dependency);
                }
            }
        }


        visited.remove(start);


        List<ArtifactNode> result =
                new ArrayList<>();


        for (ArtifactIdentity identity : visited) {

            ArtifactNode node =
                    nodes.get(identity);


            if (node != null) {

                result.add(node);
            }
        }


        return Collections.unmodifiableList(result);
    }


    // ========================================================
    // TRANSITIVE DEPENDENTS
    // ========================================================

    /**
     * Returns all artifacts that transitively depend on
     * a given artifact.
     *
     * Useful for identifying the full impact of changing
     * a database procedure or component.
     */
    public List<ArtifactNode> getTransitiveDependents(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName
    ) {

        validateArtifactIdentity(
                kind,
                artifactName
        );


        GraphSnapshot graph =
                analyzeProject(projectCode);


        Map<ArtifactIdentity, ArtifactNode> nodes =
                nodeMap(graph);


        Map<ArtifactIdentity, List<ArtifactIdentity>> reverse =
                new LinkedHashMap<>();


        for (DependencyEdge edge : graph.edges()) {

            ArtifactIdentity source =
                    new ArtifactIdentity(
                            edge.sourceKind(),
                            edge.sourceName()
                    );


            ArtifactIdentity target =
                    new ArtifactIdentity(
                            edge.targetKind(),
                            edge.targetName()
                    );


            reverse.computeIfAbsent(
                    target,
                    ignored -> new ArrayList<>()
            ).add(source);
        }


        ArtifactIdentity start =
                new ArtifactIdentity(
                        kind,
                        artifactName
                );


        Set<ArtifactIdentity> visited =
                new LinkedHashSet<>();


        Deque<ArtifactIdentity> queue =
                new ArrayDeque<>();


        queue.add(start);


        while (!queue.isEmpty()) {

            ArtifactIdentity current =
                    queue.removeFirst();


            for (ArtifactIdentity dependent :
                    reverse.getOrDefault(
                            current,
                            List.of()
                    )) {

                if (visited.add(dependent)) {

                    queue.addLast(dependent);
                }
            }
        }


        visited.remove(start);


        List<ArtifactNode> result =
                new ArrayList<>();


        for (ArtifactIdentity identity : visited) {

            ArtifactNode node =
                    nodes.get(identity);


            if (node != null) {

                result.add(node);
            }
        }


        return Collections.unmodifiableList(result);
    }


    // ========================================================
    // GRAPH MAP HELPERS
    // ========================================================

    private static Map<ArtifactIdentity, ArtifactNode> nodeMap(
            GraphSnapshot graph
    ) {

        Map<ArtifactIdentity, ArtifactNode> result =
                new LinkedHashMap<>();


        for (ArtifactNode node : graph.nodes()) {

            result.put(
                    new ArtifactIdentity(
                            node.kind(),
                            node.name()
                    ),
                    node
            );
        }


        return result;
    }


    private static Map<ArtifactIdentity, List<ArtifactIdentity>> dependencyMap(
            GraphSnapshot graph
    ) {

        Map<ArtifactIdentity, List<ArtifactIdentity>> result =
                new LinkedHashMap<>();


        for (DependencyEdge edge : graph.edges()) {

            ArtifactIdentity source =
                    new ArtifactIdentity(
                            edge.sourceKind(),
                            edge.sourceName()
                    );


            ArtifactIdentity target =
                    new ArtifactIdentity(
                            edge.targetKind(),
                            edge.targetName()
                    );


            result.computeIfAbsent(
                    source,
                    ignored -> new ArrayList<>()
            ).add(target);
        }


        return result;
    }


    // ========================================================
    // CONFLICT LISTING
    // ========================================================

    /**
     * Returns only unresolved conflicts.
     *
     * DIRTY and BLOCKED dependencies are returned.
     *
     * CLEAN and ACKNOWLEDGED dependencies are excluded.
     */
    public List<DependencyEdge> getConflicts(
            String projectCode
    ) {

        return analyzeProject(projectCode)
                .conflicts();
    }


    // ========================================================
    // UNRESOLVED CONFLICT CHECK
    // ========================================================

    /**
     * Determines whether the project contains unresolved
     * dependency conflicts.
     */
    public boolean hasUnresolvedConflicts(
            String projectCode
    ) {

        return !getConflicts(projectCode).isEmpty();
    }


    // ========================================================
    // PROMOTION READINESS
    // ========================================================

    /**
     * Returns conflicts that prevent a particular artifact
     * from being promoted.
     *
     * Two kinds of conflicts matter:
     *
     * 1. The artifact itself depends on outdated or missing
     *    artifacts.
     *
     * 2. Other active artifacts depend on this artifact's
     *    previous version and have not resolved the mismatch.
     *
     * ACKNOWLEDGED relationships are considered reviewed.
     */
    public List<DependencyEdge> getPromotionBlockers(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName
    ) {

        validateArtifactIdentity(
                kind,
                artifactName
        );


        GraphSnapshot graph =
                analyzeProject(projectCode);


        List<DependencyEdge> blockers =
                new ArrayList<>();


        for (DependencyEdge edge : graph.edges()) {

            if (edge.status() != Status.DIRTY
                    && edge.status() != Status.BLOCKED) {

                continue;
            }


            boolean artifactDependsOnTarget =
                    edge.sourceKind() == kind
                    && edge.sourceName().equals(artifactName);


            boolean anotherArtifactDependsOnThis =
                    edge.targetKind() == kind
                    && edge.targetName().equals(artifactName);


            if (artifactDependsOnTarget
                    || anotherArtifactDependsOnThis) {

                blockers.add(edge);
            }
        }


        // Also block artifacts without an ACTIVE version.

        boolean hasActiveVersion =
                artifactStore.getActiveVersion(
                        projectCode,
                        kind,
                        artifactName
                ).isPresent();


        if (!hasActiveVersion) {

            throw new DependencyGraphException(
                    "active_version_missing",
                    "The artifact does not have an active version."
            );
        }


        return Collections.unmodifiableList(blockers);
    }


    /**
     * Determines whether the selected artifact is currently
     * eligible for promotion from a dependency perspective.
     *
     * This method does not perform deployment.
     *
     * It only checks dependency consistency.
     */
    public boolean canPromote(
            String projectCode,
            ArtifactStore.ArtifactKind kind,
            String artifactName
    ) {

        return getPromotionBlockers(
                projectCode,
                kind,
                artifactName
        ).isEmpty();
    }


    // ========================================================
    // ACKNOWLEDGE CONFLICT
    // ========================================================

    /**
     * Acknowledges an exact dependency version mismatch.
     *
     * The dependency must currently have DIRTY status.
     *
     * BLOCKED dependencies cannot be acknowledged because
     * their referenced artifact/version is missing.
     *
     * Acknowledgement requires:
     *
     * - Authenticated user.
     * - Project membership and vc:acknowledge permission.
     * - A mandatory justification.
     *
     * The current active target version is checked again
     * before the acknowledgement is saved.
     */
    public Acknowledgement acknowledgeConflict(
            String projectCode,
            ArtifactStore.ArtifactKind sourceKind,
            String sourceName,
            String sourceVersion,
            ArtifactStore.ArtifactKind targetKind,
            String targetName,
            String pinnedVersion,
            String justification,
            Session actor
    ) {

        ensureRunning();


        if (actor == null) {

            throw new DependencyGraphException(
                    "unauthorized",
                    "An authenticated user is required."
            );
        }


        if (actor.mustChangePassword()) {

            throw new DependencyGraphException(
                    "password_change_required",
                    "The user must change their password first."
            );
        }


        if (!authorization.hasPermission(
                actor,
                projectCode,
                "vc:acknowledge"
        )) {

            throw new DependencyGraphException(
                    "permission_denied",
                    "You cannot acknowledge dependency conflicts."
            );
        }


        validateArtifactIdentity(
                sourceKind,
                sourceName
        );


        validateArtifactIdentity(
                targetKind,
                targetName
        );


        if (sourceVersion == null
                || pinnedVersion == null) {

            throw new IllegalArgumentException(
                    "Dependency versions are required."
            );
        }


        ArtifactStore.ArtifactDependency expected =
                new ArtifactStore.ArtifactDependency(
                        targetKind,
                        targetName,
                        pinnedVersion
                );


        String reason =
                justification == null
                        ? ""
                        : justification.trim();


        if (reason.length() < 10
                || reason.length() > 2000) {

            throw new IllegalArgumentException(
                    "Acknowledgement justification must contain "
                    + "10 to 2000 characters."
            );
        }


        // --------------------------------------------
        // INSPECT CURRENT GRAPH
        // --------------------------------------------

        GraphSnapshot graph =
                analyzeProject(projectCode);


        DependencyEdge selected = null;


        for (DependencyEdge edge : graph.edges()) {

            if (edge.sourceKind() == sourceKind
                    && edge.sourceName().equals(sourceName)
                    && edge.sourceVersion().equals(sourceVersion)
                    && edge.targetKind() == expected.kind()
                    && edge.targetName().equals(expected.name())
                    && edge.pinnedVersion().equals(expected.version())) {

                selected = edge;

                break;
            }
        }


        if (selected == null) {

            throw new DependencyGraphException(
                    "dependency_not_found",
                    "The requested dependency relationship does not exist."
            );
        }


        if (selected.status() == Status.ACKNOWLEDGED) {

            return selected.acknowledgement();
        }


        if (selected.status() == Status.BLOCKED) {

            throw new DependencyGraphException(
                    "dependency_blocked",
                    "Missing dependencies cannot be acknowledged. "
                    + "The missing artifact or version must be restored."
            );
        }


        if (selected.status() != Status.DIRTY) {

            throw new DependencyGraphException(
                    "dependency_not_dirty",
                    "The dependency does not currently have an unresolved version conflict."
            );
        }


        String observedVersion =
                selected.observedActiveVersion();


        if (observedVersion == null) {

            throw new DependencyGraphException(
                    "dependency_blocked",
                    "The target has no active version."
            );
        }


        // --------------------------------------------
        // VERIFY TARGET HAS NOT CHANGED
        // --------------------------------------------

        Optional<String> currentTargetVersion =
                artifactStore.getActiveVersion(
                        projectCode,
                        targetKind,
                        targetName
                );


        if (currentTargetVersion.isEmpty()
                || !currentTargetVersion.get().equals(observedVersion)) {

            throw new DependencyGraphException(
                    "dependency_changed_during_acknowledgement",
                    "The target changed while the conflict was being reviewed. "
                    + "Refresh the dependency graph."
            );
        }


        // --------------------------------------------
        // BUILD ACKNOWLEDGEMENT
        // --------------------------------------------

        Acknowledgement acknowledgement =
                new Acknowledgement(
                        sourceKind.id(),
                        sourceName,
                        sourceVersion,
                        targetKind.id(),
                        targetName,
                        pinnedVersion,
                        observedVersion,
                        reason,
                        actor.userId(),
                        actor.username(),
                        Instant.now().toString()
                );


        // --------------------------------------------
        // PERSIST ACKNOWLEDGEMENT
        // --------------------------------------------

        ProjectInfo project =
                requireActiveProject(projectCode);


        ReentrantLock lock =
                projectLocks.computeIfAbsent(
                        project.code(),
                        ignored -> new ReentrantLock()
                );


        lock.lock();


        try {

            Map<String, Acknowledgement> acknowledgements =
                    loadAcknowledgements(project);


            String key =
                    acknowledgementKey(
                            acknowledgement.sourceKind(),
                            acknowledgement.sourceName(),
                            acknowledgement.sourceVersion(),
                            acknowledgement.targetKind(),
                            acknowledgement.targetName(),
                            acknowledgement.pinnedVersion(),
                            acknowledgement.observedActiveVersion()
                    );


            acknowledgements.put(
                    key,
                    acknowledgement
            );


            saveAcknowledgements(
                    project,
                    acknowledgements
            );


        } catch (IOException exception) {

            throw new DependencyGraphException(
                    "acknowledgement_save_failed",
                    "Unable to save dependency acknowledgement.",
                    exception
            );


        } finally {

            lock.unlock();
        }


        LOGGER.info(
                "Dependency conflict acknowledged for "
                + project.code()
                + "/"
                + sourceName
                + " by "
                + actor.username()
        );


        return acknowledgement;
    }


    // ========================================================
    // ACKNOWLEDGEMENT RETRIEVAL
    // ========================================================

    /**
     * Returns all recorded acknowledgements for a project.
     *
     * This is useful for audit and review interfaces.
     */
    public List<Acknowledgement> getAcknowledgements(
            String projectCode
    ) {

        ensureRunning();


        ProjectInfo project =
                requireActiveProject(projectCode);


        try {

            Map<String, Acknowledgement> acknowledgements =
                    loadAcknowledgements(project);


            return List.copyOf(
                    acknowledgements.values()
            );


        } catch (IOException exception) {

            throw new DependencyGraphException(
                    "acknowledgement_read_failed",
                    "Unable to read dependency acknowledgements.",
                    exception
            );
        }
    }


    // ========================================================
    // ACKNOWLEDGEMENT KEY
    // ========================================================

    /**
     * Generates a stable key for an exact dependency state.
     *
     * Including the observed active version is critical.
     *
     * An acknowledgement for:
     *
     * pinned:  v.0.0.0.0.4
     * active:  v.0.0.0.0.5
     *
     * Must not acknowledge:
     *
     * pinned:  v.0.0.0.0.4
     * active:  v.0.0.0.0.6
     */
    private static String acknowledgementKey(
            String sourceKind,
            String sourceName,
            String sourceVersion,
            String targetKind,
            String targetName,
            String pinnedVersion,
            String observedActiveVersion
    ) {

        return String.join(
                "\u001F",
                sourceKind,
                sourceName,
                sourceVersion,
                targetKind,
                targetName,
                pinnedVersion,
                observedActiveVersion
        );
    }


    // ========================================================
    // ACKNOWLEDGEMENT FILE READING
    // ========================================================

    /**
     * Reads acknowledgements from the project configuration.
     *
     * A missing file means no acknowledgements exist.
     *
     * Invalid or corrupted JSON is rejected rather than
     * silently ignoring potentially important records.
     */
    private Map<String, Acknowledgement> loadAcknowledgements(
            ProjectInfo project
    ) throws IOException {

        Path file =
                acknowledgementFile(project);


        if (!Files.exists(file)) {

            return new LinkedHashMap<>();
        }


        if (Files.isSymbolicLink(file)
                || !Files.isRegularFile(file)) {

            throw new IOException(
                    "Invalid dependency acknowledgement file."
            );
        }


        if (Files.size(file) > MAX_ACKNOWLEDGEMENT_FILE_SIZE) {

            throw new IOException(
                    "Dependency acknowledgement file is too large."
            );
        }


        Map<String, Object> root =
                JSON.readValue(
                        file.toFile(),
                        new TypeReference<Map<String, Object>>() {}
                );


        Object schemaVersion =
                root.get("schemaVersion");


        if (!(schemaVersion instanceof Number number)
                || number.intValue() != 1) {

            throw new IOException(
                    "Unsupported dependency acknowledgement format."
            );
        }


        Object rawEntries =
                root.get("acknowledgements");


        if (!(rawEntries instanceof List<?> entries)) {

            throw new IOException(
                    "Invalid acknowledgement collection."
            );
        }


        Map<String, Acknowledgement> result =
                new LinkedHashMap<>();


        for (Object entry : entries) {

            Acknowledgement acknowledgement;


            try {

                acknowledgement =
                        JSON.convertValue(
                                entry,
                                Acknowledgement.class
                        );

            } catch (IllegalArgumentException exception) {

                throw new IOException(
                        "Invalid acknowledgement record.",
                        exception
                );
            }


            validateAcknowledgement(
                    acknowledgement
            );


            String key =
                    acknowledgementKey(
                            acknowledgement.sourceKind(),
                            acknowledgement.sourceName(),
                            acknowledgement.sourceVersion(),
                            acknowledgement.targetKind(),
                            acknowledgement.targetName(),
                            acknowledgement.pinnedVersion(),
                            acknowledgement.observedActiveVersion()
                    );


            result.put(
                    key,
                    acknowledgement
            );
        }


        return result;
    }


    // ========================================================
    // ACKNOWLEDGEMENT VALIDATION
    // ========================================================

    private static void validateAcknowledgement(
            Acknowledgement acknowledgement
    ) throws IOException {

        if (acknowledgement == null
                || acknowledgement.sourceKind() == null
                || acknowledgement.sourceName() == null
                || acknowledgement.sourceVersion() == null
                || acknowledgement.targetKind() == null
                || acknowledgement.targetName() == null
                || acknowledgement.pinnedVersion() == null
                || acknowledgement.observedActiveVersion() == null
                || acknowledgement.justification() == null
                || acknowledgement.acknowledgedByName() == null
                || acknowledgement.acknowledgedAt() == null) {

            throw new IOException(
                    "Incomplete dependency acknowledgement."
            );
        }


        try {

            ArtifactStore.ArtifactKind.fromId(
                    acknowledgement.sourceKind()
            );

            ArtifactStore.ArtifactKind.fromId(
                    acknowledgement.targetKind()
            );

        } catch (IllegalArgumentException exception) {

            throw new IOException(
                    "Invalid acknowledgement artifact type.",
                    exception
            );
        }


        validateVersion(
                acknowledgement.sourceVersion()
        );


        validateVersion(
                acknowledgement.pinnedVersion()
        );


        validateVersion(
                acknowledgement.observedActiveVersion()
        );


        if (acknowledgement.justification().length() > 2000) {

            throw new IOException(
                    "Acknowledgement justification exceeds the allowed size."
            );
        }
    }


    // ========================================================
    // ACKNOWLEDGEMENT FILE LOCATION
    // ========================================================

    private Path acknowledgementFile(
            ProjectInfo project
    ) throws IOException {

        Path projectRoot =
                artifactStore.getProjectsDirectory()
                        .resolve(project.code())
                        .normalize();


        Path configDirectory =
                projectRoot.resolve("config")
                        .normalize();


        Path file =
                configDirectory.resolve(
                        ACKNOWLEDGEMENTS_FILE
                ).normalize();


        if (!projectRoot.startsWith(
                artifactStore.getProjectsDirectory()
        )
                || !configDirectory.startsWith(projectRoot)
                || !file.startsWith(configDirectory)) {

            throw new IOException(
                    "Invalid acknowledgement file location."
            );
        }


        if (Files.isSymbolicLink(projectRoot)
                || Files.isSymbolicLink(configDirectory)) {

            throw new IOException(
                    "Symbolic links are not allowed in project configuration paths."
            );
        }


        if (!Files.isDirectory(configDirectory)) {

            throw new IOException(
                    "Project configuration directory is missing."
            );
        }


        return file;
    }


    // ========================================================
    // ACKNOWLEDGEMENT FILE WRITING
    // ========================================================

    /**
     * Writes the complete acknowledgement collection.
     *
     * Existing acknowledgement records are preserved.
     *
     * The file is atomically replaced when the filesystem
     * supports atomic moves.
     */
    private void saveAcknowledgements(
            ProjectInfo project,
            Map<String, Acknowledgement> acknowledgements
    ) throws IOException {

        Path destination =
                acknowledgementFile(project);


        Path temporary =
                Files.createTempFile(
                        destination.getParent(),
                        ".dependency-acknowledgements-",
                        ".tmp"
                );


        try {

            Map<String, Object> root =
                    new LinkedHashMap<>();


            root.put(
                    "schemaVersion",
                    1
            );


            List<Acknowledgement> entries =
                    acknowledgements.values().stream()
                            .sorted(
                                    (first, second) ->
                                            first.acknowledgedAt()
                                                    .compareTo(
                                                            second.acknowledgedAt()
                                                    )
                            )
                            .toList();


            root.put(
                    "acknowledgements",
                    entries
            );


            byte[] content =
                    JSON.writerWithDefaultPrettyPrinter()
                            .writeValueAsBytes(root);


            if (content.length > MAX_ACKNOWLEDGEMENT_FILE_SIZE) {

                throw new IOException(
                        "Acknowledgement collection exceeds the allowed size."
                );
            }


            Files.write(
                    temporary,
                    content,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );


            try {

                Files.move(
                        temporary,
                        destination,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );

            } catch (AtomicMoveNotSupportedException exception) {

                Files.move(
                        temporary,
                        destination,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }


        } finally {

            Files.deleteIfExists(temporary);
        }
    }


    // ========================================================
    // API: DEPENDENCY GRAPH
    // ========================================================

    /**
     * GET /api/projects/{projectCode}/dependencies
     *
     * Requires:
     *
     * proj:<projectCode>:vc:read
     *
     * Returns:
     *
     * - Artifact nodes.
     * - Dependency edges.
     * - Conflict information.
     * - Aggregated counts.
     */
    private HTTP.Response handleGraphRequest(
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


        if (!authorization.hasPermission(
                session,
                projectCode,
                "vc:read"
        )) {

            return forbidden();
        }


        try {

            GraphSnapshot graph =
                    analyzeProject(projectCode);


            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "graph",
                            graph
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


        } catch (DependencyGraphException exception) {

            LOGGER.log(
                    Level.WARNING,
                    "Dependency graph request failed.",
                    exception
            );


            return HTTP.Response.json(
                    500,
                    Map.of(
                            "error",
                            exception.code()
                    )
            );
        }
    }


    // ========================================================
    // API: ACKNOWLEDGE CONFLICT
    // ========================================================

    /**
     * POST /api/projects/{projectCode}/dependencies/acknowledge
     *
     * Requires:
     *
     * proj:<projectCode>:vc:acknowledge
     *
     * Expected JSON:
     *
     * {
     *     "sourceKind": "ws.easy",
     *     "sourceName": "getUsers",
     *     "sourceVersion": "v.0.0.0.0.1",
     *     "targetKind": "procedure",
     *     "targetName": "sp_GetUsers",
     *     "pinnedVersion": "v.0.0.0.0.4",
     *     "justification": "Reviewed the procedure changes."
     * }
     */
    private HTTP.Response handleAcknowledgeRequest(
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


        if (!authorization.hasPermission(
                session,
                projectCode,
                "vc:acknowledge"
        )) {

            return forbidden();
        }


        AcknowledgeRequest input;


        try {

            input = request.json(
                    AcknowledgeRequest.class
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

            ArtifactStore.ArtifactKind sourceKind =
                    ArtifactStore.ArtifactKind.fromId(
                            input.sourceKind()
                    );


            ArtifactStore.ArtifactKind targetKind =
                    ArtifactStore.ArtifactKind.fromId(
                            input.targetKind()
                    );


            Acknowledgement result =
                    acknowledgeConflict(
                            projectCode,
                            sourceKind,
                            input.sourceName(),
                            input.sourceVersion(),
                            targetKind,
                            input.targetName(),
                            input.pinnedVersion(),
                            input.justification(),
                            session
                    );


            return HTTP.Response.json(
                    Map.of(
                            "success",
                            true,
                            "acknowledgement",
                            result
                    )
            );


        } catch (IllegalArgumentException exception) {

            return HTTP.Response.json(
                    400,
                    Map.of(
                            "error",
                            "invalid_acknowledgement",
                            "message",
                            exception.getMessage()
                    )
            );


        } catch (DependencyGraphException exception) {

            return HTTP.Response.json(
                    409,
                    Map.of(
                            "error",
                            exception.code(),
                            "message",
                            exception.getMessage()
                    )
            );
        }
    }


    // ========================================================
    // PROJECT VALIDATION
    // ========================================================

    private ProjectInfo requireActiveProject(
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


        Optional<ProjectInfo> project =
                projects.getProject(projectCode);


        if (project.isEmpty()) {

            throw new DependencyGraphException(
                    "project_not_found",
                    "Project does not exist or is inactive."
            );
        }


        return project.get();
    }


    // ========================================================
    // ARTIFACT IDENTITY VALIDATION
    // ========================================================

    private static void validateArtifactIdentity(
            ArtifactStore.ArtifactKind kind,
            String name
    ) {

        if (kind == null) {

            throw new IllegalArgumentException(
                    "Artifact kind is required."
            );
        }


        if (name == null
                || !name.matches(
                        "[A-Za-z][A-Za-z0-9_-]{0,79}"
                )) {

            throw new IllegalArgumentException(
                    "Invalid artifact name."
            );
        }
    }


    // ========================================================
    // VERSION VALIDATION
    // ========================================================

    private static void validateVersion(
            String version
    ) throws IOException {

        if (version == null
                || !version.matches(
                        "^v\\.\\d+\\.\\d+\\.\\d+\\.\\d+\\.\\d+$"
                )) {

            throw new IOException(
                    "Invalid artifact version."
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
                        "unauthorized"
                )
        );
    }


    private static HTTP.Response forbidden() {

        return HTTP.Response.json(
                403,
                Map.of(
                        "error",
                        "permission_denied"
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
    // INTERNAL NODE BUILDER
    // ========================================================

    /**
     * Mutable node used only during graph reconstruction.
     *
     * Public graph objects remain immutable.
     */
    private static final class NodeBuilder {


        private final ArtifactStore.ArtifactKind kind;

        private final String name;


        private String activeVersion;

        private List<ArtifactStore.ArtifactDependency> dependencies;

        private Status status;


        private NodeBuilder(
                ArtifactStore.ArtifactKind kind,
                String name
        ) {

            this.kind = kind;

            this.name = name;

            this.status = Status.CLEAN;

            this.dependencies = List.of();
        }
    }


    // ========================================================
    // APPLICATION INFORMATION
    // ========================================================

    /**
     * Returns whether DependencyGraph is running.
     */
    public boolean isRunning() {

        return running;
    }


    /**
     * Returns the number of project acknowledgement locks.
     */
    public int getProjectLockCount() {

        return projectLocks.size();
    }


    private void ensureRunning() {

        if (!running) {

            throw new IllegalStateException(
                    "DependencyGraph is not running."
            );
        }
    }


    // ========================================================
    // SUBSYSTEM SHUTDOWN
    // ========================================================

    /**
     * Stops DependencyGraph.
     *
     * Existing acknowledgement files are preserved.
     *
     * ArtifactStore and Projects remain owned by Core.
     */
    @Override
    public synchronized void stop() {

        if (!running) {

            return;
        }


        LOGGER.info(
                "Stopping Jali DependencyGraph."
        );


        if (http != null) {

            http.removeRoute(
                    "GET",
                    GRAPH_ROUTE
            );


            http.removeRoute(
                    "POST",
                    ACKNOWLEDGE_ROUTE
            );
        }


        projectLocks.clear();


        http = null;

        core = null;


        running = false;


        LOGGER.info(
                "Jali DependencyGraph stopped."
        );
    }


    @Override
    public void close() {

        stop();
    }


    // ========================================================
    // DEPENDENCY GRAPH EXCEPTION
    // ========================================================

    /**
     * Represents dependency graph and conflict operations.
     */
    public static final class DependencyGraphException
            extends RuntimeException {


        private final String code;


        public DependencyGraphException(
                String code,
                String message
        ) {

            super(message);

            this.code = code;
        }


        public DependencyGraphException(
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