package io.jali.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Fixed tool routes. Project policy is checked by the MCP server, and Jali authorizes each API call. */
final class ToolCatalog {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final String DRAFT_DIRECTORY = "writable/mcp-drafts";
    private static final String PROJECT_FORMAT = "[A-Za-z][A-Za-z0-9_]{2,30}";
    private static final String ARTIFACT_FORMAT = "[A-Za-z][A-Za-z0-9_-]{0,79}";
    private static final String DATABASE_NAME_FORMAT = "[A-Za-z_][A-Za-z0-9_]{0,127}";
    private static final String VERSION_FORMAT = "v\\.[0-9]{1,9}(\\.[0-9]{1,9}){4}";
    private static final String DRAFT_NAME_FORMAT = "[A-Za-z][A-Za-z0-9_-]{0,39}";
    private static final String DRAFT_FILE_FORMAT = DRAFT_NAME_FORMAT + "-[0-9a-f-]{36}\\.txt";
    private static final String SOURCE_PATH_FORMAT = "[A-Za-z0-9_][A-Za-z0-9_.-]*(/[A-Za-z0-9_][A-Za-z0-9_.-]*)*";

    private static final Set<String> SOURCE_EXTENSIONS = Set.of(
            "html", "htm", "css", "js", "mjs", "cjs", "java", "sql", "md", "txt"
    );
    private static final Set<String> PRIVATE_DATABASE_SCHEMAS = Set.of(
            "security", "auth", "authentication", "sys", "information_schema"
    );
    private static final Pattern PRIVATE_DATA_NAME = Pattern.compile(
            "password|passhash|passwd|secret|credential|token|session|privatekey|apikey"
    );

    private static final Field PROJECT = matching("projectCode", PROJECT_FORMAT, 31);
    private static final Field ARTIFACT = matching("artifactName", ARTIFACT_FORMAT, 80);
    private static final Field VERSION = matching("version", VERSION_FORMAT, 51);
    private static final Field KIND = choices("kind", "page", "component", "table", "procedure", "view",
            "function", "db.script", "ws.easy", "ws.java", "ws.package", "shared.js", "shared.css");
    private static final Field ENVIRONMENT = choices("environment", "STAGE", "PRODUCTION");
    private static final Field DATABASE_SCHEMA = matching("schema", DATABASE_NAME_FORMAT, 128);
    private static final Field DATABASE_OBJECT = matching("objectName", DATABASE_NAME_FORMAT, 128);
    private static final Field TABLE = matching("table", DATABASE_NAME_FORMAT, 128);
    private static final Field ROW_LIMIT = number("limit", 1, 25);
    private static final Field OFFSET = number("offset", 0, 1000000);
    private static final Field SOURCE_PATH = matching("path", SOURCE_PATH_FORMAT, 240);
    private static final Field DRAFT_NAME = matching("name", DRAFT_NAME_FORMAT, 40);
    private static final Field DRAFT_FILE = matching("file", DRAFT_FILE_FORMAT, 81);
    private static final Field DRAFT_TEXT = new Field("text",
            JSON.objectNode().put("type", "string").put("minLength", 1).put("maxLength", 8192));
    private static final Field LANGUAGE = choices("language", "en", "fa");

    private ToolCatalog() {}

