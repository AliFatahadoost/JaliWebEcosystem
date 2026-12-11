package io.jali.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

import io.jali.core.Core;

import java.io.IOException;

import java.math.BigDecimal;
import java.nio.file.Path;

import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLXML;
import java.sql.Statement;
import java.sql.Types;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import java.util.logging.Level;
import java.util.logging.Logger;


/**
 * ============================================================
 * JALI DATABASE
 * ============================================================
 *
 * Central database management API for Jali.
 *
 * RESPONSIBILITIES:
 *
 * 1. Manage Microsoft SQL Server connections.
 * 2. Manage HikariCP connection pools.
 * 3. Manage the JaliSystemDB connection.
 * 4. Manage project Stage database connections.
 * 5. Manage project Production database connections.
 * 6. Execute parameterized SQL statements.
 * 7. Execute database queries.
 * 8. Execute database updates.
 * 9. Execute database commands and DDL.
 * 10. Execute transactions.
 * 11. Convert ResultSets into Java collections.
 * 12. Monitor connection pool health.
 * 13. Close database resources safely.
 *
 *
 * DATABASE TOPOLOGY:
 *
 * JALI SYSTEM:
 *
 *     JaliSystemDB
 *
 *
 * PROJECT:
 *
 *     myAppDB
 *         Production
 *
 *     stage_myAppDB
 *         Stage
 *
 *
 * CONNECTION POOLS:
 *
 * Each database has its own HikariCP pool.
 *
 * Project pools are registered dynamically when projects
 * are created or loaded.
 *
 *
 * SECURITY:
 *
 * All parameterized queries use PreparedStatement.
 *
 * Credentials are never included in log messages.
 *
 * This class does not log SQL parameters.
 *
 * Environment selection is explicit. Callers must specify
 * STAGE or PRODUCTION for every project operation.
 *
 *
 * IMPORTANT:
 *
 * This is the database infrastructure API.
 *
 * Authentication, authorization, project permissions,
 * SQL validation, schema versioning and deployment
 * policies belong to higher-level subsystems.
 *
 * ============================================================
 */
