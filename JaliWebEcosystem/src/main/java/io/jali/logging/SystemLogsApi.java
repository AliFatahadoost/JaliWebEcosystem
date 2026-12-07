package io.jali.logging;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jali.authentication.Authentication;
import io.jali.authentication.Authentication.Session;
import io.jali.core.Core;
import io.jali.http.HTTP;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Local-administrator-only API for the live Jali system log.
 * Reads the same structured JSONL files written by {@link Logging};
 * no separate or duplicate log store is created.
 */
public final class SystemLogsApi implements Core.Subsystem {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/api/system/logs";
    private static final int DEFAULT_LIMIT = 500;
    private static final int MAX_LIMIT = 1000;
    private static final int MAX_FILE_TAIL_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TOTAL_SCAN_BYTES = 8 * 1024 * 1024;
    private static final DateTimeFormatter DISPLAY_TIME =
            DateTimeFormatter.ofPattern("MMM dd, yyyy h:mm:ss a", Locale.US)
                    .withZone(ZoneId.systemDefault());

    private final Logging logging;
    private final Authentication authentication;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile HTTP http;

    public SystemLogsApi(Logging logging, Authentication authentication) {
        this.logging = Objects.requireNonNull(logging, "Logging is required.");
        this.authentication = Objects.requireNonNull(authentication, "Authentication is required.");
    }

    @Override
    public synchronized void start(Core core) {
        Objects.requireNonNull(core, "Core is required.");
        if (!running.compareAndSet(false, true)) return;
        if (!logging.isRunning() || !authentication.isRunning()) {
            running.set(false);
            throw new IllegalStateException("Logging and Authentication must start before SystemLogsApi.");
        }
        try {
            http = core.http();
            http.get(ROUTE, this::handleLogs);
        } catch (RuntimeException exception) {
            http = null;
            running.set(false);
            throw exception;
        }
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        HTTP shared = http;
        http = null;
        if (shared != null) shared.removeRoute("GET", ROUTE);
    }

    public boolean isRunning() {
        return running.get();
    }

    private HTTP.Response handleLogs(HTTP.Request request) {
        HTTP.Response denied = authorize(request);
        if (denied != null) return denied;
        int limit = parseLimit(request.queryParam("limit", Integer.toString(DEFAULT_LIMIT)));
        if (limit < 1 || limit > MAX_LIMIT) {
            return HTTP.Response.json(400, Map.of(
                    "success", false,
                    "error", "invalid_limit",
                    "message", "Limit must be between 1 and 1000."
            ));
        }

        Path configuredLogRoot = logging.getLogDirectory();
        if (configuredLogRoot == null) {
            return HTTP.Response.json(503, Map.of("success", false, "error", "log_directory_unavailable"));
        }
        Path logRoot = configuredLogRoot.toAbsolutePath().normalize();
        Path systemDirectory = logRoot.resolve("system").normalize();
        if (!systemDirectory.startsWith(logRoot) || Files.isSymbolicLink(logRoot)) {
            return HTTP.Response.json(500, Map.of("success", false, "error", "log_path_invalid"));
        }

        try {
            List<Map<String, Object>> entries = readRecentEntries(systemDirectory, limit);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("entries", entries);
            response.put("count", entries.size());
            response.put("limit", limit);
            response.put("loggingRunning", logging.isRunning());
            response.put("loggingHealthy", logging.isHealthy());
            response.put("queueSize", logging.getQueueSize());
            response.put("queueCapacity", logging.getQueueCapacity());
            response.put("lastWriteError", logging.getLastWriteError());
            response.put("readAt", Instant.now().toString());
            return HTTP.Response.json(200, response)
                    .withHeader("Cache-Control", "no-store, no-cache, must-revalidate")
                    .withHeader("Pragma", "no-cache")
                    .withHeader("X-Content-Type-Options", "nosniff");
        } catch (IOException exception) {
            return HTTP.Response.json(500, Map.of(
                    "success", false,
                    "error", "log_read_failed",
                    "message", "Jali could not read the current system log files."
            ));
        }
    }

    private HTTP.Response authorize(HTTP.Request request) {
        if (!running.get()) return HTTP.Response.json(503, Map.of("success", false, "error", "logs_unavailable"));
        Session session = authentication.currentSession(request);
        if (session == null) return HTTP.Response.json(401, Map.of("success", false, "error", "authentication_required"));
        if (session.mustChangePassword()) return HTTP.Response.json(403, Map.of("success", false, "error", "password_change_required"));
        if (!session.administrator() || request.remoteAddress() == null
                || request.remoteAddress().getAddress() == null
                || !request.remoteAddress().getAddress().isLoopbackAddress()) {
            return HTTP.Response.json(403, Map.of(
                    "success", false,
                    "error", "local_administrator_required",
                    "message", "Server logs are available only to the local main administrator."
            ));
        }
        return null;
    }