    static List<McpTool> tools() {
        return List.of(
                read("jali_identity", "Read the active Jali identity, role and session expiry.", false, List.of(),
                        (api, args, project) -> {
                            JsonNode response = api.get("/api/auth/me");
                            return select(response, "authenticated", "expiresAt")
                                    .set("user", select(response.path("user"), "userId", "username",
                                            "displayName", "administrator", "mustChangePassword"));
                        }),
                read("jali_setup_status", "Check installer and database readiness.", false, List.of(),
                        (api, args, project) -> select(api.get("/api/installer/status"),
                                "installationComplete", "databaseConfigured", "databaseReachable",
                                "administratorConfigured", "migrationServiceRunning", "nextStep")),
                read("jali_handbook", "Read the built-in English or Persian Jali handbook.", false, List.of(LANGUAGE),
                        (api, args, project) -> {
                            String language = string(args, LANGUAGE);
                            return JSON.objectNode().put("language", language).put("markdown",
                                    api.getText("/assets/docs/jali-ecosystem." + language + ".md", Map.of()));
                        }),
                read("jali_project", "Read the project's identity, active state and configured routes.", true, List.of(),
                        (api, args, project) -> select(api.get(projectPath(project)).path("project"),
                                "projectId", "code", "name", "stagePort", "prodPort", "stageContext",
                                "prodContext", "rootPage", "active", "createdAt")),
                read("jali_project_permissions", "Read the current identity's permissions for a project.", true, List.of(),
                        (api, args, project) -> select(
                                api.get("/api/authorization/projects/" + project + "/permissions"),
                                "project", "administrator", "permissions")),
                read("jali_project_members", "Read current and inactive members of one project. Requires an administrator.",
                        true, List.of(), ToolCatalog::projectMembers),
                read("jali_access_roles", "Review Jali's role definitions and permission codes. Requires an administrator.",
                        false, List.of(), (api, args, project) -> accessRoles(api)),
                read("jali_artifacts", "List a page of project artifacts of one kind and their active versions. Start at offset 0.",
                        true, List.of(KIND, OFFSET),
                        (api, args, project) -> select(api.get(projectPath(project) + "/vc/artifacts",
                                        Map.of("kind", string(args, KIND), "limit", "30", "offset", offset(args))),
                                "projectCode", "artifacts", "total", "limit", "offset", "hasMore")),
                read("jali_artifact_versions", "List a page of versions of one artifact. Start at offset 0.",
                        true, List.of(KIND, ARTIFACT, OFFSET),
                        (api, args, project) -> select(api.get(artifactPath(project, args) + "/versions",
                                        Map.of("limit", "25", "offset", offset(args))),
                                "projectCode", "kind", "artifactName", "versions", "total", "limit", "offset", "hasMore")),
                read("jali_artifact_files", "List file names in an exact artifact version.", true, List.of(KIND, ARTIFACT, VERSION),
                        (api, args, project) -> select(api.get(versionPath(project, args) + "/files"),
                                "projectCode", "kind", "artifactName", "version", "fileCount", "files")),
                read("jali_artifact_source", "Read one permitted UTF-8 source file from an exact artifact version.",
                        true, List.of(KIND, ARTIFACT, VERSION, SOURCE_PATH), ToolCatalog::artifactSource),
                read("jali_dependencies", "Inspect project artifact dependency information.", true, List.of(),
                        (api, args, project) -> api.get(projectPath(project) + "/dependencies")),
                read("jali_database_schemas", "List database schema metadata in Stage or Production.",
                        true, List.of(ENVIRONMENT),
                        (api, args, project) -> select(api.get(databasePath(project, args) + "/schemas"),
                                "projectCode", "environment", "schemas")),
                read("jali_database_objects", "List database objects within one schema.",
                        true, List.of(ENVIRONMENT, DATABASE_SCHEMA),
                        (api, args, project) -> select(api.get(databasePath(project, args) + "/objects",
                                        Map.of("schema", string(args, DATABASE_SCHEMA))),
                                "projectCode", "environment", "schema", "objects")),
                read("jali_database_columns", "List column or parameter metadata for an object.",
                        true, List.of(ENVIRONMENT, DATABASE_SCHEMA, DATABASE_OBJECT),
                        (api, args, project) -> select(api.get(databasePath(project, args) + "/objects/"
                                                + string(args, DATABASE_SCHEMA) + "/" + string(args, DATABASE_OBJECT) + "/columns"),
                                "projectCode", "environment", "schema", "objectName", "columns", "objectType", "parameters")),
                read("jali_database_rows", "Read at most 25 data rows from a project table. Start at offset 0. Data may be sensitive.",
                        true, List.of(ENVIRONMENT, DATABASE_SCHEMA, TABLE, ROW_LIMIT, OFFSET), ToolCatalog::databaseRows),
                read("jali_web_service_procedures", "List Stage stored-procedure metadata for the Web Services editor.",
                        true, List.of(), (api, args, project) -> select(api.get(projectPath(project) + "/webservices/procedures"),
                                "projectCode", "environment", "procedures")),
                read("jali_deployment_history", "Summarize the project's recorded deployments.", true, List.of(),
                        (api, args, project) -> {
                            JsonNode result = api.get(projectPath(project) + "/deployments");
                            return select(result, "projectCode", "count").set("deployments",
                                    selectRows(result.path("deployments"), "deploymentCode", "targetEnvironment",
                                            "targetVersion", "status", "requestedAt", "startedAt", "completedAt"));
                        }),
                read("jali_deployment_artifacts", "List the active artifact versions in Stage or Production.", true,
                        List.of(ENVIRONMENT), ToolCatalog::environmentArtifacts),
                read("jali_publish_prepare", "Check that an exact artifact version is active in Stage and prepare a Workbench handoff.",
                        true, List.of(KIND, ARTIFACT, VERSION), ToolCatalog::preparePublish),
                read("jali_drafts", "List plain-text drafts created by this MCP extension within the project.", true, List.of(),
                        ToolCatalog::drafts),
                read("jali_draft_read", "Read a named plain-text MCP draft from this project.", true, List.of(DRAFT_FILE),
                        (api, args, project) -> select(api.get(projectPath(project) + "/files/content",
                                        Map.of("path", DRAFT_DIRECTORY + "/" + string(args, DRAFT_FILE))),
                                "path", "name", "sizeBytes", "content")),
                tool("jali_draft_create", "Create a plain-text draft with a new unique name in the project's writable folder.",
                        true, false, List.of(DRAFT_NAME, DRAFT_TEXT), ToolCatalog::createDraft),
                read("jali_security_settings", "Review the engine's configured access policy and rate limits. Requires an administrator.",
                        false, List.of(), ToolCatalog::securitySettings),
                read("jali_log_health", "Review system log health and queue status. Requires an administrator.", false, List.of(),
                        (api, args, project) -> select(api.get("/api/system/logs", Map.of("limit", "1")),
                                "loggingRunning", "loggingHealthy", "queueSize", "queueCapacity", "readAt"))
        );
    }

