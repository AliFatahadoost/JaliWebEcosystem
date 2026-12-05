package io.jali.artifacts;

import io.jali.authentication.Authentication;
import io.jali.core.Core;
import io.jali.http.HTTP;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * ArtifactIndexApi
 *
 * Exposes controlled integrity inspection and rebuilding for the SQL Server
 * artifact metadata index.
 *
 * The filesystem remains the authoritative source of artifact versions and
 * ACTIVE pointers. The rebuild operation only replaces the SQL metadata
 * index for the requested project; it never writes source files or changes
 * filesystem ACTIVE pointers.
 *
 * Security:
 * - Both routes require the local main administrator.
 * - Authentication.requireAdministrator() also enforces a local request.
 * - Rebuild requests must explicitly confirm the project code in the body.
 *
 * Routes:
 * GET  /api/projects/{projectCode}/artifact-index/drift
 * POST /api/projects/{projectCode}/artifact-index/rebuild
 */
public final class ArtifactIndexApi implements Core.Subsystem {

    private static final Logger LOGGER =
            Logger.getLogger(ArtifactIndexApi.class.getName());

    private static final String BASE_ROUTE =
            "/api/projects/{projectCode}/artifact-index";

    private static final String DRIFT_ROUTE =
            BASE_ROUTE + "/drift";

    private static final String REBUILD_ROUTE =
            BASE_ROUTE + "/rebuild";

    private final ArtifactIndex artifactIndex;
    private final Authentication authentication;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile HTTP http;
    private volatile List<RouteRegistration> registeredRoutes = List.of();

    /**
     * Creates the protected API for the existing ArtifactIndex service.
     *
     * @param artifactIndex filesystem-to-SQL metadata index
     * @param authentication local administrator session resolver
     */
    public ArtifactIndexApi(
            ArtifactIndex artifactIndex,
            Authentication authentication
    ) {
        this.artifactIndex = Objects.requireNonNull(
                artifactIndex,
                "ArtifactIndex is required."
        );
        this.authentication = Objects.requireNonNull(
                authentication,
                "Authentication is required."
        );
    }

    /** Registers the protected routes on Core's shared HTTP server. */
    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core cannot be null.");

        if (!running.compareAndSet(false, true)) {
            return;
        }

        if (!artifactIndex.isRunning() || !authentication.isRunning()) {
            running.set(false);
            throw new IllegalStateException(
                    "ArtifactIndex and Authentication must be running "
                            + "before ArtifactIndexApi."
            );
        }

        HTTP sharedHttp = core.http();
        List<RouteRegistration> added = new ArrayList<>();
        HTTP.Middleware administrator = authentication.requireAdministrator();

