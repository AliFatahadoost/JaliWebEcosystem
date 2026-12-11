package io.jali.projects;

import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.authorization.Authorization;
import io.jali.core.Core;
import io.jali.http.HTTP;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Authenticated project filesystem explorer and safe writable-folder API.
 *
 * <p>The explorer can inspect the project directory, Stage and Production
 * files. The only paths it may create, replace, rename or delete are beneath
 * the project's {@code writable/} directory. It never accepts an operating
 * system path from the browser and rejects traversal and symbolic links.</p>
 */
public final class ProjectFiles implements Core.Subsystem {

    private static final Logger LOGGER = Logger.getLogger(ProjectFiles.class.getName());
    private static final String BASE = "/api/projects/{projectCode}/files";
    private static final long MAX_UPLOAD_BYTES = 16L * 1024L * 1024L;
    private static final long MAX_PREVIEW_BYTES = 2L * 1024L * 1024L;
    private static final long MAX_DOWNLOAD_BYTES = 64L * 1024L * 1024L;
    private static final Set<String> PRIVATE_ROOTS = Set.of("config", "backups", "logs", "tmp");
    private static final Set<String> PRIVATE_NAMES = Set.of(
            ".env", ".git", ".htpasswd", "credentials.json", "secrets.json", "secrets.properties", "id_rsa", "id_ed25519");
    private static final Set<String> PRIVATE_EXTENSIONS = Set.of("key", "pfx", "p12", "jks", "pem", "bak", "trn");

    private final Projects projects;
    private final Authentication authentication;
    private final Authorization authorization;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile HTTP http;
    private volatile int panelPort = 9090;
    private volatile List<Route> registeredRoutes = List.of();

