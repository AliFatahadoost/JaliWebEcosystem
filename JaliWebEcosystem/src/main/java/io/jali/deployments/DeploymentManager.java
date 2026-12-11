package io.jali.deployments;

import io.jali.artifacts.ArtifactIndex;
import io.jali.artifacts.ArtifactStore;
import io.jali.artifacts.DependencyGraph;
import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.database.DatabaseStageDesigner;
import io.jali.http.HTTP;
import io.jali.logging.AuditLog;
import io.jali.projects.Projects;
import io.jali.projects.Projects.ProjectInfo;
import io.jali.webservices.WebServices;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * DeploymentManager
 *
 * Provides the first deployment-management layer for Jali.
 *
 * FILE 045 introduced Stage deployment planning and deployment history.
 * FILE 047 adds the controlled execution of a captured Stage snapshot into
 * an immutable release directory and switches the Stage ACTIVE_DEPLOYMENT
 * pointer. FILE 048 adds manifest/file integrity verification, interrupted
 * execution reconciliation, and auditable rollback to an earlier verified
 * Stage release. It still does not execute source code, compile Java modules,
 * execute SQL, alter project databases, start a web runtime, or modify
 * Production.
 *
 * The filesystem remains the artifact source of truth. The SQL Server
 * Artifacts index supplies stable foreign-key identifiers for the
 * DeploymentArtifacts snapshot rows and must be consistent before a plan
 * can be created.
 *
 * A plan is created in PENDING status. The preflight and snapshot records
 * are marked SUCCEEDED because they are performed synchronously during
 * planning. The APPLY_STAGE_SNAPSHOT step remains PENDING for the future
 * bounded Stage execution worker.
 *
 * Routes:
 *
 * GET  /api/projects/{projectCode}/deployments
 * GET  /api/projects/{projectCode}/deployments/{deploymentCode}
 * POST /api/projects/{projectCode}/deployments/stage/plan
 * POST /api/projects/{projectCode}/deployments/{deploymentCode}/cancel
 * POST /api/projects/{projectCode}/deployments/{deploymentCode}/execute
 * GET  /api/projects/{projectCode}/deployments/{deploymentCode}/verify
 * POST /api/projects/{projectCode}/deployments/{deploymentCode}/recover
 * POST /api/projects/{projectCode}/deployments/{deploymentCode}/rollback
 *
 * Permissions:
 * - Read deployment history: deploy:read
 * - Create a Stage plan: deploy:stage
 * - Cancel a pending Stage plan: deploy:stage
 *
 * The main local administrator is allowed by the existing Authorization
 * administrator override. Developer roles use the project-scoped
 * permissions seeded by Migration 6.
 */
