package io.jali.config;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import java.nio.file.attribute.PosixFilePermission;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import java.util.regex.Pattern;


/**
 * ============================================================
 * JALI CONFIGURATION
 * ============================================================
 *
 * Central configuration API for the entire Jali ecosystem.
 *
 * RESPONSIBILITIES:
 *
 * 1. Load and store panel configuration.
 * 2. Load and store security configuration.
 * 3. Generate missing configuration files.
 * 4. Provide typed configuration access.
 * 5. Persist configuration changes safely.
 * 6. Reload configuration from disk.
 * 7. Validate important configuration values.
 *
 * CONFIGURATION FILES:
 *
 * jali-home/
 *
 *     config/
 *
 *         panel.properties
 *         security.properties
 *
 *
 * PANEL CONFIGURATION:
 *
 * Contains:
 *
 * - Panel address and port.
 * - HTTPS configuration.
 * - Administrator settings.
 * - System database connection.
 * - Installation state.
 *
 *
 * SECURITY CONFIGURATION:
 *
 * Contains:
 *
 * - IP access mode.
 * - Session expiration.
 * - Rate limits.
 * - CORS configuration.
 * - Security-related operational settings.
 *
 *
 * IMPORTANT:
 *
 * This class does not connect to MSSQL.
 * Configuration is entirely filesystem-based.
 *
 * Credentials are never logged by this class.
 *
 * Other Jali subsystems should use this public API
 * instead of directly manipulating configuration files.
 *
 * ============================================================
 */
public final class Configuration {


    // ========================================================
    // FILE INFORMATION
    // ========================================================

    private static final String PANEL_FILE =
            "panel.properties";

    private static final String SECURITY_FILE =
            "security.properties";

    private static final String DEFAULT_PRODUCTION_BIND_ADDRESS = "127.0.0.1";

    private static final String SYSTEM_DATABASE_PASSWORD = "systemDb.pass";
    private static final Pattern SQL_IDENTITY_PASSWORD = Pattern.compile("sql\\.identity\\.[A-Za-z0-9._-]+\\.password");


    // ========================================================
    // PROPERTY VALIDATION
    // ========================================================

    private static final Pattern VALID_PROPERTY_KEY =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    private static final int MAX_PROPERTY_VALUE_LENGTH =
            16384;


    // ========================================================
    // THREAD SAFETY
    // ========================================================

    private final ReadWriteLock lock =
            new ReentrantReadWriteLock();


    // ========================================================
    // FILESYSTEM LOCATIONS
    // ========================================================

    private final Path homeDirectory;

    private final Path configDirectory;

    private final Path panelFile;

    private final Path securityFile;


    // ========================================================
    // LOADED CONFIGURATION
    // ========================================================

    private Map<String, String> panelProperties;

    private Map<String, String> securityProperties;


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    private Configuration(
            Path homeDirectory,
            Path configDirectory,
            Path panelFile,
            Path securityFile,
            Map<String, String> panelProperties,
            Map<String, String> securityProperties
    ) {

        this.homeDirectory = homeDirectory;

        this.configDirectory = configDirectory;

        this.panelFile = panelFile;

        this.securityFile = securityFile;

        this.panelProperties = panelProperties;

        this.securityProperties = securityProperties;
    }


    // ========================================================
    // INITIALIZATION
    // ========================================================