    public ProjectFiles(
            Projects projects,
            Authentication authentication,
            Authorization authorization
    ) {
        this.projects = Objects.requireNonNull(projects, "Projects is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
        this.authorization = Objects.requireNonNull(authorization, "Authorization is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) return;
        if (!projects.isRunning()) {
            running.set(false);
            throw new IllegalStateException("Projects must be running before ProjectFiles.");
        }
        HTTP shared = core.http();
        panelPort = core.configuration().getPanelInt("port", 9090);
        List<Route> added = new ArrayList<>();
        try {
            register(shared, added, "GET", BASE, this::listDirectory);
            register(shared, added, "GET", BASE + "/content", this::readTextFile);
            register(shared, added, "GET", BASE + "/download", this::downloadFile);
            register(shared, added, "POST", BASE + "/upload", this::uploadFile);
            register(shared, added, "POST", BASE + "/folders", this::createFolder);
            register(shared, added, "PATCH", BASE + "/rename", this::renameEntry);
            register(shared, added, "DELETE", BASE, this::deleteEntry);
            this.http = shared;
            this.registeredRoutes = List.copyOf(added);
            LOGGER.info("Project File Explorer API registered.");
        } catch (RuntimeException exception) {
            removeRoutes(shared, added);
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        HTTP current = http;
        if (current != null) removeRoutes(current, registeredRoutes);
        registeredRoutes = List.of();
        http = null;
    }

    private void register(HTTP target, List<Route> added, String method, String path, HTTP.Handler handler) {
        target.route(method, path, handler);
        added.add(new Route(method, path));
    }

    private static void removeRoutes(HTTP target, List<Route> routes) {
        for (int index = routes.size() - 1; index >= 0; index--) {
            Route route = routes.get(index);
            target.removeRoute(route.method(), route.path());
        }
    }

    private HTTP.Response listDirectory(HTTP.Request request) {
        Access access = access(request, "files:read");
        if (access.denied() != null) return access.denied();
        String relative = request.queryParam("path", "");
        try {
            Path directory = resolve(access.projectRoot(), relative, true);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                return error(404, "directory_not_found", "The requested project folder does not exist.");
            }
            boolean canWrite = authorization.hasPermission(access.session(), access.projectCode(), "files:write");
            List<Map<String, Object>> entries = new ArrayList<>();
            try (var stream = Files.list(directory)) {
                for (Path child : stream.sorted(Comparator
                        .comparing((Path path) -> !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                        .thenComparing(path -> path.getFileName().toString().toLowerCase(Locale.ROOT))).toList()) {
                    if (!isVisiblePath(relativeTo(access.projectRoot(), child)) || !isSafeExistingPath(child)) continue;
                    if (!Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
                            && !Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) continue;
                    entries.add(entry(access.projectRoot(), child, canWrite));
                }
            }
            String normalized = normalizeRelative(relative);
            String parent = normalized.isEmpty() ? "" : parentPath(normalized);
            return HTTP.Response.json(Map.of(
                    "projectCode", access.projectCode(),
                    "path", normalized,
                    "parentPath", parent,
                    "canWrite", canWrite && isWritableDirectory(normalized),
                    "entries", entries
            ));
        } catch (IOException | IllegalArgumentException exception) {
            LOGGER.log(Level.FINE, "Project file listing rejected.", exception);
            return error(400, "invalid_project_path", "The requested folder path is invalid or cannot be read.");
        }
    }

    private HTTP.Response readTextFile(HTTP.Request request) {
        Access access = access(request, "files:read");
        if (access.denied() != null) return access.denied();
        String relative = request.queryParam("path");
        try {
            Path file = resolve(access.projectRoot(), relative, true);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return error(404, "file_not_found", "The requested file does not exist.");
            }
            long size = Files.size(file);
            if (size > MAX_PREVIEW_BYTES) {
                return error(413, "preview_too_large", "Files larger than 2 MiB cannot be previewed in the explorer.");
            }
            byte[] bytes = readBoundedFile(file, MAX_PREVIEW_BYTES);
            if (bytes == null) return error(413, "preview_too_large", "Files larger than 2 MiB cannot be previewed in the explorer.");
            if (!isTextFile(file.getFileName().toString(), bytes)) {
                return error(415, "binary_preview_not_supported", "This file is binary. Use Download to save it.");
            }
            String content = new String(bytes, StandardCharsets.UTF_8);
            return HTTP.Response.json(Map.of(
                    "path", normalizeRelative(relative),
                    "name", file.getFileName().toString(),
                    "sizeBytes", bytes.length,
                    "contentType", contentType(file.getFileName().toString()),
                    "content", content
            ));
        } catch (IOException | IllegalArgumentException exception) {
            LOGGER.log(Level.FINE, "Project file preview rejected.", exception);
            return error(400, "file_read_failed", "The requested file could not be previewed.");
        }
    }

    private HTTP.Response downloadFile(HTTP.Request request) {
        Access access = access(request, "files:read");
        if (access.denied() != null) return access.denied();
        String relative = request.queryParam("path");
        try {
            Path file = resolve(access.projectRoot(), relative, true);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return error(404, "file_not_found", "The requested file does not exist.");
            }
            long size = Files.size(file);
            if (size > MAX_DOWNLOAD_BYTES) {
                return error(413, "download_too_large", "This file exceeds the 64 MiB explorer download limit.");
            }
            String name = file.getFileName().toString();
            String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
            byte[] bytes = readBoundedFile(file, MAX_DOWNLOAD_BYTES);
            if (bytes == null) return error(413, "download_too_large", "This file exceeds the 64 MiB explorer download limit.");
            return HTTP.Response.bytes(200, "application/octet-stream", bytes)
                    .withHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded)
                    .withHeader("X-Content-Type-Options", "nosniff")
                    .withHeader("Cache-Control", "no-store");
        } catch (IOException | IllegalArgumentException exception) {
            LOGGER.log(Level.FINE, "Project file download rejected.", exception);
            return error(400, "file_download_failed", "The requested file could not be downloaded.");
        }
    }