public final class Database implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final Logger LOGGER =
            Logger.getLogger(Database.class.getName());

    private static final int DEFAULT_MAX_POOL_SIZE = 5;

    private static final int DEFAULT_MIN_IDLE = 0;

    private static final int DEFAULT_CONNECTION_TIMEOUT = 10000;

    private static final int DEFAULT_QUERY_TIMEOUT = 30;

    private static final int DEFAULT_MAX_QUERY_ROWS = 10000;

    private static final int MAX_QUERY_ROWS = 100000;

    private static final int MAX_SQL_LENGTH = 1_000_000;

    private static final int MAX_LOB_SIZE = 10 * 1024 * 1024;


    // ========================================================
    // DATABASE ENVIRONMENTS
    // ========================================================

    /**
     * Identifies the environment of a project database.
     *
     * Every project database operation must explicitly
     * select one of these environments.
     */
    public enum Environment {

        STAGE,

        PRODUCTION

    }


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    private volatile boolean running = false;

    private volatile boolean systemDatabaseConfigured = false;


    // ========================================================
    // SHARED APPLICATION CONTEXT
    // ========================================================

    private Core core;


    // ========================================================
    // SYSTEM DATABASE
    // ========================================================

    private volatile HikariDataSource systemPool;


    // ========================================================
    // PROJECT DATABASES
    // ========================================================

    /**
     * Each project has one production pool and one stage pool.
     *
     * The pair is replaced atomically when a project's
     * database connections are reconfigured.
     */
    private final Map<String, ProjectPools> projectPools =
            new ConcurrentHashMap<>();


    // ========================================================
    // INTERNAL CONNECTION POOL CONFIGURATION
    // ========================================================

    /**
     * Creates a database configuration.
     *
     * Credentials are kept in memory and are never included
     * in toString().
     */
    public static final class DatabaseConfig {


        private final String jdbcUrl;

        private final String username;

        private final String password;

        private final int maximumPoolSize;

        private final int minimumIdle;

        private final int connectionTimeoutMs;


        /**
         * Creates a SQL Server connection configuration.
         *
         * @param jdbcUrl SQL Server JDBC connection URL
         * @param username SQL login username
         * @param password SQL login password
         * @param maximumPoolSize maximum pooled connections
         * @param minimumIdle minimum idle connections
         * @param connectionTimeoutMs connection acquisition timeout
         */
        public DatabaseConfig(
                String jdbcUrl,
                String username,
                String password,
                int maximumPoolSize,
                int minimumIdle,
                int connectionTimeoutMs
        ) {

            validateDatabaseConfiguration(
                    jdbcUrl,
                    username,
                    password,
                    maximumPoolSize,
                    minimumIdle,
                    connectionTimeoutMs
            );


            this.jdbcUrl = jdbcUrl;

            this.username = username;

            this.password = password;

            this.maximumPoolSize = maximumPoolSize;

            this.minimumIdle = minimumIdle;

            this.connectionTimeoutMs = connectionTimeoutMs;
        }


        /**
         * Creates a configuration with default pool settings.
         */
        public DatabaseConfig(
                String jdbcUrl,
                String username,
                String password
        ) {

            this(
                    jdbcUrl,
                    username,
                    password,
                    DEFAULT_MAX_POOL_SIZE,
                    DEFAULT_MIN_IDLE,
                    DEFAULT_CONNECTION_TIMEOUT
            );
        }


        public String jdbcUrl() {

            return jdbcUrl;
        }


        public String username() {

            return username;
        }


        public int maximumPoolSize() {

            return maximumPoolSize;
        }


        public int minimumIdle() {

            return minimumIdle;
        }


        public int connectionTimeoutMs() {

            return connectionTimeoutMs;
        }


        /**
         * Never expose the password through toString().
         */
        @Override
        public String toString() {

            return "DatabaseConfig{"
                    + "maximumPoolSize=" + maximumPoolSize
                    + '}';
        }
    }


    // ========================================================
    // DATABASE POOL STATISTICS
    // ========================================================

    /**
     * Snapshot of HikariCP connection pool statistics.
     *
     * Active:
     * Connections currently being used.
     *
     * Idle:
     * Available connections.
     *
     * Total:
     * Existing connections.
     *
     * Waiting:
     * Threads waiting for a connection.
     */
    public record PoolStats(

            int active,

            int idle,

            int total,

            int waiting

    ) {}


    // ========================================================
    // TRANSACTION WORK INTERFACE
    // ========================================================

    /**
     * Represents work executed inside a single transaction.
     *
     * All operations performed through the supplied
     * Transaction object use the same JDBC connection.
     */
    @FunctionalInterface
    public interface TransactionWork<T> {

        T execute(Transaction transaction) throws Exception;

    }


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    public Database() {

    }


    // ========================================================
    // SUBSYSTEM INITIALIZATION
    // ========================================================

    /**
     * Initializes the Database subsystem.
     *
     * Reads system database connection information from:
     *
     * config/panel.properties
     *
     * If no database has been configured yet, Jali can
     * continue starting in installation mode.
     *
     * If connection information exists, the connection
     * is initialized and tested.
     */
    @Override
    public synchronized void start(
            Core core
    ) throws Exception {

        if (running) {

            throw new IllegalStateException(
                    "Database subsystem is already running."
            );
        }


        if (core == null) {

            throw new IllegalArgumentException(
                    "Core cannot be null."
            );
        }


        this.core = core;

        running = true;


        try {

            String url =
                    core.configuration().getPanelProperty(
                            "systemDb.url",
                            ""
                    );

            String username =
                    core.configuration().getPanelProperty(
                            "systemDb.user",
                            ""
                    );

            String password =
                    core.configuration().getPanelProperty(
                            "systemDb.pass",
                            ""
                    );


            if (url.isBlank()) {

                if (!username.isBlank() || !password.isBlank()) {

                    throw new IllegalStateException(
                            "System database configuration is incomplete."
                    );
                }


                LOGGER.info(
                        "System database is not configured. "
                        + "Jali will operate in installation mode."
                );

                return;
            }


            DatabaseConfig config =
                    new DatabaseConfig(
                            url,
                            username,
                            password
                    );


            connectSystemDatabase(config);
            core.configuration().protectLegacyDatabaseCredentials();


            LOGGER.info(
                    "System database initialized successfully."
            );


        } catch (Exception exception) {

            running = false;

            closeAllPools();

            throw exception;
        }
    }


    // ========================================================
    // SYSTEM DATABASE CONNECTION
    // ========================================================

    /**
     * Creates or replaces the JaliSystemDB connection pool.
     *
     * The new pool is tested before replacing the old pool.
     *
     * The caller is responsible for persisting configuration
     * changes through the Configuration subsystem.
     *
     * @param config database connection configuration
     */
    public synchronized void connectSystemDatabase(
            DatabaseConfig config
    ) {

        ensureRunning();

        if (config == null) {

            throw new IllegalArgumentException(
                    "System database configuration is required."
            );
        }


        HikariDataSource candidate =
                createPool(
                        "jali-system",
                        config
                );


        try {

            testPool(candidate);


            HikariDataSource previous =
                    systemPool;


            systemPool = candidate;

            systemDatabaseConfigured = true;


            if (previous != null) {

                previous.close();
            }


            LOGGER.info(
                    "System database connection pool configured."
            );


        } catch (Exception exception) {

            candidate.close();

            throw new DatabaseException(
                    "Unable to connect to the system database.",
                    exception
            );
        }
    }


    /**
     * Reloads the system database configuration from disk.
     *
     * If no database URL exists, the current system
     * connection pool is removed.
     */
    public synchronized void reloadSystemDatabase() {

        ensureRunning();


        String url =
                core.configuration().getPanelProperty(
                        "systemDb.url",
                        ""
                );


        String username =
                core.configuration().getPanelProperty(
                        "systemDb.user",
                        ""
                );


        String password =
                core.configuration().getPanelProperty(
                        "systemDb.pass",
                        ""
                );


        if (url.isBlank()) {

            if (!username.isBlank() || !password.isBlank()) {

                throw new IllegalStateException(
                        "System database configuration is incomplete."
                );
            }


            disconnectSystemDatabase();

            return;
        }


        connectSystemDatabase(
                new DatabaseConfig(
                        url,
                        username,
                        password
                )
        );
    }


    /**
     * Disconnects the system database.
     */
    public synchronized void disconnectSystemDatabase() {

        HikariDataSource previous =
                systemPool;


        systemPool = null;

        systemDatabaseConfigured = false;


        if (previous != null) {

            previous.close();
        }
    }


    /**
     * Returns whether the system database is configured.
     */
    public boolean isSystemDatabaseConfigured() {

        return systemDatabaseConfigured;
    }


    /**
     * Tests the system database connection.
     */
    public boolean pingSystemDatabase() {

        HikariDataSource pool =
                systemPool;


        if (pool == null || pool.isClosed()) {

            return false;
        }


        return testPoolSafely(pool);
    }


    // ========================================================
    // PROJECT DATABASE REGISTRATION
    // ========================================================

    /**
     * Registers both databases belonging to a project.
     *
     * The production and stage pools are tested before
     * either is registered.
     *
     * If registration fails, the previous project pools
     * remain untouched.
     *
     * @param projectCode project identifier
     * @param productionConfig production database configuration
     * @param stageConfig stage database configuration
     */
    public synchronized void registerProjectDatabases(
            String projectCode,
            DatabaseConfig productionConfig,
            DatabaseConfig stageConfig
    ) {

        registerProjectDatabases(projectCode, productionConfig, stageConfig, null, null);
    }

    public synchronized void registerProjectDatabases(
            String projectCode,
            DatabaseConfig productionConfig,
            DatabaseConfig stageConfig,
            String expectedProductionCatalog,
            String expectedStageCatalog
    ) {

        ensureRunning();

        validateProjectCode(projectCode);


        if (productionConfig == null
                || stageConfig == null) {

            throw new IllegalArgumentException(
                    "Both production and stage configurations are required."
            );
        }


        HikariDataSource productionCandidate = null;

        HikariDataSource stageCandidate = null;


        try {

            productionCandidate =
                    createPool(
                            poolName(projectCode, Environment.PRODUCTION),
                            productionConfig
                    );


            stageCandidate =
                    createPool(
                            poolName(projectCode, Environment.STAGE),
                            stageConfig
                    );


            String systemCatalog = null;
            if (expectedProductionCatalog != null || expectedStageCatalog != null) {
                try (Connection systemConnection = requireSystemPool().getConnection()) {
                    systemCatalog = systemConnection.getCatalog();
                }
            }
            testProjectPool(productionCandidate, expectedProductionCatalog, expectedStageCatalog, systemCatalog);
            testProjectPool(stageCandidate, expectedStageCatalog, expectedProductionCatalog, systemCatalog);


            ProjectPools replacement =
                    new ProjectPools(
                            productionCandidate,
                            stageCandidate
                    );


            ProjectPools previous =
                    projectPools.put(
                            projectCode,
                            replacement
                    );


            productionCandidate = null;

            stageCandidate = null;


            if (previous != null) {

                previous.close();
            }


            LOGGER.info(
                    "Registered database pools for project: "
                    + projectCode
            );


        } catch (Exception exception) {

            if (productionCandidate != null) {

                productionCandidate.close();
            }

            if (stageCandidate != null) {

                stageCandidate.close();
            }


            throw new DatabaseException(
                    "Unable to register databases for project: "
                    + projectCode,
                    exception
            );
        }
    }


    /**
     * Removes both database pools belonging to a project.
     *
     * This does not drop the actual SQL Server databases.
     *
     * It only releases Jali's connections.
     */
    public synchronized void removeProjectDatabases(
            String projectCode
    ) {

        validateProjectCode(projectCode);


        ProjectPools removed =
                projectPools.remove(projectCode);


        if (removed != null) {

            removed.close();
        }


        LOGGER.info(
                "Removed database connections for project: "
                + projectCode
        );
    }


    /**
     * Checks whether a project's databases are registered.
     */
    public boolean isProjectRegistered(
            String projectCode
    ) {

        return projectPools.containsKey(projectCode);
    }


    /**
     * Returns registered project database identifiers.
     */
    public Set<String> getRegisteredProjects() {

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(projectPools.keySet())
        );
    }


    // ========================================================
    // PROJECT DATABASE PING
    // ========================================================

    /**
     * Tests a project's selected database connection.
     */
    public boolean pingProjectDatabase(
            String projectCode,
            Environment environment
    ) {

        HikariDataSource pool =
                getProjectPool(
                        projectCode,
                        environment
                );


        return testPoolSafely(pool);
    }


    // ========================================================
    // SYSTEM DATABASE QUERIES
    // ========================================================

    /**
     * Executes a SELECT query against JaliSystemDB.
     *
     * All parameters are bound through PreparedStatement.
     *
     * Default maximum result rows: 10000.
     *
     * Example:
     *
     * List<Map<String,Object>> users =
     *     database.querySystem(
     *         "SELECT * FROM Auth.Users WHERE UserId = ?",
     *         5
     *     );
     */
    public List<Map<String, Object>> querySystem(
            String sql,
            Object... parameters
    ) {

        return querySystem(
                DEFAULT_MAX_QUERY_ROWS,
                sql,
                parameters
        );
    }


    /**
     * Executes a SELECT query with an explicit row limit.
     */
    public List<Map<String, Object>> querySystem(
            int maxRows,
            String sql,
            Object... parameters
    ) {

        HikariDataSource pool =
                requireSystemPool();


        return executeQuery(
                pool,
                DEFAULT_QUERY_TIMEOUT,
                maxRows,
                sql,
                parameters
        );
    }


    /**
     * Executes an UPDATE, INSERT or DELETE operation
     * against JaliSystemDB.
     *
     * Returns the number of affected rows.
     */
    public int updateSystem(
            String sql,
            Object... parameters
    ) {

        HikariDataSource pool =
                requireSystemPool();


        return executeUpdate(
                pool,
                DEFAULT_QUERY_TIMEOUT,
                sql,
                parameters
        );
    }


    /**
     * Executes a database command against JaliSystemDB.
     *
     * Useful for:
     *
     * - CREATE TABLE
     * - ALTER TABLE
     * - CREATE SCHEMA
     * - CREATE PROCEDURE
     * - Database initialization commands
     *
     * Returns true if the statement produces a ResultSet.
     */
    public boolean executeSystem(
            String sql,
            Object... parameters
    ) {

        HikariDataSource pool =
                requireSystemPool();


        return executeCommand(
                pool,
                DEFAULT_QUERY_TIMEOUT,
                sql,
                parameters
        );
    }

    /** Runs a project lifecycle command without adding the provisioning account to a pool. */
    public boolean executeProvisioning(String sql, Object... parameters) {
        return withPrivilegedConnection(new SqlIdentities(core.configuration()).provisioning(),
                connection -> executeCommand(connection, DEFAULT_QUERY_TIMEOUT, sql, parameters));
    }

    /** Reads the provisioning account's database inventory before project creation. */
    public List<Map<String, Object>> queryProvisioning(int maxRows, String sql, Object... parameters) {
        return withPrivilegedConnection(new SqlIdentities(core.configuration()).provisioning(),
                connection -> executeQuery(connection, DEFAULT_QUERY_TIMEOUT, maxRows, sql, parameters));
    }

    boolean executeMigration(String sql, Object... parameters) {
        return withPrivilegedConnection(new SqlIdentities(core.configuration()).migrations(),
                connection -> executeCommand(connection, DEFAULT_QUERY_TIMEOUT, sql, parameters));
    }

    int updateMigration(String sql, Object... parameters) {
        return withPrivilegedConnection(new SqlIdentities(core.configuration()).migrations(),
                connection -> executeUpdate(connection, DEFAULT_QUERY_TIMEOUT, sql, parameters));
    }

    List<Map<String, Object>> queryMigration(int maxRows, String sql, Object... parameters) {
        return withPrivilegedConnection(new SqlIdentities(core.configuration()).migrations(),
                connection -> executeQuery(connection, DEFAULT_QUERY_TIMEOUT, maxRows, sql, parameters));
    }

    @FunctionalInterface
    private interface PrivilegedConnectionWork<T> {
        T execute(Connection connection) throws SQLException;
    }

    private <T> T withPrivilegedConnection(DatabaseConfig config, PrivilegedConnectionWork<T> work) {
        try (Connection connection = config == null ? requireSystemPool().getConnection() : openIsolated(config)) {
            return work.execute(connection);
        } catch (SQLException exception) {
            throw new DatabaseException("Database maintenance operation failed.", exception);
        }
    }

    private static Connection openIsolated(DatabaseConfig config) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", config.username);
        properties.setProperty("password", config.password);
        properties.setProperty("loginTimeout", Integer.toString(Math.max(3, config.connectionTimeoutMs / 1000)));
        try {
            return DriverManager.getConnection(config.jdbcUrl, properties);
        } finally {
            properties.clear();
        }
    }

    /**
     * Backs up the configured system database through its existing SQL Server pool.
     * Local endpoints are required because the destination is on Jali's filesystem.
     */
    public void backupLocalSystemDatabase(Path destination) {
        HikariDataSource pool = requireSystemPool();
        try (Connection connection = pool.getConnection()) {
            try (Statement statement = connection.createStatement()) {
                statement.setQueryTimeout(DEFAULT_QUERY_TIMEOUT);
                try (ResultSet result = statement.executeQuery("""
                        SELECT CASE
                            WHEN CONVERT(varchar(48), CONNECTIONPROPERTY('local_net_address'))
                                IN ('127.0.0.1', '::1', '::ffff:127.0.0.1')
                            AND CONVERT(varchar(48), CONNECTIONPROPERTY('client_net_address'))
                                IN ('127.0.0.1', '::1', '::ffff:127.0.0.1')
                            THEN 1 ELSE 0 END
                        """)) {
                    if (!result.next() || result.getInt(1) != 1) {
                        throw new DatabaseException("Database backups require SQL Server on the local loopback connection.");
                    }
                }
            }
            executeCommand(connection, 3600, """
                    DECLARE @backupPath nvarchar(4000) = ?;
                    DECLARE @systemDatabase sysname = DB_NAME();
                    BACKUP DATABASE @systemDatabase TO DISK = @backupPath WITH COPY_ONLY, CHECKSUM, STOP_ON_ERROR;
                    """, destination.toString());
        } catch (SQLException exception) {
            throw new DatabaseException(
                    "SQL Server could not complete the backup. Check that the SQL Server service can write to the backup folder.",
                    exception);
        }
    }


    // ========================================================
    // PROJECT DATABASE QUERIES
    // ========================================================

    /**
     * Executes a SELECT query against a project database.
     *
     * Environment must explicitly be STAGE or PRODUCTION.
     *
     * Default maximum result rows: 10000.
     */
    public List<Map<String, Object>> queryProject(
            String projectCode,
            Environment environment,
            String sql,
            Object... parameters
    ) {

        return queryProject(
                projectCode,
                environment,
                DEFAULT_MAX_QUERY_ROWS,
                sql,
                parameters
        );
    }


    /**
     * Executes a SELECT query with an explicit row limit.
     */
    public List<Map<String, Object>> queryProject(
            String projectCode,
            Environment environment,
            int maxRows,
            String sql,
            Object... parameters
    ) {

        HikariDataSource pool =
                getProjectPool(
                        projectCode,
                        environment
                );


        return executeQuery(
                pool,
                DEFAULT_QUERY_TIMEOUT,
                maxRows,
                sql,
                parameters
        );
    }


    /**
     * Executes a prepared statement (normally a stored procedure) and returns
     * the first ResultSet it produces, skipping any update counts that appear
     * before it. This is the correct path for stored procedures that perform
     * writes before their first SELECT result.
     */
    public List<Map<String, Object>> queryProjectFirstResult(
            String projectCode,
            Environment environment,
            int maxRows,
            String sql,
            Object... parameters
    ) {
        HikariDataSource pool = getProjectPool(projectCode, environment);
        validateSql(sql);
        validateMaxRows(maxRows);

        try (Connection connection = pool.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(DEFAULT_QUERY_TIMEOUT);
            statement.setMaxRows(maxRows);
            bindParameters(statement, parameters);

            boolean hasResultSet = statement.execute();
            while (true) {
                if (hasResultSet) {
                    try (ResultSet resultSet = statement.getResultSet()) {
                        if (resultSet != null) return readRows(resultSet);
                    }
                } else if (statement.getUpdateCount() == -1) {
                    break;
                }
                hasResultSet = statement.getMoreResults(Statement.CLOSE_CURRENT_RESULT);
            }
            return List.of();
        } catch (SQLException exception) {
            throw new DatabaseException("Project stored-procedure query failed.", exception);
        }
    }


    /**
     * Executes an UPDATE, INSERT or DELETE operation
     * against the explicitly selected project environment.
     *
     * IMPORTANT:
     *
     * Development operations must use Environment.STAGE.
     *
     * Production writes must be restricted by the runtime
     * or controlled deployment layer.
     */
    public int updateProject(
            String projectCode,
            Environment environment,
            String sql,
            Object... parameters
    ) {

        HikariDataSource pool =
                getProjectPool(
                        projectCode,
                        environment
                );


        return executeUpdate(
                pool,
                DEFAULT_QUERY_TIMEOUT,
                sql,
                parameters
        );
    }


    /**
     * Executes a SQL command against the selected environment.
     *
     * Supports DDL and other SQL commands.
     *
     * Production commands must only be invoked through
     * authorized runtime or migration operations.
     */
    public boolean executeProject(
            String projectCode,
            Environment environment,
            String sql,
            Object... parameters
    ) {

        HikariDataSource pool =
                getProjectPool(
                        projectCode,
                        environment
                );


        return executeCommand(
                pool,
                DEFAULT_QUERY_TIMEOUT,
                sql,
                parameters
        );
    }


    /**
     * Executes one or more GO-separated SQL batches against the explicitly
     * selected project environment without wrapping user SQL in a Jali-owned
     * transaction. SQL Server transaction statements inside the script
     * therefore behave like they do in SSMS and cannot commit Jali's internal
     * artifact/index bookkeeping transaction.
     *
     * The connection is always returned with no open SQL Server transaction.
     * An unclosed transaction is rolled back and reported to the caller.
     */
    public ScriptExecutionResult executeProjectScriptBatches(
            String projectCode,
            Environment environment,
            List<String> sqlBatches,
            int maxRowsPerResultSet
    ) {
        if (sqlBatches == null || sqlBatches.isEmpty()) {
            throw new IllegalArgumentException("At least one SQL batch is required.");
        }
        if (maxRowsPerResultSet < 1 || maxRowsPerResultSet > 2_000) {
            throw new IllegalArgumentException("The result row limit must be between 1 and 2,000.");
        }

        HikariDataSource pool = getProjectPool(projectCode, environment);
        try (Connection connection = pool.getConnection()) {
            connection.setAutoCommit(true);
            List<ScriptResultSet> resultSets = new ArrayList<>();
            List<Integer> updateCounts = new ArrayList<>();
            try {
                boolean sessionStateMayBeChanged = sqlBatches.stream()
                        .filter(batch -> batch != null)
                        .anyMatch(batch -> Pattern.compile(
                                "(?i)\\bSET\\s+(?:PARSEONLY|NOEXEC|FMTONLY|IMPLICIT_TRANSACTIONS)\\b")
                                .matcher(batch).find());
                for (String batch : sqlBatches) {
                    if (batch == null || batch.isBlank()) continue;
                    ScriptExecutionResult execution = executeScriptBatchOnConnection(
                            connection, batch, maxRowsPerResultSet);
                    resultSets.addAll(execution.resultSets());
                    updateCounts.addAll(execution.updateCounts());
                }
                if (sessionStateMayBeChanged) {
                    // These SET options can disable execution or leave an
                    // implicit transaction on a pooled SQL Server session.
                    // The statement is permitted, but this connection is
                    // discarded so its session state cannot leak to another request.
                    connection.abort(java.util.concurrent.ForkJoinPool.commonPool());
                } else {
                    ensureNoOpenSqlServerTransaction(connection);
                }
                return new ScriptExecutionResult(resultSets, updateCounts);
            } catch (RuntimeException | SQLException failure) {
                rollbackSqlServerTransaction(connection, failure);
                if (failure instanceof DatabaseException databaseException) throw databaseException;
                throw new DatabaseException("Stage SQL script execution failed.", failure);
            }
        } catch (SQLException exception) {
            throw new DatabaseException("Unable to execute SQL against "
                    + projectCode + "/" + environment + ".", exception);
        }
    }

    private static void ensureNoOpenSqlServerTransaction(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT @@TRANCOUNT AS TransactionCount, XACT_STATE() AS TransactionState")) {
            if (!resultSet.next()) throw new SQLException("SQL Server did not return transaction state.");
            int count = resultSet.getInt("TransactionCount");
            int state = resultSet.getInt("TransactionState");
            if (count != 0 || state != 0) {
                throw new SQLException("The script left an open SQL Server transaction. "
                        + "Jali rolled it back before returning the connection to the pool.");
            }
        }
    }

    private static void rollbackSqlServerTransaction(Connection connection, Throwable failure) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION");
        } catch (SQLException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
            try {
                connection.abort(java.util.concurrent.ForkJoinPool.commonPool());
            } catch (SQLException abortFailure) {
                failure.addSuppressed(abortFailure);
            }
        }
    }

    /**
     * Parses SQL Server syntax without executing the submitted statement.
     *
     * SET PARSEONLY is enabled only on a borrowed connection. The flag is
     * deliberately reset in finally, on both successful and failed parses,
     * before the connection is returned to HikariCP. If the reset fails, the
     * connection is aborted so a parse-only session cannot be reused.
     *
     * This method is for editor diagnostics only. It does not execute the
     * submitted SQL and does not grant permission to mutate a database.
     */
    public SqlValidationResult validateProjectSql(
            String projectCode,
            Environment environment,
            String sql
    ) {
        if (sql == null || sql.isBlank() || sql.length() > 200_000) {
            return new SqlValidationResult(false,
                    "Enter SQL between 1 and 200,000 characters.", 1, 1);
        }
        if (sql.indexOf('\0') >= 0) {
            return new SqlValidationResult(false,
                    "The SQL text contains an invalid null character.", 1, 1);
        }
        if (Pattern.compile("(?im)^\\s*GO(?:\\s+\\d+)?\\s*(?:--.*)?$").matcher(sql).find()) {
            return new SqlValidationResult(false,
                    "GO batch separators are handled by the Stage SQL editor and must not be embedded in a single batch.",
                    1, 1);
        }

        HikariDataSource pool = getProjectPool(projectCode, environment);
        Connection connection = null;
        boolean parseOnlyEnabled = false;
        SqlValidationResult result;
        try {
            connection = pool.getConnection();
            connection.setAutoCommit(true);
            try (Statement enable = connection.createStatement()) {
                enable.setQueryTimeout(DEFAULT_QUERY_TIMEOUT);
                enable.execute("SET PARSEONLY ON");
                parseOnlyEnabled = true;
            }
            try (Statement parser = connection.createStatement()) {
                parser.setQueryTimeout(DEFAULT_QUERY_TIMEOUT);
                parser.execute(sql);
            }
            result = new SqlValidationResult(true, "SQL syntax is valid.", null, null);
        } catch (SQLException exception) {
            Integer line = null;
            String message = exception.getMessage() == null
                    ? "SQL Server rejected the syntax." : exception.getMessage();
            Matcher matcher = Pattern.compile("(?i)\\bLine\\s+(\\d+)").matcher(message);
            if (matcher.find()) {
                try { line = Integer.parseInt(matcher.group(1)); }
                catch (NumberFormatException ignored) { line = null; }
            }
            result = new SqlValidationResult(false, message, line, 1);
        } finally {
            if (connection != null) {
                if (parseOnlyEnabled) {
                    try (Statement reset = connection.createStatement()) {
                        reset.setQueryTimeout(DEFAULT_QUERY_TIMEOUT);
                        reset.execute("SET PARSEONLY OFF");
                        parseOnlyEnabled = false;
                    } catch (SQLException resetFailure) {
                        try {
                            connection.abort(java.util.concurrent.ForkJoinPool.commonPool());
                        } catch (SQLException abortFailure) {
                            resetFailure.addSuppressed(abortFailure);
                        }
                    }
                }
                try { connection.close(); } catch (SQLException ignored) { }
            }
        }
        return result;
    }

    /** Result of non-executing SQL Server syntax validation. */
    public record SqlValidationResult(
            boolean valid,
            String message,
            Integer line,
            Integer column
    ) {
    }

    /** A bounded result set returned by a Stage SQL script batch. */
    public record ScriptResultSet(
            List<String> columns,
            List<Map<String, Object>> rows,
            boolean truncated
    ) {
        public ScriptResultSet {
            columns = List.copyOf(columns == null ? List.of() : columns);
            rows = List.copyOf(rows == null ? List.of() : rows);
        }
    }

    /** Result sets and update counts produced by one SQL Server batch. */
    public record ScriptExecutionResult(
            List<ScriptResultSet> resultSets,
            List<Integer> updateCounts
    ) {
        public ScriptExecutionResult {
            resultSets = List.copyOf(resultSets == null ? List.of() : resultSets);
            updateCounts = List.copyOf(updateCounts == null ? List.of() : updateCounts);
        }
    }


    // ========================================================
    // TRANSACTIONS
    // ========================================================

    /**
     * Executes a transaction against JaliSystemDB.
     *
     * All operations inside the callback use one connection.
     *
     * Successful completion commits automatically.
     *
     * Exceptions cause automatic rollback.
     */
    public <T> T transactionSystem(
            TransactionWork<T> work
    ) {

        return executeTransaction(
                requireSystemPool(),
                "System database",
                work
        );
    }


    /**
     * Executes a transaction against a project's
     * explicitly selected database environment.
     *
     * STAGE and PRODUCTION have independent connections.
     */
    public <T> T transactionProject(
            String projectCode,
            Environment environment,
            TransactionWork<T> work
    ) {

        return executeTransaction(
                getProjectPool(
                        projectCode,
                        environment
                ),
                projectCode + "/" + environment,
                work
        );
    }


    /**
     * Internal transaction executor.
     */
    private <T> T executeTransaction(
            HikariDataSource pool,
            String target,
            TransactionWork<T> work
    ) {

        if (work == null) {

            throw new IllegalArgumentException(
                    "Transaction work cannot be null."
            );
        }


        try (
                Connection connection = pool.getConnection()
        ) {

            connection.setAutoCommit(false);


            Transaction transaction =
                    new Transaction(connection);


            try {

                T result =
                        work.execute(transaction);


                connection.commit();

                transaction.deactivate();


                return result;


            } catch (Exception exception) {

                transaction.deactivate();

                rollback(connection, exception);


                if (exception instanceof DatabaseException dbException) {

                    throw dbException;
                }


                throw new DatabaseException(
                        "Transaction failed against " + target + ".",
                        exception
                );


            } catch (Error error) {

                transaction.deactivate();

                rollback(connection, error);

                throw error;
            }


        } catch (SQLException exception) {

            throw new DatabaseException(
                    "Unable to execute transaction against "
                    + target + ".",
                    exception
            );
        }
    }


    /**
     * Attempts to roll back a failed transaction.
     */
    private static void rollback(
            Connection connection,
            Throwable originalFailure
    ) {

        try {

            connection.rollback();

        } catch (SQLException rollbackException) {

            originalFailure.addSuppressed(rollbackException);
        }
    }


    // ========================================================
    // TRANSACTION API
    // ========================================================

    /**
     * Represents an active database transaction.
     *
     * The underlying JDBC Connection is deliberately not
     * exposed to external callers.
     *
     * This prevents transaction users from accidentally
     * committing or closing the connection themselves.
     */
    public static final class Transaction {


        private final Connection connection;

        private volatile boolean active = true;


        private Transaction(
                Connection connection
        ) {

            this.connection = connection;
        }


        /**
         * Executes a query inside the current transaction.
         */
        public List<Map<String, Object>> query(
                String sql,
                Object... parameters
        ) {

            return query(
                    DEFAULT_MAX_QUERY_ROWS,
                    sql,
                    parameters
            );
        }


        /**
         * Executes a query with an explicit row limit.
         */
        public List<Map<String, Object>> query(
                int maxRows,
                String sql,
                Object... parameters
        ) {

            ensureActive();


            try {

                return executeQuery(
                        connection,
                        DEFAULT_QUERY_TIMEOUT,
                        maxRows,
                        sql,
                        parameters
                );

            } catch (SQLException exception) {

                throw new DatabaseException(
                        "Transaction query failed.",
                        exception
                );
            }
        }


        /**
         * Executes an update inside the transaction.
         */
        public int update(
                String sql,
                Object... parameters
        ) {

            ensureActive();


            try {

                return executeUpdate(
                        connection,
                        DEFAULT_QUERY_TIMEOUT,
                        sql,
                        parameters
                );

            } catch (SQLException exception) {

                throw new DatabaseException(
                        "Transaction update failed.",
                        exception
                );
            }
        }


        /**
         * Executes a SQL command inside the transaction.
         */
        public boolean execute(
                String sql,
                Object... parameters
        ) {

            ensureActive();


            try {

                return executeCommand(
                        connection,
                        DEFAULT_QUERY_TIMEOUT,
                        sql,
                        parameters
                );

            } catch (SQLException exception) {

                throw new DatabaseException(
                        "Transaction command failed.",
                        exception
                );
            }
        }


        /**
         * Executes a complete SQL Server batch and captures every result set
         * and update count while remaining inside the Jali-owned transaction.
         * This is used by the Stage Query Editor so stored procedures and
         * multi-statement scripts can return the same kind of result data the
         * developer expects from SSMS.
         *
         * <p>Each result set is capped independently. The SQL script itself is
         * not silently truncated; only rows sent back to the browser are
         * bounded.</p>
         */
        /**
         * Verifies that a user script has not committed or rolled back the
         * transaction owned by Jali. SQL Server permits nested transactions;
         * the script may BEGIN/COMMIT its own nested scope, but it must leave
         * the outer transaction active and committable before Jali versions
         * the script.
         */
        public void verifyManagedTransaction() {
            ensureActive();
            try (Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery(
                         "SELECT @@TRANCOUNT AS TransactionCount, XACT_STATE() AS TransactionState")) {
                if (!resultSet.next()) {
                    throw new SQLException("SQL Server did not return transaction state.");
                }
                int transactionCount = resultSet.getInt("TransactionCount");
                int transactionState = resultSet.getInt("TransactionState");
                if (transactionCount < 1 || transactionState != 1) {
                    throw new SQLException("The SQL script left Jali's transaction closed or uncommittable. "
                            + "Finish or roll back nested transactions inside the script, then run it again.");
                }
            } catch (SQLException exception) {
                throw new DatabaseException("The SQL script changed Jali's transaction boundary.", exception);
            }
        }


        public ScriptExecutionResult executeScriptBatch(
                String sql,
                int maxRowsPerResultSet
        ) {
            ensureActive();
            return executeScriptBatchOnConnection(connection, sql, maxRowsPerResultSet);
        }


        private void ensureActive() {

            if (!active) {

                throw new IllegalStateException(
                        "The database transaction is no longer active."
                );
            }
        }


        private void deactivate() {

            active = false;
        }
    }


    private static ScriptExecutionResult executeScriptBatchOnConnection(
            Connection connection,
            String sql,
            int maxRowsPerResultSet
    ) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("A SQL script batch is required.");
        }
        if (maxRowsPerResultSet < 1 || maxRowsPerResultSet > 2_000) {
            throw new IllegalArgumentException("The result row limit must be between 1 and 2,000.");
        }

        List<ScriptResultSet> resultSets = new ArrayList<>();
        List<Integer> updateCounts = new ArrayList<>();
        try (Statement statement = connection.createStatement()) {
            statement.setQueryTimeout(DEFAULT_QUERY_TIMEOUT);
            statement.setMaxRows(maxRowsPerResultSet + 1);
            boolean hasResultSet = statement.execute(sql);
            int resultSequence = 0;
            while (true) {
                resultSequence++;
                if (resultSequence > 100) {
                    throw new SQLException("The SQL batch produced too many result sections.");
                }
                if (hasResultSet) {
                    try (ResultSet resultSet = statement.getResultSet()) {
                        if (resultSet != null) {
                            resultSets.add(readScriptResultSet(resultSet, maxRowsPerResultSet));
                        }
                    }
                } else {
                    int updateCount = statement.getUpdateCount();
                    if (updateCount == -1) break;
                    updateCounts.add(updateCount);
                }
                hasResultSet = statement.getMoreResults(Statement.CLOSE_CURRENT_RESULT);
            }
            return new ScriptExecutionResult(resultSets, updateCounts);
        } catch (SQLException exception) {
            throw new DatabaseException("Stage SQL script batch execution failed.", exception);
        }
    }

    // ========================================================
    // INTERNAL QUERY EXECUTION
    // ========================================================

    /**
     * Executes a SELECT using a Hikari connection pool.
     */
    private static List<Map<String, Object>> executeQuery(
            HikariDataSource pool,
            int timeoutSeconds,
            int maxRows,
            String sql,
            Object... parameters
    ) {

        try (
                Connection connection = pool.getConnection()
        ) {

            return executeQuery(
                    connection,
                    timeoutSeconds,
                    maxRows,
                    sql,
                    parameters
            );

        } catch (SQLException exception) {

            throw new DatabaseException(
                    "Database query failed.",
                    exception
            );
        }
    }


    /**
     * Executes a SELECT using an existing connection.
     */
    private static List<Map<String, Object>> executeQuery(
            Connection connection,
            int timeoutSeconds,
            int maxRows,
            String sql,
            Object... parameters
    ) throws SQLException {

        validateSql(sql);

        validateMaxRows(maxRows);


        try (
                PreparedStatement statement =
                        connection.prepareStatement(sql)
        ) {

            statement.setQueryTimeout(timeoutSeconds);

            statement.setMaxRows(maxRows);


            bindParameters(
                    statement,
                    parameters
            );


            try (
                    ResultSet resultSet =
                            statement.executeQuery()
            ) {

                return readRows(resultSet);
            }
        }
    }


    // ========================================================
    // INTERNAL UPDATE EXECUTION
    // ========================================================

    /**
     * Executes an UPDATE using a connection pool.
     */
    private static int executeUpdate(
            HikariDataSource pool,
            int timeoutSeconds,
            String sql,
            Object... parameters
    ) {

        try (
                Connection connection = pool.getConnection()
        ) {

            return executeUpdate(
                    connection,
                    timeoutSeconds,
                    sql,
                    parameters
            );

        } catch (SQLException exception) {

            throw new DatabaseException(
                    "Database update failed.",
                    exception
            );
        }
    }


    /**
     * Executes an UPDATE using an existing connection.
     */
    private static int executeUpdate(
            Connection connection,
            int timeoutSeconds,
            String sql,
            Object... parameters
    ) throws SQLException {

        validateSql(sql);


        try (
                PreparedStatement statement =
                        connection.prepareStatement(sql)
        ) {

            statement.setQueryTimeout(timeoutSeconds);


            bindParameters(
                    statement,
                    parameters
            );


            return statement.executeUpdate();
        }
    }


    // ========================================================
    // INTERNAL COMMAND EXECUTION
    // ========================================================

    /**
     * Executes a SQL command through a connection pool.
     */
    private static boolean executeCommand(
            HikariDataSource pool,
            int timeoutSeconds,
            String sql,
            Object... parameters
    ) {

        try (
                Connection connection = pool.getConnection()
        ) {

            return executeCommand(
                    connection,
                    timeoutSeconds,
                    sql,
                    parameters
            );

        } catch (SQLException exception) {

            throw new DatabaseException(
                    "Database command failed.",
                    exception
            );
        }
    }


    /**
     * Executes a SQL command using an existing connection.
     *
     * Supports DDL and commands that do not necessarily
     * return an update count.
     */
    private static boolean executeCommand(
            Connection connection,
            int timeoutSeconds,
            String sql,
            Object... parameters
    ) throws SQLException {

        validateSql(sql);


        try (
                PreparedStatement statement =
                        connection.prepareStatement(sql)
        ) {

            statement.setQueryTimeout(timeoutSeconds);


            bindParameters(
                    statement,
                    parameters
            );


            return statement.execute();
        }
    }


    // ========================================================
    // PARAMETER BINDING
    // ========================================================

    /**
     * Binds parameters to PreparedStatement.
     *
     * User input is never concatenated into SQL by this method.
     *
     * Example:
     *
     * SELECT * FROM Users WHERE UserId = ?
     *
     * Parameter:
     *
     * 5
     */
    private static void bindParameters(
            PreparedStatement statement,
            Object... parameters
    ) throws SQLException {

        if (parameters == null) {

            return;
        }


        for (int i = 0; i < parameters.length; i++) {

            Object value = parameters[i];


            if (value == null) {

                statement.setNull(
                        i + 1,
                        Types.NULL
                );

            } else {

                statement.setObject(
                        i + 1,
                        value
                );
            }
        }
    }


    // ========================================================
    // RESULT SET CONVERSION
    // ========================================================

    /**
     * Converts a ResultSet into:
     *
     * List<Map<String,Object>>
     *
     * Each row becomes a map.
     *
     * Each map key represents a SQL column label.
     *
     * Example:
     *
     * [
     *
     *   {
     *     "UserId": 1,
     *     "Username": "Ali"
     *   },
     *
     *   {
     *     "UserId": 2,
     *     "Username": "Sara"
     *   }
     *
     * ]
     */
    private static ScriptResultSet readScriptResultSet(
            ResultSet resultSet,
            int maxRows
    ) throws SQLException {
        ResultSetMetaData metadata = resultSet.getMetaData();
        int columnCount = metadata.getColumnCount();
        List<String> columns = new ArrayList<>(columnCount);
        for (int i = 1; i <= columnCount; i++) {
            String label = metadata.getColumnLabel(i);
            if (label == null || label.isBlank()) label = metadata.getColumnName(i);
            columns.add(label == null || label.isBlank() ? "Column" + i : label);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        boolean truncated = false;
        while (resultSet.next()) {
            if (rows.size() >= maxRows) {
                truncated = true;
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            Map<String, Integer> duplicateCounts = new LinkedHashMap<>();
            for (int i = 1; i <= columnCount; i++) {
                String label = columns.get(i - 1);
                int occurrence = duplicateCounts.merge(label, 1, Integer::sum);
                String key = occurrence > 1 ? label + "#" + occurrence : label;
                Object value = resultSet.getObject(i);
                row.put(key, normalizeColumnValue(value));
            }
            rows.add(Collections.unmodifiableMap(row));
        }
        return new ScriptResultSet(columns, rows, truncated);
    }


    private static List<Map<String, Object>> readRows(
            ResultSet resultSet
    ) throws SQLException {

        List<Map<String, Object>> rows =
                new ArrayList<>();


        ResultSetMetaData metadata =
                resultSet.getMetaData();


        int columnCount =
                metadata.getColumnCount();


        while (resultSet.next()) {

            Map<String, Object> row =
                    new LinkedHashMap<>();


            Map<String, Integer> duplicateCounts =
                    new LinkedHashMap<>();


            for (int i = 1; i <= columnCount; i++) {

                String label =
                        metadata.getColumnLabel(i);


                if (label == null || label.isBlank()) {

                    label = metadata.getColumnName(i);
                }


                int occurrence =
                        duplicateCounts.merge(
                                label,
                                1,
                                Integer::sum
                        );


                if (occurrence > 1) {

                    label = label + "#" + occurrence;
                }


                Object value =
                        resultSet.getObject(i);


                row.put(
                        label,
                        normalizeColumnValue(value)
                );
            }


            rows.add(
                    Collections.unmodifiableMap(row)
            );
        }


        return Collections.unmodifiableList(rows);
    }


    // ========================================================
    // JDBC VALUE NORMALIZATION
    // ========================================================

    /**
     * Converts JDBC-specific objects into standard Java values.
     *
     * This simplifies JSON serialization and communication
     * with the other Jali subsystems.
     */
    private static Object normalizeColumnValue(
            Object value
    ) throws SQLException {

        if (value == null) {

            return null;
        }


        // --------------------------------------------
        // TIMESTAMP
        // --------------------------------------------

        if (value instanceof java.sql.Timestamp timestamp) {

            return timestamp.toLocalDateTime().toString();
        }


        // --------------------------------------------
        // DATE
        // --------------------------------------------

        if (value instanceof java.sql.Date date) {

            return date.toLocalDate().toString();
        }


        // --------------------------------------------
        // TIME
        // --------------------------------------------

        if (value instanceof java.sql.Time time) {

            return time.toLocalTime().toString();
        }


        // --------------------------------------------
        // CLOB
        // --------------------------------------------

        if (value instanceof Clob clob) {

            try {

                long length = clob.length();

                if (length > MAX_LOB_SIZE) {

                    throw new SQLException(
                            "CLOB exceeds the allowed conversion size."
                    );
                }

                return clob.getSubString(
                        1,
                        (int) length
                );

            } finally {

                clob.free();
            }
        }


        // --------------------------------------------
        // BLOB
        // --------------------------------------------

        if (value instanceof Blob blob) {

            try {

                long length = blob.length();

                if (length > MAX_LOB_SIZE) {

                    throw new SQLException(
                            "BLOB exceeds the allowed conversion size."
                    );
                }

                return blob.getBytes(
                        1,
                        (int) length
                );

            } finally {

                blob.free();
            }
        }


        // --------------------------------------------
        // SQL XML
        // --------------------------------------------

        if (value instanceof SQLXML xml) {

            try {

                return xml.getString();

            } finally {

                xml.free();
            }
        }


        // --------------------------------------------
        // OFFSET DATE/TIME
        // --------------------------------------------

        if (value instanceof java.time.OffsetDateTime dateTime) {

            return dateTime.toString();
        }


        if (value instanceof java.time.OffsetTime time) {

            return time.toString();
        }


        // --------------------------------------------
        // OTHER TYPES
        // --------------------------------------------

        if (value instanceof java.util.UUID uuid) {

            return uuid.toString();
        }


        if (value instanceof BigDecimal decimal) {

            return decimal;
        }

        // The Microsoft JDBC driver may return vendor wrappers such as
        // microsoft.sql.DateTimeOffset. Keep their exact textual value so
        // script result sets remain JSON serializable without extra modules.
        if (value.getClass().getName().startsWith("microsoft.sql.")) {
            return value.toString();
        }

        return value;
    }


    // ========================================================
    // CONNECTION POOL CREATION
    // ========================================================

    /**
     * Creates an independent HikariCP connection pool.
     *
     * Connection pooling keeps database connections alive
     * and reuses them across application requests.
     */
    private static HikariDataSource createPool(
            String poolName,
            DatabaseConfig config
    ) {

        HikariConfig hikari =
                new HikariConfig();


        hikari.setPoolName(poolName);

        hikari.setJdbcUrl(config.jdbcUrl);

        hikari.setUsername(config.username);

        hikari.setPassword(config.password);


        hikari.setMaximumPoolSize(
                config.maximumPoolSize
        );


        hikari.setMinimumIdle(
                config.minimumIdle
        );


        hikari.setConnectionTimeout(
                config.connectionTimeoutMs
        );


        hikari.setValidationTimeout(
                Math.min(
                        5000,
                        config.connectionTimeoutMs - 1
                )
        );


        hikari.setInitializationFailTimeout(
                config.connectionTimeoutMs
        );


        hikari.setAutoCommit(true);

        hikari.setReadOnly(false);

        hikari.setRegisterMbeans(false);


        hikari.setIdleTimeout(
                600000
        );


        hikari.setMaxLifetime(
                1800000
        );


        hikari.setConnectionTestQuery(
                "SELECT 1"
        );


        return new HikariDataSource(hikari);
    }


    // ========================================================
    // CONNECTION TESTING
    // ========================================================

    private static void testProjectPool(HikariDataSource pool, String expectedCatalog, String otherCatalog,
                                        String systemCatalog) throws SQLException {
        if (expectedCatalog == null) {
            testPool(pool);
            return;
        }

        try (Connection connection = pool.getConnection()) {
            if (!expectedCatalog.equalsIgnoreCase(connection.getCatalog())) {
                throw new SQLException("The project login connected to a different SQL Server database.");
            }

            String isolationCheck = """
                    SELECT CASE WHEN ISNULL(HAS_DBACCESS(?), 0) = 0
                                 AND ISNULL(HAS_DBACCESS(?), 0) = 0
                                 AND IS_SRVROLEMEMBER('sysadmin') = 0
                                 AND IS_SRVROLEMEMBER('securityadmin') = 0
                                 AND IS_SRVROLEMEMBER('dbcreator') = 0
                                 AND HAS_PERMS_BY_NAME(NULL, NULL, 'CONTROL SERVER') = 0
                                 AND HAS_PERMS_BY_NAME(NULL, NULL, 'CREATE ANY DATABASE') = 0
                                 AND HAS_PERMS_BY_NAME(NULL, NULL, 'ALTER ANY DATABASE') = 0
                                 AND HAS_PERMS_BY_NAME(NULL, NULL, 'CONNECT ANY DATABASE') = 0
                                 AND HAS_PERMS_BY_NAME(NULL, NULL, 'SELECT ALL USER SECURABLES') = 0
                                 AND HAS_PERMS_BY_NAME(NULL, NULL, 'IMPERSONATE ANY LOGIN') = 0
                                THEN 1 ELSE 0 END
                    """;
            try (PreparedStatement statement = connection.prepareStatement(isolationCheck)) {
                statement.setQueryTimeout(5);
                statement.setString(1, otherCatalog);
                statement.setString(2, systemCatalog);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next() || result.getInt(1) != 1) {
                        throw new SQLException("Each dedicated project login must be limited to its own project database.");
                    }
                }
            }
        }
    }

    /**
     * Tests whether a pool can obtain a working connection.
     */
    private static void testPool(
            HikariDataSource pool
    ) throws SQLException {

        try (
                Connection connection =
                        pool.getConnection()
        ) {

            if (!connection.isValid(5)) {

                throw new SQLException(
                        "Database connection validation failed."
                );
            }
        }
    }


    /**
     * Safe health-check variant.
     */
    private static boolean testPoolSafely(
            HikariDataSource pool
    ) {

        if (pool == null || pool.isClosed()) {

            return false;
        }


        try {

            testPool(pool);

            return true;

        } catch (SQLException exception) {

            return false;
        }
    }


    // ========================================================
    // POOL LOOKUP
    // ========================================================

    /**
     * Returns the system database pool.
     */
    private HikariDataSource requireSystemPool() {

        ensureRunning();


        HikariDataSource pool =
                systemPool;


        if (pool == null || pool.isClosed()) {

            throw new DatabaseException(
                    "The Jali system database is not configured."
            );
        }


        return pool;
    }


    /**
     * Returns a project's selected environment pool.
     */
    private HikariDataSource getProjectPool(
            String projectCode,
            Environment environment
    ) {

        ensureRunning();

        validateProjectCode(projectCode);


        if (environment == null) {

            throw new IllegalArgumentException(
                    "Database environment must be explicitly specified."
            );
        }


        ProjectPools project =
                projectPools.get(projectCode);


        if (project == null) {

            throw new DatabaseException(
                    "Project database is not registered: "
                    + projectCode
            );
        }


        HikariDataSource pool =
                environment == Environment.STAGE
                        ? project.stage
                        : project.production;


        if (pool.isClosed()) {

            throw new DatabaseException(
                    "Project database connection is closed: "
                    + projectCode
            );
        }


        return pool;
    }


    // ========================================================
    // POOL STATISTICS
    // ========================================================

    /**
     * Returns system database pool statistics.
     */
    public PoolStats getSystemPoolStats() {

        return readPoolStats(systemPool);
    }


    /**
     * Returns project database pool statistics.
     */
    public PoolStats getProjectPoolStats(
            String projectCode,
            Environment environment
    ) {

        return readPoolStats(
                getProjectPool(
                        projectCode,
                        environment
                )
        );
    }


    private static PoolStats readPoolStats(
            HikariDataSource pool
    ) {

        if (pool == null || pool.isClosed()) {

            return new PoolStats(
                    0,
                    0,
                    0,
                    0
            );
        }


        HikariPoolMXBean metrics =
                pool.getHikariPoolMXBean();


        if (metrics == null) {

            return new PoolStats(
                    0,
                    0,
                    0,
                    0
            );
        }


        return new PoolStats(
                metrics.getActiveConnections(),
                metrics.getIdleConnections(),
                metrics.getTotalConnections(),
                metrics.getThreadsAwaitingConnection()
        );
    }


    // ========================================================
    // POOL NAMING
    // ========================================================

    private static String poolName(
            String projectCode,
            Environment environment
    ) {

        return "jali-"
                + projectCode
                + "-"
                + environment.name().toLowerCase();
    }


    // ========================================================
    // CONFIGURATION VALIDATION
    // ========================================================

    private static void validateDatabaseConfiguration(
            String jdbcUrl,
            String username,
            String password,
            int maximumPoolSize,
            int minimumIdle,
            int connectionTimeoutMs
    ) {

        if (jdbcUrl == null || jdbcUrl.isBlank()) {

            throw new IllegalArgumentException(
                    "Database JDBC URL is required."
            );
        }


        if (jdbcUrl.length() > 4096
                || jdbcUrl.contains("\n")
                || jdbcUrl.contains("\r")) {

            throw new IllegalArgumentException(
                    "Invalid database JDBC URL."
            );
        }


        if (!jdbcUrl.toLowerCase().startsWith(
                "jdbc:sqlserver://"
        )) {

            throw new IllegalArgumentException(
                    "Only Microsoft SQL Server JDBC URLs are supported."
            );
        }


        SqlConnectionPolicy.validate(jdbcUrl);


        if (username == null || username.isBlank()) {

            throw new IllegalArgumentException(
                    "Database username is required."
            );
        }


        if (username.length() > 256) {

            throw new IllegalArgumentException(
                    "Database username is too long."
            );
        }


        if (password == null || password.length() > 2048) {

            throw new IllegalArgumentException(
                    "Invalid database password."
            );
        }


        if (maximumPoolSize < 1
                || maximumPoolSize > 100) {

            throw new IllegalArgumentException(
                    "Maximum pool size must be between 1 and 100."
            );
        }


        if (minimumIdle < 0
                || minimumIdle > maximumPoolSize) {

            throw new IllegalArgumentException(
                    "Minimum idle must be between 0 and maximum pool size."
            );
        }


        if (connectionTimeoutMs < 2500
                || connectionTimeoutMs > 120000) {

            throw new IllegalArgumentException(
                    "Connection timeout must be between 2500 and 120000 ms."
            );
        }
    }


    // ========================================================
    // PROJECT CODE VALIDATION
    // ========================================================

    private static void validateProjectCode(
            String projectCode
    ) {

        if (projectCode == null
                || !projectCode.matches(
                        "[A-Za-z][A-Za-z0-9_]{2,30}"
                )) {

            throw new IllegalArgumentException(
                    "Invalid project code."
            );
        }
    }


    // ========================================================
    // SQL VALIDATION
    // ========================================================

    /**
     * Performs basic SQL input validation.
     *
     * This is not a SQL security parser.
     *
     * User-created Java modules and SQL executor operations
     * will require their own validation policies.
     */
    private static void validateSql(
            String sql
    ) {

        if (sql == null || sql.isBlank()) {

            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }


        if (sql.length() > MAX_SQL_LENGTH) {

            throw new IllegalArgumentException(
                    "SQL statement exceeds the allowed size."
            );
        }
    }


    private static void validateMaxRows(
            int maxRows
    ) {

        if (maxRows < 1 || maxRows > MAX_QUERY_ROWS) {

            throw new IllegalArgumentException(
                    "Maximum query rows must be between 1 and "
                    + MAX_QUERY_ROWS + "."
            );
        }
    }


    // ========================================================
    // APPLICATION STATE
    // ========================================================

    /**
     * Returns whether the database subsystem is running.
     */
    public boolean isRunning() {

        return running;
    }


    private void ensureRunning() {

        if (!running) {

            throw new IllegalStateException(
                    "Database subsystem is not running."
            );
        }
    }


    // ========================================================
    // INTERNAL PROJECT POOL PAIR
    // ========================================================

    /**
     * Holds both pools belonging to a project.
     *
     * Keeping them together makes project pool replacement
     * easier and avoids partially registered projects.
     */
    private static final class ProjectPools {


        private final HikariDataSource production;

        private final HikariDataSource stage;


        private ProjectPools(
                HikariDataSource production,
                HikariDataSource stage
        ) {

            this.production = production;

            this.stage = stage;
        }


        private void close() {

            production.close();

            stage.close();
        }
    }


    // ========================================================
    // INTERNAL SQL ERROR
    // ========================================================

    /**
     * Represents a database operation failure.
     *
     * SQL text and parameter values are deliberately omitted
     * from the exception message to reduce accidental leakage.
     */
    public static final class DatabaseException
            extends RuntimeException {


        public DatabaseException(
                String message
        ) {

            super(message);
        }


        public DatabaseException(
                String message,
                Throwable cause
        ) {

            super(message, cause);
        }
    }


    // ========================================================
    // RESOURCE MANAGEMENT
    // ========================================================

    /**
     * Closes every registered connection pool.
     */
    private synchronized void closeAllPools() {

        HikariDataSource system =
                systemPool;


        systemPool = null;

        systemDatabaseConfigured = false;


        if (system != null) {

            system.close();
        }


        for (ProjectPools project : projectPools.values()) {

            project.close();
        }


        projectPools.clear();
    }


    // ========================================================
    // SUBSYSTEM SHUTDOWN
    // ========================================================

    /**
     * Stops the Database subsystem.
     *
     * All HikariCP connection pools are closed.
     *
     * This method can safely be called more than once.
     */
    @Override
    public synchronized void stop() {

        if (!running) {

            return;
        }


        LOGGER.info(
                "Stopping Jali Database subsystem."
        );


        running = false;


        closeAllPools();


        core = null;


        LOGGER.info(
                "Jali Database subsystem stopped."
        );
    }


    /**
     * AutoCloseable implementation.
     */
    @Override
    public void close() {

        stop();
    }

}