    private static JsonNode projectMembers(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        JsonNode response = api.get("/api/admin/projects/" + project + "/members");
        ArrayNode members = JSON.arrayNode();
        for (JsonNode row : response.path("members")) {
            // The Workbench endpoint also lists users without a membership for its "add user" UI.
            if (row.hasNonNull("RoleId") || row.hasNonNull("MembershipCreatedAt")) {
                members.add(select(row, "UserId", "Username", "DisplayName", "UserIsActive", "RoleId",
                        "RoleName", "MembershipIsActive", "MembershipCreatedAt"));
            }
        }
        return JSON.objectNode().put("projectCode", project).set("members", members);
    }

    private static JsonNode accessRoles(JaliClient api) throws IOException, InterruptedException {
        JsonNode response = api.get("/api/admin/access/roles");
        return JSON.objectNode().set("roles", selectRows(response.path("roles"),
                "RoleId", "RoleName", "Description", "IsSystemRole", "CreatedAt", "permissions"));
    }

    private static JsonNode artifactSource(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        String path = string(args, SOURCE_PATH);
        String[] parts = path.toLowerCase(Locale.ROOT).split("/");
        for (String part : parts) {
            if (part.endsWith(".") || part.contains("..") || isPrivateName(part)) {
                throw new IllegalArgumentException("The source path contains a private or invalid segment.");
            }
        }
        String file = parts[parts.length - 1];
        int dot = file.lastIndexOf('.');
        if (dot < 0 || !SOURCE_EXTENSIONS.contains(file.substring(dot + 1))) {
            throw new IllegalArgumentException("Select a permitted plain-text source path.");
        }
        String content = api.getText(versionPath(project, args) + "/file", Map.of("path", path));
        return JSON.objectNode().put("path", path).put("version", string(args, VERSION)).put("content", content);
    }