    private HTTP.Response uploadFile(HTTP.Request request) {
        Access access = access(request, "files:write");
        if (access.denied() != null) return access.denied();
        String relative = request.queryParam("path");
        if (!isWritablePath(relative)) {
            return error(400, "writable_folder_only", "Uploads are allowed only beneath the project's writable/ folder.");
        }
        byte[] bytes = request.body();
        if (bytes.length > MAX_UPLOAD_BYTES) {
            return error(413, "upload_too_large", "The maximum upload size is 16 MiB.");
        }
        Path temporary = null;
        try {
            Path target = resolve(access.projectRoot(), relative, false);
            Path writableRoot = access.projectRoot().resolve("writable").normalize();
            if (!target.startsWith(writableRoot) || target.equals(writableRoot)) {
                return error(400, "writable_folder_only", "Uploads are allowed only beneath writable/.");
            }
            Path parent = target.getParent();
            ensureDirectoryChain(access.projectRoot(), parent);
            rejectSymlinkChain(access.projectRoot(), target);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    return error(409, "upload_target_not_file", "The upload target is not a regular file.");
                }
                if (!"true".equalsIgnoreCase(request.queryParam("overwrite", "false"))) {
                    return error(409, "file_already_exists", "A file with this name already exists. Enable overwrite to replace it.");
                }
            }
            temporary = parent.resolve(".jali-upload-" + java.util.UUID.randomUUID() + ".tmp");
            Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            moveIntoPlace(temporary, target, "true".equalsIgnoreCase(request.queryParam("overwrite", "false")));
            temporary = null;
            return HTTP.Response.json(201, Map.of(
                    "success", true,
                    "path", normalizeRelative(relative),
                    "sizeBytes", bytes.length
            ));
        } catch (IOException | IllegalArgumentException exception) {
            LOGGER.log(Level.WARNING, "Project writable upload failed.", exception);
            return error(400, "upload_failed", "The file could not be written safely beneath writable/.");
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException ignored) { }
            }
        }
    }

    private HTTP.Response createFolder(HTTP.Request request) {
        Access access = access(request, "files:write");
        if (access.denied() != null) return access.denied();
        try {
            Map<?, ?> body = request.json(Map.class);
            String parent = string(body.get("path"));
            String name = string(body.get("name"));
            if (!isSafeName(name)) return error(400, "invalid_folder_name", "Enter a valid folder name.");
            String relative = join(parent, name);
            if (!isWritablePath(relative)) return error(403, "writable_folder_only", "Folders can only be created beneath writable/.");
            Path target = resolve(access.projectRoot(), relative, false);
            ensureDirectoryChain(access.projectRoot(), target.getParent());
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return error(409, "path_already_exists", "A file or folder already exists with this name.");
            Files.createDirectory(target);
            return HTTP.Response.json(201, Map.of("success", true, "path", normalizeRelative(relative)));
        } catch (HTTP.HttpException exception) {
            return error(400, "invalid_request", "The folder request body is invalid.");
        } catch (IOException | IllegalArgumentException exception) {
            return error(400, "folder_create_failed", "The folder could not be created safely.");
        }
    }

    private HTTP.Response renameEntry(HTTP.Request request) {
        Access access = access(request, "files:write");
        if (access.denied() != null) return access.denied();
        try {
            Map<?, ?> body = request.json(Map.class);
            String relative = string(body.get("path"));
            String newName = string(body.get("newName"));
            if (!isWritablePath(relative) || !isSafeName(newName)) {
                return error(400, "writable_folder_only", "Only entries beneath writable/ can be renamed.");
            }
            Path source = resolve(access.projectRoot(), relative, true);
            if (source.equals(access.projectRoot().resolve("writable"))) {
                return error(400, "cannot_rename_writable_root", "The writable/ root folder cannot be renamed.");
            }
            Path target = resolve(access.projectRoot(), join(parentPath(normalizeRelative(relative)), newName), false);
            if (!target.startsWith(access.projectRoot().resolve("writable").normalize())) {
                return error(400, "invalid_rename_target", "The new name must remain within writable/.");
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) return error(409, "path_already_exists", "An entry with that name already exists.");
            rejectSymlinkChain(access.projectRoot(), source);
            Files.move(source, target);
            return HTTP.Response.json(Map.of("success", true, "path", relativeTo(access.projectRoot(), target)));
        } catch (HTTP.HttpException exception) {
            return error(400, "invalid_request", "The rename request body is invalid.");
        } catch (IOException | IllegalArgumentException exception) {
            return error(400, "rename_failed", "The entry could not be renamed safely.");
        }
    }

    private HTTP.Response deleteEntry(HTTP.Request request) {
        Access access = access(request, "files:write");
        if (access.denied() != null) return access.denied();
        String relative = request.queryParam("path");
        if (!isWritablePath(relative) || "writable".equals(normalizeRelative(relative))) {
            return error(400, "writable_folder_only", "Only entries beneath writable/ can be deleted; the writable/ root is protected.");
        }
        try {
            Path target = resolve(access.projectRoot(), relative, true);
            rejectSymlinkChain(access.projectRoot(), target);
            Files.delete(target); // Deliberately non-recursive: non-empty folders are protected.
            return HTTP.Response.json(Map.of("success", true, "path", normalizeRelative(relative)));
        } catch (java.nio.file.DirectoryNotEmptyException exception) {
            return error(409, "folder_not_empty", "The folder is not empty. Delete or move its contents first.");
        } catch (IOException | IllegalArgumentException exception) {
            return error(400, "delete_failed", "The entry could not be deleted safely.");
        }
    }

    private Access access(HTTP.Request request, String permission) {
        if (!running.get() || request == null || request.localAddress() == null
                || request.localAddress().getPort() != panelPort) {
            return Access.failure(error(404, "not_found", "The requested endpoint was not found."));
        }
        Session session = authentication.currentSession(request);
        if (session == null) {
            return Access.failure(error(401, "authentication_required", "Sign in to use the Project File Explorer."));
        }
        if (session.mustChangePassword()) {
            return Access.failure(error(403, "password_change_required", "Change your password before using the Project File Explorer."));
        }
        String code = request.pathParam("projectCode");
        if (code == null || !code.matches("[A-Za-z][A-Za-z0-9_]{2,30}")) {
            return Access.failure(error(404, "project_not_found", "The requested project was not found."));
        }
        if (!authorization.hasPermission(session, code, permission)) {
            return Access.failure(error(403, "permission_denied", "Your project role does not allow this file operation."));
        }
        try {
            Projects.ProjectInfo project = projects.getProject(code).orElse(null);
            if (project == null || !project.active()) {
                return Access.failure(error(404, "project_not_found", "The requested project was not found."));
            }
            Path projectsRoot = projects.getProjectsDirectory().toRealPath();
            Path projectRoot = projectsRoot.resolve(project.code()).normalize();
            if (!projectRoot.startsWith(projectsRoot) || !isSafeExistingPath(projectRoot)
                    || !Files.isDirectory(projectRoot, LinkOption.NOFOLLOW_LINKS)) {
                return Access.failure(error(404, "project_files_not_found", "The project directory is unavailable."));
            }
            return new Access(code, projectRoot, session, null);
        } catch (IOException | RuntimeException exception) {
            return Access.failure(error(404, "project_not_found", "The requested project was not found."));
        }
    }

    private static Map<String, Object> entry(Path root, Path path, boolean canWrite) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        boolean directory = attributes.isDirectory();
        String relative = relativeTo(root, path);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", path.getFileName().toString());
        item.put("path", relative);
        item.put("type", directory ? "folder" : "file");
        item.put("directory", directory);
        item.put("sizeBytes", directory ? 0L : attributes.size());
        item.put("size", directory ? "" : humanSize(attributes.size()));
        item.put("modifiedAt", attributes.lastModifiedTime().toInstant().toString());
        item.put("extension", extension(path.getFileName().toString()));
        item.put("canWrite", canWrite && isWritablePath(relative));
        return item;
    }

    private static Path resolve(Path root, String value, boolean mustExist) throws IOException {
        String relative = normalizeRelative(value);
        if (!isVisiblePath(relative)) throw new IllegalArgumentException("The path is reserved for private project files.");
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path result = relative.isEmpty() ? normalizedRoot : normalizedRoot.resolve(relative).normalize();
        if (!result.startsWith(normalizedRoot)) throw new IllegalArgumentException("Path escaped project root.");
        rejectSymlinkChain(normalizedRoot, result);
        if (mustExist && !Files.exists(result, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Path does not exist.");
        return result;
    }

    private static void ensureDirectoryChain(Path projectRoot, Path directory) throws IOException {
        Path root = projectRoot.toAbsolutePath().normalize();
        Path target = directory.toAbsolutePath().normalize();
        if (!target.startsWith(root)) throw new IllegalArgumentException("Directory escaped project root.");
        if (!isSafeExistingPath(root)) throw new IllegalArgumentException("Project root must be a physical directory.");
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Project root is not a directory.");
        Path cursor = root;
        for (Path segment : root.relativize(target)) {
            cursor = cursor.resolve(segment);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                if (!isSafeExistingPath(cursor) || !Files.isDirectory(cursor, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalArgumentException("A writable parent is not a safe directory.");
                }
            } else {
                Files.createDirectory(cursor);
            }
        }
    }

    private static void rejectSymlinkChain(Path root, Path target) throws IOException {
        Path safeRoot = root.toAbsolutePath().normalize();
        Path safeTarget = target.toAbsolutePath().normalize();
        if (!safeTarget.startsWith(safeRoot)) throw new IllegalArgumentException("Path escaped project root.");
        if (!isSafeExistingPath(safeRoot)) throw new IllegalArgumentException("Project root must be a physical directory.");
        Path cursor = safeRoot;
        for (Path segment : safeRoot.relativize(safeTarget)) {
            cursor = cursor.resolve(segment);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS) && !isSafeExistingPath(cursor)) {
                throw new IllegalArgumentException("Links and path aliases are not allowed in project files.");
            }
        }
    }

    private static boolean isSafeExistingPath(Path path) throws IOException {
        return !Files.isSymbolicLink(path) && path.equals(path.toRealPath());
    }

    private static byte[] readBoundedFile(Path path, long maxBytes) throws IOException {
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes((int) maxBytes + 1);
            return bytes.length <= maxBytes ? bytes : null;
        }
    }

    private static boolean isVisiblePath(String relative) {
        if (relative.isEmpty()) return true;
        String[] segments = relative.toLowerCase(Locale.ROOT).split("/");
        if (PRIVATE_ROOTS.contains(segments[0])) return false;
        for (String segment : segments) {
            if (!isSafeName(segment) || PRIVATE_NAMES.contains(segment) || segment.startsWith(".env.")
                    || PRIVATE_EXTENSIONS.contains(extension(segment))) return false;
        }
        return true;
    }

    private static void moveIntoPlace(Path temporary, Path target, boolean overwrite) throws IOException {
        try {
            if (overwrite) Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            if (overwrite) Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(temporary, target);
        }
    }

    private static boolean isTextFile(String name, byte[] bytes) {
        String extension = extension(name);
        if (List.of("html", "htm", "css", "js", "mjs", "cjs", "java", "json", "xml", "sql", "md", "txt", "properties", "yml", "yaml", "sh", "csv", "tsv", "svg", "log", "conf", "ini", "env", "gradle", "pom").contains(extension)) return true;
        int scan = Math.min(bytes.length, 8192);
        for (int index = 0; index < scan; index++) if (bytes[index] == 0) return false;
        return scan > 0;
    }

    private static String contentType(String name) {
        String ext = extension(name);
        return switch (ext) {
            case "html", "htm" -> "text/html; charset=UTF-8";
            case "css" -> "text/css; charset=UTF-8";
            case "js", "mjs", "cjs" -> "text/javascript; charset=UTF-8";
            case "json" -> "application/json; charset=UTF-8";
            case "xml" -> "application/xml; charset=UTF-8";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "avif" -> "image/avif";
            case "bmp" -> "image/bmp";
            case "ico" -> "image/x-icon";
            case "svg" -> "image/svg+xml";
            case "woff" -> "font/woff";
            case "woff2" -> "font/woff2";
            case "pdf" -> "application/pdf";
            case "zip" -> "application/zip";
            case "csv" -> "text/csv; charset=UTF-8";
            case "txt", "md", "sql", "java", "log" -> "text/plain; charset=UTF-8";
            default -> "application/octet-stream";
        };
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String normalizeRelative(String value) {
        if (value == null || value.isBlank()) return "";
        if (value.length() > 1024 || value.startsWith("/") || value.startsWith("\\") || value.indexOf('\\') >= 0 || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid project-relative path.");
        }
        String[] parts = value.split("/", -1);
        for (String part : parts) {
            if (!isSafeName(part)) {
                throw new IllegalArgumentException("Invalid project-relative path segment.");
            }
        }
        return String.join("/", parts);
    }

    private static boolean isWritablePath(String value) {
        if (value == null) return false;
        String normalized;
        try { normalized = normalizeRelative(value); }
        catch (IllegalArgumentException exception) { return false; }
        return normalized.startsWith("writable/");
    }

    private static boolean isWritableDirectory(String value) {
        String normalized = normalizeRelative(value);
        return "writable".equals(normalized) || normalized.startsWith("writable/");
    }

    private static boolean isSafeName(String value) {
        return value != null && !value.isBlank() && value.length() <= 160
                && !value.equals(".") && !value.equals("..")
                && value.indexOf('/') < 0 && value.indexOf('\\') < 0
                && value.indexOf(':') < 0 && !value.endsWith(".") && !value.endsWith(" ")
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    private static String join(String parent, String name) {
        String base = normalizeRelative(parent);
        return base.isEmpty() ? name : base + "/" + name;
    }

    private static String parentPath(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    private static String relativeTo(Path root, Path child) {
        return root.toAbsolutePath().normalize().relativize(child.toAbsolutePath().normalize())
                .toString().replace(child.getFileSystem().getSeparator(), "/");
    }

    private static String string(Object value) { return value == null ? "" : String.valueOf(value).trim(); }

    private static HTTP.Response error(int status, String code, String message) {
        return HTTP.Response.json(status, Map.of("error", code, "message", message));
    }

    private record Route(String method, String path) { }

    private record Access(String projectCode, Path projectRoot, Session session, HTTP.Response denied) {
        static Access failure(HTTP.Response denied) {
            return new Access(null, null, null, denied);
        }
    }
}
