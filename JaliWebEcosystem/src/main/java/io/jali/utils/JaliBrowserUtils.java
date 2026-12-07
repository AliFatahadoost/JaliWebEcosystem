package io.jali.utils;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Builds the small per-project JavaScript helper bundle served to Stage and Production pages. */
public final class JaliBrowserUtils {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RESOURCE = "/assets/jali/jali-utils.js";
    private static final byte[] TEMPLATE = loadTemplate();

    private JaliBrowserUtils() { }

    public static byte[] build(
            String projectCode,
            String environment,
            String basePath,
            List<Map<String, Object>> services
    ) {
        Objects.requireNonNull(projectCode, "Project code is required.");
        Map<String, Object> config = Map.of(
                "project", projectCode,
                "environment", environment == null ? "STAGE" : environment,
                "basePath", normalizeBase(basePath),
                "services", services == null ? List.of() : services
        );
        try {
            String encoded = JSON.writeValueAsString(config);
            String script = new String(TEMPLATE, StandardCharsets.UTF_8)
                    .replace("__JALI_CONFIG_JSON__", encoded);
            return script.getBytes(StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not build the Jali browser helper bundle.", exception);
        }
    }

    private static String normalizeBase(String value) {
        String base = value == null || value.isBlank() ? "/" : value.trim();
        if (!base.startsWith("/")) base = "/" + base;
        if (!base.endsWith("/")) base += "/";
        return base;
    }

    private static byte[] loadTemplate() {
        try (InputStream input = JaliBrowserUtils.class.getResourceAsStream(RESOURCE)) {
            if (input == null) throw new IllegalStateException("Missing browser helper resource: " + RESOURCE);
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
