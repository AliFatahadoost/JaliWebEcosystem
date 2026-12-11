package io.jali.database;

import io.jali.config.Configuration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Reads SQL connection identities from the private engine configuration. */
public final class SqlIdentities {

    private static final String PREFIX = "sql.identity.";
    private static final String PROVISIONING = PREFIX + "provisioning";
    private static final String MIGRATIONS = PREFIX + "migrations";
    private static final Pattern PROJECT_CODE = Pattern.compile("[A-Z][A-Z0-9_]{2,30}");
    private static final Pattern DATABASE_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{2,50}");
    private static final Pattern PROJECT_USER_KEY = Pattern.compile(
            "sql\\.identity\\.project\\.[A-Z][A-Z0-9_]{2,30}\\.(?:stage|production)\\.username");
    private static final Pattern SQL_LOGIN = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,80}");

    private final Configuration configuration;

    public SqlIdentities(Configuration configuration) {
        this.configuration = configuration;
    }

    public boolean separated() {
        return switch (property(PREFIX + "mode")) {
            case "", "local-compatible" -> false;
            case "separated" -> true;
            default -> throw new IdentityException("Use local-compatible or separated for sql.identity.mode.");
        };
    }

    /** A null value selects the existing System pool on a compatible installation. */
    Database.DatabaseConfig provisioning() {
        return privilegedIdentity(PROVISIONING, targetDatabase(baseUrl(), "master"));
    }

    /** A null value selects the existing System pool on a compatible installation. */
    Database.DatabaseConfig migrations() {
        return privilegedIdentity(MIGRATIONS, baseUrl());
    }

    public ProjectConnections project(String projectCode, String productionDatabase, String stageDatabase) {
        String prefix = projectPrefix(projectCode);
        boolean strict = separated();
        boolean preprovisioned = projectUsesPreprovisionedDatabases(projectCode);
        boolean explicit = strict || preprovisioned
                || !property(prefix + ".production.username").isBlank()
                || !property(prefix + ".production.password").isEmpty()
                || !property(prefix + ".stage.username").isBlank()
                || !property(prefix + ".stage.password").isEmpty();

        Database.DatabaseConfig production;
        Database.DatabaseConfig stage;
        if (explicit) {
            validateDistinctUsernames();
            production = requiredIdentity(prefix + ".production", targetDatabase(baseUrl(), productionDatabase));
            stage = requiredIdentity(prefix + ".stage", targetDatabase(baseUrl(), stageDatabase));
        } else {
            production = systemIdentity(targetDatabase(baseUrl(), productionDatabase));
            stage = systemIdentity(targetDatabase(baseUrl(), stageDatabase));
        }
        return new ProjectConnections(production, stage, preprovisioned, explicit);
    }

    public boolean projectUsesPreprovisionedDatabases(String projectCode) {
        String key = projectPrefix(projectCode) + ".databaseMode";
        return switch (property(key)) {
            case "" -> separated();
            case "preprovisioned" -> true;
            case "managed" -> false;
            default -> throw new IdentityException("Use preprovisioned or managed for " + key + ".");
        };
    }

    private Database.DatabaseConfig privilegedIdentity(String prefix, String jdbcUrl) {
        if (!separated() && property(prefix + ".username").isBlank()
                && property(prefix + ".password").isEmpty()) {
            return null;
        }
        validateDistinctUsernames();
        return requiredIdentity(prefix, jdbcUrl);
    }

    private Database.DatabaseConfig requiredIdentity(String prefix, String jdbcUrl) {
        String username = property(prefix + ".username");
        String password = property(prefix + ".password");
        if (username.isBlank() || password.isBlank()) {
            throw new IdentityException("Set both private SQL credentials for " + prefix + ".");
        }
        return new Database.DatabaseConfig(jdbcUrl, username, password);
    }

    private Database.DatabaseConfig systemIdentity(String jdbcUrl) {
        String username = property("systemDb.user");
        if (username.isBlank()) {
            throw new IdentityException("Configure the System Database login first.");
        }
        return new Database.DatabaseConfig(jdbcUrl, username, property("systemDb.pass"));
    }

    private void validateDistinctUsernames() {
        Map<String, String> known = new HashMap<>();
        addUsername(known, "systemDb.user");
        addUsername(known, PROVISIONING + ".username");
        addUsername(known, MIGRATIONS + ".username");
        configuration.panelPropertyKeys().stream()
                .filter(key -> PROJECT_USER_KEY.matcher(key).matches())
                .sorted()
                .forEach(key -> addUsername(known, key));
    }

    private void addUsername(Map<String, String> known, String key) {
        String username = property(key);
        if (username.isBlank()) {
            return;
        }
        String previous = known.putIfAbsent(username.strip().toLowerCase(Locale.ROOT), key);
        if (previous != null) {
            throw new IdentityException("Use different SQL logins for " + previous + " and " + key + ".");
        }
    }

    private String baseUrl() {
        return property("systemDb.url");
    }

    private String property(String key) {
        return configuration.getPanelProperty(key, "");
    }

    private static String projectPrefix(String projectCode) {
        String canonical = projectCode == null ? "" : projectCode.toUpperCase(Locale.ROOT);
        if (!PROJECT_CODE.matcher(canonical).matches()) {
            throw new IdentityException("A valid Jali project code is required for SQL identities.");
        }
        return PREFIX + "project." + canonical;
    }

    /** The input is a private SQL Server URL. Unrelated JDBC options retain their exact values. */
    static String targetDatabase(String jdbcUrl, String databaseName) {
        if (!DATABASE_NAME.matcher(databaseName).matches()
                || !jdbcUrl.regionMatches(true, 0, "jdbc:sqlserver://", 0, 17)) {
            throw new IdentityException("A valid SQL Server connection and database name are required.");
        }

        List<String> options = splitOptions(jdbcUrl);
        StringBuilder result = new StringBuilder(options.get(0));
        for (String option : options.subList(1, options.size())) {
            if (option.isBlank()) {
                continue;
            }
            int equals = option.indexOf('=');
            if (equals <= 0) {
                throw new IdentityException("Invalid option in the private SQL Server connection URL.");
            }
            String name = option.substring(0, equals).strip();
            if (!name.equalsIgnoreCase("databaseName") && !name.equalsIgnoreCase("database")) {
                result.append(';').append(option);
            }
        }
        return result.append(";databaseName=").append(databaseName).toString();
    }

    private static List<String> splitOptions(String jdbcUrl) {
        List<String> result = new ArrayList<>();
        int start = 0;
        int equals = -1;
        boolean braced = false;
        for (int i = 0; i < jdbcUrl.length(); i++) {
            char current = jdbcUrl.charAt(i);
            if (braced) {
                if (current == '}') {
                    if (i + 1 < jdbcUrl.length() && jdbcUrl.charAt(i + 1) == '}') {
                        i++;
                    } else {
                        braced = false;
                    }
                }
            } else if (current == ';') {
                result.add(jdbcUrl.substring(start, i));
                start = i + 1;
                equals = -1;
            } else if (current == '=' && equals < 0 && start > 0) {
                equals = i;
            } else if (current == '{' && equals >= 0 && jdbcUrl.substring(equals + 1, i).isBlank()) {
                braced = true;
            }
        }
        if (braced) {
            throw new IdentityException("Unclosed value in the private SQL Server connection URL.");
        }
        result.add(jdbcUrl.substring(start));
        return result;
    }

    public static String quotedManagedLogin(String username) {
        if (!SQL_LOGIN.matcher(username).matches()) {
            throw new IdentityException("Managed database creation requires a simple SQL login name for each environment.");
        }
        return "[" + username + "]";
    }

    public record ProjectConnections(Database.DatabaseConfig production, Database.DatabaseConfig stage,
                                     boolean preprovisioned, boolean explicit) { }

    public static final class IdentityException extends IllegalArgumentException {
        public IdentityException(String message) {
            super(message);
        }
    }
}
