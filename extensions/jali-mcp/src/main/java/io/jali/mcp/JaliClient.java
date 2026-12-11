package io.jali.mcp;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** Bounded local transport for the catalog's fixed Workbench endpoints. */
final class JaliClient {

    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern API_PATH = Pattern.compile("/api/[A-Za-z0-9._/-]{1,500}");
    private static final Pattern QUERY_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,40}");
    private static final Pattern SESSION_TOKEN = Pattern.compile("[A-Za-z0-9_-]{32,128}");
    private static final Pattern DRAFT_UPLOAD_ROUTE = Pattern.compile("/api/projects/[A-Za-z][A-Za-z0-9_]{2,30}/files/upload");
    private static final Pattern DRAFT_FILE = Pattern.compile(
            "writable/mcp-drafts/[A-Za-z][A-Za-z0-9_-]{0,39}-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}[.]txt");
    private static final Set<String> HANDBOOK_PATHS = Set.of(
            "/assets/docs/jali-ecosystem.en.md", "/assets/docs/jali-ecosystem.fa.md");

    private final URI origin;
    private final String sessionToken;
    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .proxy(ProxySelector.of(null))
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    JaliClient(URI origin, String token) {
        this.origin = origin;
        if (token != null && !SESSION_TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("The configured session token does not have a valid Jali token format.");
        }
        this.sessionToken = token;
    }

    JsonNode get(String path) throws IOException, InterruptedException {
        return get(path, Map.of());
    }

    JsonNode get(String path, Map<String, String> query) throws IOException, InterruptedException {
        if (!validApiPath(path)) throw new IllegalArgumentException("Unsupported Jali API request.");
        return jsonResponse(send("GET", path, query, null, null, "application/json"));
    }

    String getText(String path, Map<String, String> query) throws IOException, InterruptedException {
        if (!validApiPath(path) && !HANDBOOK_PATHS.contains(path)) {
            throw new IllegalArgumentException("Unsupported Workbench text path.");
        }
        HttpResponse<byte[]> response = send("GET", path, query, null, null, "text/plain, text/markdown");
        if (!Set.of("text/plain", "text/markdown").contains(contentType(response))) {
            throw new IOException("The Workbench response is not UTF-8 text.");
        }
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString();
    }

    JsonNode postText(String path, Map<String, String> query, String text) throws IOException, InterruptedException {
        if (!DRAFT_UPLOAD_ROUTE.matcher(path).matches() || query.size() != 2
                || !"false".equals(query.get("overwrite"))
                || !DRAFT_FILE.matcher(query.getOrDefault("path", "")).matches()) {
            throw new IllegalArgumentException("This MCP client creates new plain-text drafts in its writable directory.");
        }
        return jsonResponse(send("POST", path, query, text.getBytes(StandardCharsets.UTF_8),
                "text/plain; charset=UTF-8", "application/json"));
    }

    String maskSessionToken(String text) {
        return sessionToken == null ? text : text.replace(sessionToken, "[redacted]");
    }

    private static boolean validApiPath(String path) {
        if (!API_PATH.matcher(path).matches() || path.contains("//")) return false;
        for (String segment : path.split("/")) {
            if (".".equals(segment) || "..".equals(segment)) return false;
        }
        return true;
    }

    private HttpResponse<byte[]> send(String method, String path, Map<String, String> query,
                                      byte[] body, String requestType, String acceptType)
            throws IOException, InterruptedException {
        if (body != null && body.length > MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("The Workbench request exceeds the size limit.");
        }
        boolean handbook = HANDBOOK_PATHS.contains(path);
        if (!handbook && sessionToken == null) {
            throw new Denied("Configure an authorized Jali session for this MCP profile.");
        }

        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint(path, query))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", acceptType)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        if (!handbook) {
            String cookieName = "https".equals(origin.getScheme()) ? "__Host-jali_tls_session" : "jali_session";
            request.header("Cookie", cookieName + "=" + sessionToken);
        }
        if (!"GET".equals(method)) request.header("Origin", origin.toString());
        if (body != null) request.header("Content-Type", requestType);

        var responseFuture = client.sendAsync(request.build(), ignored -> new LimitedBody());
        HttpResponse<byte[]> response;
        try {
            response = responseFuture.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException exception) {
            throw new IOException("The local Workbench response was unavailable or exceeded the size limit.");
        } catch (TimeoutException exception) {
            responseFuture.cancel(true);
            throw new IOException("The local Workbench request timed out.");
        } catch (InterruptedException exception) {
            responseFuture.cancel(true);
            throw exception;
        }
        if (response.statusCode() >= 200 && response.statusCode() < 300) return response;
        throw switch (response.statusCode()) {
            case 401 -> new Denied("Jali requires a current Workbench session.");
            case 403 -> new Denied("Jali denied access for this Workbench account.");
            case 404 -> new Denied("The requested Workbench resource is unavailable.");
            case 409 -> new Denied("The request conflicts with the current Workbench state.");
            case 428 -> new Denied("Jali requires fresh verification. Complete this action in the Workbench.");
            case 429 -> new Denied("Jali is limiting requests. Wait before trying again.");
            default -> new Denied("The Workbench rejected the request or could not complete it.");
        };
    }

    private URI endpoint(String path, Map<String, String> query) {
        StringJoiner encoded = new StringJoiner("&");
        query.forEach((key, value) -> {
            if (!QUERY_KEY.matcher(key).matches() || value == null || value.length() > 768) {
                throw new IllegalArgumentException("Invalid bounded Workbench query.");
            }
            encoded.add(key + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8));
        });
        String parameters = encoded.toString();
        if (parameters.length() > 4096) throw new IllegalArgumentException("The Workbench query exceeds the size limit.");
        return origin.resolve(path + (parameters.isEmpty() ? "" : "?" + parameters));
    }

    private static JsonNode jsonResponse(HttpResponse<byte[]> response) throws IOException {
        if (response.body().length == 0) return JaliMcpServer.JSON.createObjectNode();
        if (!"application/json".equals(contentType(response))) throw new IOException("The Workbench response is not JSON.");
        JsonNode result = JaliMcpServer.JSON.readTree(response.body());
        if (result == null) throw new IOException("The Workbench returned an empty JSON response.");
        return result;
    }

    private static String contentType(HttpResponse<?> response) {
        return response.headers().firstValue("Content-Type").orElse("")
                .split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    static final class Denied extends IOException {
        Denied(String message) {
            super(message);
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> segments) {
            for (ByteBuffer segment : segments) {
                if (segment.remaining() > MAX_RESPONSE_BYTES - buffer.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("The Workbench response exceeds the size limit."));
                    return;
                }
                byte[] bytes = new byte[segment.remaining()];
                segment.get(bytes);
                buffer.writeBytes(bytes);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            result.complete(buffer.toByteArray());
        }
    }
}
