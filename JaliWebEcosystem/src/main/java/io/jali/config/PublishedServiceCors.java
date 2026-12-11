package io.jali.config;

import io.jali.http.HTTP;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Cross-origin policy for published Web Services on Production listeners. */
public final class PublishedServiceCors {

    static final String ORIGINS_PROPERTY = "cors.production.allowedOrigins";
    private static final int MAX_ORIGINS = 32;
    private static final int MAX_ORIGIN_LENGTH = 300;
    private static final String REQUEST_METHOD = "Access-Control-Request-Method";
    private static final String REQUEST_HEADERS = "Access-Control-Request-Headers";
    private static final Set<String> ALLOWED_HEADERS = Set.of(
            "accept", "authorization", "content-type", "x-request-token");
    private static final List<String> POLICY_RESPONSE_HEADERS = List.of(
            "Access-Control-Allow-Origin", "Access-Control-Allow-Credentials",
            "Access-Control-Allow-Methods", "Access-Control-Allow-Headers",
            "Access-Control-Allow-Private-Network", "Access-Control-Expose-Headers", "Access-Control-Max-Age");

    private PublishedServiceCors() { }

    static List<String> normalizeOrigins(Object value) {
        if (!(value instanceof List<?> list) || list.size() > MAX_ORIGINS) {
            throw new IllegalArgumentException("Enter up to 32 Web Service origins.");
        }
        Set<String> origins = new LinkedHashSet<>();
        for (Object item : list) {
            String origin = item instanceof String text ? canonicalOrigin(text.trim()) : null;
            if (origin == null) {
                throw new IllegalArgumentException("Use an exact HTTP or HTTPS origin with an optional port, without a path or wildcard.");
            }
            origins.add(origin);
        }
        return List.copyOf(origins);
    }

    static List<String> configuredOrigins(Configuration configuration) {
        String saved = configuration.getSecurityProperty(ORIGINS_PROPERTY, "");
        if (saved.isBlank()) return List.of();
        try {
            return normalizeOrigins(List.of(saved.split(",", -1)));
        } catch (IllegalArgumentException invalid) {
            // A malformed manual configuration cannot enable cross-origin access.
            return List.of();
        }
    }

    public static boolean isPreflight(HTTP.Request request) {
        return "OPTIONS".equals(request.method()) && request.header(REQUEST_METHOD) != null;
    }

    public static Policy evaluate(Configuration configuration, HTTP.Request request) {
        boolean preflight = isPreflight(request);
        List<String> originValues = request.headers().getOrDefault("Origin", List.of());
        if (originValues.isEmpty() && !preflight) return new Policy(null, false, null, List.of(), null);
        String origin = originValues.size() == 1 ? originValues.get(0) : null;
        String normalized = canonicalOrigin(origin);
        String scheme = request.isSecure() ? "https" : "http";
        List<String> hostValues = request.headers().getOrDefault("Host", List.of());
        String target = hostValues.size() == 1 ? canonicalOrigin(scheme + "://" + hostValues.get(0)) : null;
        boolean sameOrigin = normalized != null && normalized.equals(target);
        if (normalized == null || target == null
                || (!sameOrigin && !configuredOrigins(configuration).contains(normalized))) {
            return new Policy(null, preflight, null, List.of(), rejected("cors_origin_denied"));
        }
        if (!sameOrigin && request.header("Cookie") != null) {
            return new Policy(null, preflight, null, List.of(), rejected("cors_credentials_denied"));
        }
        if (!preflight) return new Policy(normalized, false, null, List.of(), null);

        List<String> methods = request.headers().getOrDefault(REQUEST_METHOD, List.of());
        String method = methods.size() == 1 ? methods.get(0) : "";
        Set<String> headers = new LinkedHashSet<>();
        List<String> headerValues = request.headers().getOrDefault(REQUEST_HEADERS, List.of());
        for (String line : headerValues) {
            for (String value : line.split(",", -1)) {
                String header = value.trim().toLowerCase(Locale.ROOT);
                if (!ALLOWED_HEADERS.contains(header)) {
                    return new Policy(null, true, null, List.of(), rejected("cors_header_denied"));
                }
                headers.add(header);
            }
        }
        return new Policy(normalized, true, method, List.copyOf(headers), null);
    }

    private static HTTP.Response rejected(String code) {
        return HTTP.Response.json(403, Map.of("error", code)).withHeader("Cache-Control", "no-store");
    }

    private static String canonicalOrigin(String value) {
        if (value == null || value.length() > MAX_ORIGIN_LENGTH) return null;
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost();
            int port = uri.getPort();
            if ((!scheme.equals("http") && !scheme.equals("https")) || host == null
                    || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || host.contains("%") || port == 0 || port > 65535
                    || uri.getRawAuthority().endsWith(":")) {
                return null;
            }
            boolean defaultPort = scheme.equals("https") ? port == 443 : port == 80;
            return scheme + "://" + host.toLowerCase(Locale.ROOT)
                    + (port < 0 || defaultPort ? "" : ":" + port);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String vary(String current, boolean preflight) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (current != null) {
            for (String value : current.split(",")) {
                String field = value.trim();
                if (field.equals("*")) return "*";
                if (!field.isEmpty()) fields.putIfAbsent(field.toLowerCase(Locale.ROOT), field);
            }
        }
        List<String> required = preflight ? List.of("Origin", REQUEST_METHOD, REQUEST_HEADERS) : List.of("Origin");
        for (String field : required) fields.putIfAbsent(field.toLowerCase(Locale.ROOT), field);
        return String.join(", ", fields.values());
    }

    public record Policy(String origin, boolean preflight, String method,
                         List<String> headers, HTTP.Response rejection) {

        public HTTP.Response decorate(HTTP.Response response) {
            for (String header : POLICY_RESPONSE_HEADERS) response = response.withoutHeader(header);
            response = response.withHeader("Vary", vary(response.header("Vary"), preflight));
            if (preflight) response = response.withHeader("Cache-Control", "no-store");
            if (origin == null || (preflight && response.status() != 204)) return response;
            response = response.withHeader("Access-Control-Allow-Origin", origin);
            if (!preflight) return response;
            response = response.withHeader("Access-Control-Allow-Methods", method)
                    .withHeader("Access-Control-Max-Age", "0");
            if (!headers.isEmpty()) {
                response = response.withHeader("Access-Control-Allow-Headers", String.join(", ", headers));
            }
            return response;
        }
    }
}