    /**
     * Initializes the configuration system.
     *
     * This method should be called once during application
     * startup.
     *
     * It creates missing configuration files and loads
     * existing configuration into memory.
     *
     * Existing configuration values are never overwritten
     * with defaults.
     *
     * @param requestedHome Jali home directory
     *
     * @return initialized Configuration instance
     *
     * @throws IOException if configuration initialization fails
     */
    public static Configuration load(Path requestedHome)
            throws IOException {

        if (requestedHome == null) {

            throw new IllegalArgumentException(
                    "Jali home directory cannot be null."
            );
        }

        Path home =
                requestedHome.toAbsolutePath().normalize();

        Files.createDirectories(home);

        Path configDirectory =
                home.resolve("config");

        Files.createDirectories(configDirectory);

        applyOwnerOnlyPermissions(configDirectory, true);

        Path panelFile =
                configDirectory.resolve(PANEL_FILE);

        Path securityFile =
                configDirectory.resolve(SECURITY_FILE);


        // Load both configuration files.

        Map<String, String> panel =
                loadOrCreate(
                        panelFile,
                        getPanelDefaults(),
                        "Jali Panel Configuration"
                );

        Map<String, String> security =
                loadOrCreate(
                        securityFile,
                        getSecurityDefaults(),
                        "Jali Security Configuration"
                );

        // FILE050: upgrade the previous Jali default session lifetime from
        // 60 minutes to the requested 180 minutes once. Values other than
        // the shipped 60-minute default are treated as deliberate operator
        // configuration and are never overwritten.
        if ("60".equals(security.get("session.ttlMinutes"))
                && !"true".equalsIgnoreCase(
                        security.get("migration.sessionTtl180Applied"))) {
            security.put("session.ttlMinutes", "180");
            security.put("migration.sessionTtl180Applied", "true");
            saveProperties(
                    securityFile,
                    security,
                    "Jali Security Configuration"
            );
        }

        // Validate configuration before exposing it.

        validateConfiguration(panel, security);

        return new Configuration(
                home,
                configDirectory,
                panelFile,
                securityFile,
                panel,
                security
        );
    }


    // ========================================================
    // PANEL CONFIGURATION API
    // ========================================================

    /**
     * Gets a panel configuration property.
     *
     * Example:
     *
     * getPanelProperty("port", "9090")
     *
     * @param key property name
     * @param fallback returned when property is missing
     */
    public String getPanelProperty(
            String key,
            String fallback
    ) {

        return getProperty(
                true,
                key,
                fallback
        );
    }

    /** Returns the private panel property names without returning their values. */
    public Set<String> panelPropertyKeys() {
        lock.readLock().lock();
        try {
            return Set.copyOf(panelProperties.keySet());
        } finally {
            lock.readLock().unlock();
        }
    }


    /**
     * Gets an integer panel configuration property.
     *
     * Throws IllegalStateException if the stored value
     * is not a valid integer.
     */
    public int getPanelInt(
            String key,
            int fallback
    ) {

        return parseInteger(
                getPanelProperty(key, String.valueOf(fallback)),
                key
        );
    }


    /**
     * Gets a boolean panel configuration property.
     *
     * Only true and false are accepted.
     */
    public boolean getPanelBoolean(
            String key,
            boolean fallback
    ) {

        return parseBoolean(
                getPanelProperty(key, String.valueOf(fallback)),
                key
        );
    }


    /**
     * Creates or updates a panel configuration property.
     *
     * The change is immediately persisted to disk.
     */
    public void setPanelProperty(
            String key,
            String value
    ) throws IOException {

        updateProperty(
                true,
                key,
                value
        );
    }

