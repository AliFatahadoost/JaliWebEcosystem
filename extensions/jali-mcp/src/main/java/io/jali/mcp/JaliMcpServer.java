package io.jali.mcp;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Standalone Model Context Protocol adapter for a local Jali Workbench. */
public final class JaliMcpServer {

    private static final int MAX_FRAME_BYTES = 768 * 1024;
    private static final int MAX_RESULT_BYTES = 512 * 1024;
    private static final String LATEST_PROTOCOL = "2025-11-25";
    private static final Set<String> SUPPORTED_PROTOCOLS = Set.of(
            "2024-11-05", "2025-03-26", "2025-06-18", LATEST_PROTOCOL);
    private static final Set<String> SECRET_FIELDS = Set.of(
            "password", "passwordhash", "pass", "session", "sessionid", "sessiontoken", "token",
            "accesstoken", "refreshtoken", "authorization", "cookie", "setcookie", "apikey",
            "secret", "mfacode", "totpsecret", "recoverycode", "recoverycodes", "jdbcurl",
            "connectionstring", "privatekey");

    static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxDocumentLength(MAX_FRAME_BYTES)
                    .maxNestingDepth(32)
                    .maxStringLength(MAX_FRAME_BYTES)
                    .maxNumberLength(100)
                    .build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final McpPolicy policy;
    private final JaliClient client;
    private final Map<String, McpTool> tools = new LinkedHashMap<>();
    private boolean initializationPending;
    private boolean initialized;

    JaliMcpServer(McpPolicy policy) {
        this.policy = policy;
        this.client = new JaliClient(policy.baseUrl(), policy.sessionToken());
        for (McpTool tool : ToolCatalog.tools()) {
            if (tools.putIfAbsent(tool.name(), tool) != null) {
                throw new IllegalStateException("The MCP catalog contains a duplicate tool name.");
            }
        }
    }

    public static void main(String[] args) {
        if (args.length != 4 || !"--policy-dir".equals(args[0]) || !"--profile".equals(args[2])) {
            System.err.println("Usage: java -jar jali-mcp.jar --policy-dir <directory> --profile <name>");
            System.exit(2);
            return;
        }
        JaliMcpServer server;
        try {
            server = new JaliMcpServer(McpPolicy.load(Path.of(args[1]), args[3]));
        } catch (IOException | RuntimeException exception) {
            System.err.println("Jali MCP could not load the selected profile. Check the policy file and session environment.");
            System.exit(2);
            return;
        }
        try {
            server.serve(new BufferedInputStream(System.in), new BufferedOutputStream(System.out));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            System.err.println("Jali MCP closed its stdio connection after a transport error.");
            System.exit(1);
        }
    }

    void serve(InputStream input, OutputStream output) throws IOException, InterruptedException {
        byte[] line;
        while ((line = readLine(input)) != null) {
            if (line.length == 0) continue;
            ObjectNode response = handle(line);
            if (response != null) {
                output.write(JSON.writeValueAsBytes(response));
                output.write('\n');
                output.flush();
            }
        }
    }

    private ObjectNode handle(byte[] line) throws InterruptedException {
        JsonNode message;
        try {
            message = JSON.readTree(line);
        } catch (IOException exception) {
            return rpcError(NullNode.getInstance(), -32700, "Invalid JSON");
        }
        if (!(message instanceof ObjectNode request)) {
            return rpcError(NullNode.getInstance(), -32600, "Invalid request");
        }
        JsonNode id = request.get("id");
        JsonNode method = request.get("method");
        if (!"2.0".equals(request.path("jsonrpc").asText()) || method == null || !method.isTextual()
                || (id != null && !id.isIntegralNumber() && (!id.isTextual() || id.asText().length() > 128))) {
            return rpcError(NullNode.getInstance(), -32600, "Invalid request");
        }
        if (id == null) {
            if (initializationPending && "notifications/initialized".equals(method.asText())) {
                initialized = true;
                initializationPending = false;
            }
            return null;
        }
        JsonNode rawParams = request.get("params");
        if (rawParams != null && !(rawParams instanceof ObjectNode)) {
            return rpcError(id, -32602, "Parameters must be an object");
        }
        ObjectNode params = rawParams == null ? JSON.createObjectNode() : (ObjectNode) rawParams;
        try {
            JsonNode result = dispatch(method.asText(), params);
            ObjectNode response = response(id);
            response.set("result", result);
            return response;
        } catch (RpcException exception) {
            return rpcError(id, exception.code, exception.getMessage());
        }
    }

    private JsonNode dispatch(String method, ObjectNode params) throws RpcException, InterruptedException {
        if ("initialize".equals(method)) return initialize(params);
        if ("ping".equals(method)) return JSON.createObjectNode();
        if (!initialized) throw new RpcException(-32002, "Initialize the MCP connection before using tools");
        return switch (method) {
            case "tools/list" -> listTools(params);
            case "tools/call" -> callTool(params);
            default -> throw new RpcException(-32601, "Method not found");
        };
    }

