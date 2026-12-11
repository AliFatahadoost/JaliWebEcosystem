package io.jali.database;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Enforces the same transport and credential policy for every SQL Server pool. */
final class SqlConnectionPolicy {
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "::1", "[::1]");
    private static final Set<String> CREDENTIAL_FIELDS = Set.of(
            "user", "password", "accessToken", "keyStoreSecret", "trustStorePassword",
            "clientKeyPassword", "AADSecurePrincipalSecret");
    private static final Set<String> CUSTOM_PROVIDER_FIELDS = Set.of(
            "trustManagerClass", "trustManagerConstructorArg", "socketFactoryClass",
            "socketFactoryConstructorArg", "accessTokenCallbackClass");

    private SqlConnectionPolicy() { }

    static void validate(String url) {
        Map<String, String> options = new HashMap<>();
        try {
            // Ask the driver to parse aliases, braced values, and the effective server target.
            for (var option : DriverManager.getDriver(url).getPropertyInfo(url, new Properties())) {
                if (option.value != null && !option.value.isBlank()) options.put(option.name, option.value.strip());
            }
        } catch (SQLException | RuntimeException exception) {
            // Parser exceptions may contain the input URL. Never return or log that detail.
            throw new IllegalArgumentException("Invalid or unsupported SQL Server JDBC URL.");
        }
        if (CREDENTIAL_FIELDS.stream().anyMatch(options::containsKey)) {
            throw new IllegalArgumentException("Place credentials in separate configuration fields, not inside the JDBC URL.");
        }
        if (CUSTOM_PROVIDER_FIELDS.stream().anyMatch(options::containsKey)) {
            throw new IllegalArgumentException("The SQL Server JDBC URL cannot configure custom TLS, socket or authentication providers.");
        }
        String server = options.getOrDefault("serverName", "").toLowerCase(Locale.ROOT);
        boolean local = LOOPBACK.contains(server) && !options.containsKey("failoverPartner")
                && !Boolean.parseBoolean(options.getOrDefault("multiSubnetFailover", "false"));
        String encryption = options.getOrDefault("encrypt", "false").toLowerCase(Locale.ROOT);
        boolean encrypted = "true".equals(encryption) || "strict".equals(encryption);
        boolean unverified = Boolean.parseBoolean(options.getOrDefault("trustServerCertificate", "false"));
        if (!local && (!encrypted || unverified)) {
            throw new IllegalArgumentException("Non-loopback SQL Server connections require encryption and certificate validation (encrypt=true or strict; trustServerCertificate=false).");
        }
    }
}
