package io.jali.transport;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpsExchange;

import java.io.IOException;
import java.io.InputStream;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** Maps the public Workbench origin to a single private, loopback engine. */
final class WorkbenchProxy implements HttpHandler {
    private static final int MAX_REQUEST_BYTES = 16 * 1024 * 1024;
    private static final int MAX_TARGET_BYTES = 8192;
    private static final Duration UPSTREAM_TIMEOUT = Duration.ofSeconds(90);
    private static final String SESSION_COOKIE = "jali_session";
    private static final String TLS_SESSION_COOKIE = "__Host-jali_tls_session";
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final Set<String> HOP_HEADERS = Set.of("connection", "keep-alive", "proxy-authenticate",
            "proxy-authorization", "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade", "expect",
            "host", "content-length");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{32,128}");

    private final URI upstream;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(ProxySelector.of(null))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    WorkbenchProxy(int upstreamPort) {
        upstream = URI.create("http://127.0.0.1:" + upstreamPort);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            HttpRequest request;
            String origin;
            boolean secure = exchange instanceof HttpsExchange;
            try {
                origin = publicOrigin(exchange, secure);
                request = buildRequest(exchange, origin, secure);
            } catch (Rejected failure) {
                error(exchange, failure.status, failure.getMessage());
                return;
            } catch (IllegalArgumentException failure) {
                error(exchange, 400, "Invalid Workbench request.");
                return;
            }
            HttpResponse<InputStream> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                error(exchange, 503, "Jali Workbench transport is stopping.");
                return;
            } catch (IOException failure) {
                error(exchange, 502, "The private Jali Workbench listener could not be reached.");
                return;
            }
            writeResponse(exchange, response, origin, secure);
        }
    }

    private HttpRequest buildRequest(HttpExchange exchange, String origin, boolean secure) throws IOException, Rejected {
        Headers headers = exchange.getRequestHeaders();
        String method = exchange.getRequestMethod();
        if (!METHODS.contains(method) || headers.containsKey("Upgrade")) {
            throw new Rejected(405, "This listener serves the Workbench HTTP API.");
        }
        String browserOrigin = single(headers, "Origin");
        boolean write = !SAFE_METHODS.contains(method);
        if ((write || browserOrigin != null) && !origin.equalsIgnoreCase(browserOrigin)) {
            throw new Rejected(403, "The request origin does not match the Workbench.");
        }
        String fetchSite = single(headers, "Sec-Fetch-Site");
        if (write && fetchSite != null && !"same-origin".equals(fetchSite)) {
            throw new Rejected(403, "Workbench writes require a same-origin request.");
        }

        URI target = exchange.getRequestURI();
        String requestTarget = target.toASCIIString();
        if (requestTarget.length() > MAX_TARGET_BYTES) throw new Rejected(414, "The request target is too long.");
        if (target.isAbsolute() || target.getRawAuthority() != null || target.getRawFragment() != null
                || !requestTarget.startsWith("/") || requestTarget.startsWith("//")) {
            throw new Rejected(400, "Expected a local Workbench path.");
        }
        if (headers.containsKey("Content-Length") && headers.containsKey("Transfer-Encoding")) {
            throw new Rejected(400, "Ambiguous Workbench request body.");
        }
        byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST_BYTES + 1);
        if (body.length > MAX_REQUEST_BYTES) throw new Rejected(413, "The request body is too large.");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(upstream + requestTarget))
                .timeout(UPSTREAM_TIMEOUT)
                .method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        Set<String> hop = droppedHeaders(headers.getOrDefault("Connection", List.of()));
        headers.forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (!hop.contains(lower) && !lower.equals("origin") && !lower.equals("referer")
                    && !lower.equals("cookie") && !lower.equals("forwarded") && !lower.startsWith("x-forwarded-")) {
                values.forEach(value -> request.header(name, value));
            }
        });
        if (browserOrigin != null) request.header("Origin", upstream.toString());
        String cookie = upstreamCookies(headers.getOrDefault("Cookie", List.of()), secure);
        if (!cookie.isEmpty()) request.header("Cookie", cookie);
        return request.build();
    }

    private static String publicOrigin(HttpExchange exchange, boolean secure) throws Rejected {
        String host = single(exchange.getRequestHeaders(), "Host");
        if (host == null) throw new Rejected(400, "The Workbench requires a Host header.");
        int port = exchange.getLocalAddress().getPort();
        int defaultPort = secure ? 443 : 80;
        String authority = host.toLowerCase(Locale.ROOT);
        boolean allowed = authority.equals("127.0.0.1:" + port) || authority.equals("localhost:" + port)
                || (port == defaultPort && (authority.equals("127.0.0.1") || authority.equals("localhost")));
        if (!allowed) throw new Rejected(403, "Use the configured loopback Workbench address.");
        if (port == defaultPort && authority.endsWith(":" + port)) {
            authority = authority.substring(0, authority.lastIndexOf(':'));
        }
        return (secure ? "https://" : "http://") + authority;
    }

    private static String single(Headers headers, String name) throws Rejected {
        List<String> values = headers.get(name);
        if (values == null) return null;
        if (values.size() != 1) throw new Rejected(400, "Duplicate Workbench request header.");
        return values.get(0);
    }

    private static Set<String> droppedHeaders(List<String> connection) {
        Set<String> remove = new HashSet<>(HOP_HEADERS);
        for (String line : connection) {
            for (String item : line.split(",")) remove.add(item.trim().toLowerCase(Locale.ROOT));
        }
        return remove;
    }

    private static String upstreamCookies(List<String> lines, boolean secure) throws Rejected {
        StringJoiner result = new StringJoiner("; ");
        String accepted = secure ? TLS_SESSION_COOKIE : SESSION_COOKIE;
        boolean foundSession = false;
        for (String line : lines) {
            for (String item : line.split(";")) {
                int split = item.indexOf('=');
                if (split < 1) continue;
                String name = item.substring(0, split).trim();
                String value = item.substring(split + 1).trim();
                if (!name.equalsIgnoreCase(SESSION_COOKIE) && !name.equalsIgnoreCase(TLS_SESSION_COOKIE)) {
                    result.add(item.trim());
                } else if (name.equals(accepted)) {
                    if (foundSession || !TOKEN.matcher(value).matches()) {
                        throw new Rejected(400, "Invalid Workbench session cookie.");
                    }
                    result.add(SESSION_COOKIE + "=" + value);
                    foundSession = true;
                }
            }
        }
        return result.toString();
    }

    private void writeResponse(HttpExchange exchange, HttpResponse<InputStream> response, String origin, boolean secure)
            throws IOException {
        Set<String> hop = droppedHeaders(response.headers().allValues("Connection"));
        Headers outgoing = exchange.getResponseHeaders();
        response.headers().map().forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (hop.contains(lower)) return;
            for (String value : values) {
                switch (lower) {
                    case "set-cookie" -> {
                        String cookie = publicCookie(value, secure);
                        if (cookie != null) outgoing.add(name, cookie);
                    }
                    case "location" -> outgoing.add(name, publicLocation(value, origin));
                    case "content-security-policy" -> outgoing.add(name, publicCsp(value, origin));
                    default -> outgoing.add(name, value);
                }
            }
        });
        int status = response.statusCode();
        boolean hasBody = !exchange.getRequestMethod().equals("HEAD") && status >= 200 && status != 204 && status != 304;
        if (exchange.getRequestMethod().equals("HEAD") || status == 304) {
            response.headers().firstValueAsLong("Content-Length")
                    .ifPresent(length -> outgoing.set("Content-Length", Long.toString(length)));
        }
        try (InputStream body = response.body()) {
            exchange.sendResponseHeaders(status, hasBody ? 0 : -1);
            if (hasBody) body.transferTo(exchange.getResponseBody());
        }
    }

    private String publicLocation(String value, String origin) {
        URI location;
        try {
            location = URI.create(value);
        } catch (IllegalArgumentException ignored) {
            return value;
        }
        if (location.getRawUserInfo() != null || location.getPort() != upstream.getPort()
                || !("127.0.0.1".equals(location.getHost()) || "localhost".equalsIgnoreCase(location.getHost()))
                || !(location.getScheme() == null || "http".equalsIgnoreCase(location.getScheme()))) return value;
        String prefix = (location.isAbsolute() ? location.getScheme() + ":" : "") + "//" + location.getRawAuthority();
        return origin + value.substring(prefix.length());
    }

    private String publicCsp(String value, String origin) {
        String source = "http://(?:127[.]0[.]0[.]1|localhost):" + upstream.getPort();
        return value.replaceAll("(?<!\\S)" + source + "(?=[;/\\s]|$)", origin);
    }

    private static String publicCookie(String value, boolean secure) {
        int equals = value.indexOf('=');
        if (equals < 1) return null;
        String name = value.substring(0, equals).trim();
        if (name.equalsIgnoreCase(TLS_SESSION_COOKIE)) return null;
        if (!name.equalsIgnoreCase(SESSION_COOKIE) || !secure) return value;
        String[] parts = value.substring(equals + 1).split(";");
        if (parts.length == 0) return null;
        StringJoiner cookie = new StringJoiner("; ");
        cookie.add(TLS_SESSION_COOKIE + "=" + parts[0]);
        cookie.add("Path=/").add("Secure").add("HttpOnly").add("SameSite=Strict");
        for (int index = 1; index < parts.length; index++) {
            String part = parts[index].trim();
            String lower = part.toLowerCase(Locale.ROOT);
            if (lower.startsWith("max-age=") || lower.startsWith("expires=")) cookie.add(part);
        }
        return cookie.toString();
    }

    private static void error(HttpExchange exchange, int status, String message) throws IOException {
        byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        boolean head = exchange.getRequestMethod().equals("HEAD");
        exchange.sendResponseHeaders(status, head ? -1 : bytes.length);
        if (!head) exchange.getResponseBody().write(bytes);
    }

    private static final class Rejected extends Exception {
        private final int status;

        private Rejected(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
