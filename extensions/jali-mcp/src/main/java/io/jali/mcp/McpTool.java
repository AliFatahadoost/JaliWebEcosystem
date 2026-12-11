package io.jali.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;

record McpTool(String name, String description, ObjectNode inputSchema, boolean projectScoped,
               boolean readOnly, Handler handler) {

    @FunctionalInterface
    interface Handler {
        JsonNode call(JaliClient client, ObjectNode arguments, String projectCode)
                throws IOException, InterruptedException;
    }
}