    private ObjectNode initialize(ObjectNode params) throws RpcException {
        if (initializationPending || initialized) throw new RpcException(-32600, "The MCP connection was already initialized");
        JsonNode offered = params.get("protocolVersion");
        if (offered == null || !offered.isTextual() || offered.asText().length() > 40) {
            throw new RpcException(-32602, "Provide a supported MCP protocol version");
        }
        String negotiated = SUPPORTED_PROTOCOLS.contains(offered.asText()) ? offered.asText() : LATEST_PROTOCOL;
        ObjectNode result = JSON.createObjectNode().put("protocolVersion", negotiated);
        result.putObject("capabilities").putObject("tools").put("listChanged", false);
        result.putObject("serverInfo").put("name", "jali-workbench").put("version", "1.0.0");
        initializationPending = true;
        return result;
    }

    private ObjectNode listTools(ObjectNode params) throws RpcException {
        if (params.hasNonNull("cursor")) throw new RpcException(-32602, "This catalog does not accept a cursor");
        ObjectNode result = JSON.createObjectNode();
        ArrayNode listed = result.putArray("tools");
        for (McpTool tool : tools.values()) {
            if (!policy.allows(tool)) continue;
            ObjectNode description = listed.addObject().put("name", tool.name()).put("description", tool.description());
            description.set("inputSchema", tool.inputSchema());
            description.putObject("annotations")
                    .put("readOnlyHint", tool.readOnly()).put("destructiveHint", false)
                    .put("openWorldHint", false);
        }
        return result;
    }

    private ObjectNode callTool(ObjectNode params) throws RpcException, InterruptedException {
        JsonNode name = params.get("name");
        JsonNode suppliedArguments = params.get("arguments");
        if (name == null || !name.isTextual()
                || (suppliedArguments != null && !suppliedArguments.isObject())) {
            throw new RpcException(-32602, "Provide a tool name and object arguments");
        }
        McpTool tool = tools.get(name.asText());
        if (tool == null || !policy.allows(tool)) return toolError("This tool is unavailable under the selected MCP policy.");
        ObjectNode arguments = suppliedArguments == null ? JSON.createObjectNode() : (ObjectNode) suppliedArguments;
        if (!matchesDeclaredFields(arguments, tool.inputSchema())) {
            return toolError("The tool arguments do not match its input schema.");
        }
        String projectCode = null;
        if (tool.projectScoped()) {
            JsonNode project = arguments.get("projectCode");
            if (project == null || !project.isTextual() || !policy.allowsProject(project.asText())) {
                return toolError("This project is unavailable under the selected MCP policy.");
            }
            projectCode = project.asText();
        }
        try {
            JsonNode result = scrub(tool.handler().call(client, arguments, projectCode));
            byte[] serialized = JSON.writeValueAsBytes(result);
            if (serialized.length > MAX_RESULT_BYTES) return toolError("The tool result exceeds the size limit.");
            return toolResult(new String(serialized, java.nio.charset.StandardCharsets.UTF_8), false);
        } catch (JaliClient.Denied exception) {
            return toolError(exception.getMessage());
        } catch (IOException exception) {
            return toolError("Jali could not return a bounded response for the requested operation.");
        } catch (IllegalArgumentException exception) {
            return toolError("The tool could not accept the supplied arguments.");
        } catch (RuntimeException exception) {
            return toolError("The tool could not complete this operation.");
        }
    }

    private static boolean matchesDeclaredFields(ObjectNode args, ObjectNode schema) {
        JsonNode properties = schema.path("properties");
        for (var fields = args.fieldNames(); fields.hasNext(); ) {
            if (!properties.has(fields.next())) return false;
        }
        for (JsonNode field : schema.path("required")) {
            if (!args.hasNonNull(field.asText())) return false;
        }
        return true;
    }

    private JsonNode scrub(JsonNode value) {
        if (value == null) return NullNode.getInstance();
        if (value instanceof ObjectNode object) {
            ObjectNode result = JSON.createObjectNode();
            object.fields().forEachRemaining(field -> {
                String normalized = field.getKey().replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
                if (!SECRET_FIELDS.contains(normalized)) {
                    result.set(client.maskSessionToken(field.getKey()), scrub(field.getValue()));
                }
            });
            return result;
        }
        if (value instanceof ArrayNode array) {
            ArrayNode result = JSON.createArrayNode();
            for (JsonNode element : array) result.add(scrub(element));
            return result;
        }
        return value.isTextual() ? TextNode.valueOf(client.maskSessionToken(value.asText())) : value;
    }

    private static ObjectNode toolError(String message) {
        return toolResult(message, true);
    }

    private static ObjectNode toolResult(String text, boolean error) {
        ObjectNode result = JSON.createObjectNode().put("isError", error);
        result.putArray("content").addObject().put("type", "text").put("text", text);
        return result;
    }

    private static ObjectNode response(JsonNode id) {
        ObjectNode envelope = JSON.createObjectNode().put("jsonrpc", "2.0");
        envelope.set("id", id);
        return envelope;
    }

    private static ObjectNode rpcError(JsonNode id, int code, String message) {
        ObjectNode result = response(id);
        result.putObject("error").put("code", code).put("message", message);
        return result;
    }

    private static byte[] readLine(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int next;
        while ((next = input.read()) != -1) {
            if (next == '\n') return buffer.toByteArray();
            if (buffer.size() >= MAX_FRAME_BYTES) throw new IOException("The MCP message exceeds the size limit.");
            buffer.write(next);
        }
        return buffer.size() == 0 ? null : buffer.toByteArray();
    }

    private static final class RpcException extends Exception {
        private final int code;

        RpcException(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
