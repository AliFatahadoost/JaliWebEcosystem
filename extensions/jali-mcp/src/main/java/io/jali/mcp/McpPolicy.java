package io.jali.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Operator-owned configuration for a single MCP client process. */
record McpPolicy(URI baseUrl, Set<String> allowedTools, Set<String> deniedTools,
                 Set<String> allowedProjects, boolean allowWrites, String sessionTokenEnv) {

    private static final Pattern PROFILE = Pattern.compile("[a-z][a-z0-9-]{0,39}");
    private static final Pattern TOOL = Pattern.compile("[a-z][a-z0-9_]{0,63}");
    private static final Pattern PROJECT = Pattern.compile("[A-Za-z][A-Za-z0-9_]{2,30}");
    private static final Pattern ENV_NAME = Pattern.compile("JALI_MCP_[A-Z0-9_]{1,55}");
    private static final Set<String> POLICY_FIELDS = Set.of(
            "baseUrl", "allowedTools", "deniedTools", "allowedProjects", "allowWrites", "sessionTokenEnv");
    private static final int MAX_POLICY_BYTES = 64 * 1024;

    static McpPolicy load(Path policyDirectory, String profile) throws IOException {
        if (!PROFILE.matcher(profile).matches()) {
            throw new IllegalArgumentException("Use a profile name with lowercase letters, numbers, or hyphens.");
        }
        Path directory = policyDirectory.toRealPath();
        Path policyPath = directory.resolve(profile + ".json");
        if (!Files.isRegularFile(policyPath, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The selected profile requires a regular JSON policy file.");
        }
        ObjectNode document;
        try (var stream = Files.newInputStream(policyPath, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(MAX_POLICY_BYTES + 1);
            if (bytes.length > MAX_POLICY_BYTES) throw new IOException("The profile exceeds the policy size limit.");
            JsonNode value = JaliMcpServer.JSON.readTree(bytes);
            if (!(value instanceof ObjectNode object)) throw new IOException("The profile must be a JSON object.");
            document = object;
        }
        document.fieldNames().forEachRemaining(key -> {
            if (!POLICY_FIELDS.contains(key)) throw new IllegalArgumentException("Unknown MCP profile field.");
        });
        JsonNode writes = document.get("allowWrites");
        if (writes != null && !writes.isBoolean()) throw new IllegalArgumentException("allowWrites must be boolean.");
        String tokenEnv = optionalText(document, "sessionTokenEnv", "");
        if (!tokenEnv.isEmpty() && !ENV_NAME.matcher(tokenEnv).matches()) {
            throw new IllegalArgumentException("sessionTokenEnv must name a dedicated JALI_MCP_ environment variable.");
        }
        return new McpPolicy(
                loopbackUrl(optionalText(document, "baseUrl", "http://127.0.0.1:9090")),
                names(document, "allowedTools", TOOL, false),
                names(document, "deniedTools", TOOL, false),
                names(document, "allowedProjects", PROJECT, true),
                writes != null && writes.booleanValue(),
                tokenEnv);
    }

    boolean allows(McpTool tool) {
        return allowedTools.contains(tool.name()) && !deniedTools.contains(tool.name())
                && (tool.readOnly() || allowWrites) && (!tool.projectScoped() || !allowedProjects.isEmpty());
    }

    boolean allowsProject(String projectCode) {
        return projectCode != null && PROJECT.matcher(projectCode).matches()
                && allowedProjects.contains(projectCode.toUpperCase(Locale.ROOT));
    }

    String sessionToken() {
        return sessionTokenEnv.isEmpty() ? null : System.getenv(sessionTokenEnv);
    }

    private static URI loopbackUrl(String value) {
        URI address = URI.create(value);
        if (!Set.of("http", "https").contains(address.getScheme() == null ? "" : address.getScheme())
                || !"127.0.0.1".equals(address.getHost())
                || address.getPort() < 1 || address.getPort() > 65535 || address.getUserInfo() != null
                || address.getRawQuery() != null || address.getRawFragment() != null
                || (!address.getRawPath().isEmpty() && !"/".equals(address.getRawPath()))) {
            throw new IllegalArgumentException("baseUrl must be an HTTP or HTTPS origin on 127.0.0.1 with an explicit port.");
        }
        return URI.create(address.getScheme() + "://127.0.0.1:" + address.getPort());
    }

    private static String optionalText(ObjectNode document, String field, String fallback) {
        JsonNode value = document.get(field);
        if (value == null) return fallback;
        if (!value.isTextual() || value.asText().length() > 200) {
            throw new IllegalArgumentException(field + " must be a short string.");
        }
        return value.asText();
    }

    private static Set<String> names(ObjectNode document, String field, Pattern pattern, boolean upperCase) {
        JsonNode values = document.get(field);
        if (values == null) return Set.of();
        if (!values.isArray() || values.size() > 512) {
            throw new IllegalArgumentException(field + " must be an array of up to 512 names.");
        }
        Set<String> result = new HashSet<>();
        for (JsonNode value : values) {
            if (!value.isTextual() || !pattern.matcher(value.asText()).matches()) {
                throw new IllegalArgumentException(field + " contains an invalid name.");
            }
            result.add(upperCase ? value.asText().toUpperCase(Locale.ROOT) : value.asText());
        }
        return Set.copyOf(result);
    }
}