    private static JsonNode databaseRows(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        String schema = string(args, DATABASE_SCHEMA);
        String table = string(args, TABLE);
        if (PRIVATE_DATABASE_SCHEMAS.contains(schema.toLowerCase(Locale.ROOT)) || isPrivateName(table)) {
            throw new IllegalArgumentException("This tool is limited to application table data.");
        }
        JsonNode response = api.get(databasePath(project, args) + "/tables/" + schema + "/" + table + "/rows",
                Map.of("limit", Integer.toString(args.path("limit").intValue()), "offset", offset(args)));
        ArrayNode rows = JSON.arrayNode();
        for (JsonNode row : response.path("rows")) {
            ObjectNode filtered = JSON.objectNode();
            row.fields().forEachRemaining(entry -> {
                if (!isPrivateName(entry.getKey())) filtered.set(entry.getKey(), entry.getValue());
            });
            rows.add(filtered);
        }
        return select(response, "projectCode", "environment", "schema", "table", "offset", "limit", "hasNext")
                .set("rows", rows);
    }

    private static JsonNode environmentArtifacts(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        JsonNode response = api.get(projectPath(project) + "/deployments/environment/artifacts",
                Map.of("environment", string(args, ENVIRONMENT)));
        return select(response, "projectCode", "environment", "count").set("artifacts",
                selectRows(response.path("artifacts"), "kind", "name", "version", "stageVersion",
                        "productionVersion", "environment", "createdAt", "fileCount"));
    }

    private static JsonNode preparePublish(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        String kind = string(args, KIND);
        String artifact = string(args, ARTIFACT);
        String version = string(args, VERSION);
        JsonNode stage = api.get(projectPath(project) + "/deployments/environment/artifacts",
                Map.of("environment", "STAGE"));
        for (JsonNode row : stage.path("artifacts")) {
            if (kind.equals(row.path("kind").asText()) && artifact.equals(row.path("name").asText())
                    && version.equals(row.path("version").asText())) {
                return JSON.objectNode().put("projectCode", project).put("kind", kind)
                        .put("artifactName", artifact).put("version", version).put("published", false)
                        .put("nextStep", "Review and promote this exact version in Stage / Production in Workbench.");
            }
        }
        throw new IllegalArgumentException("This exact artifact version is not currently active in Stage.");
    }

    private static JsonNode drafts(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        JsonNode response = api.get(projectPath(project) + "/files", Map.of("path", DRAFT_DIRECTORY));
        ArrayNode entries = JSON.arrayNode();
        for (JsonNode item : response.path("entries")) {
            if (!item.path("directory").asBoolean() && item.path("name").asText().matches(DRAFT_FILE_FORMAT)) {
                entries.add(select(item, "name", "sizeBytes", "modifiedAt"));
            }
        }
        return JSON.objectNode().put("projectCode", project).set("entries", entries);
    }

    private static JsonNode createDraft(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        String text = string(args, DRAFT_TEXT);
        if (text.getBytes(StandardCharsets.UTF_8).length > 32 * 1024 || text.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Enter valid plain text within the 32 KiB draft limit.");
        }
        String path = DRAFT_DIRECTORY + "/" + string(args, DRAFT_NAME) + "-" + UUID.randomUUID() + ".txt";
        return select(api.postText(projectPath(project) + "/files/upload",
                Map.of("path", path, "overwrite", "false"), text), "success", "path", "sizeBytes");
    }

    private static JsonNode securitySettings(JaliClient api, ObjectNode args, String project)
            throws IOException, InterruptedException {
        JsonNode response = api.get("/api/settings");
        ObjectNode result = JSON.objectNode();
        result.set("panel", select(response.path("panel"), "port", "bindAddress", "productionBindAddress", "httpsEnabled"));
        result.set("security", select(response.path("security"), "ipMode", "sessionTtlMinutes",
                "loginMaxAttempts", "loginWindowSeconds", "logRetentionDays"));
        return result;
    }

