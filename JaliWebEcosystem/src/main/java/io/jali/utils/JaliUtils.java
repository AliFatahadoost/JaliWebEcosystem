package io.jali.utils;

import io.jali.database.Database;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.net.URLEncoder;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Comparator;

/**
 * Request-scoped helper facade made available to all Java modules.
 *
 * <p>Only the Jali runtime may bind a context. Binding is ThreadLocal and is
 * always cleared after a module invocation. SQL values are bound through the
 * project's Stage JDBC PreparedStatement path; {@code #inputName} placeholders
 * resolve only against the declared input map.</p>
 *
 * <p>File helpers are jailed to the project's writable directory. Absolute
 * paths, parent traversal and symbolic links are rejected.</p>
 */
public final class JaliUtils {

    private static final ThreadLocal<JaliContext> CURRENT = new ThreadLocal<>();

    private JaliUtils() { }

    /** Engine-only scope used to bind and reliably clear the current request. */
    public static Scope bind(JaliContext context) {
        Objects.requireNonNull(context, "JaliContext is required.");
        JaliContext previous = CURRENT.get();
        CURRENT.set(context);
        return () -> {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        };
    }

    /**
     * Creates a validated declarative endpoint descriptor.
     *
     * <p>Endpoint registration itself remains controlled by the Web Services
     * panel and immutable artifact metadata; a request handler cannot mutate
     * the live route registry while it is executing.</p>
     */
    public static Endpoint createEndpoint(String method, String path) {
        String normalizedMethod = normalizeMethod(method);
        String normalizedPath = normalizeEndpointPath(path);
        return new Endpoint(normalizedMethod, normalizedPath);
    }

    /** Parses the current request's JSON object body. */
    public static Map<String, Object> parseBody() {
        JaliContext context = current();
        if (context.body().isEmpty()) return Map.of();
        return context.body();
    }

    /** Returns the current request's URL query parameters. */
    public static Map<String, List<String>> parseUrl() {
        return current().urlParameters();
    }

    /** Returns true when the current request uses the supplied method. */
    public static boolean isMethod(String method) {
        return method != null && current().requestMethod().equalsIgnoreCase(method.trim());
    }

    /** Returns the current HTTP method. */
    public static String requestMethod() {
        return current().requestMethod();
    }

    /** Returns the current endpoint path. */
    public static String requestPath() {
        return current().requestPath();
    }

    /** Returns the current server time as a JDBC timestamp. */
    public static Timestamp now() {
        return Timestamp.from(java.time.Instant.now());
    }

    /** Returns the request token. The same value is exposed as REQUEST_TOKEN on JaliModule. */
    public static String requestToken() {
        return current().requestToken();
    }

    /**
     * Hides every rendered HTML element carrying this access-code for the
     * current page request. All access-code attributes are stripped before
     * the HTML is sent to the browser.
     */
    public static void disableElement(int accessCodeNumber) {
        current().disableElement(accessCodeNumber);
    }

    /** Returns the HTML currently being prepared by authorizationAccessPage. */
    public static String pageHtml() {
        return current().pageHtml();
    }

    /** Replaces the HTML that will be filtered and returned to the browser. */
    public static void setPageHtml(String html) {
        current().setPageHtml(html);
    }

    /** Returns the page's declared URL context during page authorization. */
    public static String pageContext() {
        return current().pageContext();
    }

    /** Returns a declared module input after the runtime has validated it. */
    public static Object input(String name) {
        return current().input(name);
    }

    /**
     * Executes a SELECT or stored procedure that returns a result set against
     * the database belonging to the current request environment (Stage or
     * Production). Both positional {@code ?} and named {@code #inputName}
     * placeholders are supported.
     */
    public static List<Map<String, Object>> runQuery(String sql, Object... suppliedParameters) {
        BoundSql bound = bindSql(sql, suppliedParameters);
        JaliContext context = current();
        return context.database().queryProjectFirstResult(
                context.projectCode(),
                currentEnvironment(context),
                10000,
                bound.sql(),
                bound.parameters().toArray()
        );
    }

    /** Executes a parameterized data statement against the current request environment. */
    public static int runUpdate(String sql, Object... suppliedParameters) {
        BoundSql bound = bindSql(sql, suppliedParameters);
        JaliContext context = current();
        return context.database().updateProject(
                context.projectCode(),
                currentEnvironment(context),
                bound.sql(),
                bound.parameters().toArray()
        );
    }

