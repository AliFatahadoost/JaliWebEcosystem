package io.jali.projects;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jali.artifacts.ArtifactIndex;
import io.jali.artifacts.ArtifactStore;
import io.jali.artifacts.ArtifactStore.ArtifactDependency;
import io.jali.artifacts.ArtifactStore.ArtifactKind;
import io.jali.artifacts.ArtifactStore.ArtifactVersion;
import io.jali.artifacts.ArtifactStore.CommitRequest;
import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.database.DatabaseStageDesigner;
import io.jali.http.HTTP;
import io.jali.webservices.WebServices;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Portable project template export/import.
 *
 * A template contains the selected environment's active artifact set and the
 * immutable source-version lineage behind those artifacts. It contains SQL
 * definitions only; database rows are never read or exported. Import creates
 * fresh Stage and Production databases through Projects, replays the schema
 * definitions into Stage, and also into Production for Production templates.
 *
 * Server configuration, project connection settings, writable files, logs,
 * backups, runtime config, user accounts and environment-specific values are
 * intentionally excluded.
 */
public final class ProjectTemplates implements Core.Subsystem {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Logger LOGGER = Logger.getLogger(ProjectTemplates.class.getName());
    private static final String EXPORT_ROUTE = "/api/projects/{projectCode}/templates/export";
    private static final String IMPORT_ROUTE = "/api/project-templates/import";
    private static final String MANIFEST_NAME = "manifest.json";
    private static final int MAX_ARCHIVE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_UNCOMPRESSED_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ENTRIES = 6000;
    private static final int MAX_VERSIONS_PER_ARTIFACT = 1000;
    private static final int MAX_FILES_PER_VERSION = 256;
    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    private static final Pattern VERSION_PATTERN = Pattern.compile("^v\\.\\d+\\.\\d+\\.\\d+\\.\\d+\\.\\d+$");
    private static final Pattern ARTIFACT_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,79}$");
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,127}$");
    private static final Pattern GO_LINE = Pattern.compile("(?im)^\\s*GO(?:\\s+\\d+)?\\s*(?:--.*)?$");

    private final Projects projects;
    private final ArtifactStore artifactStore;
    private final ArtifactIndex artifactIndex;
    private final Database database;
    private final Authentication authentication;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile HTTP http;
    private volatile List<Route> routes = List.of();

    public ProjectTemplates(Projects projects, ArtifactStore artifactStore,
                            ArtifactIndex artifactIndex, Database database,
                            Authentication authentication) {
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.artifactStore = Objects.requireNonNull(artifactStore, "ArtifactStore is required.");
        this.artifactIndex = Objects.requireNonNull(artifactIndex, "ArtifactIndex is required.");
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) return;
        if (!projects.isRunning() || !artifactStore.isRunning() || !artifactIndex.isRunning()
                || !database.isRunning() || !authentication.isRunning()) {
            running.set(false);
            throw new IllegalStateException("Projects, Database, ArtifactStore, ArtifactIndex and Authentication must start before ProjectTemplates.");
        }
        HTTP shared = core.http();
        List<Route> added = new ArrayList<>();
        try {
            register(shared, added, "GET", EXPORT_ROUTE, this::handleExport);
            register(shared, added, "POST", IMPORT_ROUTE, this::handleImport);
            http = shared;
            routes = List.copyOf(added);
        } catch (RuntimeException exception) {
            removeRoutes(shared, added);
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        HTTP shared = http;
        http = null;
        if (shared != null) removeRoutes(shared, routes);
        routes = List.of();
    }

    public boolean isRunning() {
        return running.get();
    }

    private HTTP.Response handleExport(HTTP.Request request) {
        HTTP.Response denied = authorizeAdministrator(request);
        if (denied != null) return denied;
        String projectCode = request.pathParam("projectCode");
        String environment = request.queryParam("environment", "PRODUCTION").trim().toUpperCase(Locale.ROOT);
        if (!environment.equals("STAGE") && !environment.equals("PRODUCTION")) {
            return error(400, "invalid_environment", "Environment must be STAGE or PRODUCTION.");
        }
        try {
            Projects.ProjectInfo project = projects.getProject(projectCode).orElse(null);
            if (project == null) return error(404, "project_not_found", "The project does not exist or is inactive.");
            byte[] archive = createArchive(project, environment);
            String filename = project.code().toLowerCase(Locale.ROOT) + "-" + environment.toLowerCase(Locale.ROOT) + "-template.zip";
            return HTTP.Response.bytes(200, "application/zip", archive)
                    .withHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"")
                    .withHeader("X-Content-Type-Options", "nosniff")
                    .withHeader("Cache-Control", "no-store");
        } catch (IllegalArgumentException exception) {
            return error(422, "template_export_rejected", safeMessage(exception));
        } catch (RuntimeException | IOException exception) {
            LOGGER.log(Level.WARNING, "Jali could not create the project template.", exception);
            return error(500, "template_export_failed", "Jali could not create the project template. Check Server Logs for details.");
        }
    }

    private HTTP.Response handleImport(HTTP.Request request) {
        HTTP.Response denied = authorizeAdministrator(request);
        if (denied != null) return denied;
        String contentType = Objects.toString(request.header("Content-Type"), "").split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!contentType.equals("application/zip") && !contentType.equals("application/octet-stream")) {
            return error(415, "zip_body_required", "Send the template as a raw ZIP request body (application/zip).");
        }
        byte[] body = request.body();
        if (body.length == 0 || body.length > MAX_ARCHIVE_BYTES) {
            return error(413, "template_size_invalid", "The template must be between 1 byte and 16 MiB.");
        }

        String code = request.queryParam("code", "").trim();
        String name = request.queryParam("name", "").trim();
        String rootPage = request.queryParam("rootPage", "Home").trim();
        final int prodPort;
        final int stagePort;
        try {
            prodPort = parsePort(request.queryParam("prodPort"));
            stagePort = parsePort(request.queryParam("stagePort"));
        } catch (IllegalArgumentException exception) {
            return error(400, "invalid_project_ports", exception.getMessage());
        }
        String prodContext = request.queryParam("prodContext", "/");
        String stageContext = request.queryParam("stageContext", "/stage/");

        Projects.ProjectInfo created = null;
        try {
            TemplateBundle bundle = readAndValidateArchive(body);
            if (code.isBlank() || name.isBlank()) return error(400, "project_identity_required", "A new project code and name are required.");
            if (rootPage.isBlank()) rootPage = bundle.rootPage();
            Projects.ProjectDefinition definition = new Projects.ProjectDefinition(
                    code, name, prodPort, stagePort, prodContext, stageContext, rootPage);
            created = projects.createProjectForImport(definition);

            Map<String, String> importedVersions = importArtifactHistory(created.code(), bundle);
            applyDatabaseSkeleton(created.code(), bundle, Database.Environment.STAGE);
            if (bundle.sourceEnvironment().equals("PRODUCTION")) {
                applyDatabaseSkeleton(created.code(), bundle, Database.Environment.PRODUCTION);
                materializeProductionArtifacts(created.code(), bundle, importedVersions);
            }
            ArtifactIndex.IndexReport indexReport = artifactIndex.rebuildProjectIndex(created.code());
            if (indexReport == null || !indexReport.successful()) {
                throw new IllegalStateException("The imported artifact index could not be rebuilt safely.");
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("project", created);
            response.put("sourceEnvironment", bundle.sourceEnvironment());
            response.put("artifactCount", bundle.artifacts().size());
            response.put("versionCount", bundle.versionCount());
            response.put("databaseRowsImported", false);
            response.put("productionInitialized", bundle.sourceEnvironment().equals("PRODUCTION"));
            response.put("indexRebuilt", indexReport != null && indexReport.successful());
            long modulesPendingReview = bundle.artifacts().stream()
                    .filter(artifact -> artifact.kind() == ArtifactKind.JAVA_MODULE && !isBuiltInJavaHook(artifact))
                    .count();
            response.put("javaModulesPendingReview", modulesPendingReview);
            String message = bundle.sourceEnvironment().equals("PRODUCTION")
                    ? "Production template imported. Stage and Production have the same schema; both databases contain no application rows."
                    : "Stage template imported. Stage has the exported schema; Production remains a fresh, empty project environment.";
            if (modulesPendingReview > 0) {
                message += " Imported custom Java modules are inactive. The owner can review them in Version Control.";
            }
            response.put("message", message);
            return HTTP.Response.json(201, response).withHeader("Cache-Control", "no-store");
        } catch (Projects.ProjectException exception) {
            rollback(created);
            return error(422, exception.code(), exception.getMessage());
        } catch (IllegalArgumentException exception) {
            rollback(created);
            return error(400, "template_import_rejected", safeMessage(exception));
        } catch (RuntimeException | IOException exception) {
            rollback(created);
            LOGGER.log(Level.WARNING, "The project template could not be fully imported.", exception);
            return error(422, "template_import_failed", "The template could not be fully imported. Check Server Logs for details.");
        }
    }

    private byte[] createArchive(Projects.ProjectInfo project, String environment) throws IOException {
        Map<String, String> productionActive = environment.equals("PRODUCTION")
                ? readProductionManifest(project) : Map.of();
        List<Map<String, Object>> exportedArtifacts = new ArrayList<>();
        Map<String, byte[]> payload = new LinkedHashMap<>();
        long uncompressedBytes = 0;
        int skippedSensitiveFiles = 0;
        int artifactIndex = 0;

        for (ArtifactKind kind : ArtifactKind.values()) {
            for (String artifactName : artifactStore.listArtifacts(project.code(), kind)) {
                String selectedVersion = environment.equals("STAGE")
                        ? artifactStore.getActiveVersion(project.code(), kind, artifactName).orElse(null)
                        : productionActive.get(kind.id() + "|" + artifactName);
                if (selectedVersion == null || !VERSION_PATTERN.matcher(selectedVersion).matches()) continue;
                List<ArtifactVersion> lineage = readLineage(project.code(), kind, artifactName, selectedVersion);
                if (lineage.isEmpty()) {
                    throw new IllegalArgumentException("An active artifact version is missing from the source store: "
                            + kind.id() + "/" + artifactName + "/" + selectedVersion);
                }

                Map<String, Object> artifact = new LinkedHashMap<>();
                artifact.put("kind", kind.id());
                artifact.put("name", artifactName);
                artifact.put("selectedVersion", selectedVersion);
                List<Map<String, Object>> versions = new ArrayList<>();
                int versionIndex = 0;
                for (ArtifactVersion version : lineage) {
                    Map<String, byte[]> sourceFiles = artifactStore.readFiles(
                            project.code(), kind, artifactName, version.version());
                    List<Map<String, Object>> fileRows = new ArrayList<>();
                    int fileIndex = 0;
                    for (Map.Entry<String, byte[]> file : sourceFiles.entrySet()) {
                        String relative = safeArtifactRelativePath(file.getKey());
                        if (isExcludedFile(relative)) {
                            skippedSensitiveFiles++;
                            continue;
                        }
                        byte[] bytes = file.getValue();
                        if (bytes == null || bytes.length > MAX_FILE_BYTES) {
                            throw new IllegalArgumentException("An artifact source file exceeds the template file-size limit: " + relative);
                        }
                        if (containsEmbeddedSecret(bytes)) {
                            throw new IllegalArgumentException("A source file appears to contain a hard-coded credential or connection string: "
                                    + relative + ". Move secrets into server/project configuration and retry the export.");
                        }
                        uncompressedBytes += bytes.length;
                        if (uncompressedBytes > MAX_UNCOMPRESSED_BYTES) {
                            throw new IllegalArgumentException("The uncompressed project template exceeds 64 MiB.");
                        }
                        String archivePath = "payload/a" + artifactIndex + "/v" + versionIndex + "/f" + fileIndex;
                        payload.put(archivePath, bytes);
                        Map<String, Object> fileRow = new LinkedHashMap<>();
                        fileRow.put("path", relative);
                        fileRow.put("archivePath", archivePath);
                        fileRow.put("size", bytes.length);
                        fileRow.put("sha256", sha256(bytes));
                        fileRows.add(fileRow);
                        fileIndex++;
                    }
                    if (fileRows.isEmpty()) {
                        throw new IllegalArgumentException("An artifact version has no transferable source files: " + kind.id() + "/" + artifactName + "/" + version.version());
                    }
                    Map<String, Object> versionRow = new LinkedHashMap<>();
                    versionRow.put("sourceVersion", version.version());
                    versionRow.put("message", version.message());
                    versionRow.put("purpose", version.purpose());
                    versionRow.put("authorName", version.authorName());
                    versionRow.put("createdAt", version.createdAt());
                    versionRow.put("parentVersion", version.parentVersion());
                    versionRow.put("dependencies", dependenciesToMaps(version.dependencies()));
                    versionRow.put("files", fileRows);
                    versions.add(versionRow);
                    versionIndex++;
                }
                artifact.put("versions", versions);
                exportedArtifacts.add(artifact);
                artifactIndex++;
            }
        }

        Map<String, Object> projectMetadata = new LinkedHashMap<>();
        projectMetadata.put("sourceProjectCode", project.code());
        projectMetadata.put("sourceProjectName", project.name());
        projectMetadata.put("rootPage", project.rootPage());
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("format", "JALI_PROJECT_TEMPLATE");
        manifest.put("formatVersion", 1);
        manifest.put("createdAt", Instant.now().toString());
        manifest.put("sourceEnvironment", environment);
        manifest.put("project", projectMetadata);
        manifest.put("artifacts", exportedArtifacts);
        manifest.put("databaseRowsIncluded", false);
        manifest.put("writableFilesIncluded", false);
        manifest.put("serverConfigurationIncluded", false);
        manifest.put("projectConnectionSettingsIncluded", false);
        manifest.put("excludedSensitiveFileCount", skippedSensitiveFiles);
        manifest.put("notes", List.of(
                "This archive contains artifact source and commit metadata only.",
                "No database rows, writable files, logs, backups, user accounts or runtime state are included.",
                "Panel/server configuration, JDBC URLs, passwords, tokens, private keys, environment files and project connection settings are excluded.",
                "Export stops when common hard-coded credentials are detected in source files; the project owner must still review custom environment constants before sharing."
        ));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            putZipEntry(zip, MANIFEST_NAME, JSON.writeValueAsBytes(manifest));
            putZipEntry(zip, "README.txt", ("Jali Project Template\n"
                    + "Source environment: " + environment + "\n"
                    + "Contains source artifacts and database schema definitions only.\n"
                    + "Does not contain database rows, writable uploads, credentials, JDBC settings, server configuration, logs or backups.\n"
                    + "Export is rejected when common hard-coded credentials are detected; manually review custom environment values before sharing.\n")
                    .getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> entry : payload.entrySet()) {
                putZipEntry(zip, entry.getKey(), entry.getValue());
            }
        }
        byte[] bytes = output.toByteArray();
        if (bytes.length > MAX_ARCHIVE_BYTES) {
            throw new IllegalArgumentException("The compressed template exceeds 16 MiB. Remove large assets or unused artifact history before exporting.");
        }
        return bytes;
    }

    private TemplateBundle readAndValidateArchive(byte[] bytes) throws IOException {
        Map<String, byte[]> entries = readZip(bytes);
        byte[] manifestBytes = entries.get(MANIFEST_NAME);
        if (manifestBytes == null) throw new IllegalArgumentException("The ZIP is not a Jali project template: manifest.json is missing.");
        Map<String, Object> manifest = JSON.readValue(manifestBytes, new TypeReference<>() { });
        if (!"JALI_PROJECT_TEMPLATE".equals(string(manifest.get("format"))) || number(manifest.get("formatVersion")) != 1) {
            throw new IllegalArgumentException("Unsupported Jali project template format.");
        }
        if (Boolean.TRUE.equals(manifest.get("databaseRowsIncluded"))) {
            throw new IllegalArgumentException("Templates containing database rows are not accepted.");
        }
        String sourceEnvironment = string(manifest.get("sourceEnvironment")).toUpperCase(Locale.ROOT);
        if (!sourceEnvironment.equals("STAGE") && !sourceEnvironment.equals("PRODUCTION")) {
            throw new IllegalArgumentException("The template source environment is invalid.");
        }
        Map<String, Object> project = map(manifest.get("project"));
        String sourceProjectName = bounded(string(project.get("sourceProjectName")), 120, "Source project name");
        String rootPage = string(project.get("rootPage"));
        if (!rootPage.isBlank() && !ARTIFACT_PATTERN.matcher(rootPage).matches()) rootPage = "Home";

        List<Map<String, Object>> artifactRows = listOfMaps(manifest.get("artifacts"));
        if (artifactRows.size() > 2000) throw new IllegalArgumentException("The template contains too many artifacts.");
        List<TemplateArtifact> artifacts = new ArrayList<>();
        Set<String> artifactIdentities = new LinkedHashSet<>();
        Set<String> referencedEntries = new LinkedHashSet<>();
        int totalVersions = 0;
        int artifactNumber = 0;
        for (Map<String, Object> artifactRow : artifactRows) {
            ArtifactKind kind = ArtifactKind.fromId(string(artifactRow.get("kind")));
            String name = string(artifactRow.get("name"));
            if (!ARTIFACT_PATTERN.matcher(name).matches()) throw new IllegalArgumentException("A template artifact has an invalid name.");
            String identity = kind.id() + "|" + name.toLowerCase(Locale.ROOT);
            if (!artifactIdentities.add(identity)) throw new IllegalArgumentException("The template contains a duplicate artifact: " + kind.id() + "/" + name);
            String selectedVersion = string(artifactRow.get("selectedVersion"));
            if (!VERSION_PATTERN.matcher(selectedVersion).matches()) throw new IllegalArgumentException("A template artifact has an invalid selected version.");
            List<Map<String, Object>> versionRows = listOfMaps(artifactRow.get("versions"));
            if (versionRows.isEmpty() || versionRows.size() > MAX_VERSIONS_PER_ARTIFACT) throw new IllegalArgumentException("An artifact has an invalid version history length.");
            List<TemplateVersion> versions = new ArrayList<>();
            Set<String> sourceVersions = new HashSet<>();
            int versionNumber = 0;
            for (Map<String, Object> versionRow : versionRows) {
                String sourceVersion = string(versionRow.get("sourceVersion"));
                if (!VERSION_PATTERN.matcher(sourceVersion).matches() || !sourceVersions.add(sourceVersion)) {
                    throw new IllegalArgumentException("An artifact version identifier is invalid or duplicated.");
                }
                List<Map<String, Object>> fileRows = listOfMaps(versionRow.get("files"));
                if (fileRows.isEmpty() || fileRows.size() > MAX_FILES_PER_VERSION) throw new IllegalArgumentException("A template version has an invalid file count.");
                Map<String, byte[]> files = new LinkedHashMap<>();
                for (Map<String, Object> fileRow : fileRows) {
                    String relative = safeArtifactRelativePath(string(fileRow.get("path")));
                    if (isExcludedFile(relative)) throw new IllegalArgumentException("The template references a prohibited configuration or secret file.");
                    String archivePath = string(fileRow.get("archivePath"));
                    if (!archivePath.matches("payload/a\\d+/v\\d+/f\\d+")) throw new IllegalArgumentException("A template payload path is invalid.");
                    byte[] content = entries.get(archivePath);
                    if (content == null) throw new IllegalArgumentException("A template source file is missing: " + relative);
                    if (content.length > MAX_FILE_BYTES || number(fileRow.get("size")) != content.length) throw new IllegalArgumentException("A template source file has an invalid size: " + relative);
                    if (containsEmbeddedSecret(content)) throw new IllegalArgumentException("The template contains a source file with a probable hard-coded credential: " + relative);
                    if (!sha256(content).equalsIgnoreCase(string(fileRow.get("sha256")))) throw new IllegalArgumentException("A template source file failed its SHA-256 integrity check: " + relative);
                    if (files.putIfAbsent(relative, content) != null) throw new IllegalArgumentException("A template version contains duplicate file paths.");
                    referencedEntries.add(archivePath);
                }
                List<ArtifactDependency> dependencies = parseDependencies(versionRow.get("dependencies"));
                String message = boundedDefault(string(versionRow.get("message")), 500, "Imported template version");
                String purpose = boundedDefault(string(versionRow.get("purpose")), 16000, "Imported from project template " + sourceProjectName);
                String authorName = boundedDefault(string(versionRow.get("authorName")), 128, "Template import");
                String createdAt = string(versionRow.get("createdAt"));
                String parentVersion = string(versionRow.get("parentVersion"));
                String previousVersion = versions.isEmpty() ? "" : versions.get(versions.size() - 1).sourceVersion();
                if (!parentVersion.equals(previousVersion)) {
                    throw new IllegalArgumentException("A template artifact has an invalid version lineage: " + name);
                }
                versions.add(new TemplateVersion(sourceVersion, message, purpose, authorName,
                        createdAt, parentVersion, dependencies, files));
                versionNumber++;
                totalVersions++;
            }
            if (!versions.get(versions.size() - 1).sourceVersion().equals(selectedVersion)) {
                throw new IllegalArgumentException("The selected artifact version is not the final version in its exported history.");
            }
            artifacts.add(new TemplateArtifact(kind, name, selectedVersion, List.copyOf(versions)));
            artifactNumber++;
        }
        for (String entryName : entries.keySet()) {
            if (entryName.equals(MANIFEST_NAME) || entryName.equals("README.txt")) continue;
            if (!referencedEntries.contains(entryName)) throw new IllegalArgumentException("The ZIP contains an unreferenced entry: " + entryName);
        }
        return new TemplateBundle(sourceEnvironment, sourceProjectName, rootPage,
                List.copyOf(artifacts), Map.copyOf(entries), totalVersions);
    }

    private Map<String, String> importArtifactHistory(String projectCode, TemplateBundle bundle) {
        Map<String, String> predictedVersions = new LinkedHashMap<>();
        for (TemplateArtifact artifact : bundle.artifacts()) {
            for (int index = 0; index < artifact.versions().size(); index++) {
                TemplateVersion version = artifact.versions().get(index);
                predictedVersions.put(versionKey(artifact.kind(), artifact.name(), version.sourceVersion()),
                        generatedVersion(index + 1));
            }
        }

        Map<String, String> importedVersions = new LinkedHashMap<>();
        List<TemplateArtifact> importOrder = new ArrayList<>(bundle.artifacts());
        // Record pending custom hooks before creating any active Pages or services.
        importOrder.sort(Comparator.comparing(artifact -> artifact.kind() != ArtifactKind.JAVA_MODULE));
        for (TemplateArtifact artifact : importOrder) {
            boolean javaModule = artifact.kind() == ArtifactKind.JAVA_MODULE;
            for (TemplateVersion source : artifact.versions()) {
                Map<String, byte[]> files = new LinkedHashMap<>();
                source.files().forEach((path, content) -> files.put(path, content.clone()));
                if (!javaModule || !WebServices.isBuiltInJavaHook(artifact.name(), files)) {
                    Map<String, Object> origin = new LinkedHashMap<>();
                    origin.put("sourceProject", bundle.sourceProjectName());
                    origin.put("sourceEnvironment", bundle.sourceEnvironment());
                    origin.put("sourceVersion", source.sourceVersion());
                    origin.put("sourceCreatedAt", source.createdAt());
                    origin.put("sourceAuthor", source.authorName());
                    try {
                        files.put("template-origin.json", JSON.writeValueAsBytes(origin));
                    } catch (IOException exception) {
                        throw new IllegalStateException("Could not serialize template provenance.", exception);
                    }
                }
                List<ArtifactDependency> dependencies = new ArrayList<>();
                for (ArtifactDependency dependency : source.dependencies()) {
                    if (javaModule && dependency.kind() == ArtifactKind.JAVA_PACKAGE) continue;
                    String mapped = predictedVersions.get(versionKey(dependency.kind(), dependency.name(), dependency.version()));
                    dependencies.add(new ArtifactDependency(dependency.kind(), dependency.name(), mapped == null ? dependency.version() : mapped));
                }
                if (javaModule) dependencies.addAll(remapJavaPackageReferences(files, predictedVersions));
                CommitRequest request = new CommitRequest(
                        source.message(), source.purpose(), null, source.authorName(), files, dependencies);
                ArtifactVersion committed;
                if (javaModule) {
                    if (source.parentVersion().isBlank()) {
                        committed = artifactStore.commitInactive(projectCode, artifact.kind(), artifact.name(), request);
                    } else {
                        String parent = importedVersions.get(versionKey(
                                artifact.kind(), artifact.name(), source.parentVersion()));
                        committed = artifactStore.commitInactive(projectCode, artifact.kind(), artifact.name(), request, parent);
                    }
                } else {
                    committed = artifactStore.commit(projectCode, artifact.kind(), artifact.name(), request);
                }
                String key = versionKey(artifact.kind(), artifact.name(), source.sourceVersion());
                String expected = predictedVersions.get(key);
                if (!committed.version().equals(expected)) {
                    throw new IllegalStateException("Jali generated an unexpected version number while importing " + artifact.name() + ".");
                }
                importedVersions.put(key, committed.version());
            }
            if (isBuiltInJavaHook(artifact)) {
                artifactStore.activateVersion(projectCode, artifact.kind(), artifact.name(),
                        importedVersions.get(versionKey(artifact.kind(), artifact.name(), artifact.selectedVersion())));
            }
        }
        return importedVersions;
    }

    private static boolean isBuiltInJavaHook(TemplateArtifact artifact) {
        if (artifact.kind() != ArtifactKind.JAVA_MODULE) return false;
        TemplateVersion selected = artifact.versions().get(artifact.versions().size() - 1);
        return WebServices.isBuiltInJavaHook(artifact.name(), selected.files());
    }

    private static List<ArtifactDependency> remapJavaPackageReferences(
            Map<String, byte[]> files, Map<String, String> importedVersions) {
        Map<String, Object> definition = jsonMap(files.get("module.json"));
        if (definition == null || !(definition.get("packages") instanceof List<?> references) || references.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> rewrittenReferences = new ArrayList<>();
        List<ArtifactDependency> dependencies = new ArrayList<>();
        boolean changed = false;
        for (Object reference : references) {
            Map<String, Object> item = map(reference);
            String name = string(item.get("name"));
            String version = string(item.get("version"));
            String importedVersion = importedVersions.get(versionKey(ArtifactKind.JAVA_PACKAGE, name, version));
            if (importedVersion == null) {
                throw new IllegalArgumentException("The template is missing a Java package version pinned by a Java module."
                        + (name.isBlank() || version.isBlank() ? "" : " Package " + name + " " + version + "."));
            }
            item.put("version", importedVersion);
            rewrittenReferences.add(item);
            dependencies.add(new ArtifactDependency(ArtifactKind.JAVA_PACKAGE, name, importedVersion));
            changed |= !importedVersion.equals(version);
        }
        if (changed) {
            definition.put("packages", rewrittenReferences);
            try {
                files.put("module.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(definition));
            } catch (IOException exception) {
                throw new IllegalStateException("Could not remap Java package references in template module metadata.", exception);
            }
        }
        return dependencies;
    }

    private void applyDatabaseSkeleton(String projectCode, TemplateBundle bundle, Database.Environment environment) {
        List<String> schemas = new ArrayList<>();
        List<DatabaseScript> tables = new ArrayList<>();
        List<DatabaseScript> tableMigrations = new ArrayList<>();
        List<DatabaseScript> functions = new ArrayList<>();
        List<DatabaseScript> views = new ArrayList<>();
        List<DatabaseScript> procedures = new ArrayList<>();

        for (TemplateArtifact artifact : bundle.artifacts()) {
            TemplateVersion selected = artifact.versions().get(artifact.versions().size() - 1);
            if (artifact.kind() == ArtifactKind.DATABASE_SCRIPT) {
                // The schema designer versions every created schema under the
                // shared SQL-EDITOR artifact. Recreate every schema declaration
                // in its history, not just the latest schema event.
                for (TemplateVersion historical : artifact.versions()) {
                    Map<String, Object> metadata = jsonMap(historical.files().get("execution.json"));
                    if (metadata.isEmpty()) metadata = jsonMap(historical.files().get("object.json"));
                    if (!"SCHEMA".equalsIgnoreCase(string(metadata.get("objectType")))
                            || truth(metadata.get("deleted"))) continue;
                    String schema = string(metadata.get("schema"));
                    if (validIdentifier(schema) && !isBuiltInSchema(schema)) schemas.add(schema);
                }
                continue;
            }
            if (artifact.kind() != ArtifactKind.TABLE && artifact.kind() != ArtifactKind.VIEW
                    && artifact.kind() != ArtifactKind.PROCEDURE && artifact.kind() != ArtifactKind.FUNCTION) continue;
            Map<String, Object> metadata = jsonMap(selected.files().get("object.json"));
            if (metadata.isEmpty()) metadata = jsonMap(selected.files().get("execution.json"));
            if (truth(metadata.get("deleted"))) continue;
            String schema = string(metadata.get("schema"));
            if (validIdentifier(schema) && !isBuiltInSchema(schema)) schemas.add(schema);
            if (artifact.kind() == ArtifactKind.TABLE) {
                TableSkeleton table = buildTableSkeleton(artifact, schema);
                tables.add(new DatabaseScript(artifact.kind(), artifact.name(), table.createSql()));
                for (String migration : table.alterStatements()) {
                    requireProjectSqlScope(migration);
                    tableMigrations.add(new DatabaseScript(artifact.kind(), artifact.name(), migration));
                }
                continue;
            }
            byte[] definition = selected.files().get("definition.sql");
            if (definition == null) definition = selected.files().get("script.sql");
            if (definition == null) definition = selected.files().get("execution.sql");
            if (definition == null) throw new IllegalArgumentException("The active database artifact has no schema definition: " + artifact.name());
            String sql = new String(definition, StandardCharsets.UTF_8);
            if (artifact.kind() == ArtifactKind.FUNCTION) functions.add(new DatabaseScript(artifact.kind(), artifact.name(), sql));
            else if (artifact.kind() == ArtifactKind.VIEW) views.add(new DatabaseScript(artifact.kind(), artifact.name(), sql));
            else procedures.add(new DatabaseScript(artifact.kind(), artifact.name(), sql));
        }

        LinkedHashSet<String> distinctSchemas = new LinkedHashSet<>(schemas);
        for (String schema : distinctSchemas) {
            String escaped = schema.replace("]", "]]" );
            database.executeProjectScriptBatches(projectCode, environment,
                    List.of("IF SCHEMA_ID(N'" + schema.replace("'", "''") + "') IS NULL EXEC(N'CREATE SCHEMA [" + escaped + "] AUTHORIZATION [dbo]');"), 100);
        }

        executeTablesWithRetry(projectCode, environment, tables);
        executeTableMigrations(projectCode, environment, tableMigrations);
        executeScriptsWithRetry(projectCode, environment, functions);
        executeScriptsWithRetry(projectCode, environment, views);
        executeScriptsWithRetry(projectCode, environment, procedures);
    }

    /**
     * Produces a data-free table rebuild plan. Most tables have a complete
     * CREATE TABLE snapshot in their latest version. Tables changed through
     * the SQL editor may instead have an ALTER TABLE source file; for those,
     * use the most recent complete CREATE snapshot and replay only whitelisted
     * ALTER TABLE statements from later immutable versions.
     */
    private static TableSkeleton buildTableSkeleton(TemplateArtifact artifact, String schema) {
        List<TemplateVersion> versions = artifact.versions();
        int baseIndex = -1;
        String createSql = null;
        for (int i = 0; i < versions.size(); i++) {
            TemplateVersion version = versions.get(i);
            Map<String, Object> metadata = jsonMap(version.files().get("object.json"));
            if (metadata.isEmpty()) metadata = jsonMap(version.files().get("execution.json"));
            if (truth(metadata.get("deleted"))) {
                baseIndex = -1;
                createSql = null;
                continue;
            }
            byte[] definition = version.files().get("definition.sql");
            if (definition != null) {
                String candidate = new String(definition, StandardCharsets.UTF_8);
                if (isCreateTableStatement(candidate, schema, objectName(metadata, artifact.name()))) {
                    baseIndex = i;
                    createSql = candidate;
                }
            }
        }
        if (baseIndex < 0 || createSql == null) {
            throw new IllegalArgumentException("The table " + artifact.name()
                    + " has no complete CREATE TABLE snapshot in its version history. Recommit it through the Database Designer before exporting a template.");
        }

        String tableName = objectName(jsonMap(versions.get(baseIndex).files().get("object.json")), artifact.name());
        List<String> alterations = new ArrayList<>();
        for (int i = baseIndex + 1; i < versions.size(); i++) {
            TemplateVersion version = versions.get(i);
            Map<String, Object> metadata = jsonMap(version.files().get("object.json"));
            if (metadata.isEmpty()) metadata = jsonMap(version.files().get("execution.json"));
            if (truth(metadata.get("deleted"))) {
                throw new IllegalArgumentException("The table " + artifact.name()
                        + " has a deletion after its last CREATE snapshot. Recommit the recreated table before exporting.");
            }
            String operation = string(metadata.get("operation")).toUpperCase(Locale.ROOT);
            if (!operation.contains("ALTER_TABLE")) continue;
            byte[] source = version.files().get("definition.sql");
            if (source == null) source = version.files().get("execution.sql");
            if (source == null) throw new IllegalArgumentException("A table migration is missing its source SQL: " + artifact.name());
            List<String> found = extractTableAlterStatements(
                    new String(source, StandardCharsets.UTF_8), schema, tableName);
            if (found.isEmpty()) {
                throw new IllegalArgumentException("A table migration could not be safely reconstructed for "
                        + artifact.name() + ". Export was stopped rather than copying SQL that might contain data changes.");
            }
            alterations.addAll(found);
        }
        return new TableSkeleton(createSql, List.copyOf(alterations));
    }

    private static String objectName(Map<String, Object> metadata, String fallback) {
        String value = string(metadata.get("objectName"));
        if (value.isBlank()) {
            int dot = fallback.lastIndexOf('.');
            value = dot >= 0 ? fallback.substring(dot + 1) : fallback;
        }
        return value;
    }

    private static boolean isCreateTableStatement(String sql, String schema, String table) {
        int statementCount = 0;
        boolean matchingCreate = false;
        for (String batch : splitGo(sql)) {
            for (String statement : splitSqlStatements(batch)) {
                String candidate = stripLeadingSqlComments(statement).trim();
                if (candidate.isBlank()) continue;
                statementCount++;
                if (matchesTableTarget(candidate, "CREATE\\s+TABLE", schema, table)) {
                    matchingCreate = true;
                }
            }
        }
        // Only a single CREATE TABLE statement is transferable. This prevents
        // a CREATE TABLE snapshot from smuggling INSERT/UPDATE/DELETE work into
        // the clean database created by template import.
        return statementCount == 1 && matchingCreate;
    }

    private static List<String> extractTableAlterStatements(String sql, String schema, String table) {
        List<String> result = new ArrayList<>();
        for (String batch : splitGo(sql)) {
            for (String statement : splitSqlStatements(batch)) {
                String candidate = stripLeadingSqlComments(statement).trim();
                if (matchesTableTarget(candidate, "ALTER\\s+TABLE", schema, table)) {
                    String upper = candidate.toUpperCase(Locale.ROOT);
                    if (!upper.matches("(?s)^ALTER\\s+TABLE\\s+.+?\\s+(ADD|ALTER|DROP)\\b.*")) {
                        throw new IllegalArgumentException("Unsupported ALTER TABLE operation in template: " + table);
                    }
                    result.add(candidate);
                }
            }
        }
        return result;
    }

    private static boolean matchesTableTarget(String sql, String operation, String schema, String table) {
        if (schema == null || schema.isBlank() || table == null || table.isBlank()) return false;
        Pattern pattern = Pattern.compile("(?is)^" + operation
                + "\\s+(?:IF\\s+EXISTS\\s+)?(?:(\\[[^]]+\\]|[A-Za-z_][A-Za-z0-9_]*)\\s*\\.\\s*)?"
                + "(\\[[^]]+\\]|[A-Za-z_][A-Za-z0-9_]*)(?=\\s|\\(|;|$).*");
        java.util.regex.Matcher matcher = pattern.matcher(sql);
        if (!matcher.matches()) return false;
        String parsedSchema = unquoteSqlIdentifier(matcher.group(1));
        String parsedTable = unquoteSqlIdentifier(matcher.group(2));
        return parsedTable.equalsIgnoreCase(table)
                && (parsedSchema != null
                    ? parsedSchema.equalsIgnoreCase(schema)
                    : "dbo".equalsIgnoreCase(schema));
    }

    private static String unquoteSqlIdentifier(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            return trimmed.substring(1, trimmed.length() - 1).replace("]]", "]");
        }
        return trimmed;
    }

    private static String stripLeadingSqlComments(String sql) {
        String remaining = sql == null ? "" : sql;
        while (true) {
            remaining = remaining.stripLeading();
            if (remaining.startsWith("--")) {
                int newline = remaining.indexOf('\n');
                if (newline < 0) return "";
                remaining = remaining.substring(newline + 1);
            } else if (remaining.startsWith("/*")) {
                int end = remaining.indexOf("*/", 2);
                if (end < 0) return "";
                remaining = remaining.substring(end + 2);
            } else {
                return remaining;
            }
        }
    }

    private static List<String> splitSqlStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean single = false, doubleQuoted = false, bracketed = false, lineComment = false;
        int blockDepth = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i), next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            current.append(c);
            if (lineComment) { if (c == '\n' || c == '\r') lineComment = false; continue; }
            if (blockDepth > 0) {
                if (c == '/' && next == '*') { current.append(next); i++; blockDepth++; }
                else if (c == '*' && next == '/') { current.append(next); i++; blockDepth--; }
                continue;
            }
            if (single) { if (c == '\'' && next == '\'') { current.append(next); i++; } else if (c == '\'') single = false; continue; }
            if (doubleQuoted) { if (c == '"' && next == '"') { current.append(next); i++; } else if (c == '"') doubleQuoted = false; continue; }
            if (bracketed) { if (c == ']' && next == ']') { current.append(next); i++; } else if (c == ']') bracketed = false; continue; }
            if (c == '-' && next == '-') { current.append(next); i++; lineComment = true; continue; }
            if (c == '/' && next == '*') { current.append(next); i++; blockDepth = 1; continue; }
            if (c == '\'') { single = true; continue; }
            if (c == '"') { doubleQuoted = true; continue; }
            if (c == '[') { bracketed = true; continue; }
            if (c == ';') { String part = current.toString().trim(); if (!part.isBlank()) statements.add(part); current.setLength(0); }
        }
        String last = current.toString().trim();
        if (!last.isBlank()) statements.add(last);
        return statements;
    }

    private void executeTableMigrations(String projectCode, Database.Environment environment, List<DatabaseScript> migrations) {
        List<DatabaseScript> pending = new ArrayList<>(migrations);
        RuntimeException lastFailure = null;
        for (int pass = 0; pass <= migrations.size() && !pending.isEmpty(); pass++) {
            List<DatabaseScript> retry = new ArrayList<>();
            boolean progressed = false;
            for (DatabaseScript migration : pending) {
                try {
                    database.executeProjectScriptBatches(projectCode, environment, List.of(migration.sql()), 100);
                    progressed = true;
                } catch (RuntimeException exception) {
                    lastFailure = exception;
                    retry.add(migration);
                }
            }
            pending = retry;
            if (!progressed) break;
        }
        if (!pending.isEmpty()) {
            throw new IllegalArgumentException("Could not apply the schema-only ALTER TABLE migration for "
                    + pending.get(0).name() + ". Check the table definition and its dependencies.", lastFailure);
        }
    }

    private void executeTablesWithRetry(String projectCode, Database.Environment environment, List<DatabaseScript> tables) {
        List<DatabaseScript> pending = new ArrayList<>(tables);
        RuntimeException lastFailure = null;
        for (int pass = 0; pass <= tables.size() && !pending.isEmpty(); pass++) {
            List<DatabaseScript> retry = new ArrayList<>();
            boolean progressed = false;
            for (DatabaseScript script : pending) {
                try {
                    executeDefinition(projectCode, environment, script.sql(), ArtifactKind.TABLE);
                    progressed = true;
                } catch (RuntimeException exception) {
                    lastFailure = exception;
                    retry.add(script);
                }
            }
            pending = retry;
            if (!progressed) break;
        }
        if (!pending.isEmpty()) {
            throw new IllegalArgumentException("Could not recreate table structure for "
                    + pending.get(0).name() + ". Check table references and constraints.", lastFailure);
        }
    }

    private void executeScriptsWithRetry(String projectCode, Database.Environment environment, List<DatabaseScript> scripts) {
        List<DatabaseScript> pending = new ArrayList<>(scripts);
        RuntimeException lastFailure = null;
        for (int pass = 0; pass <= scripts.size() && !pending.isEmpty(); pass++) {
            List<DatabaseScript> retry = new ArrayList<>();
            boolean progressed = false;
            for (DatabaseScript script : pending) {
                try {
                    executeDefinition(projectCode, environment, script.sql(), script.kind());
                    progressed = true;
                } catch (RuntimeException exception) {
                    lastFailure = exception;
                    retry.add(script);
                }
            }
            pending = retry;
            if (!progressed) break;
        }
        if (!pending.isEmpty()) {
            throw new IllegalArgumentException("Could not recreate database object " + pending.get(0).name()
                    + ". Check its object dependencies and definition.", lastFailure);
        }
    }

    private void executeDefinition(String projectCode, Database.Environment environment, String sql, ArtifactKind kind) {
        List<String> batches = splitGo(sql);
        List<String> safeBatches = new ArrayList<>();
        boolean foundDefinition = false;
        for (String batch : batches) {
            String trimmed = batch.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.matches("(?is)^SET\\s+(ANSI_NULLS|QUOTED_IDENTIFIER)\\s+(ON|OFF)\\s*;?$")) continue;
            requireProjectSqlScope(trimmed);
            if (foundDefinition) {
                throw new IllegalArgumentException("A template database object contains an extra SQL batch. Only its schema definition can be imported.");
            }
            String upper = trimmed.toUpperCase(Locale.ROOT);
            if (upper.startsWith("CREATE ") || upper.startsWith("ALTER ")) {
                boolean allowed = switch (kind) {
                    case TABLE -> upper.matches("(?s)^CREATE\\s+TABLE\\b.*");
                    case PROCEDURE -> upper.matches("(?s)^(CREATE|ALTER)(?:\\s+OR\\s+ALTER)?\\s+(?:PROC|PROCEDURE)\\b.*");
                    case VIEW -> upper.matches("(?s)^(CREATE|ALTER)(?:\\s+OR\\s+ALTER)?\\s+VIEW\\b.*");
                    case FUNCTION -> upper.matches("(?s)^(CREATE|ALTER)(?:\\s+OR\\s+ALTER)?\\s+FUNCTION\\b.*");
                    default -> false;
                };
                if (!allowed) throw new IllegalArgumentException("Unsafe or unsupported SQL definition in template artifact.");
                if (upper.startsWith("ALTER ")) {
                    trimmed = trimmed.replaceFirst("(?i)^ALTER\\s+", "CREATE OR ALTER ");
                }
                foundDefinition = true;
            } else {
                throw new IllegalArgumentException("A database object definition must start with CREATE/ALTER after SQL Server SET options.");
            }
            safeBatches.add(trimmed);
        }
        if (!foundDefinition || safeBatches.isEmpty()) throw new IllegalArgumentException("A database object has no importable CREATE definition.");
        database.executeProjectScriptBatches(projectCode, environment, safeBatches, 100);
    }

    private static void requireProjectSqlScope(String sql) {
        String scopeError = DatabaseStageDesigner.validateProjectSqlScope(sql);
        if (scopeError != null) throw new IllegalArgumentException(scopeError);
    }

    private void materializeProductionArtifacts(String projectCode, TemplateBundle bundle, Map<String, String> importedVersions) throws IOException {
        Path projectRoot = projects.getProjectsDirectory().resolve(projectCode).toAbsolutePath().normalize();
        Path productionRoot = projectRoot.resolve("production").normalize();
        if (!productionRoot.startsWith(projectRoot)) throw new IllegalArgumentException("Invalid Production project directory.");
        Files.createDirectories(productionRoot);
        Map<String, String> active = new LinkedHashMap<>();
        Map<String, String> appliedDatabaseArtifacts = new LinkedHashMap<>();
        for (TemplateArtifact artifact : bundle.artifacts()) {
            if (artifact.kind() == ArtifactKind.JAVA_MODULE && !isBuiltInJavaHook(artifact)) continue;
            String newVersion = importedVersions.get(versionKey(artifact.kind(), artifact.name(), artifact.selectedVersion()));
            if (newVersion == null) continue;
            active.put(artifact.kind().id() + "|" + artifact.name(), newVersion);
            Map<String, byte[]> files = artifactStore.readFiles(projectCode, artifact.kind(), artifact.name(), newVersion);
            Path targetDirectory = productionRoot.resolve(artifact.kind().directory()).resolve(artifact.name()).resolve(newVersion).normalize();
            if (!targetDirectory.startsWith(productionRoot)) throw new IllegalArgumentException("A Production artifact path escaped its project directory.");
            Files.createDirectories(targetDirectory);
            for (Map.Entry<String, byte[]> file : files.entrySet()) {
                String relative = safeArtifactRelativePath(file.getKey());
                Path target = targetDirectory.resolve(relative).normalize();
                if (!target.startsWith(targetDirectory)) throw new IllegalArgumentException("A Production source path escaped its version directory.");
                Files.createDirectories(target.getParent());
                Files.write(target, file.getValue(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            }
            if (isDatabaseKind(artifact.kind())) appliedDatabaseArtifacts.put(artifact.kind().id() + "|" + artifact.name(), newVersion);
        }
        Map<String, Object> productionManifest = new LinkedHashMap<>();
        productionManifest.put("formatVersion", 1);
        productionManifest.put("updatedAt", Instant.now().toString());
        productionManifest.put("artifacts", active);
        Files.write(productionRoot.resolve("_active-artifacts.json"), JSON.writeValueAsBytes(productionManifest),
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        Map<String, Object> applied = new LinkedHashMap<>();
        applied.put("version", 1);
        applied.put("artifacts", appliedDatabaseArtifacts);
        Path appliedFile = productionRoot.resolve("db").resolve("_applied.json");
        Files.createDirectories(appliedFile.getParent());
        Files.write(appliedFile, JSON.writeValueAsBytes(applied),
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
    }

    private List<ArtifactVersion> readLineage(String projectCode, ArtifactKind kind, String name, String selectedVersion) {
        List<ArtifactVersion> newestFirst = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        String cursor = selectedVersion;
        while (cursor != null && !cursor.isBlank()) {
            if (!visited.add(cursor)) throw new IllegalArgumentException("An artifact's version history contains a cycle: " + name);
            ArtifactVersion version = artifactStore.getVersion(projectCode, kind, name, cursor).orElse(null);
            if (version == null) throw new IllegalArgumentException("A required parent version is missing: " + cursor);
            newestFirst.add(version);
            cursor = version.parentVersion();
            if (newestFirst.size() > MAX_VERSIONS_PER_ARTIFACT) throw new IllegalArgumentException("An artifact has too much version history to export.");
        }
        Collections.reverse(newestFirst);
        return List.copyOf(newestFirst);
    }

    private Map<String, String> readProductionManifest(Projects.ProjectInfo project) {
        Path root = projects.getProjectsDirectory().resolve(project.code()).resolve("production").normalize();
        Path file = root.resolve("_active-artifacts.json");
        if (!file.startsWith(root) || Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Map.of();
        try {
            Map<String, Object> raw = JSON.readValue(Files.readAllBytes(file), new TypeReference<>() { });
            Map<String, String> result = new LinkedHashMap<>();
            Object entries = raw.get("artifacts");
            if (entries instanceof Map<?, ?> map) map.forEach((key, value) -> {
                if (key != null && value != null && VERSION_PATTERN.matcher(value.toString()).matches()) result.put(key.toString(), value.toString());
            });
            return result;
        } catch (IOException exception) {
            throw new IllegalArgumentException("The Production active-artifact manifest cannot be read.", exception);
        }
    }

    private HTTP.Response authorizeAdministrator(HTTP.Request request) {
        if (!running.get()) return error(503, "template_service_unavailable", "The project template service is unavailable.");
        Session session = authentication.currentSession(request);
        if (session == null) return error(401, "authentication_required", "Sign in to use project templates.");
        if (session.mustChangePassword()) return error(403, "password_change_required", "Change your password before using project templates.");
        if (!session.administrator() || request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null
                || !request.remoteAddress().getAddress().isLoopbackAddress()) {
            return error(403, "local_administrator_required", "Only the local main administrator can export or import project templates.");
        }
        return null;
    }

    private static Map<String, byte[]> readZip(byte[] archive) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        int total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (names.size() >= MAX_ENTRIES) throw new IllegalArgumentException("The template contains too many ZIP entries.");
                String rawName = entry.getName();
                String name = safeZipEntryName(entry.isDirectory() ? rawName.substring(0, rawName.length() - 1) : rawName);
                if (!names.add(name.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("The template ZIP contains a duplicate entry.");
                if (entry.isDirectory()) {
                    if (zip.read() != -1) throw new IllegalArgumentException("A template ZIP directory contains file data.");
                    zip.closeEntry();
                    continue;
                }
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_UNCOMPRESSED_BYTES) throw new IllegalArgumentException("The template expands beyond the 64 MiB safety limit.");
                    if (name.startsWith("payload/") && (long) content.size() + read > MAX_FILE_BYTES) {
                        throw new IllegalArgumentException("A template source file exceeds the per-file size limit.");
                    }
                    content.write(buffer, 0, read);
                }
                entries.put(name, content.toByteArray());
                zip.closeEntry();
            }
        }
        return entries;
    }

    private static String safeZipEntryName(String name) {
        if (name == null || name.isBlank() || name.length() > 512 || name.startsWith("/")
                || name.startsWith("\\") || name.contains("\\") || name.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("The template ZIP contains an unsafe entry path.");
        }
        for (String part : name.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..") || part.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("The template ZIP contains a path traversal entry.");
            }
        }
        return name;
    }

    private static String safeArtifactRelativePath(String path) {
        if (path == null || path.isBlank() || path.length() > 512 || path.startsWith("/")
                || path.startsWith("\\") || path.contains("\\") || path.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("An artifact contains an unsafe relative file path.");
        }
        for (String part : path.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..") || part.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("An artifact contains a path traversal file.");
            }
        }
        return path;
    }

    private static boolean isExcludedFile(String relativePath) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        String base = lower.substring(lower.lastIndexOf('/') + 1);
        if (base.equals(".env") || base.startsWith(".env.") || base.equals("app.properties")
                || base.equals("panel.properties") || base.equals("security.properties")
                || base.equals("application.properties") || base.equals("application.yml")
                || base.equals("application.yaml") || base.equals("credentials.json")
                || base.equals("secrets.json") || base.equals("secrets.properties")
                || base.equals("id_rsa") || base.equals("id_ed25519") || base.equals(".htpasswd")) return true;
        if (base.endsWith(".jks") || base.endsWith(".p12") || base.endsWith(".pfx")
                || base.endsWith(".pem") || base.endsWith(".key") || base.endsWith(".crt")) return true;
        return lower.startsWith("config/") || lower.contains("/config/") || lower.startsWith("writable/")
                || lower.startsWith("backups/") || lower.startsWith("logs/") || lower.startsWith("tmp/");
    }


    private static boolean containsEmbeddedSecret(byte[] bytes) {
        String content = new String(bytes, StandardCharsets.UTF_8);
        if (Pattern.compile("(?i)jdbc:(?:sqlserver|postgresql|mysql|oracle)://").matcher(content).find()) return true;
        Pattern literalSecret = Pattern.compile(
                "(?im)\\b(?:[A-Z0-9_]*(?:PASSWORD|PASSWD|SECRET|TOKEN|API_KEY|PRIVATE_KEY|JDBC_URL|CONNECTION_STRING|CLIENT_SECRET)[A-Z0-9_]*)\\b\\s*[:=]\\s*(?:\"[^\"\\r\\n]{4,}\"|'[^'\\r\\n]{4,}')");
        if (literalSecret.matcher(content).find()) return true;
        return Pattern.compile("(?s)-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----").matcher(content).find();
    }

    private static List<String> splitGo(String sql) {
        if (sql == null || sql.isBlank()) return List.of();
        String normalized = sql.replace("\r\n", "\n").replace('\r', '\n');
        String[] parts = GO_LINE.split(normalized);
        List<String> result = new ArrayList<>();
        for (String part : parts) if (!part.isBlank()) result.add(part.trim());
        return result;
    }

    private static List<ArtifactDependency> parseDependencies(Object value) {
        List<ArtifactDependency> result = new ArrayList<>();
        if (!(value instanceof List<?> rows)) return result;
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map)) continue;
            try {
                ArtifactKind kind = ArtifactKind.fromId(String.valueOf(map.get("kind")));
                String name = String.valueOf(map.get("name"));
                String version = String.valueOf(map.get("version"));
                if (ARTIFACT_PATTERN.matcher(name).matches() && VERSION_PATTERN.matcher(version).matches()) {
                    result.add(new ArtifactDependency(kind, name, version));
                }
            } catch (IllegalArgumentException ignored) {
                // Unsupported/invalid historical dependency metadata is not imported as a forged graph edge.
            }
        }
        return result;
    }

    private static List<Map<String, Object>> dependenciesToMaps(List<ArtifactDependency> dependencies) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (ArtifactDependency dependency : dependencies) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", dependency.kind().id());
            item.put("name", dependency.name());
            item.put("version", dependency.version());
            result.add(item);
        }
        return result;
    }

    private static Map<String, Object> jsonMap(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return Map.of();
        try { return JSON.readValue(bytes, new TypeReference<>() { }); }
        catch (IOException ignored) { return Map.of(); }
    }

    private static boolean isDatabaseKind(ArtifactKind kind) {
        return kind == ArtifactKind.DATABASE_SCRIPT || kind == ArtifactKind.TABLE
                || kind == ArtifactKind.PROCEDURE || kind == ArtifactKind.VIEW || kind == ArtifactKind.FUNCTION;
    }

    private static boolean validIdentifier(String value) {
        return value != null && IDENTIFIER_PATTERN.matcher(value).matches();
    }

    private static boolean isBuiltInSchema(String schema) {
        return schema.equalsIgnoreCase("dbo") || schema.equalsIgnoreCase("security")
                || schema.equalsIgnoreCase("guest") || schema.equalsIgnoreCase("sys")
                || schema.equalsIgnoreCase("INFORMATION_SCHEMA");
    }

    private static String generatedVersion(int counter) {
        return "v.0.0.0.0." + counter;
    }

    private static String versionKey(ArtifactKind kind, String name, String version) {
        return kind.id() + "|" + name + "|" + version;
    }

    private static int parsePort(String text) {
        try {
            int value = Integer.parseInt(Objects.toString(text, "").trim());
            if (value < 1 || value > 65535) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Production and Stage ports must be whole numbers between 1 and 65535.");
        }
    }

    private static void putZipEntry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0L);
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 is unavailable.", exception); }
    }

    private static String bounded(String value, int max, String field) {
        if (value == null || value.isBlank() || value.length() > max) throw new IllegalArgumentException(field + " must contain 1 to " + max + " characters.");
        return value;
    }

    private static String boundedDefault(String value, int max, String fallback) {
        String result = value == null || value.isBlank() ? fallback : value;
        return result.length() > max ? result.substring(0, max) : result;
    }

    private static String string(Object value) { return value == null ? "" : String.valueOf(value).trim(); }
    private static int number(Object value) { return value instanceof Number number ? number.intValue() : parseInteger(value, 0); }
    private static int parseInteger(Object value, int fallback) { try { return Integer.parseInt(String.valueOf(value)); } catch (RuntimeException ignored) { return fallback; } }
    private static boolean truth(Object value) { return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value)); }
    private static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> source)) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, item) -> { if (key != null) result.put(key.toString(), item); });
        return result;
    }
    private static List<Map<String, Object>> listOfMaps(Object value) {
        if (!(value instanceof List<?> rows)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object row : rows) if (row instanceof Map<?, ?>) result.add(map(row));
        return result;
    }
    private static String safeMessage(Throwable exception) {
        String message = exception == null ? "Unknown error." : exception.getMessage();
        if (message == null || message.isBlank()) return exception == null ? "Unknown error." : exception.getClass().getSimpleName();
        return message.length() > 1200 ? message.substring(0, 1200) : message;
    }
    private static HTTP.Response error(int status, String code, String message) {
        return HTTP.Response.json(status, Map.of("success", false, "error", code, "message", message));
    }
    private void rollback(Projects.ProjectInfo created) {
        if (created == null) return;
        try {
            projects.rollbackProjectCreation(created);
        } catch (RuntimeException rollbackFailure) {
            // Preserve the original import error, but leave a full diagnostic
            // in the protected server log for manual cleanup if rollback fails.
            LOGGER.log(Level.SEVERE, "Project template import failed and automatic rollback was incomplete for "
                    + created.code() + ". Manual project/database cleanup may be required.", rollbackFailure);
        }
    }

    private static void register(HTTP http, List<Route> added, String method, String path, HTTP.Handler handler) {
        http.route(method, path, handler);
        added.add(new Route(method, path));
    }
    private static void removeRoutes(HTTP http, List<Route> routes) {
        for (int i = routes.size() - 1; i >= 0; i--) {
            Route route = routes.get(i);
            http.removeRoute(route.method(), route.path());
        }
    }

    private record Route(String method, String path) { }
    private record DatabaseScript(ArtifactKind kind, String name, String sql) { }
    private record TableSkeleton(String createSql, List<String> alterStatements) { }
    private record TemplateVersion(String sourceVersion, String message, String purpose, String authorName,
                                   String createdAt, String parentVersion, List<ArtifactDependency> dependencies,
                                   Map<String, byte[]> files) { }
    private record TemplateArtifact(ArtifactKind kind, String name, String selectedVersion,
                                    List<TemplateVersion> versions) { }
    private record TemplateBundle(String sourceEnvironment, String sourceProjectName, String rootPage,
                                  List<TemplateArtifact> artifacts, Map<String, byte[]> archiveEntries,
                                  int versionCount) { }
}