    private static String projectPath(String project) {
        if (project == null || !project.matches(PROJECT_FORMAT)) {
            throw new IllegalArgumentException("Enter a valid project code.");
        }
        return "/api/projects/" + project;
    }

    private static String artifactPath(String project, ObjectNode args) {
        return projectPath(project) + "/vc/artifacts/" + string(args, KIND) + "/" + string(args, ARTIFACT);
    }

    private static String versionPath(String project, ObjectNode args) {
        return artifactPath(project, args) + "/versions/" + string(args, VERSION);
    }

    private static String offset(ObjectNode args) {
        return Integer.toString(args.path("offset").intValue());
    }

    private static String databasePath(String project, ObjectNode args) {
        return projectPath(project) + "/database/" + string(args, ENVIRONMENT);
    }

    private static ObjectNode select(JsonNode input, String... keys) {
        ObjectNode out = JSON.objectNode();
        for (String key : keys) {
            if (input.has(key)) out.set(key, input.get(key));
        }
        return out;
    }

    private static ArrayNode selectRows(JsonNode rows, String... keys) {
        ArrayNode out = JSON.arrayNode();
        for (JsonNode row : rows) out.add(select(row, keys));
        return out;
    }

    private static boolean isPrivateName(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return PRIVATE_DATA_NAME.matcher(normalized).find();
    }

    private static McpTool read(String name, String description, boolean projectScoped,
                                List<Field> fields, McpTool.Handler callback) {
        return tool(name, description, projectScoped, true, fields, callback);
    }

    private static McpTool tool(String name, String description, boolean projectScoped, boolean readOnly,
                                List<Field> fields, McpTool.Handler callback) {
        ObjectNode schema = JSON.objectNode().put("type", "object").put("additionalProperties", false);
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");
        if (projectScoped) {
            properties.set(PROJECT.name(), PROJECT.schema());
            required.add(PROJECT.name());
        }
        for (Field field : fields) {
            properties.set(field.name(), field.schema());
            required.add(field.name());
        }
        return new McpTool(name, description, schema, projectScoped, readOnly, (client, args, project) -> {
            if (args.size() != properties.size()) {
                throw new IllegalArgumentException("Supply the listed tool arguments.");
            }
            if (projectScoped) validate(args, PROJECT);
            for (Field field : fields) validate(args, field);
            return callback.call(client, args, project);
        });
    }

    private static String string(ObjectNode args, Field field) {
        return args.path(field.name()).asText();
    }

    private static void validate(ObjectNode args, Field field) {
        JsonNode value = args.path(field.name());
        JsonNode schema = field.schema();
        if (schema.path("type").asText().equals("integer")) {
            if (value.isIntegralNumber() && value.canConvertToInt()
                    && value.intValue() >= schema.path("minimum").intValue()
                    && value.intValue() <= schema.path("maximum").intValue()) return;
        } else if (value.isTextual()) {
            String text = value.asText();
            if (schema.has("enum")) {
                for (JsonNode option : schema.path("enum")) {
                    if (option.asText().equals(text)) return;
                }
            } else if (text.length() >= schema.path("minLength").asInt(1)
                    && text.length() <= schema.path("maxLength").asInt()
                    && (!schema.has("pattern") || text.matches(schema.path("pattern").asText()))) return;
        }
        throw new IllegalArgumentException("Invalid tool argument: " + field.name() + ".");
    }

    private static Field matching(String name, String pattern, int maxLength) {
        return new Field(name, JSON.objectNode().put("type", "string")
                .put("pattern", "^" + pattern + "$").put("maxLength", maxLength));
    }

    private static Field choices(String name, String... values) {
        ObjectNode schema = JSON.objectNode().put("type", "string");
        ArrayNode options = schema.putArray("enum");
        for (String value : values) options.add(value);
        return new Field(name, schema);
    }

    private static Field number(String name, int min, int max) {
        return new Field(name, JSON.objectNode().put("type", "integer").put("minimum", min).put("maximum", max));
    }

    private record Field(String name, ObjectNode schema) {}
}