public final class DeploymentManager implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(DeploymentManager.class.getName());

    private static final String BASE_ROUTE =
            "/api/projects/{projectCode}/deployments";

    private static final String LIST_ROUTE = BASE_ROUTE;
    private static final String DETAIL_ROUTE = BASE_ROUTE + "/{deploymentCode}";
    private static final String STAGE_PLAN_ROUTE = BASE_ROUTE + "/stage/plan";
    private static final String CANCEL_ROUTE = BASE_ROUTE + "/{deploymentCode}/cancel";
    private static final String EXECUTE_STAGE_ROUTE = BASE_ROUTE + "/{deploymentCode}/execute";
    private static final String VERIFY_STAGE_ROUTE = BASE_ROUTE + "/{deploymentCode}/verify";
    private static final String RECOVER_STAGE_ROUTE = BASE_ROUTE + "/{deploymentCode}/recover";
    private static final String ROLLBACK_STAGE_ROUTE = BASE_ROUTE + "/{deploymentCode}/rollback";
    private static final String ENVIRONMENT_ARTIFACTS_ROUTE = BASE_ROUTE + "/environment/artifacts";
    private static final String PRODUCTION_PROMOTE_ROUTE = BASE_ROUTE + "/production/promote";
    private static final String PRODUCTION_PROMOTE_ALL_ROUTE = BASE_ROUTE + "/production/promote-all";
    private static final String PRODUCTION_ACTIVE_MANIFEST = "_active-artifacts.json";

    private static final int MAX_DEPLOYMENT_LIST = 100;
    private static final int MAX_ACTIVE_ARTIFACTS = 1000;
    private static final int MAX_NOTES_LENGTH = 1000;
    private static final int MAX_EXECUTION_FILES = 10000;
    private static final long MAX_EXECUTION_BYTES = 512L * 1024L * 1024L;
    private static final String ACTIVE_DEPLOYMENT_FILE = "ACTIVE_DEPLOYMENT";
    private static final long MAX_MANIFEST_BYTES = 4L * 1024L * 1024L;
    private static final ObjectMapper MANIFEST_JSON = new ObjectMapper();

    private static final DateTimeFormatter DEPLOYMENT_CODE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                    .withZone(ZoneOffset.UTC);

    private final Database database;
    private final Projects projects;
    private final ArtifactStore artifactStore;
    private final DependencyGraph dependencyGraph;
    private final ArtifactIndex artifactIndex;
    private final Authentication authentication;
    private final Authorization authorization;
    private final AuditLog auditLog;
    private final WebServices webServices;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConcurrentHashMap<Long, ReentrantLock> deploymentLocks =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, ReentrantLock> projectStageLocks =
            new ConcurrentHashMap<>();

    private volatile HTTP http;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    public DeploymentManager(
            Database database,
            Projects projects,
            ArtifactStore artifactStore,
            DependencyGraph dependencyGraph,
            ArtifactIndex artifactIndex,
            Authentication authentication,
            Authorization authorization,
            AuditLog auditLog,
            WebServices webServices
    ) {
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.artifactStore = Objects.requireNonNull(artifactStore, "ArtifactStore is required.");
        this.dependencyGraph = Objects.requireNonNull(dependencyGraph, "DependencyGraph is required.");
        this.artifactIndex = Objects.requireNonNull(artifactIndex, "ArtifactIndex is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
        this.auditLog = Objects.requireNonNull(auditLog, "AuditLog is required.");
        this.webServices = Objects.requireNonNull(webServices, "WebServices is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        if (!database.isRunning()
                || !projects.isRunning()
                || !artifactStore.isRunning()
                || !dependencyGraph.isRunning()
                || !artifactIndex.isRunning()
                || !authentication.isRunning()
                || !authorization.isRunning()
                || !webServices.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "Database, Projects, ArtifactStore, DependencyGraph, ArtifactIndex, "
                            + "Authentication, Authorization and WebServices must start before DeploymentManager."
            );
        }

        HTTP sharedHttp = core.http();
        List<RouteRegistration> added = new ArrayList<>();

        try {
            register(sharedHttp, added, "GET", LIST_ROUTE, this::handleList);
            register(sharedHttp, added, "GET", DETAIL_ROUTE, this::handleDetail);
            register(sharedHttp, added, "POST", STAGE_PLAN_ROUTE, this::handleStagePlan);
            register(sharedHttp, added, "POST", CANCEL_ROUTE, this::handleCancel);
            register(sharedHttp, added, "POST", EXECUTE_STAGE_ROUTE, this::handleExecuteStage);
            register(sharedHttp, added, "GET", VERIFY_STAGE_ROUTE, this::handleVerifyStage);
            register(sharedHttp, added, "POST", RECOVER_STAGE_ROUTE, this::handleRecoverInterruptedStage);
            register(sharedHttp, added, "POST", ROLLBACK_STAGE_ROUTE, this::handleRollbackStage);
            register(sharedHttp, added, "GET", ENVIRONMENT_ARTIFACTS_ROUTE, this::handleEnvironmentArtifacts);
            register(sharedHttp, added, "POST", PRODUCTION_PROMOTE_ROUTE, this::handleProductionPromote);
            register(sharedHttp, added, "POST", PRODUCTION_PROMOTE_ALL_ROUTE, this::handleProductionPromoteAll);

            http = sharedHttp;
            registeredRoutes = List.copyOf(added);
            LOGGER.info("Deployment management service initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(sharedHttp, added);
            http = null;
            registeredRoutes = List.of();
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            removeRoutes(sharedHttp, registeredRoutes);
        }

        registeredRoutes = List.of();
        deploymentLocks.clear();
        projectStageLocks.clear();
    }

    public boolean isRunning() {
        return running.get();
    }

    private static void register(
            HTTP sharedHttp,
            List<RouteRegistration> added,
            String method,
            String path,
            HTTP.Handler handler
    ) {
        sharedHttp.route(method, path, handler);
        added.add(new RouteRegistration(method, path));
    }

    private static void removeRoutes(
            HTTP sharedHttp,
            List<RouteRegistration> registrations
    ) {
        for (int index = registrations.size() - 1; index >= 0; index--) {
            RouteRegistration route = registrations.get(index);
            sharedHttp.removeRoute(route.method(), route.path());
        }
    }

    // ============================================================
    // DEPLOYMENT HISTORY
    // ============================================================

    private HTTP.Response handleList(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:read")) {
            return forbidden();
        }

        try {
            ProjectInfo project = requireProject(projectCode);
            List<Map<String, Object>> rows = database.querySystem(
                    MAX_DEPLOYMENT_LIST,
                    """
                    SELECT
                        DeploymentId,
                        DeploymentCode,
                        TargetEnvironment,
                        TargetVersion,
                        Status,
                        RequestedBy,
                        ApprovedBy,
                        RequestedAt,
                        StartedAt,
                        CompletedAt,
                        RollbackOfDeploymentId,
                        ErrorSummary
                    FROM Deployments.Deployments
                    WHERE ProjectId = ?
                    ORDER BY RequestedAt DESC, DeploymentId DESC
                    """,
                    project.projectId()
            );

            List<Map<String, Object>> deployments = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                deployments.add(toDeploymentSummary(row));
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("projectCode", project.code());
            body.put("count", deployments.size());
            body.put("deployments", deployments);
            return HTTP.Response.json(body);
        } catch (IllegalArgumentException exception) {
            return notFound("project_not_found");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to list project deployments.", exception);
            return internalError("deployment_listing_failed");
        }
    }

    private HTTP.Response handleDetail(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:read")) {
            return forbidden();
        }

        try {
            ProjectInfo project = requireProject(projectCode);
            String deploymentCode = request.pathParam("deploymentCode");

            List<Map<String, Object>> rows = database.querySystem(
                    1,
                    """
                    SELECT
                        DeploymentId,
                        DeploymentCode,
                        TargetEnvironment,
                        TargetVersion,
                        Status,
                        RequestedBy,
                        ApprovedBy,
                        RequestedAt,
                        StartedAt,
                        CompletedAt,
                        RollbackOfDeploymentId,
                        ErrorSummary
                    FROM Deployments.Deployments
                    WHERE ProjectId = ?
                      AND DeploymentCode = ?
                    """,
                    project.projectId(),
                    deploymentCode
            );

            if (rows.isEmpty()) {
                return notFound("deployment_not_found");
            }

            Map<String, Object> summary = toDeploymentSummary(rows.get(0));
            long deploymentId = toLong(column(rows.get(0), "DeploymentId"));

            List<Map<String, Object>> stepRows = database.querySystem(
                    200,
                    """
                    SELECT
                        StepOrder,
                        StepCode,
                        StepName,
                        Status,
                        StartedAt,
                        CompletedAt,
                        OutputSummary,
                        ErrorSummary
                    FROM Deployments.DeploymentSteps
                    WHERE DeploymentId = ?
                    ORDER BY StepOrder
                    """,
                    deploymentId
            );

            List<Map<String, Object>> artifactRows = database.querySystem(
                    MAX_ACTIVE_ARTIFACTS,
                    """
                    SELECT
                        da.ArtifactVersionId,
                        da.IsRequired,
                        v.Kind,
                        v.Name,
                        v.Version,
                        v.Message,
                        v.CreatedAt
                    FROM Deployments.DeploymentArtifacts da
                    INNER JOIN Artifacts.Versions v
                        ON v.Id = da.ArtifactVersionId
                    WHERE da.DeploymentId = ?
                    ORDER BY v.Kind, v.Name
                    """,
                    deploymentId
            );

            List<Map<String, Object>> steps = new ArrayList<>();
            for (Map<String, Object> row : stepRows) {
                steps.add(toStep(row));
            }

            List<Map<String, Object>> artifacts = new ArrayList<>();
            for (Map<String, Object> row : artifactRows) {
                artifacts.add(toDeploymentArtifact(row));
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("deployment", summary);
            body.put("steps", steps);
            body.put("artifacts", artifacts);
            body.put("artifactCount", artifacts.size());
            return HTTP.Response.json(body);
        } catch (IllegalArgumentException exception) {
            return notFound("project_or_deployment_not_found");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to read deployment details.", exception);
            return internalError("deployment_read_failed");
        }
    }

    // ============================================================
    // LIVE STAGE / PRODUCTION ARTIFACT INVENTORY AND PROMOTION
    // ============================================================

    private HTTP.Response handleEnvironmentArtifacts(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) return unauthorized();
        if (session.mustChangePassword()) return passwordChangeRequired();
        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:read")) return forbidden();

        String environment = request.queryParam("environment");
        if (environment == null || environment.isBlank()) environment = "STAGE";
        environment = environment.trim().toUpperCase(java.util.Locale.ROOT);
        if (!environment.equals("STAGE") && !environment.equals("PRODUCTION")) {
            return badRequest("invalid_environment", "Environment must be STAGE or PRODUCTION.");
        }
        try {
            ProjectInfo project = requireProject(projectCode);
            List<Map<String, Object>> rows = new ArrayList<>();
            Map<String, String> productionActive = environment.equals("PRODUCTION")
                    ? readProductionActiveManifest(project) : Map.of();
            for (ArtifactStore.ArtifactKind kind : ArtifactStore.ArtifactKind.values()) {
                for (String name : artifactStore.listArtifacts(project.code(), kind)) {
                    String stageVersion = artifactStore.getActiveVersion(project.code(), kind, name).orElse(null);
                    String version = environment.equals("STAGE") ? stageVersion
                            : productionActive.get(kind.id() + "|" + name);
                    if (version == null) continue;
                    ArtifactStore.ArtifactVersion details = artifactStore.getVersion(
                            project.code(), kind, name, version).orElse(null);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("kind", kind.id());
                    row.put("name", name);
                    row.put("version", version);
                    row.put("stageVersion", stageVersion);
                    row.put("productionVersion", productionActive.get(kind.id() + "|" + name));
                    row.put("environment", environment);
                    row.put("createdAt", details == null ? null : details.createdAt());
                    row.put("message", details == null ? null : details.message());
                    row.put("purpose", details == null ? null : details.purpose());
                    row.put("fileCount", details == null ? 0 : details.files().size());
                    rows.add(row);
                }
            }
            rows.sort(Comparator.comparing((Map<String, Object> row) -> String.valueOf(row.get("kind")))
                    .thenComparing(row -> String.valueOf(row.get("name")), String.CASE_INSENSITIVE_ORDER));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("projectCode", project.code());
            body.put("environment", environment);
            body.put("liveStage", true);
            body.put("artifacts", rows);
            body.put("count", rows.size());
            body.put("databaseRowsIncluded", false);
            return HTTP.Response.json(200, body);
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to list environment artifacts.", exception);
            return internalError("environment_artifact_listing_failed");
        }
    }

    private HTTP.Response handleProductionPromote(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) return unauthorized();
        if (session.mustChangePassword()) return passwordChangeRequired();
        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:production")) return forbidden();

        ProductionPromoteRequest input;
        try {
            input = request.json(ProductionPromoteRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_production_promotion", "A valid artifact promotion request is required.");
        }
        if (input == null || input.kind() == null || input.name() == null || input.name().isBlank()) {
            return badRequest("invalid_production_promotion", "Artifact kind and name are required.");
        }
        try {
            ProjectInfo project = requireProject(projectCode);
            ArtifactStore.ArtifactKind kind = ArtifactStore.ArtifactKind.fromId(input.kind());
            String activeVersion = artifactStore.getActiveVersion(project.code(), kind, input.name()).orElse(null);
            if (activeVersion == null) return notFound("stage_artifact_not_found");
            if (input.version() != null && !input.version().isBlank()
                    && !activeVersion.equals(input.version().trim())) {
                return conflict("stage_version_changed", Map.of(
                        "requestedVersion", input.version(), "activeStageVersion", activeVersion,
                        "message", "Only the currently active Stage version can be promoted."));
            }
            List<DependencyGraph.DependencyEdge> blockers = dependencyGraph.getPromotionBlockers(
                    project.code(), kind, input.name());
            if (!blockers.isEmpty()) return productionConflictResponse(blockers);
            PromotionCandidate candidate = new PromotionCandidate(kind, input.name(), activeVersion);
            Map<String, String> productionActive = readProductionActiveManifest(project);
            List<Map<String, Object>> missingDependencies = productionDependencyMismatches(
                    project, List.of(candidate), productionActive, false);
            if (!missingDependencies.isEmpty()) return productionDependencyConflict(missingDependencies);
            PromotionResult result = promoteArtifactsToProduction(project, List.of(candidate));
            auditLog.record(AuditLog.Severity.INFO, "DEPLOYMENT", "PRODUCTION_ARTIFACT_PROMOTED",
                    session.userId(), actorName(session), project.code(), "ARTIFACT",
                    kind.id() + "/" + input.name(), "SUCCESS", session.sourceIp(), AuditLog.correlationId(request),
                    Map.of("version", activeVersion, "files", result.fileCount(),
                            "databaseObjectsApplied", result.databaseObjectsApplied()));
            return HTTP.Response.json(200, Map.of(
                    "success", true, "projectCode", project.code(), "environment", "PRODUCTION",
                    "kind", kind.id(), "name", input.name(), "version", activeVersion,
                    "fileCount", result.fileCount(), "databaseObjectsApplied", result.databaseObjectsApplied(),
                    "message", "The selected active Stage artifact was promoted to Production."));
        } catch (ProductionJavaTrustRequired exception) {
            return productionJavaTrustConflict(exception.candidate);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_production_promotion", safeMessage(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Production artifact promotion failed.", exception);
            return internalError("production_promotion_failed");
        }
    }

    private HTTP.Response handleProductionPromoteAll(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) return unauthorized();
        if (session.mustChangePassword()) return passwordChangeRequired();
        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:production")) return forbidden();

        ProductionPromoteAllRequest input;
        try {
            input = request.json(ProductionPromoteAllRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_full_production_promotion", "A JSON confirmation is required.");
        }
        if (input == null || !Objects.equals(projectCode, input.confirmProjectCode())) {
            return badRequest("production_confirmation_mismatch", "Confirm the exact project code before promoting the entire Stage set.");
        }
        try {
            ProjectInfo project = requireProject(projectCode);
            DependencyGraph.GraphSnapshot graph = dependencyGraph.analyzeProject(project.code());
            if (graph.dirtyCount() > 0 || graph.blockedCount() > 0) {
                return conflict("dependency_conflicts", Map.of(
                        "dirtyCount", graph.dirtyCount(), "blockedCount", graph.blockedCount(),
                        "acknowledgedCount", graph.acknowledgedCount(),
                        "message", "Resolve or acknowledge every dependency conflict before promoting the entire Stage set."));
            }
            List<PromotionCandidate> candidates = collectStagePromotionCandidates(project);
            if (candidates.isEmpty()) return conflict("no_promotable_stage_artifacts", Map.of(
                    "message", "No active Stage artifacts are available for Production promotion."));
            List<Map<String, Object>> dependencyMismatches = productionDependencyMismatches(
                    project, candidates, readProductionActiveManifest(project), true);
            if (!dependencyMismatches.isEmpty()) return productionDependencyConflict(dependencyMismatches);
            PromotionResult result = promoteArtifactsToProduction(project, candidates);
            auditLog.record(AuditLog.Severity.INFO, "DEPLOYMENT", "PRODUCTION_STAGE_SET_PROMOTED",
                    session.userId(), actorName(session), project.code(), "PROJECT",
                    project.code(), "SUCCESS", session.sourceIp(), AuditLog.correlationId(request),
                    Map.of("artifactCount", candidates.size(), "files", result.fileCount(),
                            "databaseObjectsApplied", result.databaseObjectsApplied()));
            return HTTP.Response.json(200, Map.of(
                    "success", true, "projectCode", project.code(), "environment", "PRODUCTION",
                    "artifactCount", candidates.size(), "fileCount", result.fileCount(),
                    "databaseObjectsApplied", result.databaseObjectsApplied(),
                    "message", "The conflict-free active Stage artifact set was promoted. Database rows were not copied."));
        } catch (ProductionJavaTrustRequired exception) {
            return productionJavaTrustConflict(exception.candidate);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_full_production_promotion", safeMessage(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Full Production promotion failed.", exception);
            return internalError("production_full_promotion_failed");
        }
    }

    private List<Map<String, Object>> productionDependencyMismatches(
            ProjectInfo project,
            List<PromotionCandidate> candidates,
            Map<String, String> productionActive,
            boolean fullStageSet
    ) {
        Map<String, String> candidateVersions = new LinkedHashMap<>();
        for (PromotionCandidate candidate : candidates) {
            candidateVersions.put(candidate.kind().id() + "|" + candidate.name(), candidate.version());
        }
        List<Map<String, Object>> mismatches = new ArrayList<>();
        DependencyGraph.GraphSnapshot graph = dependencyGraph.analyzeProject(project.code());
        for (PromotionCandidate candidate : candidates) {
            ArtifactStore.ArtifactVersion version = artifactStore.getVersion(
                    project.code(), candidate.kind(), candidate.name(), candidate.version()).orElse(null);
            if (version == null) continue;
            for (ArtifactStore.ArtifactDependency dependency : version.dependencies()) {
                String key = dependency.kind().id() + "|" + dependency.name();
                String productionVersion = productionActive.get(key);
                String targetVersion = fullStageSet ? candidateVersions.get(key) : productionVersion;
                if (fullStageSet && targetVersion == null) targetVersion = productionVersion;
                boolean explicitlyAcknowledged = graph.edges().stream().anyMatch(edge ->
                        edge.sourceKind() == candidate.kind()
                        && edge.sourceName().equals(candidate.name())
                        && edge.sourceVersion().equals(candidate.version())
                        && edge.targetKind() == dependency.kind()
                        && edge.targetName().equals(dependency.name())
                        && edge.pinnedVersion().equals(dependency.version())
                        && edge.status() == DependencyGraph.Status.ACKNOWLEDGED);
                if (!explicitlyAcknowledged && !Objects.equals(targetVersion, dependency.version())) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("sourceKind", candidate.kind().id());
                    row.put("sourceName", candidate.name());
                    row.put("sourceVersion", candidate.version());
                    row.put("targetKind", dependency.kind().id());
                    row.put("targetName", dependency.name());
                    row.put("requiredVersion", dependency.version());
                    row.put("productionVersion", productionVersion);
                    row.put("stagePromotionVersion", candidateVersions.get(key));
                    row.put("message", fullStageSet
                            ? "The active Stage artifact set does not contain the exact dependency version pinned by this artifact."
                            : "Promote the exact dependency version to Production before promoting this artifact.");
                    mismatches.add(row);
                }
            }
        }
        return mismatches;
    }

    private HTTP.Response productionDependencyConflict(List<Map<String, Object>> mismatches) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("error", "production_dependency_mismatch");
        body.put("message", "Production must contain the exact artifact versions pinned by the artifact being promoted.");
        body.put("dependencies", mismatches);
        return HTTP.Response.json(409, body);
    }

    private static HTTP.Response productionJavaTrustConflict(PromotionCandidate candidate) {
        return conflict("java_production_trust_required", Map.of(
                "kind", candidate.kind().id(),
                "name", candidate.name(),
                "version", candidate.version(),
                "environment", "PRODUCTION",
                "message", "The owner must review and approve this exact Java Module version for Production."));
    }

    private HTTP.Response productionConflictResponse(List<DependencyGraph.DependencyEdge> blockers) {
        List<Map<String, Object>> conflicts = blockers.stream().map(edge -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sourceKind", edge.sourceKind().id());
            row.put("sourceName", edge.sourceName());
            row.put("sourceVersion", edge.sourceVersion());
            row.put("targetKind", edge.targetKind().id());
            row.put("targetName", edge.targetName());
            row.put("pinnedVersion", edge.pinnedVersion());
            row.put("observedActiveVersion", edge.observedActiveVersion());
            row.put("status", edge.status().name());
            row.put("reason", edge.reason());
            return row;
        }).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("error", "dependency_conflicts");
        body.put("message", "Resolve or acknowledge the artifact's dependency conflicts before Production promotion.");
        body.put("conflicts", conflicts);
        return HTTP.Response.json(409, body);
    }

    private List<PromotionCandidate> collectStagePromotionCandidates(ProjectInfo project) {
        List<PromotionCandidate> candidates = new ArrayList<>();
        for (ArtifactStore.ArtifactKind kind : ArtifactStore.ArtifactKind.values()) {
            for (String name : artifactStore.listArtifacts(project.code(), kind)) {
                artifactStore.getActiveVersion(project.code(), kind, name).ifPresent(version ->
                        candidates.add(new PromotionCandidate(kind, name, version)));
            }
        }
        candidates.sort(Comparator.comparingInt((PromotionCandidate item) -> productionOrder(item.kind()))
                .thenComparing(item -> item.kind().id())
                .thenComparing(PromotionCandidate::name, String.CASE_INSENSITIVE_ORDER));
        return candidates;
    }

    private static int productionOrder(ArtifactStore.ArtifactKind kind) {
        return switch (kind) {
            case DATABASE_SCRIPT -> 0;
            case TABLE -> 1;
            case PROCEDURE -> 2;
            case VIEW -> 3;
            case FUNCTION -> 4;
            default -> 10;
        };
    }

    private PromotionResult promoteArtifactsToProduction(ProjectInfo project, List<PromotionCandidate> candidates) {
        Path projectRoot = artifactStore.getProjectsDirectory().resolve(project.code()).toAbsolutePath().normalize();
        Path productionRoot = projectRoot.resolve("production").normalize();
        if (!productionRoot.startsWith(projectRoot)) throw new IllegalArgumentException("Invalid Production directory.");
        try {
            Map<String, String> currentManifest = readProductionActiveManifest(project);
            Map<PromotionCandidate, Map<String, byte[]>> reviewedJavaFiles = new LinkedHashMap<>();
            for (PromotionCandidate candidate : candidates) {
                if (candidate.kind() != ArtifactStore.ArtifactKind.JAVA_MODULE
                        || Objects.equals(currentManifest.get(candidate.kind().id() + "|" + candidate.name()),
                                candidate.version())) {
                    continue;
                }
                Map<String, byte[]> files = artifactStore.readFiles(
                        project.code(), candidate.kind(), candidate.name(), candidate.version());
                if (!webServices.isJavaVersionTrusted(
                        project.code(), candidate.name(), candidate.version(), Database.Environment.PRODUCTION, files)) {
                    throw new ProductionJavaTrustRequired(candidate);
                }
                reviewedJavaFiles.put(candidate, files);
            }

            Files.createDirectories(productionRoot);
            Map<String, String> nextManifest = new LinkedHashMap<>(currentManifest);
            List<PreparedPromotion> prepared = new ArrayList<>();
            List<String> sqlBatches = new ArrayList<>();
            int totalFiles = 0;
            for (PromotionCandidate candidate : candidates) {
                String manifestKey = candidate.kind().id() + "|" + candidate.name();
                if (Objects.equals(currentManifest.get(manifestKey), candidate.version())) {
                    continue;
                }
                ArtifactStore.ArtifactVersion version = artifactStore.getVersion(
                        project.code(), candidate.kind(), candidate.name(), candidate.version())
                        .orElseThrow(() -> new IllegalArgumentException("Stage artifact version no longer exists: " + candidate.name()));
                Map<String, byte[]> files = reviewedJavaFiles.get(candidate);
                if (files == null) {
                    files = artifactStore.readFiles(project.code(), candidate.kind(), candidate.name(), candidate.version());
                }
                String productionRelative = productionRelativeDirectory(candidate.kind());
                Path artifactBase = productionRoot.resolve(productionRelative).resolve(candidate.name()).normalize();
                Path versionDirectory = artifactBase.resolve(candidate.version()).normalize();
                if (!versionDirectory.startsWith(productionRoot)) throw new IllegalArgumentException("Production artifact path escaped its root.");
                if (Files.exists(versionDirectory, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalArgumentException("Production already contains this artifact version: "
                            + candidate.kind().id() + "/" + candidate.name() + "/" + candidate.version());
                }
                Path temporary = artifactBase.resolve("." + candidate.version() + ".incoming-" + UUID.randomUUID());
                Files.createDirectories(temporary);
                for (Map.Entry<String, byte[]> file : files.entrySet()) {
                    String relative = file.getKey();
                    Path relativePath = Path.of(relative);
                    if (relativePath.isAbsolute() || relative.contains("..") || relativePath.normalize().startsWith("..")) {
                        throw new IllegalArgumentException("Artifact contains an unsafe relative file path.");
                    }
                    Path target = temporary.resolve(relativePath).normalize();
                    if (!target.startsWith(temporary)) throw new IllegalArgumentException("Artifact file escaped Production staging directory.");
                    Files.createDirectories(target.getParent());
                    Files.write(target, file.getValue(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    totalFiles++;
                }
                PreparedPromotion item = new PreparedPromotion(candidate, artifactBase, temporary, versionDirectory, files);
                prepared.add(item);
                nextManifest.put(manifestKey, candidate.version());
                String previousProductionVersion = currentManifest.get(manifestKey);
                sqlBatches.addAll(databaseBatchesToApply(project, candidate, previousProductionVersion));
            }
            if (!sqlBatches.isEmpty()) {
                database.transactionProject(project.code(), Database.Environment.PRODUCTION, transaction -> {
                    for (String batch : sqlBatches) transaction.execute(batch);
                    return null;
                });
            }
            for (PreparedPromotion item : prepared) {
                Files.createDirectories(item.artifactBase());
                try {
                    Files.move(item.temporaryDirectory(), item.versionDirectory(), StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
                    Files.move(item.temporaryDirectory(), item.versionDirectory());
                }
            }
            // The manifest is the single Production activation pointer. Write it
            // only after every immutable artifact directory has been materialized,
            // so the UI never observes a partially promoted artifact set.
            writeProductionActiveManifest(productionRoot, nextManifest);
            return new PromotionResult(totalFiles, sqlBatches.size());
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to materialize the Production artifact set.", exception);
        }
    }

    private static String productionRelativeDirectory(ArtifactStore.ArtifactKind kind) {
        // Preserve the same category folder structure in Stage and Production.
        // In particular, reusable libraries stay under shared/{java,js,css}.
        return kind.directory();
    }

    private List<String> databaseBatchesToApply(
            ProjectInfo project,
            PromotionCandidate candidate,
            String previousProductionVersion
    ) {
        ArtifactStore.ArtifactKind kind = candidate.kind();
        boolean databaseKind = kind == ArtifactStore.ArtifactKind.DATABASE_SCRIPT
                || kind == ArtifactStore.ArtifactKind.TABLE
                || kind == ArtifactStore.ArtifactKind.PROCEDURE
                || kind == ArtifactStore.ArtifactKind.VIEW
                || kind == ArtifactStore.ArtifactKind.FUNCTION;
        if (!databaseKind) return List.of();
        if (Objects.equals(previousProductionVersion, candidate.version())) return List.of();

        List<ArtifactStore.ArtifactVersion> reverseChain = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        String cursor = candidate.version();
        boolean reachedProductionVersion = previousProductionVersion == null;
        while (cursor != null && !cursor.isBlank() && visited.add(cursor)) {
            if (Objects.equals(cursor, previousProductionVersion)) {
                reachedProductionVersion = true;
                break;
            }
            String requiredVersion = cursor;
            ArtifactStore.ArtifactVersion version = artifactStore.getVersion(
                    project.code(), kind, candidate.name(), requiredVersion)
                    .orElseThrow(() -> new IllegalArgumentException("A required historical database artifact version is missing: " + requiredVersion));
            reverseChain.add(version);
            cursor = version.parentVersion();
            if (previousProductionVersion == null && (cursor == null || cursor.isBlank())) {
                reachedProductionVersion = true;
                break;
            }
        }
        if (!reachedProductionVersion) {
            throw new IllegalArgumentException("Production history for " + kind.id() + "/" + candidate.name()
                    + " does not match the Stage version ancestry. Restore/reconcile the Production artifact before promoting this branch.");
        }
        java.util.Collections.reverse(reverseChain);
        List<String> batches = new ArrayList<>();
        for (ArtifactStore.ArtifactVersion version : reverseChain) {
            Map<String, byte[]> versionFiles = artifactStore.readFiles(
                    project.code(), kind, candidate.name(), version.version());
            if (kind == ArtifactStore.ArtifactKind.TABLE
                    && version.parentVersion() != null
                    && versionFiles.get("execution.sql") == null) {
                throw new IllegalArgumentException("Table version " + version.version()
                        + " does not contain its exact historical migration SQL. Recommit the Table through the Database Designer before promoting it; Production will not guess an ALTER from a CREATE snapshot.");
            }
            String ddl = productionDdl(kind, versionFiles);
            if (ddl == null || ddl.isBlank()) {
                if (kind != ArtifactStore.ArtifactKind.DATABASE_SCRIPT) {
                    throw new IllegalArgumentException("Historical database artifact " + version.version()
                            + " has no promotable object definition. Production promotion was stopped before changing the active version.");
                }
                continue;
            }
            batches.addAll(validateProductionDdl(ddl, kind));
        }
        return batches;
    }

    private String productionDdl(ArtifactStore.ArtifactKind kind, Map<String, byte[]> files) {
        if (kind == ArtifactStore.ArtifactKind.DATABASE_SCRIPT) {
            byte[] metadataBytes = files.get("execution.json");
            if (metadataBytes == null) metadataBytes = files.get("object.json");
            if (metadataBytes == null) return null;
            try {
                Map<String, Object> metadata = MANIFEST_JSON.readValue(metadataBytes,
                        new TypeReference<Map<String, Object>>() { });
                String objectType = String.valueOf(metadata.get("objectType"));
                if (!"SCHEMA".equalsIgnoreCase(objectType)) return null;
                byte[] script = files.get("script.sql");
                return script == null ? null : new String(script, StandardCharsets.UTF_8);
            } catch (IOException exception) {
                throw new IllegalArgumentException("Schema artifact metadata is unreadable.", exception);
            }
        }
        if (kind == ArtifactStore.ArtifactKind.TABLE || kind == ArtifactStore.ArtifactKind.PROCEDURE
                || kind == ArtifactStore.ArtifactKind.VIEW || kind == ArtifactStore.ArtifactKind.FUNCTION) {
            Map<String, Object> metadata = readDatabaseObjectMetadata(files);
            boolean deleted = Boolean.parseBoolean(String.valueOf(metadata.get("deleted")));
            if (deleted) {
                if (kind == ArtifactStore.ArtifactKind.TABLE) {
                    throw new IllegalArgumentException("Production promotion of a deleted Table is blocked because DROP TABLE would destroy Production rows.");
                }
                String schema = Objects.toString(metadata.get("schema"), "");
                String objectName = Objects.toString(metadata.get("objectName"), "");
                if (schema.isBlank() || objectName.isBlank()) throw new IllegalArgumentException("Deleted database artifact is missing schema/object metadata.");
                String type = switch (kind) {
                    case PROCEDURE -> "PROCEDURE";
                    case VIEW -> "VIEW";
                    case FUNCTION -> "FUNCTION";
                    default -> throw new IllegalArgumentException("Unsupported deleted database artifact.");
                };
                return "DROP " + type + " IF EXISTS [" + schema.replace("]", "]]" ) + "].[" + objectName.replace("]", "]]" ) + "]";
            }
            byte[] definition;
            if ("DATABASE_OBJECT_DESIGNER".equalsIgnoreCase(Objects.toString(metadata.get("source"), ""))) {
                definition = files.get("execution.sql");
                if (definition == null) throw new IllegalArgumentException("Database designer version is missing its exact execution.sql migration. Recommit this object before Production promotion.");
            } else {
                definition = files.get("definition.sql");
            }
            if (definition == null) definition = files.get("script.sql");
            if (definition == null) throw new IllegalArgumentException("Database artifact has no promotable SQL definition: " + kind.id());
            return new String(definition, StandardCharsets.UTF_8);
        }
        return null;
    }

    private static Map<String, Object> readDatabaseObjectMetadata(Map<String, byte[]> files) {
        byte[] metadataBytes = files.get("object.json");
        if (metadataBytes == null) metadataBytes = files.get("execution.json");
        if (metadataBytes == null) return Map.of();
        try {
            return MANIFEST_JSON.readValue(metadataBytes, new TypeReference<Map<String, Object>>() { });
        } catch (IOException exception) {
            throw new IllegalArgumentException("Database object metadata is unreadable.", exception);
        }
    }

    private static List<String> validateProductionDdl(String sql, ArtifactStore.ArtifactKind kind) {
        List<String> batches = splitSqlBatches(sql);
        boolean procedureArtifact = kind == ArtifactStore.ArtifactKind.PROCEDURE;
        List<String> validated = new ArrayList<>();
        for (String batch : batches) {
            String scrubbed = batch.replaceAll("(?s)/\\*.*?\\*/", " ")
                    .replaceAll("(?m)--.*$", " ")
                    .replaceAll("'(?:''|[^'])*'", "''").trim();
            if (scrubbed.isBlank()) continue;
            if (java.util.regex.Pattern.compile("(?i)\\b(USE|CREATE\\s+DATABASE|ALTER\\s+DATABASE|DROP\\s+DATABASE|BACKUP|RESTORE|TRUNCATE|BULK\\s+INSERT|COMMIT|ROLLBACK|BEGIN\\s+TRAN)\\b")
                    .matcher(scrubbed).find()) {
                throw new IllegalArgumentException("Production promotion prohibits database switching, database creation, backup/restore, truncation and transaction control.");
            }
            if (java.util.regex.Pattern.compile("(?i)\\bDROP\\s+(TABLE|SCHEMA)\\b").matcher(scrubbed).find()) {
                throw new IllegalArgumentException("Dropping a table or schema during automatic promotion is blocked because it can destroy Production data.");
            }
            if (kind == ArtifactStore.ArtifactKind.TABLE
                    && (java.util.regex.Pattern.compile("(?i)\\bALTER\\s+TABLE\\b[\\s\\S]*?\\bDROP\\s+COLUMN\\b").matcher(scrubbed).find()
                    || java.util.regex.Pattern.compile("(?i)\\bALTER\\s+TABLE\\b[\\s\\S]*?\\bALTER\\s+COLUMN\\b").matcher(scrubbed).find())) {
                throw new IllegalArgumentException("Production promotion blocks DROP COLUMN and ALTER COLUMN because they may destroy or truncate existing Production row data. Review and apply a deliberate migration separately.");
            }
            if (java.util.regex.Pattern.compile("(?is)^SET\\s+(?:ANSI_NULLS|QUOTED_IDENTIFIER)\\s+(?:ON|OFF)\\s*;?$")
                    .matcher(scrubbed).matches()) {
                validated.add(batch);
                continue;
            }
            String scopeError = DatabaseStageDesigner.validateProjectSqlScope(batch);
            if (scopeError != null) throw new IllegalArgumentException(scopeError);
            java.util.regex.Matcher ddl = java.util.regex.Pattern.compile(
                    "(?is)^\\s*(CREATE|ALTER|DROP)\\s+(?:OR\\s+ALTER\\s+)?(TABLE|SCHEMA|VIEW|FUNCTION|PROC(?:EDURE)?)\\b")
                    .matcher(scrubbed);
            if (!ddl.find()) {
                throw new IllegalArgumentException("Every promoted Production SQL batch must begin with a CREATE/ALTER schema definition; arbitrary SQL execution is not permitted.");
            }
            boolean procedureDefinition = ddl.group(2).equalsIgnoreCase("PROC")
                    || ddl.group(2).equalsIgnoreCase("PROCEDURE");
            if (!procedureDefinition
                    && java.util.regex.Pattern.compile("(?i)\\b(INSERT|UPDATE|DELETE|MERGE|EXEC(?:UTE)?)\\b")
                    .matcher(scrubbed).find()) {
                throw new IllegalArgumentException("Production artifact contains a data-changing or execution statement outside a stored procedure definition.");
            }
            if (procedureDefinition && !procedureArtifact) {
                throw new IllegalArgumentException("Only procedure artifacts may contain stored-procedure definitions.");
            }
            validated.add(batch);
        }
        if (validated.isEmpty()) throw new IllegalArgumentException("Database artifact contains no executable schema DDL batches.");
        return validated;
    }

    private static List<String> splitSqlBatches(String sql) {
        List<String> batches = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\\R", -1)) {
            if (line.trim().matches("(?i)^GO(?:\\s+\\d+)?$")) {
                if (!current.toString().isBlank()) batches.add(current.toString());
                current.setLength(0);
            } else {
                current.append(line).append('\n');
            }
        }
        if (!current.toString().isBlank()) batches.add(current.toString());
        if (batches.isEmpty()) throw new IllegalArgumentException("Database artifact contains no executable DDL batches.");
        return batches;
    }

    private Map<String, String> readProductionActiveManifest(ProjectInfo project) {
        Path root = artifactStore.getProjectsDirectory().resolve(project.code()).resolve("production").normalize();
        Path file = root.resolve(PRODUCTION_ACTIVE_MANIFEST);
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return Map.of();
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Production active-artifact manifest is unsafe.");
        }
        try {
            Map<String, Object> raw = MANIFEST_JSON.readValue(Files.readAllBytes(file),
                    new TypeReference<Map<String, Object>>() { });
            Map<String, String> result = new LinkedHashMap<>();
            Object artifacts = raw.get("artifacts");
            if (artifacts instanceof Map<?, ?> map) {
                map.forEach((key, value) -> {
                    if (key != null && value != null) result.put(key.toString(), value.toString());
                });
            }
            return result;
        } catch (IOException exception) {
            throw new IllegalStateException("Production active-artifact manifest cannot be read.", exception);
        }
    }

    private static void writeProductionActiveManifest(Path productionRoot, Map<String, String> artifacts) throws IOException {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("formatVersion", 1);
        document.put("updatedAt", Instant.now().toString());
        document.put("artifacts", artifacts);
        byte[] bytes = MANIFEST_JSON.writeValueAsBytes(document);
        writeAtomically(productionRoot.resolve(PRODUCTION_ACTIVE_MANIFEST), bytes);
    }

    private static void writeAtomically(Path target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID());
        Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private record ProductionPromoteRequest(String kind, String name, String version, String justification) { }
    private record ProductionPromoteAllRequest(String confirmProjectCode, String justification) { }
    private record PromotionCandidate(ArtifactStore.ArtifactKind kind, String name, String version) { }
    private static final class ProductionJavaTrustRequired extends RuntimeException {
        private final PromotionCandidate candidate;

        private ProductionJavaTrustRequired(PromotionCandidate candidate) {
            this.candidate = candidate;
        }
    }

    private record PreparedPromotion(PromotionCandidate candidate, Path artifactBase, Path temporaryDirectory,
                                     Path versionDirectory, Map<String, byte[]> files) { }
    private record PromotionResult(int fileCount, int databaseObjectsApplied) { }

    // ============================================================
    // STAGE DEPLOYMENT PLANNING
    // ============================================================

    private HTTP.Response handleStagePlan(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:stage")) {
            return forbidden();
        }

        StagePlanRequest input;
        try {
            input = request.json(StagePlanRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_stage_plan", "A valid JSON Stage plan request is required.");
        }

        String notes = input == null || input.notes() == null
                ? "Stage deployment snapshot requested."
                : input.notes().trim();
        if (notes.isBlank() || notes.length() > MAX_NOTES_LENGTH) {
            return badRequest(
                    "invalid_stage_plan_notes",
                    "Stage plan notes must contain 1 to " + MAX_NOTES_LENGTH + " characters."
            );
        }

        try {
            ProjectInfo project = requireProject(projectCode);

            ArtifactIndex.DriftReport drift = artifactIndex.getDriftReport(project.code());
            if (!drift.isConsistent()) {
                return conflict("artifact_index_drift", Map.of(
                        "totalDifferences", drift.totalDifferences(),
                        "missingFromIndex", drift.missingFromIndex().size(),
                        "missingFromFilesystem", drift.missingFromFilesystem().size(),
                        "activeVersionMismatches", drift.activeVersionMismatches().size(),
                        "message", "Rebuild the artifact metadata index before creating a deployment plan."
                ));
            }

            DependencyGraph.GraphSnapshot graph = dependencyGraph.analyzeProject(project.code());
            if (graph.dirtyCount() > 0 || graph.blockedCount() > 0) {
                return conflict("dependency_conflicts", Map.of(
                        "dirtyCount", graph.dirtyCount(),
                        "blockedCount", graph.blockedCount(),
                        "acknowledgedCount", graph.acknowledgedCount(),
                        "message", "Resolve or acknowledge dependency conflicts before creating a Stage deployment plan."
                ));
            }

            List<IndexedArtifact> snapshot = collectActiveArtifacts(project);
            if (snapshot.isEmpty()) {
                return conflict("no_active_artifacts", Map.of(
                        "message", "The project has no active artifact versions to include in a Stage snapshot."
                ));
            }

            String deploymentCode = createDeploymentCode();
            long deploymentId = persistStagePlan(
                    project,
                    deploymentCode,
                    notes,
                    session,
                    snapshot,
                    graph
            );

            auditLog.record(
                    AuditLog.Severity.INFO,
                    "DEPLOYMENT",
                    "STAGE_DEPLOYMENT_PLANNED",
                    session.userId(),
                    actorName(session),
                    project.code(),
                    "DEPLOYMENT",
                    deploymentCode,
                    "SUCCESS",
                    session.sourceIp(),
                    null,
                    Map.of(
                            "deploymentId", deploymentId,
                            "targetEnvironment", "STAGE",
                            "artifactCount", snapshot.size(),
                            "dependencyCount", graph.dependencyCount(),
                            "acknowledgedDependencyCount", graph.acknowledgedCount()
                    )
            );

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("deploymentId", deploymentId);
            body.put("deploymentCode", deploymentCode);
            body.put("projectCode", project.code());
            body.put("targetEnvironment", "STAGE");
            body.put("status", "PENDING");
            body.put("artifactCount", snapshot.size());
            body.put("dependencyCount", graph.dependencyCount());
            body.put("acknowledgedDependencyCount", graph.acknowledgedCount());
            body.put("indexConsistent", true);
            body.put("preflightPassed", true);
            body.put("executionStarted", false);
            body.put("createdAt", Instant.now().toString());
            body.put("message", "Stage deployment plan created. No source code, project database or Production resource was changed.");
            return HTTP.Response.json(201, body);
        } catch (IllegalArgumentException exception) {
            return badRequest("invalid_stage_plan", safeMessage(exception));
        } catch (RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Unable to create Stage deployment plan.", exception);
            return internalError("stage_deployment_plan_failed");
        }
    }

    private List<IndexedArtifact> collectActiveArtifacts(ProjectInfo project) {
        List<IndexedArtifact> snapshot = new ArrayList<>();

        for (ArtifactStore.ArtifactKind kind : ArtifactStore.ArtifactKind.values()) {
            List<String> names = artifactStore.listArtifacts(project.code(), kind);
            for (String name : names) {
                Optional<ArtifactStore.ArtifactVersion> active =
                        artifactStore.getActiveArtifact(project.code(), kind, name);
                if (active.isEmpty()) {
                    continue;
                }

                ArtifactStore.ArtifactVersion version = active.get();
                List<Map<String, Object>> indexRows = database.querySystem(
                        1,
                        """
                        SELECT Id
                        FROM Artifacts.Versions
                        WHERE ProjectId = ?
                          AND Kind = ?
                          AND Name = ?
                          AND Version = ?
                          AND IsActive = 1
                        """,
                        project.projectId(),
                        kind.id(),
                        name,
                        version.version()
                );

                if (indexRows.isEmpty()) {
                    throw new IllegalStateException(
                            "Active artifact version is missing from the SQL metadata index: "
                                    + kind.id() + "/" + name + "/" + version.version()
                    );
                }

                long artifactVersionId = toLong(column(indexRows.get(0), "Id"));
                snapshot.add(new IndexedArtifact(
                        artifactVersionId,
                        kind.id(),
                        name,
                        version.version()
                ));
            }
        }

        return List.copyOf(snapshot);
    }

    private long persistStagePlan(
            ProjectInfo project,
            String deploymentCode,
            String notes,
            Session session,
            List<IndexedArtifact> artifacts,
            DependencyGraph.GraphSnapshot graph
    ) {
        return database.transactionSystem(transaction -> {
            List<Map<String, Object>> inserted = transaction.query(
                    1,
                    """
                    INSERT INTO Deployments.Deployments
                    (
                        ProjectId,
                        DeploymentCode,
                        TargetEnvironment,
                        TargetVersion,
                        Status,
                        RequestedBy,
                        RequestedAt
                    )
                    OUTPUT INSERTED.DeploymentId AS DeploymentId
                    VALUES (?, ?, N'STAGE', NULL, N'PENDING', CAST(? AS INT), SYSUTCDATETIME())
                    """,
                    project.projectId(),
                    deploymentCode,
                    session.userId()
            );

            if (inserted.isEmpty()) {
                throw new IllegalStateException("SQL Server did not return the new deployment identifier.");
            }

            long deploymentId = toLong(column(inserted.get(0), "DeploymentId"));

            for (IndexedArtifact artifact : artifacts) {
                transaction.update(
                        """
                        INSERT INTO Deployments.DeploymentArtifacts
                        (
                            DeploymentId,
                            ArtifactVersionId,
                            IsRequired
                        )
                        VALUES (?, ?, 1)
                        """,
                        deploymentId,
                        artifact.artifactVersionId()
                );
            }

            String preflightSummary = "Index consistent. Dependency preflight passed. "
                    + "Dirty=" + graph.dirtyCount()
                    + ", blocked=" + graph.blockedCount()
                    + ", acknowledged=" + graph.acknowledgedCount()
                    + ". Notes: " + notes;

            insertStep(
                    transaction,
                    deploymentId,
                    1,
                    "PREFLIGHT",
                    "Project preflight checks",
                    "SUCCEEDED",
                    preflightSummary,
                    true
            );

            insertStep(
                    transaction,
                    deploymentId,
                    2,
                    "CAPTURE_ACTIVE_ARTIFACTS",
                    "Capture active artifact versions",
                    "SUCCEEDED",
                    "Captured " + artifacts.size() + " active artifact version(s) from the filesystem-backed repository and linked their SQL metadata identifiers.",
                    true
            );

            insertStep(
                    transaction,
                    deploymentId,
                    3,
                    "APPLY_STAGE_SNAPSHOT",
                    "Apply Stage deployment snapshot",
                    "PENDING",
                    "Waiting for the Stage execution worker. No source code or database changes have been performed.",
                    false
            );

            return deploymentId;
        });
    }

    private static void insertStep(
            Database.Transaction transaction,
            long deploymentId,
            int order,
            String code,
            String name,
            String status,
            String output,
            boolean completed
    ) {
        transaction.update(
                """
                INSERT INTO Deployments.DeploymentSteps
                (
                    DeploymentId,
                    StepOrder,
                    StepCode,
                    StepName,
                    Status,
                    StartedAt,
                    CompletedAt,
                    OutputSummary
                )
                VALUES
                (
                    ?, ?, ?, ?, ?,
                    CASE WHEN ? = 1 THEN SYSUTCDATETIME() ELSE NULL END,
                    CASE WHEN ? = 1 THEN SYSUTCDATETIME() ELSE NULL END,
                    ?
                )
                """,
                deploymentId,
                order,
                code,
                name,
                status,
                completed ? 1 : 0,
                completed ? 1 : 0,
                output
        );
    }

    // ============================================================
    // EXECUTE A CAPTURED STAGE DEPLOYMENT
    // ============================================================

    /**
     * Materializes the exact artifact versions captured by a pending Stage
     * deployment plan, then atomically switches the Stage deployment pointer.
     *
     * <p>The immutable ArtifactStore directories and per-artifact ACTIVE
     * pointers are never modified. The release is written under
     * {@code projects/<project>/stage/releases/<deploymentCode>/}, and the
     * project-level {@code stage/ACTIVE_DEPLOYMENT} file identifies the
     * selected release.</p>
     *
     * <p>This milestone does not start a web runtime, execute SQL, compile Java
     * modules, or alter either project database. It only materializes and
     * selects a filesystem release snapshot.</p>
     */
    private HTTP.Response handleExecuteStage(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:stage")) {
            return forbidden();
        }

        String deploymentCode = request.pathParam("deploymentCode");
        if (deploymentCode == null || !deploymentCode.matches("STG-[A-Z0-9-]{10,70}")) {
            return badRequest("invalid_deployment_code", "A valid Stage deployment code is required.");
        }

        StageExecutionRequest input;
        try {
            input = request.json(StageExecutionRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest(
                    "invalid_stage_execution_request",
                    "A JSON request confirming the deployment code is required."
            );
        }
        if (input == null || !deploymentCode.equals(input.confirmDeploymentCode())) {
            return badRequest(
                    "deployment_confirmation_mismatch",
                    "confirmDeploymentCode must exactly match the deployment code in the URL."
            );
        }

        ProjectInfo project;
        try {
            project = requireProject(projectCode);
        } catch (IllegalArgumentException exception) {
            return notFound("project_not_found");
        }

        // Resolve the row first so the per-deployment lock is keyed by its
        // stable database ID rather than an untrusted deployment-code string.
        List<Map<String, Object>> deploymentRows;
        try {
            deploymentRows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentId, DeploymentCode, TargetEnvironment, Status
                    FROM Deployments.Deployments
                    WHERE ProjectId = ? AND DeploymentCode = ?
                    """,
                    project.projectId(),
                    deploymentCode
            );
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to load Stage deployment before execution.", exception);
            return internalError("stage_deployment_read_failed");
        }

        if (deploymentRows.isEmpty()) {
            return notFound("deployment_not_found");
        }

        Map<String, Object> deploymentRow = deploymentRows.get(0);
        String environment = stringValue(column(deploymentRow, "TargetEnvironment"));
        String status = stringValue(column(deploymentRow, "Status"));
        if (!"STAGE".equalsIgnoreCase(environment)) {
            return conflict("unsupported_target_environment", Map.of(
                    "message", "This execution endpoint only accepts Stage deployments."
            ));
        }
        if (!"PENDING".equalsIgnoreCase(status)) {
            return conflict("deployment_not_pending", Map.of(
                    "status", status == null ? "UNKNOWN" : status,
                    "message", "Only a pending Stage deployment can be executed."
            ));
        }

        long deploymentId = toLong(column(deploymentRow, "DeploymentId"));
        ReentrantLock lock = deploymentLocks.computeIfAbsent(
                deploymentId,
                ignored -> new ReentrantLock()
        );
        if (!lock.tryLock()) {
            return conflict("deployment_execution_in_progress", Map.of(
                    "message", "Another request is already executing this deployment."
            ));
        }
        ReentrantLock projectLock = projectStageLocks.computeIfAbsent(
                project.projectId(),
                ignored -> new ReentrantLock()
        );
        if (!projectLock.tryLock()) {
            lock.unlock();
            return conflict("project_stage_operation_in_progress", Map.of(
                    "message", "Another Stage deployment operation is currently changing this project's active release pointer."
            ));
        }

        boolean executionClaimed = false;
        boolean pointerSwitched = false;
        boolean finalReleaseCreated = false;
        boolean deploymentFinalized = false;
        String previousActiveDeployment = null;
        Path temporaryRelease = null;
        Path finalRelease = null;
        Path stageRoot = null;

        try {
            // Re-read state under the lock. The first read above only allowed
            // us to find the lock; this read is the authoritative state check.
            List<Map<String, Object>> currentRows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentCode, TargetEnvironment, Status
                    FROM Deployments.Deployments
                    WHERE DeploymentId = ? AND ProjectId = ?
                    """,
                    deploymentId,
                    project.projectId()
            );
            if (currentRows.isEmpty()) {
                return notFound("deployment_not_found");
            }
            String currentStatus = stringValue(column(currentRows.get(0), "Status"));
            String currentEnvironment = stringValue(column(currentRows.get(0), "TargetEnvironment"));
            if (!"STAGE".equalsIgnoreCase(currentEnvironment)
                    || !"PENDING".equalsIgnoreCase(currentStatus)) {
                return conflict("deployment_state_changed", Map.of(
                        "status", currentStatus == null ? "UNKNOWN" : currentStatus,
                        "message", "The deployment is no longer a pending Stage plan. Refresh its details."
                ));
            }

            ArtifactIndex.DriftReport drift = artifactIndex.getDriftReport(project.code());
            if (!drift.isConsistent()) {
                return conflict("artifact_index_drift", Map.of(
                        "totalDifferences", drift.totalDifferences(),
                        "message", "Rebuild the artifact metadata index before executing this Stage plan."
                ));
            }

            DependencyGraph.GraphSnapshot graph = dependencyGraph.analyzeProject(project.code());
            if (graph.dirtyCount() > 0 || graph.blockedCount() > 0) {
                return conflict("dependency_conflicts", Map.of(
                        "dirtyCount", graph.dirtyCount(),
                        "blockedCount", graph.blockedCount(),
                        "acknowledgedCount", graph.acknowledgedCount(),
                        "message", "Resolve or acknowledge current dependency conflicts before Stage execution."
                ));
            }

            List<SnapshotArtifact> snapshot = loadDeploymentSnapshot(
                    project,
                    deploymentId
            );
            if (snapshot.isEmpty()) {
                return conflict("empty_deployment_snapshot", Map.of(
                        "message", "The deployment has no captured artifact versions. Create a new Stage plan."
                ));
            }
            if (snapshot.size() > MAX_ACTIVE_ARTIFACTS) {
                return conflict("deployment_snapshot_too_large", Map.of(
                        "message", "The captured artifact count exceeds the execution limit."
                ));
            }

            // A plan is a snapshot of the active artifact set at planning
            // time. Do not execute it after any artifact's ACTIVE pointer has
            // moved; ask for a fresh plan instead.
            Set<String> plannedKeys = new HashSet<>();
            for (SnapshotArtifact artifact : snapshot) {
                plannedKeys.add(artifact.key());
            }
            Set<String> currentActiveKeys = new HashSet<>();
            for (IndexedArtifact artifact : collectActiveArtifacts(project)) {
                currentActiveKeys.add(artifact.kind() + "|" + artifact.name() + "|" + artifact.version());
            }
            if (!plannedKeys.equals(currentActiveKeys)) {
                return conflict("deployment_snapshot_stale", Map.of(
                        "plannedArtifactCount", plannedKeys.size(),
                        "currentActiveArtifactCount", currentActiveKeys.size(),
                        "message", "Project active artifacts changed after this plan was created. Create a fresh Stage deployment plan."
                ));
            }

            // Claim the deployment exactly once before writing any files.
            int claimed = database.transactionSystem(transaction -> {
                int updatedDeployment = transaction.update(
                        """
                        UPDATE Deployments.Deployments
                        SET Status = N'RUNNING',
                            StartedAt = SYSUTCDATETIME(),
                            ErrorSummary = NULL
                        WHERE DeploymentId = ?
                          AND ProjectId = ?
                          AND TargetEnvironment = N'STAGE'
                          AND Status = N'PENDING'
                        """,
                        deploymentId,
                        project.projectId()
                );
                if (updatedDeployment != 1) {
                    return 0;
                }

                int updatedStep = transaction.update(
                        """
                        UPDATE Deployments.DeploymentSteps
                        SET Status = N'RUNNING',
                            StartedAt = SYSUTCDATETIME(),
                            CompletedAt = NULL,
                            ErrorSummary = NULL,
                            OutputSummary = N'Stage release materialization started.'
                        WHERE DeploymentId = ?
                          AND StepCode = N'APPLY_STAGE_SNAPSHOT'
                          AND Status = N'PENDING'
                        """,
                        deploymentId
                );
                if (updatedStep != 1) {
                    throw new IllegalStateException(
                            "The pending Stage execution step is missing or has already changed."
                    );
                }
                return 1;
            });

            if (claimed != 1) {
                return conflict("deployment_state_changed", Map.of(
                        "message", "Another operation changed the deployment before execution could start."
                ));
            }
            executionClaimed = true;

            Path[] releasePaths = prepareReleasePaths(project, deploymentCode);
            stageRoot = releasePaths[0];
            Path releasesRoot = releasePaths[1];
            finalRelease = releasePaths[2];
            if (Files.exists(finalRelease, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException(
                        "A release directory already exists for this deployment code. It was not overwritten."
                );
            }

            temporaryRelease = Files.createTempDirectory(
                    releasesRoot,
                    ".deploy-" + deploymentId + "-"
            ).toAbsolutePath().normalize();
            if (!temporaryRelease.startsWith(releasesRoot)
                    || Files.isSymbolicLink(temporaryRelease)) {
                throw new IOException("The temporary release directory is unsafe.");
            }

            MaterializationReport materialized = materializeSnapshot(
                    project,
                    deploymentCode,
                    snapshot,
                    temporaryRelease
            );

            // Publish the complete immutable release directory first.
            moveDirectoryWithoutOverwrite(temporaryRelease, finalRelease);
            temporaryRelease = null;
            finalReleaseCreated = true;

            // Preserve the current pointer so a SQL finalization failure can
            // restore the previously selected Stage release.
            previousActiveDeployment = readActiveDeployment(stageRoot, releasesRoot);
            // Set before the write so an exception after a successful rename
            // still triggers pointer restoration in the failure path.
            pointerSwitched = true;
            writeActiveDeployment(stageRoot, deploymentCode);

            String outputSummary = "Materialized " + materialized.artifactCount()
                    + " artifact(s), " + materialized.fileCount()
                    + " file(s), " + materialized.totalBytes()
                    + " byte(s). Release: stage/releases/" + deploymentCode;

            database.transactionSystem(transaction -> {
                int updatedStep = transaction.update(
                        """
                        UPDATE Deployments.DeploymentSteps
                        SET Status = N'SUCCEEDED',
                            CompletedAt = SYSUTCDATETIME(),
                            OutputSummary = ?,
                            ErrorSummary = NULL
                        WHERE DeploymentId = ?
                          AND StepCode = N'APPLY_STAGE_SNAPSHOT'
                          AND Status = N'RUNNING'
                        """,
                        outputSummary,
                        deploymentId
                );
                if (updatedStep != 1) {
                    throw new IllegalStateException("Could not complete the Stage snapshot execution step.");
                }

                int updatedDeployment = transaction.update(
                        """
                        UPDATE Deployments.Deployments
                        SET Status = N'SUCCEEDED',
                            TargetVersion = ?,
                            CompletedAt = SYSUTCDATETIME(),
                            ErrorSummary = NULL
                        WHERE DeploymentId = ?
                          AND ProjectId = ?
                          AND TargetEnvironment = N'STAGE'
                          AND Status = N'RUNNING'
                        """,
                        deploymentCode,
                        deploymentId,
                        project.projectId()
                );
                if (updatedDeployment != 1) {
                    throw new IllegalStateException("Could not finalize the Stage deployment state.");
                }
                return null;
            });
            deploymentFinalized = true;
            executionClaimed = false;

            try {
                auditLog.record(
                        AuditLog.Severity.NOTICE,
                        "DEPLOYMENT",
                        "STAGE_DEPLOYMENT_EXECUTED",
                        session.userId(),
                        actorName(session),
                        project.code(),
                        "DEPLOYMENT",
                        deploymentCode,
                        "SUCCESS",
                        session.sourceIp(),
                        null,
                        Map.of(
                                "deploymentId", deploymentId,
                                "artifactCount", materialized.artifactCount(),
                                "fileCount", materialized.fileCount(),
                                "totalBytes", materialized.totalBytes(),
                                "releaseDirectory", "stage/releases/" + deploymentCode
                        )
                );
            } catch (RuntimeException auditException) {
                LOGGER.log(Level.WARNING, "Stage deployment succeeded but its audit event could not be queued.", auditException);
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("deploymentId", deploymentId);
            body.put("deploymentCode", deploymentCode);
            body.put("projectCode", project.code());
            body.put("targetEnvironment", "STAGE");
            body.put("status", "SUCCEEDED");
            body.put("targetVersion", deploymentCode);
            body.put("artifactCount", materialized.artifactCount());
            body.put("fileCount", materialized.fileCount());
            body.put("totalBytes", materialized.totalBytes());
            body.put("releaseDirectory", "stage/releases/" + deploymentCode);
            body.put("activePointer", "stage/" + ACTIVE_DEPLOYMENT_FILE);
            body.put("activeDeployment", deploymentCode);
            body.put("message", "Stage release snapshot was materialized and selected. No project database, runtime or Production resource was modified.");
            return HTTP.Response.json(200, body);

        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Stage deployment execution failed for " + deploymentCode + ".", exception);

            boolean pointerRestored = true;
            if (pointerSwitched && !deploymentFinalized && stageRoot != null) {
                try {
                    restoreActiveDeployment(stageRoot, previousActiveDeployment);
                } catch (IOException restoreException) {
                    pointerRestored = false;
                    LOGGER.log(Level.SEVERE, "Could not restore the previous Stage deployment pointer. The selected release directory will be preserved.", restoreException);
                }
            }

            if (temporaryRelease != null) {
                deleteTreeQuietly(temporaryRelease);
            }
            if (finalReleaseCreated && finalRelease != null && pointerRestored && !deploymentFinalized) {
                deleteTreeQuietly(finalRelease);
            }

            if (executionClaimed && !deploymentFinalized) {
                markDeploymentFailed(deploymentId, safeExecutionMessage(exception));
            }

            return HTTP.Response.json(500, Map.of(
                    "success", false,
                    "error", "stage_deployment_execution_failed",
                    "deploymentCode", deploymentCode,
                    "message", "Stage deployment execution failed. The previous Stage pointer was restored when possible. Inspect deployment details and server logs before retrying."
            ));
        } finally {
            // Keep the lock object in the map. Removing it immediately after
            // unlock can race with a new caller that already obtained the
            // same lock reference and would allow a second lock to be created.
            projectLock.unlock();
            lock.unlock();
        }
    }

    // ============================================================
    // STAGE RELEASE INTEGRITY VERIFICATION
    // ============================================================

    /**
     * Verifies the immutable release selected by a deployment record.
     * Historical releases may be valid while no longer being the active one.
     */
    private HTTP.Response handleVerifyStage(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:read")) {
            return forbidden();
        }

        String deploymentCode = request.pathParam("deploymentCode");
        if (!isDeploymentCode(deploymentCode)) {
            return badRequest("invalid_deployment_code", "A valid Stage deployment code is required.");
        }

        try {
            ProjectInfo project = requireProject(projectCode);
            List<Map<String, Object>> rows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentId, DeploymentCode, TargetEnvironment,
                           TargetVersion, Status
                    FROM Deployments.Deployments
                    WHERE ProjectId = ? AND DeploymentCode = ?
                    """,
                    project.projectId(),
                    deploymentCode
            );
            if (rows.isEmpty()) {
                return notFound("deployment_not_found");
            }

            Map<String, Object> row = rows.get(0);
            if (!"STAGE".equalsIgnoreCase(stringValue(column(row, "TargetEnvironment")))) {
                return conflict("unsupported_target_environment", Map.of(
                        "message", "This verification endpoint only inspects Stage releases."
                ));
            }

            long deploymentId = toLong(column(row, "DeploymentId"));
            String status = stringValue(column(row, "Status"));
            String releaseCode = stringValue(column(row, "TargetVersion"));
            if (releaseCode == null || releaseCode.isBlank()) {
                releaseCode = deploymentCode;
            }
            if (!isDeploymentCode(releaseCode)) {
                return HTTP.Response.json(409, Map.of(
                        "success", false,
                        "error", "invalid_release_reference",
                        "message", "The deployment record contains an invalid release reference."
                ));
            }

            List<SnapshotArtifact> snapshot = loadDeploymentSnapshot(project, deploymentId);
            Map<String, Object> report = inspectStageRelease(
                    project,
                    deploymentId,
                    releaseCode,
                    status,
                    snapshot
            );
            report.put("deploymentCode", deploymentCode);
            report.put("releaseCode", releaseCode);
            return HTTP.Response.json(200, report);
        } catch (IllegalArgumentException exception) {
            return notFound("project_or_deployment_not_found");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Could not verify Stage deployment release.", exception);
            return internalError("stage_release_verification_failed");
        }
    }

    /**
     * Reconciles a deployment left RUNNING by a process interruption.
     * A release is selected only after its manifest and all file checksums
     * pass. An incomplete release is never made active by this operation.
     */
    private HTTP.Response handleRecoverInterruptedStage(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }
        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:stage")) {
            return forbidden();
        }

        String deploymentCode = request.pathParam("deploymentCode");
        if (!isDeploymentCode(deploymentCode)) {
            return badRequest("invalid_deployment_code", "A valid Stage deployment code is required.");
        }

        StageRecoveryRequest input;
        try {
            input = request.json(StageRecoveryRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_recovery_request", "A JSON recovery confirmation is required.");
        }
        if (input == null || !deploymentCode.equals(input.confirmDeploymentCode())) {
            return badRequest("recovery_confirmation_mismatch", "confirmDeploymentCode must exactly match the deployment code in the URL.");
        }

        ProjectInfo project;
        try {
            project = requireProject(projectCode);
        } catch (IllegalArgumentException exception) {
            return notFound("project_not_found");
        }

        List<Map<String, Object>> rows;
        try {
            rows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentId, DeploymentCode, TargetEnvironment,
                           TargetVersion, Status
                    FROM Deployments.Deployments
                    WHERE ProjectId = ? AND DeploymentCode = ?
                    """,
                    project.projectId(),
                    deploymentCode
            );
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Could not load interrupted Stage deployment.", exception);
            return internalError("stage_recovery_read_failed");
        }
        if (rows.isEmpty()) {
            return notFound("deployment_not_found");
        }

        Map<String, Object> deployment = rows.get(0);
        if (!"STAGE".equalsIgnoreCase(stringValue(column(deployment, "TargetEnvironment")))) {
            return conflict("unsupported_target_environment", Map.of(
                    "message", "This recovery endpoint only accepts Stage deployments."
            ));
        }
        String state = stringValue(column(deployment, "Status"));
        String recordedTargetVersion = stringValue(column(deployment, "TargetVersion"));
        boolean recoverableRunning = "RUNNING".equalsIgnoreCase(state);
        boolean recoverableFailedRollback = "FAILED".equalsIgnoreCase(state)
                && recordedTargetVersion != null
                && !recordedTargetVersion.isBlank();
        if (!recoverableRunning && !recoverableFailedRollback) {
            return conflict("deployment_not_recoverable", Map.of(
                    "status", state == null ? "UNKNOWN" : state,
                    "message", "Recovery accepts interrupted RUNNING executions and failed rollback records whose target release was recorded."
            ));
        }

        long deploymentId = toLong(column(deployment, "DeploymentId"));
        ReentrantLock lock = deploymentLocks.computeIfAbsent(deploymentId, ignored -> new ReentrantLock());
        if (!lock.tryLock()) {
            return conflict("deployment_execution_in_progress", Map.of(
                    "message", "This deployment is still being processed by the current application instance."
            ));
        }
        ReentrantLock projectLock = projectStageLocks.computeIfAbsent(
                project.projectId(),
                ignored -> new ReentrantLock()
        );
        if (!projectLock.tryLock()) {
            lock.unlock();
            return conflict("project_stage_operation_in_progress", Map.of(
                    "message", "Another Stage deployment operation is currently changing this project's active release pointer."
            ));
        }

        try {
            List<Map<String, Object>> currentRows = database.querySystem(
                    1,
                    """
                    SELECT Status, TargetEnvironment, TargetVersion
                    FROM Deployments.Deployments
                    WHERE DeploymentId = ? AND ProjectId = ?
                    """,
                    deploymentId,
                    project.projectId()
            );
            String currentState = currentRows.isEmpty()
                    ? null : stringValue(column(currentRows.get(0), "Status"));
            String currentTargetVersion = currentRows.isEmpty()
                    ? null : stringValue(column(currentRows.get(0), "TargetVersion"));
            boolean currentRecoverable = "RUNNING".equalsIgnoreCase(currentState)
                    || ("FAILED".equalsIgnoreCase(currentState)
                    && currentTargetVersion != null && !currentTargetVersion.isBlank());
            if (!currentRecoverable
                    || !"STAGE".equalsIgnoreCase(stringValue(column(currentRows.get(0), "TargetEnvironment")))) {
                return conflict("deployment_state_changed", Map.of(
                        "message", "The deployment is no longer an interrupted Stage execution. Refresh its details."
                ));
            }

            String releaseCode = currentTargetVersion;
            if (releaseCode == null || releaseCode.isBlank()) {
                releaseCode = deploymentCode;
            }
            List<SnapshotArtifact> snapshot = loadDeploymentSnapshot(project, deploymentId);
            Map<String, Object> integrity = inspectStageRelease(
                    project,
                    deploymentId,
                    releaseCode,
                    "RUNNING",
                    snapshot
            );
            Path stageRoot = stageRoot(project);
            Path releasesRoot = stageRoot.resolve("releases").normalize();
            String activeDeployment;
            boolean pointerStrictlyValid = true;
            try {
                activeDeployment = readActiveDeployment(stageRoot, releasesRoot);
            } catch (IOException exception) {
                pointerStrictlyValid = false;
                Path pointer = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE);
                if (Files.isSymbolicLink(pointer)
                        || (Files.exists(pointer, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isRegularFile(pointer, LinkOption.NOFOLLOW_LINKS))) {
                    return conflict("stage_pointer_unsafe", Map.of(
                            "message", "The active pointer is a symbolic link or non-regular filesystem entry and must be repaired manually.",
                            "integrity", integrity
                    ));
                }
                try {
                    activeDeployment = readActiveDeploymentRawForRecovery(stageRoot);
                } catch (IOException readException) {
                    return conflict("stage_pointer_unreadable", Map.of(
                            "message", safeExecutionMessage(readException),
                            "integrity", integrity
                    ));
                }
            }
            if (pointerStrictlyValid
                    && activeDeployment != null
                    && !activeDeployment.equals(releaseCode)) {
                if ("RUNNING".equalsIgnoreCase(currentState)) {
                    String error = "A different valid Stage release is selected. The interrupted deployment was not allowed to replace it.";
                    markDeploymentFailed(deploymentId, error);
                    cleanupDeploymentTemporaryDirectories(releasesRoot, deploymentId);
                    auditRecovery(session, project, deploymentCode, "FAILED_COMPETING_RELEASE_ACTIVE", integrity);
                    return HTTP.Response.json(200, Map.of(
                            "success", true,
                            "recoveryOutcome", "MARKED_FAILED",
                            "deploymentCode", deploymentCode,
                            "status", "FAILED",
                            "activeDeployment", activeDeployment,
                            "activePointerChanged", false,
                            "integrity", integrity,
                            "message", "A different valid Stage release remains active. The interrupted plan was marked FAILED without changing the active pointer. Create a fresh plan if this snapshot is still required."
                    ));
                }
                return conflict("another_stage_release_active", Map.of(
                        "activeDeployment", activeDeployment,
                        "recoveryRelease", releaseCode,
                        "message", "A different valid Stage release is active. Recovery will not overwrite it."
                ));
            }
            boolean contentIntact = Boolean.TRUE.equals(integrity.get("contentIntact"));
            if ("FAILED".equalsIgnoreCase(currentState)
                    && !releaseCode.equals(activeDeployment)) {
                return conflict("failed_rollback_release_not_active", Map.of(
                        "activeDeployment", activeDeployment == null ? "" : activeDeployment,
                        "releaseCode", releaseCode,
                        "message", "A failed rollback can only be reconciled when its recorded target release is already the selected Stage release."
                ));
            }

            if (!contentIntact) {
                // If this incomplete release is already selected, refusing to
                // change the pointer is safer than guessing at a fallback.
                if (releaseCode.equals(activeDeployment)) {
                    return conflict("active_release_invalid_requires_rollback", Map.of(
                            "message", "The interrupted release is active but failed integrity checks. Select a separately verified earlier Stage release with the rollback endpoint.",
                            "integrity", integrity
                    ));
                }
                String error = "Interrupted Stage release failed integrity verification. It was not selected.";
                if ("RUNNING".equalsIgnoreCase(currentState)) {
                    markDeploymentFailed(deploymentId, error);
                }
                cleanupDeploymentTemporaryDirectories(releasesRoot, deploymentId);
                auditRecovery(session, project, deploymentCode, "FAILED_INCOMPLETE_RELEASE", integrity);
                return HTTP.Response.json(200, Map.of(
                        "success", true,
                        "recoveryOutcome", "MARKED_FAILED",
                        "deploymentCode", deploymentCode,
                        "status", "FAILED",
                        "activeDeployment", activeDeployment == null ? "" : activeDeployment,
                        "activePointerChanged", false,
                        "integrity", integrity,
                        "message", "The incomplete release was not activated. Deployment state was reconciled to FAILED."
                ));
            }

            String previousActive = activeDeployment;
            boolean pointerChanged = false;
            try {
                if (!releaseCode.equals(activeDeployment)) {
                    pointerChanged = true;
                    writeActiveDeployment(stageRoot, releaseCode);
                }

                String finalReleaseCode = releaseCode;
                database.transactionSystem(transaction -> {
                    int stepUpdated = transaction.update(
                            """
                            UPDATE Deployments.DeploymentSteps
                            SET Status = N'SUCCEEDED',
                                CompletedAt = SYSUTCDATETIME(),
                                ErrorSummary = NULL,
                                OutputSummary = N'Recovered after process interruption. The immutable Stage release passed manifest and checksum verification.'
                            WHERE DeploymentId = ?
                              AND StepCode = N'APPLY_STAGE_SNAPSHOT'
                              AND Status IN (N'RUNNING', N'FAILED')
                            """,
                            deploymentId
                    );
                    if (stepUpdated != 1) {
                        throw new IllegalStateException("The interrupted deployment execution step could not be reconciled.");
                    }
                    int deploymentUpdated = transaction.update(
                            """
                            UPDATE Deployments.Deployments
                            SET Status = N'SUCCEEDED',
                                TargetVersion = ?,
                                CompletedAt = SYSUTCDATETIME(),
                                ErrorSummary = NULL
                            WHERE DeploymentId = ?
                              AND ProjectId = ?
                              AND TargetEnvironment = N'STAGE'
                              AND Status IN (N'RUNNING', N'FAILED')
                            """,
                            finalReleaseCode,
                            deploymentId,
                            project.projectId()
                    );
                    if (deploymentUpdated != 1) {
                        throw new IllegalStateException("The interrupted deployment state could not be reconciled.");
                    }
                    return null;
                });

                cleanupDeploymentTemporaryDirectories(releasesRoot, deploymentId);
                auditRecovery(session, project, deploymentCode, "FINALIZED_VALID_RELEASE", integrity);
                return HTTP.Response.json(200, Map.of(
                        "success", true,
                        "recoveryOutcome", "FINALIZED",
                        "deploymentCode", deploymentCode,
                        "status", "SUCCEEDED",
                        "releaseCode", releaseCode,
                        "activeDeployment", releaseCode,
                        "activePointerChanged", pointerChanged,
                        "integrity", integrity,
                        "message", "The complete Stage release was verified and the interrupted deployment was finalized."
                ));
            } catch (RuntimeException | IOException exception) {
                if (pointerChanged) {
                    try {
                        restoreActiveDeployment(stageRoot, previousActive);
                    } catch (IOException restoreException) {
                        LOGGER.log(Level.SEVERE, "Could not restore Stage pointer after interrupted-deployment recovery failed.", restoreException);
                    }
                }
                throw exception;
            }
        } catch (RuntimeException | IOException exception) {
            LOGGER.log(Level.SEVERE, "Interrupted Stage deployment recovery failed.", exception);
            return internalError("stage_deployment_recovery_failed");
        } finally {
            projectLock.unlock();
            lock.unlock();
        }
    }

    /**
     * Creates an auditable rollback deployment record and atomically selects
     * a previously successful, independently verified Stage release.
     * Release files themselves are immutable and are not recopied.
     */
    private HTTP.Response handleRollbackStage(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }
        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:stage")) {
            return forbidden();
        }

        String sourceDeploymentCode = request.pathParam("deploymentCode");
        if (!isDeploymentCode(sourceDeploymentCode)) {
            return badRequest("invalid_deployment_code", "A valid Stage deployment code is required.");
        }

        StageRollbackRequest input;
        try {
            input = request.json(StageRollbackRequest.class);
        } catch (HTTP.HttpException exception) {
            return badRequest("invalid_rollback_request", "A JSON rollback request is required.");
        }
        if (input == null
                || !sourceDeploymentCode.equals(input.confirmDeploymentCode())
                || !isDeploymentCode(input.targetDeploymentCode())) {
            return badRequest("invalid_rollback_confirmation", "The source confirmation and target deployment code must be valid.");
        }
        String justification = input.justification() == null ? "" : input.justification().trim();
        if (justification.length() < 10 || justification.length() > 1000) {
            return badRequest("invalid_rollback_justification", "Rollback justification must contain 10 to 1000 characters.");
        }
        if (sourceDeploymentCode.equals(input.targetDeploymentCode())) {
            return badRequest("rollback_target_matches_source", "The rollback target must be a different earlier deployment.");
        }

        ProjectInfo project;
        try {
            project = requireProject(projectCode);
        } catch (IllegalArgumentException exception) {
            return notFound("project_not_found");
        }

        List<Map<String, Object>> sourceRows;
        List<Map<String, Object>> targetRows;
        try {
            sourceRows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentId, DeploymentCode, TargetEnvironment,
                           TargetVersion, Status, RequestedAt
                    FROM Deployments.Deployments
                    WHERE ProjectId = ? AND DeploymentCode = ?
                    """,
                    project.projectId(),
                    sourceDeploymentCode
            );
            targetRows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentId, DeploymentCode, TargetEnvironment,
                           TargetVersion, Status, RequestedAt
                    FROM Deployments.Deployments
                    WHERE ProjectId = ?
                      AND DeploymentCode = ?
                      AND TargetEnvironment = N'STAGE'
                      AND Status = N'SUCCEEDED'
                      AND RequestedAt < (
                          SELECT RequestedAt
                          FROM Deployments.Deployments
                          WHERE ProjectId = ? AND DeploymentCode = ?
                      )
                    """,
                    project.projectId(),
                    input.targetDeploymentCode(),
                    project.projectId(),
                    sourceDeploymentCode
            );
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Could not load Stage rollback records.", exception);
            return internalError("stage_rollback_read_failed");
        }
        if (sourceRows.isEmpty()) {
            return notFound("source_deployment_not_found");
        }
        if (targetRows.isEmpty()) {
            return conflict("rollback_target_not_previous_success", Map.of(
                    "message", "The rollback target must be an earlier successful Stage deployment in this project."
            ));
        }

        Map<String, Object> source = sourceRows.get(0);
        Map<String, Object> target = targetRows.get(0);
        if (!"STAGE".equalsIgnoreCase(stringValue(column(source, "TargetEnvironment")))) {
            return conflict("unsupported_target_environment", Map.of(
                    "message", "This rollback endpoint only operates on Stage deployments."
            ));
        }
        String sourceStatus = stringValue(column(source, "Status"));
        if (!isRollbackSourceState(sourceStatus)) {
            return conflict("source_deployment_state_not_rollbackable", Map.of(
                    "status", sourceStatus == null ? "UNKNOWN" : sourceStatus,
                    "message", "The rollback source must be a succeeded release or an interrupted/failed Stage deployment whose release is still selected."
            ));
        }

        long sourceId = toLong(column(source, "DeploymentId"));
        long targetId = toLong(column(target, "DeploymentId"));
        String sourceReleaseCode = stringValue(column(source, "TargetVersion"));
        if (sourceReleaseCode == null || sourceReleaseCode.isBlank()) {
            sourceReleaseCode = sourceDeploymentCode;
        }
        String targetReleaseCode = stringValue(column(target, "TargetVersion"));
        if (targetReleaseCode == null || targetReleaseCode.isBlank()) {
            targetReleaseCode = input.targetDeploymentCode();
        }
        if (!isDeploymentCode(sourceReleaseCode) || !isDeploymentCode(targetReleaseCode)) {
            return conflict("invalid_release_reference", Map.of(
                    "message", "One of the deployment records contains an invalid release reference."
            ));
        }
        if (sourceReleaseCode.equals(targetReleaseCode)) {
            return conflict("rollback_target_already_active", Map.of(
                    "message", "The selected rollback target already identifies the active source release."
            ));
        }

        ReentrantLock lock = deploymentLocks.computeIfAbsent(sourceId, ignored -> new ReentrantLock());
        if (!lock.tryLock()) {
            return conflict("deployment_execution_in_progress", Map.of(
                    "message", "Another request is operating on the source deployment."
            ));
        }
        ReentrantLock projectLock = projectStageLocks.computeIfAbsent(
                project.projectId(),
                ignored -> new ReentrantLock()
        );
        if (!projectLock.tryLock()) {
            lock.unlock();
            return conflict("project_stage_operation_in_progress", Map.of(
                    "message", "Another Stage deployment operation is currently changing this project's active release pointer."
            ));
        }

        String rollbackDeploymentCode = createDeploymentCode();
        long rollbackDeploymentId = 0L;
        String previousPointer = null;
        boolean pointerSwitched = false;
        boolean finalized = false;
        try {
            Path stageRoot = stageRoot(project);
            Path releasesRoot = stageRoot.resolve("releases").normalize();
            boolean pointerStrictlyValid = true;
            try {
                previousPointer = readActiveDeployment(stageRoot, releasesRoot);
            } catch (IOException pointerException) {
                pointerStrictlyValid = false;
                Path pointer = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE);
                if (Files.isSymbolicLink(pointer)
                        || (Files.exists(pointer, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isRegularFile(pointer, LinkOption.NOFOLLOW_LINKS))) {
                    return conflict("stage_pointer_unsafe", Map.of(
                            "message", "The Stage active pointer is a symbolic link or non-regular filesystem entry and cannot be safely replaced."
                    ));
                }
                previousPointer = readActiveDeploymentRawForRecovery(stageRoot);
            }
            if (pointerStrictlyValid && previousPointer != null && !sourceReleaseCode.equals(previousPointer)) {
                return conflict("source_release_not_active", Map.of(
                        "activeDeployment", previousPointer == null ? "" : previousPointer,
                        "sourceRelease", sourceReleaseCode,
                        "message", "The rollback source must be the Stage release currently selected by ACTIVE_DEPLOYMENT."
                ));
            }

            List<Map<String, Object>> latestSourceRows = database.querySystem(
                    1,
                    """
                    SELECT Status, TargetEnvironment, TargetVersion
                    FROM Deployments.Deployments
                    WHERE DeploymentId = ? AND ProjectId = ?
                    """,
                    sourceId,
                    project.projectId()
            );
            if (latestSourceRows.isEmpty()
                    || !isRollbackSourceState(stringValue(column(latestSourceRows.get(0), "Status")))) {
                return conflict("source_deployment_state_changed", Map.of(
                        "message", "The source deployment changed state before rollback. Refresh history."
                ));
            }

            List<SnapshotArtifact> targetSnapshot = loadDeploymentSnapshot(project, targetId);
            Map<String, Object> targetIntegrity = inspectStageRelease(
                    project,
                    targetId,
                    targetReleaseCode,
                    "SUCCEEDED",
                    targetSnapshot
            );
            if (!Boolean.TRUE.equals(targetIntegrity.get("contentIntact"))) {
                return conflict("rollback_target_integrity_failed", Map.of(
                        "message", "The previous Stage release failed manifest or checksum verification and cannot be selected.",
                        "integrity", targetIntegrity
                ));
            }

            String targetReleaseCodeForInsert = targetReleaseCode;
            rollbackDeploymentId = database.transactionSystem(transaction -> {
                List<Map<String, Object>> inserted = transaction.query(
                        1,
                        """
                        INSERT INTO Deployments.Deployments
                        (
                            ProjectId, DeploymentCode, TargetEnvironment, TargetVersion,
                            Status, RequestedBy, RequestedAt, StartedAt, RollbackOfDeploymentId
                        )
                        OUTPUT INSERTED.DeploymentId AS DeploymentId
                        VALUES (?, ?, N'STAGE', ?, N'RUNNING', CAST(? AS INT),
                                SYSUTCDATETIME(), SYSUTCDATETIME(), ?)
                        """,
                        project.projectId(),
                        rollbackDeploymentCode,
                        targetReleaseCodeForInsert,
                        session.userId(),
                        sourceId
                );
                if (inserted.isEmpty()) {
                    throw new IllegalStateException("SQL Server did not return the rollback deployment identifier.");
                }
                long newId = toLong(column(inserted.get(0), "DeploymentId"));
                int copiedArtifacts = transaction.update(
                        """
                        INSERT INTO Deployments.DeploymentArtifacts
                        (DeploymentId, ArtifactVersionId, IsRequired)
                        SELECT ?, ArtifactVersionId, IsRequired
                        FROM Deployments.DeploymentArtifacts
                        WHERE DeploymentId = ?
                        """,
                        newId,
                        targetId
                );
                if (copiedArtifacts != targetSnapshot.size()) {
                    throw new IllegalStateException("The rollback artifact snapshot could not be copied completely.");
                }

                insertStep(
                        transaction,
                        newId,
                        1,
                        "PREFLIGHT",
                        "Verify previous Stage release",
                        "SUCCEEDED",
                        "The selected previous deployment passed manifest, snapshot and SHA-256 file verification. Justification: " + justification,
                        true
                );
                insertStep(
                        transaction,
                        newId,
                        2,
                        "CAPTURE_ACTIVE_ARTIFACTS",
                        "Capture restored artifact versions",
                        "SUCCEEDED",
                        "Copied " + copiedArtifacts + " immutable artifact-version references from the verified rollback target.",
                        true
                );
                transaction.update(
                        """
                        INSERT INTO Deployments.DeploymentSteps
                        (DeploymentId, StepOrder, StepCode, StepName, Status, StartedAt, OutputSummary)
                        VALUES (?, 3, N'APPLY_STAGE_SNAPSHOT', N'Restore previous Stage release pointer',
                                N'RUNNING', SYSUTCDATETIME(), N'Waiting for atomic Stage pointer replacement.')
                        """,
                        newId
                );
                return newId;
            });

            pointerSwitched = true;
            writeActiveDeployment(stageRoot, targetReleaseCode);

            long finalRollbackDeploymentId = rollbackDeploymentId;
            String finalTargetReleaseCode = targetReleaseCode;
            database.transactionSystem(transaction -> {
                transaction.update(
                        """
                        UPDATE Deployments.DeploymentSteps
                        SET Status = N'CANCELLED',
                            CompletedAt = SYSUTCDATETIME(),
                            ErrorSummary = N'The interrupted or failed Stage execution was superseded by an explicit rollback.'
                        WHERE DeploymentId = ?
                          AND Status IN (N'PENDING', N'RUNNING')
                        """,
                        sourceId
                );
                int sourceUpdated = transaction.update(
                        """
                        UPDATE Deployments.Deployments
                        SET Status = N'ROLLED_BACK'
                        WHERE DeploymentId = ?
                          AND ProjectId = ?
                          AND TargetEnvironment = N'STAGE'
                          AND Status IN (N'SUCCEEDED', N'RUNNING', N'FAILED')
                        """,
                        sourceId,
                        project.projectId()
                );
                if (sourceUpdated != 1) {
                    throw new IllegalStateException("The source deployment could not be marked ROLLED_BACK.");
                }
                int stepUpdated = transaction.update(
                        """
                        UPDATE Deployments.DeploymentSteps
                        SET Status = N'SUCCEEDED',
                            CompletedAt = SYSUTCDATETIME(),
                            OutputSummary = N'ACTIVE_DEPLOYMENT atomically switched to the verified previous immutable Stage release.',
                            ErrorSummary = NULL
                        WHERE DeploymentId = ?
                          AND StepCode = N'APPLY_STAGE_SNAPSHOT'
                          AND Status = N'RUNNING'
                        """,
                        finalRollbackDeploymentId
                );
                if (stepUpdated != 1) {
                    throw new IllegalStateException("The rollback execution step could not be completed.");
                }
                int rollbackUpdated = transaction.update(
                        """
                        UPDATE Deployments.Deployments
                        SET Status = N'SUCCEEDED',
                            TargetVersion = ?,
                            CompletedAt = SYSUTCDATETIME(),
                            ErrorSummary = NULL
                        WHERE DeploymentId = ?
                          AND ProjectId = ?
                          AND TargetEnvironment = N'STAGE'
                          AND Status = N'RUNNING'
                        """,
                        finalTargetReleaseCode,
                        finalRollbackDeploymentId,
                        project.projectId()
                );
                if (rollbackUpdated != 1) {
                    throw new IllegalStateException("The rollback deployment could not be finalized.");
                }
                return null;
            });
            finalized = true;

            try {
                auditLog.record(
                        AuditLog.Severity.WARNING,
                        "DEPLOYMENT",
                        "STAGE_DEPLOYMENT_ROLLED_BACK",
                        session.userId(),
                        actorName(session),
                        project.code(),
                        "DEPLOYMENT",
                        rollbackDeploymentCode,
                        "SUCCESS",
                        session.sourceIp(),
                        null,
                        Map.of(
                                "sourceDeploymentCode", sourceDeploymentCode,
                                "restoredDeploymentCode", targetReleaseCode,
                                "rollbackDeploymentId", rollbackDeploymentId,
                                "justification", justification
                        )
                );
            } catch (RuntimeException auditException) {
                LOGGER.log(Level.WARNING, "Stage rollback succeeded but its audit event could not be queued.", auditException);
            }

            Map<String, Object> responseBody = new LinkedHashMap<>();
            responseBody.put("success", true);
            responseBody.put("rollbackDeploymentId", rollbackDeploymentId);
            responseBody.put("rollbackDeploymentCode", rollbackDeploymentCode);
            responseBody.put("rolledBackDeploymentCode", sourceDeploymentCode);
            responseBody.put("restoredDeploymentCode", targetReleaseCode);
            responseBody.put("targetEnvironment", "STAGE");
            responseBody.put("status", "SUCCEEDED");
            responseBody.put("activePointer", "stage/" + ACTIVE_DEPLOYMENT_FILE);
            responseBody.put("activeDeployment", targetReleaseCode);
            responseBody.put("artifactCount", targetSnapshot.size());
            responseBody.put("message", "The Stage pointer was atomically restored to the earlier verified immutable release. A rollback deployment record was created.");
            return HTTP.Response.json(200, responseBody);
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(Level.SEVERE, "Stage rollback failed for " + sourceDeploymentCode + ".", exception);
            boolean pointerRestored = true;
            if (pointerSwitched && !finalized) {
                try {
                    restoreActiveDeployment(stageRoot(project), previousPointer);
                } catch (IOException restoreException) {
                    pointerRestored = false;
                    LOGGER.log(Level.SEVERE, "Could not restore the pre-rollback Stage pointer.", restoreException);
                }
            }
            if (rollbackDeploymentId > 0 && !finalized) {
                markDeploymentFailed(rollbackDeploymentId, safeExecutionMessage(exception));
            }
            return HTTP.Response.json(500, Map.of(
                    "success", false,
                    "error", "stage_rollback_failed",
                    "rollbackDeploymentCode", rollbackDeploymentCode,
                    "pointerRestored", pointerRestored,
                    "message", "Stage rollback failed. Inspect deployment details and server logs before retrying."
            ));
        } finally {
            projectLock.unlock();
            lock.unlock();
        }
    }

    /** Builds the read-only integrity report for one immutable Stage release. */
    private Map<String, Object> inspectStageRelease(
            ProjectInfo project,
            long deploymentId,
            String releaseCode,
            String databaseStatus,
            List<SnapshotArtifact> snapshot
    ) {
        List<Map<String, Object>> issues = new ArrayList<>();
        List<Map<String, Object>> artifactReports = new ArrayList<>();
        int totalFiles = 0;
        long totalBytes = 0;
        int manifestFormat = 0;
        boolean manifestParsed = false;

        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectsRoot.resolve(project.code()).normalize();
        Path stageRoot = projectRoot.resolve("stage").normalize();
        Path releasesRoot = stageRoot.resolve("releases").normalize();
        Path releaseRoot = releasesRoot.resolve(releaseCode).normalize();
        Path manifestPath = releaseRoot.resolve("deployment-manifest.json");
        Path artifactsRoot = releaseRoot.resolve("artifacts");

        if (!isDeploymentCode(releaseCode)) {
            addIntegrityIssue(issues, "invalid_release_code", "The release code is invalid.", null);
        }
        if (!projectRoot.startsWith(projectsRoot)
                || !stageRoot.startsWith(projectRoot)
                || !releasesRoot.startsWith(stageRoot)
                || !releaseRoot.startsWith(releasesRoot)) {
            addIntegrityIssue(issues, "unsafe_release_path", "The release path escapes its project directory.", null);
        }
        if (Files.isSymbolicLink(projectsRoot)
                || Files.isSymbolicLink(projectRoot)
                || Files.isSymbolicLink(stageRoot)
                || Files.isSymbolicLink(releasesRoot)
                || Files.isSymbolicLink(releaseRoot)) {
            addIntegrityIssue(issues, "symbolic_link_detected", "A symbolic link exists in the Stage release path.", null);
        }
        if (!Files.isDirectory(releaseRoot, LinkOption.NOFOLLOW_LINKS)) {
            addIntegrityIssue(issues, "release_directory_missing", "The immutable Stage release directory does not exist.", null);
        }

        Map<String, Object> manifest = null;
        if (Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)
                && !Files.isSymbolicLink(manifestPath)) {
            try {
                long manifestSize = Files.size(manifestPath);
                if (manifestSize > MAX_MANIFEST_BYTES) {
                    addIntegrityIssue(issues, "manifest_too_large", "The deployment manifest exceeds the verification size limit.", null);
                } else {
                    manifest = MANIFEST_JSON.readValue(
                            Files.readString(manifestPath, StandardCharsets.UTF_8),
                            new TypeReference<Map<String, Object>>() {}
                    );
                    manifestParsed = manifest != null;
                }
            } catch (IOException | RuntimeException exception) {
                addIntegrityIssue(issues, "manifest_unreadable", "The deployment manifest could not be parsed: " + safeExecutionMessage(exception), null);
            }
        } else {
            addIntegrityIssue(issues, "manifest_missing", "The deployment manifest is missing or is not a regular file.", null);
        }

        Set<String> expectedRoots = new HashSet<>();
        Map<String, SnapshotArtifact> expected = new LinkedHashMap<>();
        for (SnapshotArtifact item : snapshot) {
            expected.put(item.key(), item);
        }
        if (snapshot.isEmpty()) {
            addIntegrityIssue(issues, "snapshot_empty", "The deployment has no captured artifact versions.", null);
        }

        Map<String, Map<String, Object>> manifestEntries = new LinkedHashMap<>();
        if (manifest != null) {
            manifestFormat = safeInt(manifest.get("formatVersion"), 0);
            if (manifestFormat < 1 || manifestFormat > 2) {
                addIntegrityIssue(issues, "manifest_format_unsupported", "The deployment manifest format is unsupported.", null);
            }
            if (!project.code().equals(stringValue(manifest.get("projectCode")))) {
                addIntegrityIssue(issues, "manifest_project_mismatch", "The manifest project code does not match the requested project.", null);
            }
            if (!releaseCode.equals(stringValue(manifest.get("deploymentCode")))) {
                addIntegrityIssue(issues, "manifest_deployment_mismatch", "The manifest deployment code does not match the selected release.", null);
            }
            if (!"STAGE".equalsIgnoreCase(stringValue(manifest.get("targetEnvironment")))) {
                addIntegrityIssue(issues, "manifest_environment_mismatch", "The manifest does not identify the STAGE environment.", null);
            }

            Object rawArtifacts = manifest.get("artifacts");
            if (!(rawArtifacts instanceof List<?> manifestArtifacts)) {
                addIntegrityIssue(issues, "manifest_artifacts_missing", "The manifest artifact list is missing or invalid.", null);
            } else {
                for (Object rawArtifact : manifestArtifacts) {
                    if (!(rawArtifact instanceof Map<?, ?> rawMap)) {
                        addIntegrityIssue(issues, "manifest_artifact_invalid", "A manifest artifact entry is invalid.", null);
                        continue;
                    }
                    Map<String, Object> artifact = castStringMap(rawMap);
                    String kindId = stringValue(artifact.get("kind"));
                    String name = stringValue(artifact.get("name"));
                    String version = stringValue(artifact.get("version"));
                    if (kindId == null || name == null || version == null) {
                        addIntegrityIssue(issues, "manifest_artifact_identity_invalid", "A manifest artifact is missing kind, name or version.", null);
                        continue;
                    }
                    String key = kindId + "|" + name + "|" + version;
                    if (manifestEntries.putIfAbsent(key, artifact) != null) {
                        addIntegrityIssue(issues, "manifest_artifact_duplicate", "The manifest contains a duplicate artifact entry.", key);
                    }
                    if (!expected.containsKey(key)) {
                        addIntegrityIssue(issues, "manifest_artifact_unexpected", "The manifest includes an artifact outside the SQL deployment snapshot.", key);
                    }
                }
            }
        }

        if (manifestParsed) {
            for (SnapshotArtifact item : snapshot) {
                String key = item.key();
                Map<String, Object> manifestArtifact = manifestEntries.get(key);
                if (manifestArtifact == null) {
                    if (item.required()) {
                        addIntegrityIssue(issues, "manifest_artifact_missing", "A required captured artifact is missing from the manifest.", key);
                    }
                    continue;
                }
                if (toManifestBoolean(manifestArtifact.get("required")) != item.required()) {
                    addIntegrityIssue(issues, "manifest_required_mismatch", "The manifest required flag does not match the SQL snapshot.", key);
                }

                ArtifactStore.ArtifactKind kind;
                try {
                    kind = ArtifactStore.ArtifactKind.fromId(item.kind());
                } catch (RuntimeException exception) {
                    addIntegrityIssue(issues, "artifact_kind_invalid", "The snapshot contains an unsupported artifact kind.", key);
                    continue;
                }

                Path artifactRoot = artifactsRoot.resolve(kind.directory())
                        .resolve(item.name())
                        .resolve(item.version())
                        .normalize();
                if (!artifactRoot.startsWith(artifactsRoot.normalize())) {
                    addIntegrityIssue(issues, "artifact_path_unsafe", "An artifact release path escapes the artifacts directory.", key);
                    continue;
                }
                expectedRoots.add(artifactRoot.toString());
                if (!Files.isDirectory(artifactRoot, LinkOption.NOFOLLOW_LINKS)) {
                    addIntegrityIssue(issues, "artifact_directory_missing", "The captured artifact directory is missing.", key);
                    continue;
                }
                try {
                    ensureNoSymbolicLinkBetween(artifactsRoot, artifactRoot);
                    List<Path> files;
                    try (Stream<Path> paths = Files.walk(artifactRoot)) {
                        files = paths.filter(path -> !path.equals(artifactRoot))
                                .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                                .sorted(Comparator.comparing(
                                        (Path path) -> artifactRoot.relativize(path).toString(),
                                        String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())
                                ))
                                .toList();
                    }

                    MessageDigest aggregateDigest = sha256Digest();
                    Map<String, Map<String, Object>> actualFiles = new LinkedHashMap<>();
                    long artifactBytes = 0L;
                    for (Path file : files) {
                        if (Files.isSymbolicLink(file)) {
                            addIntegrityIssue(issues, "artifact_file_symlink", "A source file is a symbolic link.", key);
                            continue;
                        }
                        String relative = artifactRoot.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
                        safeResolveSourcePath(artifactRoot, relative);
                        MessageDigest fileDigest = sha256Digest();
                        aggregateDigest.update(relative.getBytes(StandardCharsets.UTF_8));
                        aggregateDigest.update((byte) 0);
                        long fileBytes = 0L;
                        try (var stream = Files.newInputStream(file)) {
                            byte[] buffer = new byte[8192];
                            int read;
                            while ((read = stream.read(buffer)) != -1) {
                                fileDigest.update(buffer, 0, read);
                                aggregateDigest.update(buffer, 0, read);
                                fileBytes += read;
                                artifactBytes += read;
                                totalBytes += read;
                                if (totalBytes > MAX_EXECUTION_BYTES) {
                                    throw new IOException("The Stage release exceeds the 512 MiB integrity verification limit.");
                                }
                            }
                        }
                        Map<String, Object> fileInfo = new LinkedHashMap<>();
                        fileInfo.put("sizeBytes", fileBytes);
                        fileInfo.put("sha256", HexFormat.of().formatHex(fileDigest.digest()));
                        actualFiles.put(relative, fileInfo);
                    }
                    totalFiles += actualFiles.size();

                    int declaredFileCount = safeInt(manifestArtifact.get("fileCount"), -1);
                    long declaredArtifactBytes = safeLong(manifestArtifact.get("totalBytes"), -1L);
                    String declaredAggregateHash = stringValue(manifestArtifact.get("sha256"));
                    String actualAggregateHash = HexFormat.of().formatHex(aggregateDigest.digest());
                    if (declaredFileCount != actualFiles.size()) {
                        addIntegrityIssue(issues, "artifact_file_count_mismatch", "The artifact file count differs from the manifest.", key);
                    }
                    if (declaredArtifactBytes != artifactBytes) {
                        addIntegrityIssue(issues, "artifact_size_mismatch", "The artifact byte count differs from the manifest.", key);
                    }
                    if (declaredAggregateHash == null || !declaredAggregateHash.equalsIgnoreCase(actualAggregateHash)) {
                        addIntegrityIssue(issues, "artifact_checksum_mismatch", "The aggregate artifact SHA-256 checksum does not match.", key);
                    }

                    if (manifestFormat >= 2) {
                        Object rawFiles = manifestArtifact.get("files");
                        Map<String, Map<String, Object>> declaredFiles = new LinkedHashMap<>();
                        if (!(rawFiles instanceof List<?> fileEntries)) {
                            addIntegrityIssue(issues, "manifest_file_checksums_missing", "The format-2 manifest has no per-file checksum list.", key);
                        } else {
                            for (Object rawFile : fileEntries) {
                                if (!(rawFile instanceof Map<?, ?> rawFileMap)) {
                                    addIntegrityIssue(issues, "manifest_file_entry_invalid", "A per-file checksum entry is invalid.", key);
                                    continue;
                                }
                                Map<String, Object> fileEntry = castStringMap(rawFileMap);
                                String path = stringValue(fileEntry.get("path"));
                                if (path == null || path.isBlank() || declaredFiles.putIfAbsent(path, fileEntry) != null) {
                                    addIntegrityIssue(issues, "manifest_file_path_invalid", "A per-file manifest path is missing or duplicated.", key);
                                }
                            }
                        }
                        if (!declaredFiles.keySet().equals(actualFiles.keySet())) {
                            addIntegrityIssue(issues, "artifact_file_set_mismatch", "The actual source file paths differ from the per-file manifest.", key);
                        }
                        for (Map.Entry<String, Map<String, Object>> actual : actualFiles.entrySet()) {
                            Map<String, Object> declared = declaredFiles.get(actual.getKey());
                            if (declared == null) {
                                continue;
                            }
                            long declaredSize = safeLong(declared.get("sizeBytes"), -1L);
                            String declaredHash = stringValue(declared.get("sha256"));
                            if (declaredSize != toLong(actual.getValue().get("sizeBytes"))) {
                                addIntegrityIssue(issues, "file_size_mismatch", "A source file size differs from its manifest entry.", key + "/" + actual.getKey());
                            }
                            if (declaredHash == null || !declaredHash.equalsIgnoreCase(stringValue(actual.getValue().get("sha256")))) {
                                addIntegrityIssue(issues, "file_checksum_mismatch", "A source file SHA-256 checksum differs from its manifest entry.", key + "/" + actual.getKey());
                            }
                        }
                    }

                    Map<String, Object> artifactReport = new LinkedHashMap<>();
                    artifactReport.put("kind", item.kind());
                    artifactReport.put("name", item.name());
                    artifactReport.put("version", item.version());
                    artifactReport.put("fileCount", actualFiles.size());
                    artifactReport.put("totalBytes", artifactBytes);
                    artifactReport.put("sha256Valid", declaredAggregateHash != null && declaredAggregateHash.equalsIgnoreCase(actualAggregateHash));
                    artifactReports.add(artifactReport);
                } catch (IOException | RuntimeException exception) {
                    addIntegrityIssue(issues, "artifact_verification_error", safeExecutionMessage(exception), key);
                }
            }
        }

        if (manifest != null) {
            for (String key : manifestEntries.keySet()) {
                if (!expected.containsKey(key)) {
                    // Already reported above; this additional pass intentionally does not duplicate it.
                    continue;
                }
            }
        }

        if (Files.isDirectory(artifactsRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(artifactsRoot)) {
            try (Stream<Path> paths = Files.walk(artifactsRoot)) {
                for (Path path : paths.toList()) {
                    if (Files.isSymbolicLink(path)) {
                        addIntegrityIssue(issues, "artifacts_tree_symlink", "A symbolic link exists in the release artifact tree.", artifactsRoot.relativize(path).toString());
                        continue;
                    }
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        continue;
                    }
                    boolean belongsToExpectedArtifact = false;
                    for (String rootText : expectedRoots) {
                        if (path.toAbsolutePath().normalize().startsWith(Path.of(rootText).toAbsolutePath().normalize())) {
                            belongsToExpectedArtifact = true;
                            break;
                        }
                    }
                    if (!belongsToExpectedArtifact) {
                        addIntegrityIssue(issues, "untracked_release_file", "The release contains a file outside the captured artifact snapshot.", artifactsRoot.relativize(path).toString());
                    }
                }
            } catch (IOException exception) {
                addIntegrityIssue(issues, "artifacts_tree_unreadable", safeExecutionMessage(exception), null);
            }
        } else {
            addIntegrityIssue(issues, "artifacts_directory_missing", "The release artifacts directory is missing or unsafe.", null);
        }

        if (Files.isDirectory(releaseRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(releaseRoot)) {
            try (Stream<Path> entries = Files.list(releaseRoot)) {
                for (Path entry : entries.toList()) {
                    String name = entry.getFileName().toString();
                    if (!name.equals("deployment-manifest.json") && !name.equals("artifacts")) {
                        addIntegrityIssue(issues, "unexpected_release_entry", "The release root contains an unexpected entry.", name);
                    }
                }
            } catch (IOException exception) {
                addIntegrityIssue(issues, "release_directory_unreadable", safeExecutionMessage(exception), null);
            }
        }

        String activeDeployment = null;
        boolean pointerReadable = true;
        try {
            activeDeployment = readActiveDeployment(stageRoot, releasesRoot);
        } catch (IOException exception) {
            pointerReadable = false;
            addIntegrityIssue(issues, "active_pointer_invalid", safeExecutionMessage(exception), null);
        }

        boolean contentIntact = issues.stream().noneMatch(issue ->
                "active_pointer_invalid".equals(stringValue(issue.get("code")))
        );
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("success", true);
        report.put("contentIntact", contentIntact);
        report.put("intact", issues.isEmpty());
        report.put("manifestValid", manifestParsed && issues.stream().noneMatch(issue -> {
            String code = stringValue(issue.get("code"));
            return code != null && (code.startsWith("manifest_") || code.equals("artifact_checksum_mismatch")
                    || code.equals("artifact_file_count_mismatch") || code.equals("artifact_size_mismatch")
                    || code.equals("file_checksum_mismatch") || code.equals("file_size_mismatch")
                    || code.equals("artifact_file_set_mismatch"));
        }));
        report.put("manifestFormatVersion", manifestFormat);
        report.put("databaseStatus", databaseStatus);
        report.put("activeDeployment", activeDeployment == null ? "" : activeDeployment);
        report.put("activePointerReadable", pointerReadable);
        report.put("activePointerMatches", releaseCode.equals(activeDeployment));
        report.put("snapshotArtifactCount", snapshot.size());
        report.put("verifiedArtifactCount", artifactReports.size());
        report.put("verifiedFileCount", totalFiles);
        report.put("verifiedBytes", totalBytes);
        report.put("artifacts", artifactReports);
        report.put("issueCount", issues.size());
        report.put("issues", issues);
        report.put("verifiedAt", Instant.now().toString());
        return report;
    }

    private static void addIntegrityIssue(
            List<Map<String, Object>> issues,
            String code,
            String message,
            String artifact
    ) {
        Map<String, Object> issue = new LinkedHashMap<>();
        issue.put("code", code);
        issue.put("message", message);
        if (artifact != null) {
            issue.put("artifact", artifact);
        }
        issues.add(issue);
    }

    private static Map<String, Object> castStringMap(Map<?, ?> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() instanceof String key) {
                result.put(key, entry.getValue());
            }
        }
        return result;
    }

    private static int safeInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(value.toString());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static long safeLong(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? fallback : Long.parseLong(value.toString());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static boolean toManifestBoolean(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && Boolean.parseBoolean(value.toString());
    }

    private static boolean isDeploymentCode(String code) {
        return code != null && code.matches("STG-[A-Z0-9-]{10,70}");
    }

    private static boolean isRollbackSourceState(String status) {
        return "SUCCEEDED".equalsIgnoreCase(status)
                || "RUNNING".equalsIgnoreCase(status)
                || "FAILED".equalsIgnoreCase(status);
    }

    private Path stageRoot(ProjectInfo project) {
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectsRoot.resolve(project.code()).normalize();
        Path resolvedStageRoot = projectRoot.resolve("stage").normalize();
        if (!projectRoot.startsWith(projectsRoot) || !resolvedStageRoot.startsWith(projectRoot)) {
            throw new IllegalArgumentException("The project Stage path escapes the projects directory.");
        }
        return resolvedStageRoot;
    }

    private void cleanupDeploymentTemporaryDirectories(Path releasesRoot, long deploymentId) {
        if (releasesRoot == null || !Files.isDirectory(releasesRoot, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(releasesRoot)) {
            return;
        }
        String prefix = ".deploy-" + deploymentId + "-";
        try (Stream<Path> paths = Files.list(releasesRoot)) {
            for (Path path : paths.filter(item -> item.getFileName().toString().startsWith(prefix)).toList()) {
                deleteTreeQuietly(path);
            }
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING, "Could not clean temporary Stage deployment directories.", exception);
        }
    }

    private void auditRecovery(
            Session session,
            ProjectInfo project,
            String deploymentCode,
            String outcome,
            Map<String, Object> integrity
    ) {
        try {
            auditLog.record(
                    AuditLog.Severity.WARNING,
                    "DEPLOYMENT",
                    "STAGE_DEPLOYMENT_RECOVERY",
                    session.userId(),
                    actorName(session),
                    project.code(),
                    "DEPLOYMENT",
                    deploymentCode,
                    outcome,
                    session.sourceIp(),
                    null,
                    Map.of(
                            "outcome", outcome,
                            "integrity", integrity
                    )
            );
        } catch (RuntimeException auditException) {
            LOGGER.log(Level.WARNING, "Stage recovery completed but its audit event could not be queued.", auditException);
        }
    }


    private List<SnapshotArtifact> loadDeploymentSnapshot(
            ProjectInfo project,
            long deploymentId
    ) {
        List<Map<String, Object>> rows = database.querySystem(
                MAX_ACTIVE_ARTIFACTS,
                """
                SELECT
                    da.ArtifactVersionId,
                    da.IsRequired,
                    v.ProjectId,
                    v.Kind,
                    v.Name,
                    v.Version,
                    v.Message
                FROM Deployments.DeploymentArtifacts da
                INNER JOIN Artifacts.Versions v
                    ON v.Id = da.ArtifactVersionId
                WHERE da.DeploymentId = ?
                  AND v.ProjectId = ?
                ORDER BY v.Kind, v.Name
                """,
                deploymentId,
                project.projectId()
        );

        List<SnapshotArtifact> artifacts = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        for (Map<String, Object> row : rows) {
            String kind = stringValue(column(row, "Kind"));
            String name = stringValue(column(row, "Name"));
            String version = stringValue(column(row, "Version"));
            boolean required = toBoolean(column(row, "IsRequired"));
            SnapshotArtifact artifact = new SnapshotArtifact(
                    toLong(column(row, "ArtifactVersionId")),
                    kind,
                    name,
                    version,
                    required
            );
            if (kind == null || name == null || version == null || !unique.add(artifact.key())) {
                throw new IllegalStateException("The deployment snapshot contains invalid or duplicate artifact rows.");
            }
            artifacts.add(artifact);
        }
        return List.copyOf(artifacts);
    }

    private Path[] prepareReleasePaths(ProjectInfo project, String deploymentCode) throws IOException {
        Path projectsRoot = artifactStore.getProjectsDirectory().toAbsolutePath().normalize();
        Path projectRoot = projectsRoot.resolve(project.code()).normalize();
        Path stageRoot = projectRoot.resolve("stage").normalize();
        Path releasesRoot = stageRoot.resolve("releases").normalize();
        Path release = releasesRoot.resolve(deploymentCode).normalize();

        if (!projectRoot.startsWith(projectsRoot)
                || !stageRoot.startsWith(projectRoot)
                || !releasesRoot.startsWith(stageRoot)
                || !release.startsWith(releasesRoot)) {
            throw new IOException("The Stage release path escapes the project directory.");
        }
        if (Files.isSymbolicLink(projectsRoot)
                || Files.isSymbolicLink(projectRoot)
                || Files.isSymbolicLink(stageRoot)) {
            throw new IOException("Symbolic links are not allowed in the Stage deployment path.");
        }
        if (!Files.isDirectory(projectRoot, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(stageRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The project Stage directory does not exist.");
        }
        Files.createDirectories(releasesRoot);
        if (Files.isSymbolicLink(releasesRoot)
                || !Files.isDirectory(releasesRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The Stage releases directory is unsafe.");
        }
        return new Path[]{stageRoot, releasesRoot, release};
    }

    private MaterializationReport materializeSnapshot(
            ProjectInfo project,
            String deploymentCode,
            List<SnapshotArtifact> snapshot,
            Path temporaryRelease
    ) throws IOException {
        int fileCount = 0;
        long totalBytes = 0;
        List<Map<String, Object>> manifestArtifacts = new ArrayList<>();

        for (SnapshotArtifact snapshotArtifact : snapshot) {
            ArtifactStore.ArtifactKind kind = ArtifactStore.ArtifactKind.fromId(snapshotArtifact.kind());
            Optional<ArtifactStore.ArtifactVersion> storedVersion = artifactStore.getVersion(
                    project.code(),
                    kind,
                    snapshotArtifact.name(),
                    snapshotArtifact.version()
            );
            if (storedVersion.isEmpty()) {
                if (snapshotArtifact.required()) {
                    throw new IOException("A required artifact version is missing from the filesystem: "
                            + snapshotArtifact.key());
                }
                continue;
            }

            ArtifactStore.ArtifactVersion version = storedVersion.get();
            if (!project.code().equals(version.projectCode())
                    || !snapshotArtifact.kind().equals(version.kind())
                    || !snapshotArtifact.name().equals(version.artifact())
                    || !snapshotArtifact.version().equals(version.version())) {
                throw new IOException("Filesystem artifact metadata does not match the captured SQL snapshot: "
                        + snapshotArtifact.key());
            }

            Map<String, byte[]> sourceFiles = artifactStore.readFiles(
                    project.code(),
                    kind,
                    snapshotArtifact.name(),
                    snapshotArtifact.version()
            );
            if (sourceFiles.isEmpty()) {
                throw new IOException("A captured artifact version contains no source files: "
                        + snapshotArtifact.key());
            }
            if (fileCount + sourceFiles.size() > MAX_EXECUTION_FILES) {
                throw new IOException("Stage deployment exceeds the maximum file count of " + MAX_EXECUTION_FILES + ".");
            }

            Path artifactRoot = temporaryRelease.resolve("artifacts")
                    .resolve(kind.directory())
                    .resolve(snapshotArtifact.name())
                    .resolve(snapshotArtifact.version())
                    .normalize();
            Path allowedArtifactRoot = temporaryRelease.resolve("artifacts").normalize();
            if (!artifactRoot.startsWith(allowedArtifactRoot)) {
                throw new IOException("An artifact path escaped the Stage release directory.");
            }
            Files.createDirectories(artifactRoot);
            if (Files.isSymbolicLink(artifactRoot)) {
                throw new IOException("Symbolic links are not allowed in a Stage release.");
            }

            List<String> relativePaths = new ArrayList<>(sourceFiles.keySet());
            relativePaths.sort(
                    String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder())
            );
            MessageDigest digest = sha256Digest();
            long artifactBytes = 0;
            List<Map<String, Object>> manifestFiles = new ArrayList<>();

            for (String relativePath : relativePaths) {
                byte[] contents = sourceFiles.get(relativePath);
                if (contents == null) {
                    throw new IOException("An artifact source file has null contents.");
                }
                totalBytes += contents.length;
                artifactBytes += contents.length;
                if (totalBytes > MAX_EXECUTION_BYTES) {
                    throw new IOException("Stage deployment exceeds the 512 MiB total source limit.");
                }

                Path destination = safeResolveSourcePath(artifactRoot, relativePath);
                Files.createDirectories(destination.getParent());
                ensureNoSymbolicLinkBetween(artifactRoot, destination.getParent());
                Files.write(
                        destination,
                        contents,
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE
                );

                digest.update(relativePath.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(contents);

                Map<String, Object> fileEntry = new LinkedHashMap<>();
                fileEntry.put("path", relativePath);
                fileEntry.put("sizeBytes", contents.length);
                fileEntry.put("sha256", sha256Hex(contents));
                manifestFiles.add(fileEntry);
                fileCount++;
            }

            Map<String, Object> manifestArtifact = new LinkedHashMap<>();
            manifestArtifact.put("kind", snapshotArtifact.kind());
            manifestArtifact.put("name", snapshotArtifact.name());
            manifestArtifact.put("version", snapshotArtifact.version());
            manifestArtifact.put("required", snapshotArtifact.required());
            manifestArtifact.put("fileCount", sourceFiles.size());
            manifestArtifact.put("totalBytes", artifactBytes);
            manifestArtifact.put("sha256", HexFormat.of().formatHex(digest.digest()));
            manifestArtifact.put("files", manifestFiles);
            manifestArtifacts.add(manifestArtifact);
        }

        if (manifestArtifacts.isEmpty()) {
            throw new IOException("No captured artifact source files were materialized.");
        }

        String manifest = createDeploymentManifest(
                project.code(),
                deploymentCode,
                Instant.now().toString(),
                manifestArtifacts
        );
        Files.writeString(
                temporaryRelease.resolve("deployment-manifest.json"),
                manifest,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
        );

        return new MaterializationReport(manifestArtifacts.size(), fileCount, totalBytes);
    }

    private static Path safeResolveSourcePath(Path artifactRoot, String relativePath) throws IOException {
        if (relativePath == null || relativePath.isBlank()
                || relativePath.startsWith("/")
                || relativePath.indexOf('\\') >= 0
                || relativePath.indexOf('\0') >= 0) {
            throw new IOException("An artifact contains an invalid relative source path.");
        }
        String[] segments = relativePath.split("/", -1);
        for (String segment : segments) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) {
                throw new IOException("An artifact source path contains an unsafe path segment.");
            }
        }
        Path resolved = artifactRoot.resolve(relativePath).normalize();
        if (!resolved.startsWith(artifactRoot)) {
            throw new IOException("An artifact source path escapes its artifact directory.");
        }
        return resolved;
    }

    private static void ensureNoSymbolicLinkBetween(Path root, Path directory) throws IOException {
        if (!directory.normalize().startsWith(root.normalize())) {
            throw new IOException("A Stage release directory escaped its permitted root.");
        }
        Path current = root;
        if (Files.isSymbolicLink(current)) {
            throw new IOException("Symbolic links are not allowed in Stage releases.");
        }
        for (Path segment : root.relativize(directory)) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)
                    || !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("A Stage release path contains an unsafe directory.");
            }
        }
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256Digest().digest(bytes));
    }

    private static String createDeploymentManifest(
            String projectCode,
            String deploymentCode,
            String createdAt,
            List<Map<String, Object>> artifacts
    ) {
        StringBuilder json = new StringBuilder(512);
        json.append("{\n  \"formatVersion\": 2,");
        json.append("\n  \"projectCode\": ").append(jsonString(projectCode)).append(',');
        json.append("\n  \"deploymentCode\": ").append(jsonString(deploymentCode)).append(',');
        json.append("\n  \"targetEnvironment\": \"STAGE\",");
        json.append("\n  \"createdAt\": ").append(jsonString(createdAt)).append(',');
        json.append("\n  \"artifacts\": [");
        for (int i = 0; i < artifacts.size(); i++) {
            Map<String, Object> artifact = artifacts.get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("\n    {");
            json.append("\"kind\": ").append(jsonString(Objects.toString(artifact.get("kind"), ""))).append(',');
            json.append(" \"name\": ").append(jsonString(Objects.toString(artifact.get("name"), ""))).append(',');
            json.append(" \"version\": ").append(jsonString(Objects.toString(artifact.get("version"), ""))).append(',');
            json.append(" \"required\": ").append(Boolean.TRUE.equals(artifact.get("required"))).append(',');
            json.append(" \"fileCount\": ").append(artifact.get("fileCount")).append(',');
            json.append(" \"totalBytes\": ").append(artifact.get("totalBytes")).append(',');
            json.append(" \"sha256\": ").append(jsonString(Objects.toString(artifact.get("sha256"), ""))).append(',');
            json.append(" \"files\": [");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> files = (List<Map<String, Object>>) artifact.get("files");
            for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
                Map<String, Object> file = files.get(fileIndex);
                if (fileIndex > 0) {
                    json.append(',');
                }
                json.append("{\"path\": ").append(jsonString(Objects.toString(file.get("path"), "")));
                json.append(", \"sizeBytes\": ").append(file.get("sizeBytes"));
                json.append(", \"sha256\": ").append(jsonString(Objects.toString(file.get("sha256"), ""))).append('}');
            }
            json.append("]");
            json.append("}");
        }
        json.append("\n  ]\n}\n");
        return json.toString();
    }

    private static String jsonString(String value) {
        StringBuilder result = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"' -> result.append("\\\"");
                case '\\' -> result.append("\\\\");
                case '\b' -> result.append("\\b");
                case '\f' -> result.append("\\f");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> {
                    if (character < 0x20) {
                        result.append(String.format("\\u%04x", (int) character));
                    } else {
                        result.append(character);
                    }
                }
            }
        }
        return result.append('"').toString();
    }

    private static void moveDirectoryWithoutOverwrite(Path source, Path destination) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The destination release already exists and will not be overwritten.");
        }
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            throw new IOException(
                    "The filesystem does not support atomic release-directory publication; no non-atomic fallback was attempted.",
                    exception
            );
        }
    }

    private static String readActiveDeployment(Path stageRoot, Path releasesRoot) throws IOException {
        Path pointer = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE);
        if (!Files.exists(pointer, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        if (Files.isSymbolicLink(pointer)
                || !Files.isRegularFile(pointer, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The existing Stage deployment pointer is unsafe.");
        }
        String value = Files.readString(pointer, StandardCharsets.UTF_8).trim();
        if (value.isEmpty() || !value.matches("STG-[A-Z0-9-]{10,70}")) {
            throw new IOException("The existing Stage deployment pointer is invalid.");
        }
        Path pointedRelease = releasesRoot.resolve(value).normalize();
        if (!pointedRelease.startsWith(releasesRoot)
                || Files.isSymbolicLink(pointedRelease)
                || !Files.isDirectory(pointedRelease, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The existing Stage deployment pointer references a missing or unsafe release.");
        }
        return value;
    }

    private static String readActiveDeploymentRawForRecovery(Path stageRoot) throws IOException {
        Path pointer = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE);
        if (!Files.exists(pointer, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        if (Files.isSymbolicLink(pointer)
                || !Files.isRegularFile(pointer, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The Stage active pointer is not a safe regular file.");
        }
        return Files.readString(pointer, StandardCharsets.UTF_8).trim();
    }

    private static void writeActiveDeployment(Path stageRoot, String deploymentCode) throws IOException {
        Path pointer = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE);
        if (Files.isSymbolicLink(pointer)) {
            throw new IOException("The Stage deployment pointer cannot be a symbolic link.");
        }
        Path temporary = stageRoot.resolve("." + ACTIVE_DEPLOYMENT_FILE + "." + UUID.randomUUID() + ".tmp");
        Files.writeString(
                temporary,
                deploymentCode + System.lineSeparator(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE
        );
        try {
            try {
                Files.move(
                        temporary,
                        pointer,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );
            } catch (AtomicMoveNotSupportedException exception) {
                throw new IOException(
                        "The filesystem does not support atomic Stage pointer replacement; the previous pointer was retained.",
                        exception
                );
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void restoreActiveDeployment(Path stageRoot, String previousDeployment) throws IOException {
        Path pointer = stageRoot.resolve(ACTIVE_DEPLOYMENT_FILE);
        if (previousDeployment == null) {
            Files.deleteIfExists(pointer);
        } else {
            writeActiveDeployment(stageRoot, previousDeployment);
        }
    }

    private void markDeploymentFailed(long deploymentId, String error) {
        try {
            database.transactionSystem(transaction -> {
                transaction.update(
                        """
                        UPDATE Deployments.DeploymentSteps
                        SET Status = N'FAILED',
                            CompletedAt = SYSUTCDATETIME(),
                            ErrorSummary = ?,
                            OutputSummary = N'Stage release materialization did not complete.'
                        WHERE DeploymentId = ?
                          AND StepCode = N'APPLY_STAGE_SNAPSHOT'
                          AND Status = N'RUNNING'
                        """,
                        error,
                        deploymentId
                );
                transaction.update(
                        """
                        UPDATE Deployments.Deployments
                        SET Status = N'FAILED',
                            CompletedAt = SYSUTCDATETIME(),
                            ErrorSummary = ?
                        WHERE DeploymentId = ?
                          AND Status = N'RUNNING'
                        """,
                        error,
                        deploymentId
                );
                return null;
            });
        } catch (RuntimeException updateException) {
            LOGGER.log(Level.SEVERE, "Could not persist failed Stage deployment state.", updateException);
        }
    }

    private static void deleteTreeQuietly(Path root) {
        if (root == null || !Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                if (Files.isSymbolicLink(path)) {
                    Files.deleteIfExists(path);
                } else {
                    Files.deleteIfExists(path);
                }
            }
        } catch (IOException exception) {
            LOGGER.log(Level.WARNING, "Could not clean an incomplete Stage release directory.", exception);
        }
    }

    private static String safeExecutionMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            message = exception.getClass().getSimpleName();
        }
        message = message.replaceAll("[\\r\\n\\t]+", " ").trim();
        return message.length() > 2000 ? message.substring(0, 2000) : message;
    }

    // ============================================================
    // CANCEL PENDING STAGE PLAN
    // ============================================================

    private HTTP.Response handleCancel(HTTP.Request request) {
        Session session = requireSession(request);
        if (session == null) {
            return unauthorized();
        }
        if (session.mustChangePassword()) {
            return passwordChangeRequired();
        }

        String projectCode = request.pathParam("projectCode");
        if (!hasPermission(session, projectCode, "deploy:stage")) {
            return forbidden();
        }

        try {
            ProjectInfo project = requireProject(projectCode);
            String deploymentCode = request.pathParam("deploymentCode");

            List<Map<String, Object>> rows = database.querySystem(
                    1,
                    """
                    SELECT DeploymentId, Status, TargetEnvironment
                    FROM Deployments.Deployments
                    WHERE ProjectId = ?
                      AND DeploymentCode = ?
                    """,
                    project.projectId(),
                    deploymentCode
            );

            if (rows.isEmpty()) {
                return notFound("deployment_not_found");
            }

            String environment = Objects.toString(column(rows.get(0), "TargetEnvironment"), "");
            String status = Objects.toString(column(rows.get(0), "Status"), "");
            if (!"STAGE".equalsIgnoreCase(environment)) {
                return conflict("unsupported_target_environment", Map.of(
                        "message", "FILE 045 only manages Stage deployment plans."
                ));
            }
            if (!"PENDING".equalsIgnoreCase(status)) {
                return conflict("deployment_not_cancellable", Map.of(
                        "status", status,
                        "message", "Only a pending Stage deployment plan can be cancelled."
                ));
            }

            long deploymentId = toLong(column(rows.get(0), "DeploymentId"));
            int changed = database.transactionSystem(transaction -> {
                int updated = transaction.update(
                        """
                        UPDATE Deployments.Deployments
                        SET Status = N'CANCELLED',
                            CompletedAt = SYSUTCDATETIME()
                        WHERE DeploymentId = ?
                          AND ProjectId = ?
                          AND TargetEnvironment = N'STAGE'
                          AND Status = N'PENDING'
                        """,
                        deploymentId,
                        project.projectId()
                );

                if (updated == 1) {
                    transaction.update(
                            """
                            UPDATE Deployments.DeploymentSteps
                            SET Status = N'CANCELLED',
                                CompletedAt = SYSUTCDATETIME()
                            WHERE DeploymentId = ?
                              AND Status = N'PENDING'
                            """,
                            deploymentId
                    );
                }
                return updated;
            });

            if (changed != 1) {
                return conflict("deployment_state_changed", Map.of(
                        "message", "The deployment status changed before cancellation completed. Refresh deployment details."
                ));
            }

            auditLog.record(
                    AuditLog.Severity.NOTICE,
                    "DEPLOYMENT",
                    "STAGE_DEPLOYMENT_CANCELLED",
                    session.userId(),
                    actorName(session),
                    project.code(),
                    "DEPLOYMENT",
                    deploymentCode,
                    "SUCCESS",
                    session.sourceIp(),
                    null,
                    Map.of("deploymentId", deploymentId)
            );

            return HTTP.Response.json(Map.of(
                    "success", true,
                    "deploymentCode", deploymentCode,
                    "status", "CANCELLED",
                    "message", "Pending Stage deployment plan cancelled."
            ));
        } catch (IllegalArgumentException exception) {
            return notFound("project_or_deployment_not_found");
        } catch (RuntimeException exception) {
            LOGGER.log(Level.WARNING, "Unable to cancel Stage deployment plan.", exception);
            return internalError("stage_deployment_cancel_failed");
        }
    }

    // ============================================================
    // RESPONSE MAPPING AND UTILITIES
    // ============================================================

    private static Map<String, Object> toDeploymentSummary(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deploymentId", toLong(column(row, "DeploymentId")));
        result.put("deploymentCode", stringValue(column(row, "DeploymentCode")));
        result.put("targetEnvironment", stringValue(column(row, "TargetEnvironment")));
        result.put("targetVersion", column(row, "TargetVersion") == null
                ? null : stringValue(column(row, "TargetVersion")));
        result.put("status", stringValue(column(row, "Status")));
        result.put("requestedBy", column(row, "RequestedBy") == null
                ? null : toLong(column(row, "RequestedBy")));
        result.put("approvedBy", column(row, "ApprovedBy") == null
                ? null : toLong(column(row, "ApprovedBy")));
        result.put("requestedAt", timestampValue(column(row, "RequestedAt")));
        result.put("startedAt", timestampValue(column(row, "StartedAt")));
        result.put("completedAt", timestampValue(column(row, "CompletedAt")));
        result.put("rollbackOfDeploymentId", column(row, "RollbackOfDeploymentId") == null
                ? null : toLong(column(row, "RollbackOfDeploymentId")));
        result.put("errorSummary", column(row, "ErrorSummary") == null
                ? null : stringValue(column(row, "ErrorSummary")));
        return result;
    }

    private static Map<String, Object> toStep(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order", toLong(column(row, "StepOrder")));
        result.put("code", stringValue(column(row, "StepCode")));
        result.put("name", stringValue(column(row, "StepName")));
        result.put("status", stringValue(column(row, "Status")));
        result.put("startedAt", timestampValue(column(row, "StartedAt")));
        result.put("completedAt", timestampValue(column(row, "CompletedAt")));
        result.put("outputSummary", column(row, "OutputSummary") == null
                ? null : stringValue(column(row, "OutputSummary")));
        result.put("errorSummary", column(row, "ErrorSummary") == null
                ? null : stringValue(column(row, "ErrorSummary")));
        return result;
    }

    private static Map<String, Object> toDeploymentArtifact(Map<String, Object> row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("artifactVersionId", toLong(column(row, "ArtifactVersionId")));
        result.put("required", toBoolean(column(row, "IsRequired")));
        result.put("kind", stringValue(column(row, "Kind")));
        result.put("name", stringValue(column(row, "Name")));
        result.put("version", stringValue(column(row, "Version")));
        result.put("message", stringValue(column(row, "Message")));
        result.put("createdAt", timestampValue(column(row, "CreatedAt")));
        return result;
    }

    private ProjectInfo requireProject(String projectCode) {
        return projects.getProject(projectCode)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
    }

    private Session requireSession(HTTP.Request request) {
        return authentication.currentSession(request);
    }

    private boolean hasPermission(Session session, String projectCode, String permission) {
        return projectCode != null
                && !projectCode.isBlank()
                && authorization.hasPermission(session, projectCode, permission);
    }

    private static String actorName(Session session) {
        return session.displayName() == null || session.displayName().isBlank()
                ? session.username()
                : session.displayName();
    }

    private static String createDeploymentCode() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "STG-" + DEPLOYMENT_CODE_TIME.format(Instant.now()) + "-" + suffix;
    }

    private static Object column(Map<String, Object> row, String name) {
        if (row == null || name == null) {
            return null;
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static long toLong(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number number) {
            return number.longValue();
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
        return value != null && Boolean.parseBoolean(value.toString());
    }

    private static String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private static String timestampValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant().toString();
        }
        if (value instanceof java.time.Instant instant) {
            return instant.toString();
        }
        return value.toString();
    }

    private static String safeMessage(IllegalArgumentException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank()
                ? "The request contains invalid values."
                : message;
    }

    private static HTTP.Response unauthorized() {
        return HTTP.Response.json(401, Map.of("error", "unauthorized"));
    }

    private static HTTP.Response passwordChangeRequired() {
        return HTTP.Response.json(403, Map.of("error", "password_change_required"));
    }

    private static HTTP.Response forbidden() {
        return HTTP.Response.json(403, Map.of("error", "permission_denied"));
    }

    private static HTTP.Response notFound(String code) {
        return HTTP.Response.json(404, Map.of("error", code));
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of("error", code, "message", message));
    }

    private static HTTP.Response conflict(String code, Map<String, Object> details) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("error", code);
        body.putAll(details);
        return HTTP.Response.json(409, body);
    }

    private static HTTP.Response internalError(String code) {
        return HTTP.Response.json(500, Map.of("error", code));
    }

    /** JSON body for a Stage deployment-plan request. */
    public record StagePlanRequest(String notes) {
    }

    /** Explicit confirmation payload for Stage execution. */
    public record StageExecutionRequest(String confirmDeploymentCode) {
    }

    /** Explicit confirmation payload for reconciling an interrupted Stage execution. */
    public record StageRecoveryRequest(String confirmDeploymentCode) {
    }

    /** Explicit confirmation and target for restoring a previous verified Stage release. */
    public record StageRollbackRequest(
            String confirmDeploymentCode,
            String targetDeploymentCode,
            String justification
    ) {
    }

    private record SnapshotArtifact(
            long artifactVersionId,
            String kind,
            String name,
            String version,
            boolean required
    ) {
        private String key() {
            return kind + "|" + name + "|" + version;
        }
    }

    private record MaterializationReport(
            int artifactCount,
            int fileCount,
            long totalBytes
    ) {
    }

    private record IndexedArtifact(
            long artifactVersionId,
            String kind,
            String name,
            String version
    ) {
    }

    private record RouteRegistration(String method, String path) {
    }
}