    private static Database.Environment currentEnvironment(JaliContext context) {
        String environment = context.environment();
        if ("PRODUCTION".equalsIgnoreCase(environment)) return Database.Environment.PRODUCTION;
        if ("STAGE".equalsIgnoreCase(environment)) return Database.Environment.STAGE;
        throw new IllegalStateException("Unsupported Jali request environment: " + environment);
    }

    /** Creates a new file under writable/ and fails if it already exists. */
    public static Path createFile(String relativeName, String content) {
        return createFile(relativeName,
                content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8));
    }

    /** Creates a new file under writable/ and fails if it already exists. */
    public static Path createFile(String relativeName, byte[] content) {
        Path target = resolveWritable(relativeName);
        try {
            createSafeParents(target.getParent());
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("The writable file already exists.");
            }
            Files.write(target, content == null ? new byte[0] : content,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return target;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create the writable file.", exception);
        }
    }

    /** Creates or replaces a file under writable/. */
    public static Path saveFile(String relativeName, String content) {
        return saveFile(relativeName,
                content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8));
    }

    /** Creates or replaces a file under writable/. */
    public static Path saveFile(String relativeName, byte[] content) {
        Path target = resolveWritable(relativeName);
        try {
            createSafeParents(target.getParent());
            rejectExistingSymlinkChain(target);
            Files.write(target, content == null ? new byte[0] : content,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            return target;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not save the writable file.", exception);
        }
    }

    /** Modifies an existing regular file under writable/. */
    public static Path modifyFile(String relativeName, String content) {
        Path target = resolveWritable(relativeName);
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Only an existing writable file can be modified.");
        }
        return saveFile(relativeName, content);
    }

    /** Reads a regular file under writable/. */
    public static byte[] readFile(String relativeName) {
        Path target = resolveWritable(relativeName);
        try {
            rejectExistingSymlinkChain(target);
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("The writable file does not exist.");
            }
            long size = Files.size(target);
            if (size > 16L * 1024L * 1024L) {
                throw new IllegalStateException("The writable file exceeds the 16 MiB limit.");
            }
            return Files.readAllBytes(target);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read the writable file.", exception);
        }
    }

    /** Reads a writable text file as UTF-8. */
    public static String readTextFile(String relativeName) {
        return new String(readFile(relativeName), StandardCharsets.UTF_8);
    }

    /**
     * Creates a directory (and any missing parents) beneath writable/.
     * Symbolic links and traversal segments are rejected.
     */
    public static Path createDirectory(String relativeName) {
        Path target = resolveWritable(relativeName);
        try {
            createSafeParents(target);
            rejectExistingSymlinkChain(target);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalStateException("A file already exists at the requested directory path.");
                }
            } else {
                Files.createDirectory(target);
            }
            return target;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create the writable directory.", exception);
        }
    }

    /** Returns whether a regular writable file exists. */
    public static boolean fileExists(String relativeName) {
        Path target = resolveWritable(relativeName);
        try {
            rejectExistingSymlinkChain(target);
            return Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not inspect the writable file.", exception);
        }
    }

    /** Deletes one regular file beneath writable/; directories are never recursively removed. */
    public static boolean deleteFile(String relativeName) {
        Path target = resolveWritable(relativeName);
        try {
            rejectExistingSymlinkChain(target);
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) return false;
            return Files.deleteIfExists(target);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not delete the writable file.", exception);
        }
    }

    /** Lists direct files and folders beneath a writable directory. */
    public static List<WritableEntry> listFiles(String relativeDirectory) {
        JaliContext context = current();
        Path directory;
        if (relativeDirectory == null || relativeDirectory.isBlank()) {
            directory = context.writableDirectory().toAbsolutePath().normalize();
        } else {
            directory = resolveWritable(relativeDirectory);
        }
        try {
            rejectExistingSymlinkChain(directory);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("The writable directory does not exist.");
            }
            List<WritableEntry> entries = new ArrayList<>();
            try (var stream = Files.list(directory)) {
                stream.filter(path -> !Files.isSymbolicLink(path))
                        .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                                || Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        .sorted(Comparator.comparing(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)))
                        .forEach(path -> {
                            try {
                                boolean folder = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
                                entries.add(new WritableEntry(
                                        path.getFileName().toString(), folder,
                                        folder ? 0L : Files.size(path),
                                        Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis()));
                            } catch (IOException exception) {
                                throw new IllegalStateException("Could not inspect a writable directory entry.", exception);
                            }
                        });
            }
            return List.copyOf(entries);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not list the writable directory.", exception);
        }
    }

    /** Returns the browser URL for a file beneath writable/; suitable for an img src. */
    public static String fileUrl(String relativeName) {
        Path target = resolveWritable(relativeName);
        String relative = current().writableDirectory().toAbsolutePath().normalize()
                .relativize(target).toString().replace(target.getFileSystem().getSeparator(), "/");
        String encoded = java.util.Arrays.stream(relative.split("/", -1))
                .map(segment -> URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(java.util.stream.Collectors.joining("/"));
        return current().applicationBasePath() + "writable/" + encoded;
    }

    /** Alias for fileUrl, intended to make image and download call sites self-documenting. */
    public static String getFileUrl(String relativeName) {
        return fileUrl(relativeName);
    }

    /** Saves the raw body of the current endpoint request beneath writable/. */
    public static Path saveRequestBodyAsFile(String relativeName) {
        byte[] body = current().rawBody();
        if (body.length > 16 * 1024 * 1024) {
            throw new IllegalArgumentException("The uploaded file exceeds the 16 MiB limit.");
        }
        return saveFile(relativeName, body);
    }

    /**
     * Stores the raw body of the current upload request and returns its
     * project-relative browser URL. Use this in a Java endpoint that accepts
     * a raw File/Blob body (Content-Type may be image/*, application/pdf, etc.).
     */
    public static String storeUploadedFile(String relativeName) {
        saveRequestBodyAsFile(relativeName);
        return fileUrl(relativeName);
    }

    /** Alias intended for image tags: {@code <img src="...">}. */
    public static String imageUrl(String relativeName) {
        return fileUrl(relativeName);
    }

    /** Returns a browser URL that serves a writable file as an attachment. */
    public static String downloadUrl(String relativeName) {
        return fileUrl(relativeName) + "?download=1";
    }

    /** Returns the byte size of an existing writable file. */
    public static long fileSize(String relativeName) {
        Path target = resolveWritable(relativeName);
        try {
            rejectExistingSymlinkChain(target);
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("The writable file does not exist.");
            }
            return Files.size(target);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not inspect the writable file size.", exception);
        }
    }

    /** Returns a copy of the raw request body for custom file handlers. */
    public static byte[] rawRequestBody() {
        return current().rawBody();
    }

    /** Returns the base URL path of the active Stage or Production project context. */
    public static String applicationBasePath() {
        return current().applicationBasePath();
    }

    /** Returns the current module's project code. */
    public static String projectCode() {
        return current().projectCode();
    }

    /** Returns the current module's Stage environment label. */
    public static String environment() {
        return current().environment();
    }

    private static JaliContext current() {
        JaliContext context = CURRENT.get();
        if (context == null) {
            throw new IllegalStateException("JaliUtils may only be used while a Jali module is executing.");
        }
        return context;
    }

    private static BoundSql bindSql(String sql, Object[] supplied) {
        if (sql == null || sql.isBlank() || sql.length() > 200_000) {
            throw new IllegalArgumentException("SQL must contain 1 to 200,000 characters.");
        }
        Object[] positional = supplied == null ? new Object[0] : supplied;
        int positionalIndex = 0;
        StringBuilder output = new StringBuilder(sql.length() + 16);
        List<Object> parameters = new ArrayList<>();
        JaliContext context = current();

        boolean singleQuote = false;
        boolean doubleQuote = false;
        boolean bracketIdentifier = false;
        boolean lineComment = false;
        int blockCommentDepth = 0;

        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';

            if (lineComment) {
                output.append(c);
                if (c == '\n' || c == '\r') lineComment = false;
                continue;
            }
            if (blockCommentDepth > 0) {
                output.append(c);
                if (c == '/' && next == '*') {
                    output.append(next); i++; blockCommentDepth++;
                } else if (c == '*' && next == '/') {
                    output.append(next); i++; blockCommentDepth--;
                }
                continue;
            }
            if (singleQuote) {
                output.append(c);
                if (c == '\'' && next == '\'') { output.append(next); i++; }
                else if (c == '\'') singleQuote = false;
                continue;
            }
            if (doubleQuote) {
                output.append(c);
                if (c == '"' && next == '"') { output.append(next); i++; }
                else if (c == '"') doubleQuote = false;
                continue;
            }
            if (bracketIdentifier) {
                output.append(c);
                if (c == ']' && next == ']') { output.append(next); i++; }
                else if (c == ']') bracketIdentifier = false;
                continue;
            }

            if (c == '-' && next == '-') {
                output.append(c).append(next); i++; lineComment = true; continue;
            }
            if (c == '/' && next == '*') {
                output.append(c).append(next); i++; blockCommentDepth = 1; continue;
            }
            if (c == '\'') { output.append(c); singleQuote = true; continue; }
            if (c == '"') { output.append(c); doubleQuote = true; continue; }
            if (c == '[') { output.append(c); bracketIdentifier = true; continue; }

            if (c == '?') {
                if (positionalIndex >= positional.length) {
                    throw new IllegalArgumentException("Not enough positional SQL parameters were supplied.");
                }
                output.append('?');
                parameters.add(positional[positionalIndex++]);
                continue;
            }
            if (c == '#' && i + 1 < sql.length()
                    && (Character.isLetter(sql.charAt(i + 1)) || sql.charAt(i + 1) == '_')) {
                int start = i + 1;
                int end = start + 1;
                while (end < sql.length()) {
                    char candidate = sql.charAt(end);
                    if (!Character.isLetterOrDigit(candidate) && candidate != '_') break;
                    end++;
                }
                String name = sql.substring(start, end);
                if (!context.inputs().containsKey(name)) {
                    throw new IllegalArgumentException("Named SQL input is not declared: #" + name);
                }
                output.append('?');
                parameters.add(context.inputs().get(name));
                i = end - 1;
                continue;
            }
            output.append(c);
        }

        if (positionalIndex != positional.length) {
            throw new IllegalArgumentException("More positional SQL parameters were supplied than the SQL statement uses.");
        }
        return new BoundSql(output.toString(), Collections.unmodifiableList(new ArrayList<>(parameters)));
    }

    private static Path resolveWritable(String relativeName) {
        if (relativeName == null || relativeName.isBlank() || relativeName.length() > 1024
                || relativeName.indexOf('\0') >= 0 || relativeName.indexOf('\\') >= 0) {
            throw new IllegalArgumentException("A safe writable relative file name is required.");
        }
        Path relative = Path.of(relativeName);
        if (relative.isAbsolute()) throw new IllegalArgumentException("Absolute paths are not allowed.");
        for (Path part : relative) {
            String segment = part.toString();
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Path traversal is not allowed.");
            }
        }
        Path root = current().writableDirectory().toAbsolutePath().normalize();
        Path target = root.resolve(relative).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            throw new IllegalArgumentException("The requested path is outside writable/.");
        }
        return target;
    }

    private static void createSafeParents(Path parent) throws IOException {
        Path root = current().writableDirectory().toAbsolutePath().normalize();
        if (parent == null || !parent.normalize().startsWith(root)) {
            throw new IllegalArgumentException("The requested directory is outside writable/.");
        }
        Files.createDirectories(root);
        rejectExistingSymlinkChain(root);
        Path current = root;
        Path relative = root.relativize(parent.normalize());
        for (Path segment : relative) {
            current = current.resolve(segment);
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(current) || !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalArgumentException("Writable paths cannot contain symbolic links or non-directory parents.");
                }
            } else {
                Files.createDirectory(current);
            }
        }
    }

    private static void rejectExistingSymlinkChain(Path target) throws IOException {
        Path root = current().writableDirectory().toAbsolutePath().normalize();
        if (!target.toAbsolutePath().normalize().startsWith(root)) {
            throw new IllegalArgumentException("The requested path is outside writable/.");
        }
        Path cursor = root;
        if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(cursor)) {
            throw new IllegalArgumentException("Writable directory cannot be a symbolic link.");
        }
        Path relative = root.relativize(target.toAbsolutePath().normalize());
        for (Path segment : relative) {
            cursor = cursor.resolve(segment);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(cursor)) {
                throw new IllegalArgumentException("Symbolic links are not allowed in writable/.");
            }
        }
    }

    private static String normalizeMethod(String method) {
        String value = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        if (!List.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(value)) {
            throw new IllegalArgumentException("HTTP method must be GET, POST, PUT, PATCH or DELETE.");
        }
        return value;
    }

    private static String normalizeEndpointPath(String path) {
        if (path == null || path.isBlank() || path.length() > 120 || !path.startsWith("/api/")) {
            throw new IllegalArgumentException("Endpoint path must begin with /api/.");
        }
        if (!path.matches("/api/[A-Za-z][A-Za-z0-9._~-]{0,79}")) {
            throw new IllegalArgumentException("Endpoint path must be a single route such as /api/getUsers.");
        }
        return path;
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    public record Endpoint(String method, String path) { }
    public record WritableEntry(String name, boolean directory, long sizeBytes, long modifiedAtEpochMillis) { }
    private record BoundSql(String sql, List<Object> parameters) { }
}
