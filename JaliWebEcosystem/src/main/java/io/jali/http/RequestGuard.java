package io.jali.http;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;

import java.net.InetAddress;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.regex.Pattern;

/** Limits work before a request body or application handler is entered. */
final class RequestGuard {
    static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    private static final String ALLOW = "GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS";
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private static final List<String> SINGLETON_HEADERS = List.of("Host", "Content-Length", "Transfer-Encoding",
            "Origin", "Sec-Fetch-Site", "Content-Type", "Content-Encoding", "Authorization", "X-Jali-Step-Up",
            "Access-Control-Request-Method");
    private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]+");
    private static final Pattern DECIMAL_LENGTH = Pattern.compile("[0-9]{1,19}");
    private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
    static final int MAX_TRACKED_PEERS = 4096;
    private static final int MAX_REQUEST_TARGET = 8192;
    private static final int MAX_HEADER_COUNT = 128;
    private static final int MAX_HEADER_CHARS = 32 * 1024;
    private static final int MAX_HEADER_VALUE_CHARS = 16 * 1024;
    private static final int MAX_AUTH_BODY_BYTES = 32 * 1024;
    private static final int AUTH_WRITES_PER_PEER = 60;

    private final IntSupplier configuredPeerLimit;
    private final Traffic management = new Traffic();
    private final Traffic published = new Traffic();

    RequestGuard(IntSupplier configuredPeerLimit) {
        this.configuredPeerLimit = configuredPeerLimit;
    }

    HTTP.Response inspect(HttpExchange exchange, boolean managementListener) throws HTTP.HttpException {
        String method = exchange.getRequestMethod();
        URI target = exchange.getRequestURI();
        InetAddress peer = exchange.getRemoteAddress().getAddress();
        if (peer == null) {
            throw invalid("invalid_peer", "The request requires a direct network peer.");
        }

        boolean targetTooLong = target.toString().length() > MAX_REQUEST_TARGET;
        boolean authWrite = !targetTooLong && managementListener && !READ_METHODS.contains(method)
                && isAccountRoute(target.getPath());
        Traffic lane = managementListener ? management : published;
        int peerLimit = Math.max(1, Math.min(configuredPeerLimit.getAsInt(), 1_000_000));
        int retryAfter = lane.consume(peer, peerLimit, authWrite, System.nanoTime());
        if (retryAfter != 0) {
            return HTTP.Response.json(429, Map.of("error", "request_rate_limited",
                    "message", "Too many requests. Wait before trying again."))
                    .withHeader("Retry-After", Integer.toString(retryAfter))
                    .withHeader("Connection", "close");
        }

        if (!METHODS.contains(method)) {
            return HTTP.Response.json(405, Map.of("error", "method_not_allowed"))
                    .withHeader("Allow", ALLOW);
        }
        if (targetTooLong) {
            throw new HTTP.HttpException(414, "request_target_too_long", "Request target exceeds the allowed size.");
        }
        if (target.isAbsolute() || target.getRawAuthority() != null || target.getRawFragment() != null
                || target.getRawPath() == null || !target.getRawPath().startsWith("/")) {
            throw invalid("invalid_request_target", "Use an origin-relative request target.");
        }

        Headers headers = exchange.getRequestHeaders();
        enforceHeaderLimits(headers);
        for (String name : SINGLETON_HEADERS) {
            List<String> values = headers.get(name);
            if (values != null && values.size() != 1) {
                throw invalid("ambiguous_request_header", "A single value is required for this request header.");
            }
        }
        validateHost(headers.getFirst("Host"), exchange.getProtocol());
        validateFraming(headers);
        return null;
    }

    static int bodyLimit(String path, boolean managementListener, int configuredLimit) {
        return managementListener && isAccountRoute(path)
                ? Math.min(MAX_AUTH_BODY_BYTES, configuredLimit) : configuredLimit;
    }

    private static boolean isAccountRoute(String path) {
        return path != null && (path.startsWith("/api/auth/") || path.startsWith("/api/installer/"));
    }

    private static void enforceHeaderLimits(Headers headers) throws HTTP.HttpException {
        int count = 0;
        int chars = 0;
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            String name = header.getKey();
            if (!FIELD_NAME.matcher(name).matches()) {
                throw invalid("invalid_request_header", "Invalid request header name.");
            }
            for (String value : header.getValue()) {
                if (++count > MAX_HEADER_COUNT || value.length() > MAX_HEADER_VALUE_CHARS
                        || (chars += name.length() + value.length()) > MAX_HEADER_CHARS) {
                    throw new HTTP.HttpException(431, "request_headers_too_large", "Request headers exceed the allowed size.");
                }
                for (int i = 0; i < value.length(); i++) {
                    char c = value.charAt(i);
                    if ((c < ' ' && c != '\t') || c == 127) {
                        throw invalid("invalid_request_header", "Invalid request header value.");
                    }
                }
            }
        }
    }

    private static void validateHost(String host, String protocol) throws HTTP.HttpException {
        if (host == null && "HTTP/1.0".equals(protocol)) return;
        if (host != null && !host.isBlank() && host.length() <= 255) {
            try {
                URI authority = URI.create("http://" + host);
                if (authority.getHost() != null && authority.getRawUserInfo() == null
                        && authority.getRawAuthority().equals(host) && authority.getRawPath().isEmpty()
                        && authority.getRawQuery() == null && authority.getRawFragment() == null
                        && !host.endsWith(":") && authority.getPort() != 0 && authority.getPort() <= 65535) return;
            } catch (IllegalArgumentException ignored) {
                // A Host field is an authority, not a general URI.
            }
        }
        throw invalid("invalid_host", "Invalid Host header.");
    }

    private static void validateFraming(Headers headers) throws HTTP.HttpException {
        String length = headers.getFirst("Content-Length");
        String transfer = headers.getFirst("Transfer-Encoding");
        if (length != null && !DECIMAL_LENGTH.matcher(length).matches()) {
            throw invalid("invalid_content_length", "Invalid Content-Length header.");
        }
        if (transfer != null && (length != null || !"chunked".equalsIgnoreCase(transfer))) {
            throw invalid("invalid_message_framing", "Invalid request body framing.");
        }
    }

    private static HTTP.HttpException invalid(String code, String message) {
        return new HTTP.HttpException(400, code, message);
    }

    /** Each lane has a bounded peer table and its own aggregate budget. */
    static final class Traffic {
        private final Map<InetAddress, Counts> peers = new HashMap<>();
        private long windowStarted;
        private int requests;
        private boolean initialized;

        synchronized int consume(InetAddress peer, int peerLimit, boolean authWrite, long now) {
            if (!initialized || now - windowStarted >= WINDOW) {
                initialized = true;
                windowStarted = now;
                requests = 0;
                peers.clear();
            }
            int retryAfter = (int) Math.max(1, (WINDOW - (now - windowStarted)
                    + TimeUnit.SECONDS.toNanos(1) - 1) / TimeUnit.SECONDS.toNanos(1));
            if (requests >= Math.max(120, peerLimit * 8)) return retryAfter;

            Counts counts = peers.get(peer);
            if (counts == null) {
                if (peers.size() >= MAX_TRACKED_PEERS) return retryAfter;
                counts = new Counts();
                peers.put(peer, counts);
            }
            if (counts.requests >= peerLimit || (authWrite && counts.authWrites >= AUTH_WRITES_PER_PEER)) {
                return retryAfter;
            }
            requests++;
            counts.requests++;
            if (authWrite) counts.authWrites++;
            return 0;
        }
    }

    private static final class Counts {
        int requests;
        int authWrites;
    }
}
