package io.jali.utils;

import io.jali.database.Database;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Immutable request context provided to a user-authored Java module.
 *
 * <p>The constructor and engine-only accessors are public/package scoped for
 * the Jali runtime. User modules should normally use the convenience methods
 * exposed by {@link JaliUtils}.</p>
 */
public final class JaliContext {

    private final String projectCode;
    private final String environment;
    private final String requestMethod;
    private final String requestPath;
    private final String requestToken;
    private final String hookName;
    private final Map<String, Object> inputs;
    private final Map<String, Object> body;
    private final Map<String, List<String>> urlParameters;
    private final byte[] rawBody;
    private final Database database;
    private final Path writableDirectory;
    private final String pageContext;
    private final String applicationBasePath;
    private volatile String pageHtml;
    private final Set<Integer> disabledAccessCodes = ConcurrentHashMap.newKeySet();

    public JaliContext(
            String projectCode,
            String environment,
            String requestMethod,
            String requestPath,
            String requestToken,
            String hookName,
            Map<String, ?> inputs,
            Map<String, ?> body,
            Map<String, ? extends List<String>> urlParameters,
            byte[] rawBody,
            Database database,
            Path writableDirectory
    ) {
        this(projectCode, environment, requestMethod, requestPath, requestToken, hookName,
                inputs, body, urlParameters, rawBody, database, writableDirectory, null, null,
                defaultApplicationBase(projectCode, environment));
    }

    /** Constructor used by page-render hooks; the HTML buffer belongs to this request only. */
    public JaliContext(
            String projectCode,
            String environment,
            String requestMethod,
            String requestPath,
            String requestToken,
            String hookName,
            Map<String, ?> inputs,
            Map<String, ?> body,
            Map<String, ? extends List<String>> urlParameters,
            byte[] rawBody,
            Database database,
            Path writableDirectory,
            String pageContext,
            String pageHtml
    ) {
        this(projectCode, environment, requestMethod, requestPath, requestToken, hookName,
                inputs, body, urlParameters, rawBody, database, writableDirectory,
                pageContext, pageHtml, defaultApplicationBase(projectCode, environment));
    }

    /** Constructor used by the runtime when the project has a non-root Production context. */
    public JaliContext(
            String projectCode,
            String environment,
            String requestMethod,
            String requestPath,
            String requestToken,
            String hookName,
            Map<String, ?> inputs,
            Map<String, ?> body,
            Map<String, ? extends List<String>> urlParameters,
            byte[] rawBody,
            Database database,
            Path writableDirectory,
            String pageContext,
            String pageHtml,
            String applicationBasePath
    ) {
        this.projectCode = requireText(projectCode, "Project code is required.");
        this.environment = requireText(environment, "Environment is required.");
        this.requestMethod = requestMethod == null ? "" : requestMethod.toUpperCase(java.util.Locale.ROOT);
        this.requestPath = requestPath == null ? "/" : requestPath;
        this.requestToken = requestToken == null ? "" : requestToken;
        this.hookName = hookName == null ? "" : hookName;
        this.inputs = immutableObjectMap(inputs);
        this.body = immutableObjectMap(body);
        this.urlParameters = immutableStringListMap(urlParameters);
        this.rawBody = rawBody == null ? new byte[0] : rawBody.clone();
        this.database = Objects.requireNonNull(database, "Database is required.");
        this.writableDirectory = Objects.requireNonNull(writableDirectory, "Writable directory is required.")
                .toAbsolutePath().normalize();
        this.pageContext = pageContext == null ? "" : pageContext;
        this.pageHtml = pageHtml == null ? "" : pageHtml;
        this.applicationBasePath = normalizeApplicationBase(applicationBasePath);
    }

    public String projectCode() { return projectCode; }
    public String environment() { return environment; }
    public String requestMethod() { return requestMethod; }
    public String requestPath() { return requestPath; }
    public String requestToken() { return requestToken; }
    public String hookName() { return hookName; }
    public String pageContext() { return pageContext; }
    /** Base URL path of the current application context (Stage or Production). */
    public String applicationBasePath() { return applicationBasePath; }
    /** HTML currently being prepared for the page response. Available to authorizationAccessPage. */
    public String pageHtml() { return pageHtml; }
    /** Replaces the page response HTML before access-code filtering and delivery. */
    public void setPageHtml(String html) {
        if (html == null) throw new IllegalArgumentException("Page HTML cannot be null.");
        if (html.length() > 16 * 1024 * 1024) throw new IllegalArgumentException("Modified page HTML exceeds the 16 MiB Stage response limit.");
        this.pageHtml = html;
    }
    /** Marks a numeric access-code as disabled for this page request. */
    public void disableElement(int accessCode) {
        if (accessCode < 0) throw new IllegalArgumentException("Access code must be zero or greater.");
        disabledAccessCodes.add(accessCode);
    }
    public Set<Integer> disabledAccessCodes() { return Set.copyOf(disabledAccessCodes); }
    public Map<String, Object> inputs() { return inputs; }
    public Map<String, Object> body() { return body; }
    public Map<String, List<String>> urlParameters() { return urlParameters; }
    public byte[] rawBody() { return rawBody.clone(); }

    public Object input(String name) { return inputs.get(name); }
    public String inputString(String name) {
        Object value = inputs.get(name);
        return value == null ? null : String.valueOf(value);
    }
    public int inputInt(String name) {
        Object value = inputs.get(name);
        if (value instanceof Number number) return number.intValue();
        return Integer.parseInt(String.valueOf(value));
    }
    public long inputLong(String name) {
        Object value = inputs.get(name);
        if (value instanceof Number number) return number.longValue();
        return Long.parseLong(String.valueOf(value));
    }
    public boolean inputBoolean(String name) {
        Object value = inputs.get(name);
        if (value instanceof Boolean bool) return bool;
        return Boolean.parseBoolean(String.valueOf(value));
    }

    Database database() { return database; }
    Path writableDirectory() { return writableDirectory; }

    private static String defaultApplicationBase(String projectCode, String environment) {
        return "PRODUCTION".equalsIgnoreCase(environment)
                ? "/" : "/stage/" + (projectCode == null ? "" : projectCode) + "/";
    }

    private static String normalizeApplicationBase(String value) {
        String base = value == null || value.isBlank() ? "/" : value.trim();
        if (!base.startsWith("/")) base = "/" + base;
        if (!base.endsWith("/")) base += "/";
        if (base.contains("..") || base.contains("\\")) {
            throw new IllegalArgumentException("Application base path is invalid.");
        }
        return base;
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(message);
        return value;
    }

    private static Map<String, Object> immutableObjectMap(Map<String, ?> source) {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach(copy::put);
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, List<String>> immutableStringListMap(
            Map<String, ? extends List<String>> source
    ) {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, List<String>> copy = new LinkedHashMap<>();
        source.forEach((key, value) -> copy.put(
                key,
                value == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(value))
        ));
        return Collections.unmodifiableMap(copy);
    }
}