        try {
            register(
                    sharedHttp,
                    added,
                    "GET",
                    DRIFT_ROUTE,
                    request -> administrator.handle(request, this::handleDrift)
            );
            register(
                    sharedHttp,
                    added,
                    "POST",
                    REBUILD_ROUTE,
                    request -> administrator.handle(request, this::handleRebuild)
            );

            this.http = sharedHttp;
            this.registeredRoutes = List.copyOf(added);

            LOGGER.info("Artifact index integrity API initialized.");
        } catch (RuntimeException exception) {
            removeRoutes(sharedHttp, added);
            this.http = null;
            this.registeredRoutes = List.of();
            running.set(false);
            throw exception;
        }
    }

    /** Removes only routes registered by this subsystem. */
    @Override
    public synchronized void stop() {
        running.set(false);

        HTTP sharedHttp = http;
        http = null;

        if (sharedHttp != null) {
            removeRoutes(sharedHttp, registeredRoutes);
        }

        registeredRoutes = List.of();
    }

    /** Returns whether the API routes are active. */
    public boolean isRunning() {
        return running.get();
    }

    private HTTP.Response handleDrift(HTTP.Request request) {
        String projectCode = request.pathParam("projectCode");
        if (projectCode == null || projectCode.isBlank()) {
            return badRequest(
                    "project_code_required",
                    "A project code is required."
            );
        }

        try {
            ArtifactIndex.DriftReport report =
                    artifactIndex.getDriftReport(projectCode);

            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "projectCode", report.projectCode(),
                    "consistent", report.isConsistent(),
                    "totalDifferences", report.totalDifferences(),
                    "missingFromIndex", report.missingFromIndex(),
                    "missingFromFilesystem", report.missingFromFilesystem(),
                    "activeVersionMismatches", report.activeVersionMismatches(),
                    // The shared Jackson mapper intentionally has no JSR-310
                    // module. Emit Java time values as ISO-8601 strings.
                    "checkedAt", report.checkedAt() == null
                            ? ""
                            : report.checkedAt().toString()
            ));
        } catch (IllegalArgumentException exception) {
            return HTTP.Response.json(404, Map.of(
                    "error", "project_not_found",
                    "message", safeMessage(exception)
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(
                    Level.WARNING,
                    "Could not inspect artifact index drift for project "
                            + projectCode,
                    exception
            );
            return internalError("artifact_index_drift_failed");
        }
    }

    private HTTP.Response handleRebuild(HTTP.Request request) {
        String projectCode = request.pathParam("projectCode");
        if (projectCode == null || projectCode.isBlank()) {
            return badRequest(
                    "project_code_required",
                    "A project code is required."
            );
        }

        RebuildInput input;
        try {
            input = request.json(RebuildInput.class);
        } catch (HTTP.HttpException exception) {
            return badRequest(
                    "invalid_rebuild_request",
                    "A JSON body containing confirmProjectCode is required."
            );
        }

        if (input == null
                || input.confirmProjectCode() == null
                || !projectCode.trim().equalsIgnoreCase(
                        input.confirmProjectCode().trim()
                )) {
            return badRequest(
                    "project_confirmation_mismatch",
                    "confirmProjectCode must match the project code in the URL."
            );
        }

        try {
            ArtifactIndex.IndexReport report =
                    artifactIndex.rebuildProjectIndex(projectCode);

            if (!report.successful()) {
                return HTTP.Response.json(500, Map.of(
                        "success", false,
                        "message", report.error() == null
                                ? "The artifact index rebuild failed."
                                : report.error(),
                        "report", toJsonMap(report)
                ));
            }

            return HTTP.Response.json(200, Map.of(
                    "success", true,
                    "message", "Project artifact metadata index rebuilt from filesystem metadata.",
                    "report", toJsonMap(report)
            ));
        } catch (IllegalArgumentException exception) {
            return HTTP.Response.json(404, Map.of(
                    "error", "project_not_found",
                    "message", safeMessage(exception)
            ));
        } catch (RuntimeException exception) {
            LOGGER.log(
                    Level.SEVERE,
                    "Could not rebuild artifact index for project "
                            + projectCode,
                    exception
            );
            return internalError("artifact_index_rebuild_failed");
        }
    }


    /**
     * Converts the index report to JSON-safe scalar values. In particular,
     * Instant is represented as an ISO-8601 string because the shared HTTP
     * ObjectMapper does not register Jackson's Java-time module.
     */
    private static Map<String, Object> toJsonMap(ArtifactIndex.IndexReport report) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("projectCode", report.projectCode());
        result.put("indexedVersions", report.indexedVersions());
        result.put("indexedDependencies", report.indexedDependencies());
        result.put("completedAt", report.completedAt() == null
                ? null
                : report.completedAt().toString());
        result.put("successful", report.successful());
        result.put("error", report.error());
        return result;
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

    private static String safeMessage(IllegalArgumentException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank()
                ? "The request contains invalid values."
                : message;
    }

    private static HTTP.Response badRequest(String code, String message) {
        return HTTP.Response.json(400, Map.of(
                "error", code,
                "message", message
        ));
    }

    private static HTTP.Response internalError(String code) {
        return HTTP.Response.json(500, Map.of("error", code));
    }

    /** Confirmation body for a project-specific index rebuild. */
    public record RebuildInput(String confirmProjectCode) {
    }

    private record RouteRegistration(String method, String path) {
    }
}