    /** Saves related database settings as a single replacement so retry and rollback use a complete configuration. */
    public void setSystemDatabaseConnection(String url, String username, String password) throws IOException {
        Map<String, String> updates = Map.of(
                "systemDb.url", url, "systemDb.user", username, SYSTEM_DATABASE_PASSWORD, password);
        updates.forEach(Configuration::validateProperty);
        lock.writeLock().lock();
        try {
            Map<String, String> candidate = new LinkedHashMap<>(panelProperties);
            candidate.putAll(updates);
            candidate.put(SYSTEM_DATABASE_PASSWORD, protectSecret(SYSTEM_DATABASE_PASSWORD, password));
            validateConfiguration(candidate, securityProperties);
            savePanel(candidate);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Replace a legacy password only after the configured database connection succeeds. */
    public void protectLegacyDatabaseCredentials() throws IOException {
        lock.writeLock().lock();
        try {
            if (containsLegacyDatabaseSecrets(panelProperties)) savePanel(panelProperties);
        } finally {
            lock.writeLock().unlock();
        }
    }


    /**
     * Removes a panel configuration property.
     *
     * Removing a default property means the default will
     * be restored the next time configuration is loaded.
     */
    public void removePanelProperty(
            String key
    ) throws IOException {

        removeProperty(true, key);
    }


    // ========================================================
    // SECURITY CONFIGURATION API
    // ========================================================

    /**
     * Gets a security configuration property.
     */
    public String getSecurityProperty(
            String key,
            String fallback
    ) {

        return getProperty(
                false,
                key,
                fallback
        );
    }


    /**
     * Gets an integer security configuration property.
     */
    public int getSecurityInt(
            String key,
            int fallback
    ) {

        return parseInteger(
                getSecurityProperty(key, String.valueOf(fallback)),
                key
        );
    }


    /**
     * Gets a boolean security configuration property.
     */
    public boolean getSecurityBoolean(
            String key,
            boolean fallback
    ) {

        return parseBoolean(
                getSecurityProperty(key, String.valueOf(fallback)),
                key
        );
    }


    /**
     * Creates or updates a security configuration property.
     *
     * The change is immediately persisted to disk.
     */
    public void setSecurityProperty(
            String key,
            String value
    ) throws IOException {

        updateProperty(
                false,
                key,
                value
        );
    }


    /**
     * Removes a security configuration property.
     */
    public void removeSecurityProperty(
            String key
    ) throws IOException {

        removeProperty(false, key);
    }


    // ========================================================
    // PROPERTY ACCESS
    // ========================================================

    private String getProperty(
            boolean panel,
            String key,
            String fallback
    ) {

        if (key == null) {

            throw new IllegalArgumentException(
                    "Configuration key cannot be null."
            );
        }

        lock.readLock().lock();

        try {

            Map<String, String> properties = panel ? panelProperties : securityProperties;
            String value = properties.get(key);
            if (value == null) return fallback;
            if (panel && isDatabaseSecret(key) && ProtectedSecrets.isEnvelope(value)) {
                try {
                    byte[] clear = ProtectedSecrets.open(key, value);
                    try {
                        return new String(clear, StandardCharsets.UTF_8);
                    } finally {
                        Arrays.fill(clear, (byte) 0);
                    }
                } catch (IOException exception) {
                    throw new IllegalStateException("A protected database credential cannot be opened. Check the service account and secret provider.", exception);
                }
            }
            return value;

        } finally {

            lock.readLock().unlock();
        }
    }


    /**
     * Internal configuration update.
     *
     * A copy is modified and validated before replacing
     * the in-memory configuration.
     *
     * If saving fails, the previous configuration remains
     * available in memory.
     */
    private void updateProperty(
            boolean panel,
            String key,
            String value
    ) throws IOException {

        validateProperty(key, value);

        lock.writeLock().lock();

        try {

            Map<String, String> candidatePanel =
                    new LinkedHashMap<>(panelProperties);

            Map<String, String> candidateSecurity =
                    new LinkedHashMap<>(securityProperties);

            Map<String, String> candidate =
                    panel
                            ? candidatePanel
                            : candidateSecurity;

            candidate.put(key, panel && isDatabaseSecret(key) ? protectSecret(key, value) : value);


            validateConfiguration(
                    candidatePanel,
                    candidateSecurity
            );


            if (panel) {

                savePanel(candidatePanel);

            } else {

                saveProperties(
                        securityFile,
                        candidateSecurity,
                        "Jali Security Configuration"
                );

                securityProperties = candidateSecurity;
            }

        } finally {

            lock.writeLock().unlock();
        }
    }


    /**
     * Internal property removal.
     */
    private void removeProperty(
            boolean panel,
            String key
    ) throws IOException {

        validatePropertyKey(key);

        lock.writeLock().lock();

        try {

            Map<String, String> candidatePanel =
                    new LinkedHashMap<>(panelProperties);

            Map<String, String> candidateSecurity =
                    new LinkedHashMap<>(securityProperties);

            Map<String, String> candidate =
                    panel
                            ? candidatePanel
                            : candidateSecurity;

            candidate.remove(key);


            validateConfiguration(
                    candidatePanel,
                    candidateSecurity
            );


            if (panel) {

                savePanel(candidatePanel);

            } else {

                saveProperties(
                        securityFile,
                        candidateSecurity,
                        "Jali Security Configuration"
                );

                securityProperties = candidateSecurity;
            }

        } finally {

            lock.writeLock().unlock();
        }
    }


    // ========================================================
    // CONFIGURATION RELOAD
    // ========================================================

    /**
     * Reloads both configuration files from disk.
     *
     * Useful when an administrator manually modifies
     * configuration files.
     *
     * Invalid configuration is rejected and the previously
     * loaded in-memory configuration is preserved.
     */
    public void reload() throws IOException {

        lock.writeLock().lock();

        try {

            Map<String, String> newPanel =
                    loadOrCreate(
                            panelFile,
                            getPanelDefaults(),
                            "Jali Panel Configuration"
                    );

            Map<String, String> newSecurity =
                    loadOrCreate(
                            securityFile,
                            getSecurityDefaults(),
                            "Jali Security Configuration"
                    );


            validateConfiguration(
                    newPanel,
                    newSecurity
            );


            panelProperties = newPanel;

            securityProperties = newSecurity;

        } finally {

            lock.writeLock().unlock();
        }
    }


    // ========================================================
    // CONFIGURATION LOCATIONS
    // ========================================================

    /**
     * Returns the Jali home directory.
     */
    public Path getHomeDirectory() {

        return homeDirectory;
    }


    /**
     * Returns the configuration directory.
     */
    public Path getConfigDirectory() {

        return configDirectory;
    }


    /**
     * Returns the panel configuration file location.
     */
    public Path getPanelFile() {

        return panelFile;
    }


    /**
     * Returns the security configuration file location.
     */
    public Path getSecurityFile() {

        return securityFile;
    }


    // ========================================================
    // PROPERTY LOADING
    // ========================================================

    /**
     * Loads an existing properties file.
     *
     * Missing default properties are added.
     *
     * A new file is automatically generated if necessary.
     */
    private static Map<String, String> loadOrCreate(
            Path file,
            Map<String, String> defaults,
            String description
    ) throws IOException {

        Map<String, String> result =
                new LinkedHashMap<>();


        boolean created =
                !Files.exists(file);


        if (!created) {

            Properties properties =
                    new Properties();

            try (
                    BufferedReader reader =
                            Files.newBufferedReader(
                                    file,
                                    StandardCharsets.UTF_8
                            )
            ) {

                properties.load(reader);

            } catch (IllegalArgumentException exception) {

                throw new IOException(
                        "Invalid properties file: " + file,
                        exception
                );
            }


            for (String key : properties.stringPropertyNames()) {

                result.put(
                        key,
                        properties.getProperty(key)
                );
            }
        }


        boolean defaultsAdded = false;


        for (Map.Entry<String, String> entry : defaults.entrySet()) {

            if (!result.containsKey(entry.getKey())) {

                result.put(
                        entry.getKey(),
                        entry.getValue()
                );

                defaultsAdded = true;
            }
        }


        if ((created || defaultsAdded)
                && !(PANEL_FILE.equals(file.getFileName().toString()) && containsLegacyDatabaseSecrets(result))) {

            saveProperties(
                    file,
                    result,
                    description
            );
        }


        applyOwnerOnlyPermissions(file, false);

        return result;
    }

    private void savePanel(Map<String, String> values) throws IOException {
        Map<String, String> protectedValues = new LinkedHashMap<>(values);
        for (var entry : protectedValues.entrySet()) {
            if (isUnprotectedDatabaseSecret(entry)) {
                validateProperty(entry.getKey(), entry.getValue());
                entry.setValue(protectSecret(entry.getKey(), entry.getValue()));
            }
        }
        saveProperties(panelFile, protectedValues, "Jali Panel Configuration");
        panelProperties = protectedValues;
    }

    private static boolean containsLegacyDatabaseSecrets(Map<String, String> values) {
        return values.entrySet().stream().anyMatch(Configuration::isUnprotectedDatabaseSecret);
    }

    private static boolean isUnprotectedDatabaseSecret(Map.Entry<String, String> entry) {
        return isDatabaseSecret(entry.getKey()) && !entry.getValue().isEmpty() && !ProtectedSecrets.isEnvelope(entry.getValue());
    }

    private static boolean isDatabaseSecret(String key) {
        return SYSTEM_DATABASE_PASSWORD.equals(key) || SQL_IDENTITY_PASSWORD.matcher(key).matches();
    }

    private static String protectSecret(String key, String value) throws IOException {
        if (value.isEmpty()) return value;
        byte[] clear = value.getBytes(StandardCharsets.UTF_8);
        try {
            String envelope = ProtectedSecrets.seal(key, clear);
            validateProperty(key, envelope);
            byte[] roundTrip = ProtectedSecrets.open(key, envelope);
            try {
                if (!Arrays.equals(clear, roundTrip) || !value.equals(new String(roundTrip, StandardCharsets.UTF_8))) {
                    throw new IOException("The protected database credential failed its read-back check.");
                }
                return envelope;
            } finally {
                Arrays.fill(roundTrip, (byte) 0);
            }
        } finally {
            Arrays.fill(clear, (byte) 0);
        }
    }


    // ========================================================
    // PROPERTY SAVING
    // ========================================================

    /**
     * Safely writes configuration to disk.
     *
     * Saving procedure:
     *
     * 1. Create a temporary file.
     * 2. Write the complete new configuration.
     * 3. Apply restrictive permissions.
     * 4. Atomically replace the previous file.
     *
     * Atomic replacement is used when supported by
     * the underlying filesystem.
     */
    static void saveProperties(
            Path destination,
            Map<String, String> values,
            String description
    ) throws IOException {

        Path temporaryFile =
                Files.createTempFile(
                        destination.getParent(),
                        destination.getFileName().toString(),
                        ".tmp"
                );


        try {

            Properties properties =
                    new Properties();

            for (Map.Entry<String, String> entry : values.entrySet()) {

                properties.setProperty(
                        entry.getKey(),
                        entry.getValue()
                );
            }


            try (
                    BufferedWriter writer =
                            Files.newBufferedWriter(
                                    temporaryFile,
                                    StandardCharsets.UTF_8,
                                    StandardOpenOption.TRUNCATE_EXISTING,
                                    StandardOpenOption.WRITE
                            )
            ) {

                properties.store(
                        writer,
                        description
                );
            }


            applyOwnerOnlyPermissions(
                    temporaryFile,
                    false
            );


            try {

                Files.move(
                        temporaryFile,
                        destination,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );

            } catch (AtomicMoveNotSupportedException exception) {

                Files.move(
                        temporaryFile,
                        destination,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }


            applyOwnerOnlyPermissions(
                    destination,
                    false
            );

        } finally {

            Files.deleteIfExists(temporaryFile);
        }
    }


    /** Returns the explicitly configured Production address, with loopback as the default. */
    public String productionBindAddress() {
        return getPanelProperty("production.bindAddress", DEFAULT_PRODUCTION_BIND_ADDRESS);
    }

    // ========================================================
    // DEFAULT PANEL CONFIGURATION
    // ========================================================
    /**
     * Returns the default panel configuration.
     *
     * These defaults are used only when a property is missing.
     */
    private static Map<String, String> getPanelDefaults() {

        Map<String, String> defaults =
                new LinkedHashMap<>();


        // Network configuration

        defaults.put(
                "bindAddress",
                "127.0.0.1"
        );

        defaults.put(
                "port",
                "9090"
        );
        defaults.put("production.bindAddress", DEFAULT_PRODUCTION_BIND_ADDRESS);


        // HTTPS configuration

        defaults.put(
                "https.enabled",
                "false"
        );

        defaults.put(
                "https.port",
                "9443"
        );

        defaults.put(
                "https.keystore",
                ""
        );

        defaults.put(
                "https.keystorePassword",
                ""
        );


        // Administrator configuration

        defaults.put(
                "admin.username",
                ""
        );

        defaults.put(
                "admin.passHash",
                ""
        );

        defaults.put(
                "admin.localOnly",
                "true"
        );


        // Installation configuration

        defaults.put(
                "installation.completed",
                "false"
        );


        // System database connection

        defaults.put(
                "systemDb.url",
                ""
        );

        defaults.put(
                "systemDb.user",
                ""
        );

        defaults.put(
                "systemDb.pass",
                ""
        );


        return defaults;
    }


    // ========================================================
    // DEFAULT SECURITY CONFIGURATION
    // ========================================================

    /**
     * Returns default security configuration.
     */
    private static Map<String, String> getSecurityDefaults() {

        Map<String, String> defaults =
                new LinkedHashMap<>();


        // IP access policy

        defaults.put(
                "ipMode",
                "allowlist"
        );


        // Session configuration

        defaults.put(
                "session.ttlMinutes",
                "180"
        );


        // Login rate limits

        defaults.put(
                "rateLimit.login.maxAttempts",
                "5"
        );

        defaults.put(
                "rateLimit.login.windowSeconds",
                "300"
        );


        // Global rate limits

        defaults.put(
                "rateLimit.global.requestsPerMinute",
                "600"
        );


        // CORS configuration

        defaults.put(
                "cors.enabled",
                "false"
        );

        defaults.put(
                "cors.allowedOrigins",
                ""
        );
        defaults.put(PublishedServiceCors.ORIGINS_PROPERTY, "");


        // Logging configuration

        defaults.put(
                "log.retentionDays",
                "30"
        );


        // Terminal configuration

        defaults.put(
                "terminal.enabled",
                "false"
        );


        return defaults;
    }


    // ========================================================
    // CONFIGURATION VALIDATION
    // ========================================================

    /**
     * Validates important configuration properties.
     *
     * Invalid values are rejected before they can replace
     * an existing valid configuration.
     */
    private static void validateConfiguration(
            Map<String, String> panel,
            Map<String, String> security
    ) {


        // -----------------------------------------------
        // PANEL NETWORK CONFIGURATION
        // -----------------------------------------------

        String bindAddress =
                panel.getOrDefault(
                        "bindAddress",
                        "127.0.0.1"
                );

        if (bindAddress.isBlank()
                || bindAddress.length() > 255) {

            throw new IllegalArgumentException(
                    "Invalid panel bindAddress."
            );
        }


        validateIntegerRange(
                panel,
                "port",
                9090,
                1,
                65535
        );

        validateIntegerRange(
                panel,
                "https.port",
                9443,
                1,
                65535
        );


        validateBoolean(
                panel,
                "https.enabled",
                false
        );

        validateBoolean(
                panel,
                "admin.localOnly",
                true
        );

        validateBoolean(
                panel,
                "installation.completed",
                false
        );


        // -----------------------------------------------
        // SECURITY CONFIGURATION
        // -----------------------------------------------

        String ipMode =
                security.getOrDefault(
                        "ipMode",
                        "allowlist"
                );


        if (!ipMode.equalsIgnoreCase("all")
                && !ipMode.equalsIgnoreCase("allowlist")) {

            throw new IllegalArgumentException(
                    "security.ipMode must be 'all' or 'allowlist'."
            );
        }


        validateIntegerRange(
                security,
                "session.ttlMinutes",
                180,
                1,
                43200
        );


        validateIntegerRange(
                security,
                "rateLimit.login.maxAttempts",
                5,
                1,
                1000
        );


        validateIntegerRange(
                security,
                "rateLimit.login.windowSeconds",
                300,
                1,
                86400
        );


        validateIntegerRange(
                security,
                "rateLimit.global.requestsPerMinute",
                600,
                1,
                1000000
        );


        validateIntegerRange(
                security,
                "log.retentionDays",
                30,
                1,
                3650
        );


        validateBoolean(
                security,
                "cors.enabled",
                false
        );


        validateBoolean(
                security,
                "terminal.enabled",
                false
        );
    }


    // ========================================================
    // VALIDATION HELPERS
    // ========================================================

    private static void validateIntegerRange(
            Map<String, String> values,
            String key,
            int fallback,
            int minimum,
            int maximum
    ) {

        String value =
                values.getOrDefault(
                        key,
                        String.valueOf(fallback)
                );

        int parsed;

        try {

            parsed = Integer.parseInt(value);

        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid integer configuration: " + key
            );
        }


        if (parsed < minimum || parsed > maximum) {

            throw new IllegalArgumentException(
                    "Configuration value outside allowed range: " + key
            );
        }
    }


    private static void validateBoolean(
            Map<String, String> values,
            String key,
            boolean fallback
    ) {

        parseBoolean(
                values.getOrDefault(
                        key,
                        String.valueOf(fallback)
                ),
                key
        );
    }


    private static int parseInteger(
            String value,
            String key
    ) {

        try {

            return Integer.parseInt(value);

        } catch (NumberFormatException exception) {

            throw new IllegalStateException(
                    "Configuration is not a valid integer: " + key,
                    exception
            );
        }
    }


    private static boolean parseBoolean(
            String value,
            String key
    ) {

        if ("true".equalsIgnoreCase(value)) {

            return true;
        }

        if ("false".equalsIgnoreCase(value)) {

            return false;
        }

        throw new IllegalStateException(
                "Configuration is not a valid boolean: " + key
        );
    }


    private static void validateProperty(
            String key,
            String value
    ) {

        validatePropertyKey(key);

        if (value == null) {

            throw new IllegalArgumentException(
                    "Configuration value cannot be null."
            );
        }

        if (value.length() > MAX_PROPERTY_VALUE_LENGTH) {

            throw new IllegalArgumentException(
                    "Configuration value is too large: " + key
            );
        }

        if (value.indexOf('\0') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0) {

            throw new IllegalArgumentException(
                    "Configuration value contains invalid characters: " + key
            );
        }
    }


    private static void validatePropertyKey(String key) {

        if (key == null
                || !VALID_PROPERTY_KEY.matcher(key).matches()) {

            throw new IllegalArgumentException(
                    "Invalid configuration property name."
            );
        }
    }


    // ========================================================
    // FILESYSTEM PERMISSIONS
    // ========================================================

    /**
     * Attempts to restrict access to configuration files.
     *
     * Directories:
     * Owner: read, write, execute.
     *
     * Files:
     * Owner: read, write.
     *
     * POSIX permissions are used when supported.
     *
     * Other operating systems use their native filesystem
     * permission mechanisms.
     */
    private static void applyOwnerOnlyPermissions(
            Path path,
            boolean directory
    ) {

        try {

            Set<PosixFilePermission> permissions =
                    directory

                    ? EnumSet.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_EXECUTE
                    )

                    : EnumSet.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE
                    );


            Files.setPosixFilePermissions(
                    path,
                    permissions
            );

        } catch (UnsupportedOperationException | IOException ignored) {

            // POSIX permissions are not supported or
            // could not be changed on this filesystem.
        }
    }

}