    private static List<Map<String, Object>> readRecentEntries(Path directory, int limit) throws IOException {
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return List.of();
        List<Path> files;
        try (Stream<Path> stream = Files.list(directory)) {
            files = stream
                    .filter(path -> path.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}\\.jsonl"))
                    .filter(path -> !Files.isSymbolicLink(path) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .sorted(Comparator.comparing(SystemLogsApi::lastModified).reversed())
                    .limit(7)
                    .toList();
        }

        ArrayDeque<Map<String, Object>> newestFirst = new ArrayDeque<>();
        int bytesScanned = 0;
        for (Path file : files) {
            if (newestFirst.size() >= limit || bytesScanned >= MAX_TOTAL_SCAN_BYTES) break;
            long fileSize = Files.size(file);
            int allowance = (int) Math.min(MAX_FILE_TAIL_BYTES, MAX_TOTAL_SCAN_BYTES - bytesScanned);
            int bytesToRead = (int) Math.min(fileSize, allowance);
            if (bytesToRead <= 0) continue;
            bytesScanned += bytesToRead;
            List<String> lines = readTail(file, bytesToRead, fileSize > bytesToRead);
            for (String line : lines) {
                if (newestFirst.size() >= limit) break;
                Map<String, Object> parsed = parseLine(line, file.getFileName().toString());
                if (parsed != null) newestFirst.addLast(parsed);
            }
        }
        List<Map<String, Object>> ordered = new ArrayList<>(newestFirst);
        java.util.Collections.reverse(ordered);
        return ordered;
    }

    private static List<String> readTail(Path file, int tailBytes, boolean truncatedPrefix) throws IOException {
        long length = Files.size(file);
        long start = Math.max(0, length - tailBytes);
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            input.skipNBytes(start);
            bytes = input.readNBytes(tailBytes);
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (truncatedPrefix) {
            int firstNewline = text.indexOf('\n');
            text = firstNewline >= 0 ? text.substring(firstNewline + 1) : "";
        }
        String[] parts = text.split("\\r?\\n");
        List<String> result = new ArrayList<>(parts.length);
        for (int i = parts.length - 1; i >= 0; i--) {
            String line = parts[i].trim();
            if (!line.isEmpty()) result.add(line);
        }
        return result;
    }

    private static Map<String, Object> parseLine(String line, String sourceFile) {
        try {
            Map<String, Object> raw = JSON.readValue(line, new TypeReference<>() { });
            Map<String, Object> details = asMap(raw.get("details"));
            Map<String, Object> exception = asMap(raw.get("exception"));
            String timestamp = Objects.toString(raw.get("timestamp"), "");
            String logger = Objects.toString(details.get("logger"), Objects.toString(raw.get("event"), "Jali"));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", sourceFile + ":" + Integer.toUnsignedString(line.hashCode()));
            entry.put("timestamp", timestamp);
            entry.put("displayTime", formatTime(timestamp));
            String storedSeverity = Objects.toString(raw.get("severity"), "INFO").toUpperCase(Locale.ROOT);
            String julSeverity = switch (storedSeverity) {
                case "ERROR" -> "SEVERE";
                case "WARN" -> "WARNING";
                case "DEBUG" -> "FINE";
                default -> "INFO";
            };
            entry.put("severity", julSeverity);
            entry.put("logger", logger);
            entry.put("sourceClass", Objects.toString(details.get("sourceClass"), ""));
            entry.put("sourceMethod", Objects.toString(details.get("sourceMethod"), ""));
            entry.put("message", Objects.toString(raw.get("message"), ""));
            entry.put("event", Objects.toString(raw.get("event"), ""));
            entry.put("thread", Objects.toString(raw.get("thread"), ""));
            entry.put("exception", exception);
            return entry;
        } catch (Exception ignored) {
            // A malformed or partially-written JSONL line must not break the log viewer.
            return null;
        }
    }

    private static Map<String, Object> asMap(Object value) {
        if (!(value instanceof Map<?, ?> source)) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach((key, item) -> { if (key != null) result.put(key.toString(), item); });
        return result;
    }

    private static String formatTime(String value) {
        try { return DISPLAY_TIME.format(Instant.parse(value)); }
        catch (RuntimeException ignored) { return value; }
    }

    private static Instant lastModified(Path path) {
        try { return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant(); }
        catch (IOException ignored) { return Instant.EPOCH; }
    }

    private static int parseLimit(String value) {
        try { return Integer.parseInt(value); }
        catch (RuntimeException ignored) { return DEFAULT_LIMIT; }
    }
}
