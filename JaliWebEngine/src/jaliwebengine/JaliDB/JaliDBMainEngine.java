package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.TableRuntimeRegistry;
import jaliwebengine.JaliDB.Instructions.InstructionRuntimeManager;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class JaliDBMainEngine {

    private final Path storagePath;

    private DirectoryManager mainDirectory;
    private final ArrayList<DataBaseTemplates> databases;

    private TableRuntimeRegistry tableRuntimeRegistry;

    private InstructionRuntimeManager instructionRuntimeManager;

    private boolean initialized;

    public JaliDBMainEngine() {
        this(Paths.get("JaliDB"));
    }

    public JaliDBMainEngine(Path storagePath) {
        if (storagePath == null) {
            throw new IllegalArgumentException("Storage path cannot be null.");
        }

        this.storagePath = storagePath.toAbsolutePath().normalize();
        this.databases = new ArrayList<>();
        this.initialized = false;
    }

    // --------------------------------------------------
    // ENGINE LIFECYCLE
    // --------------------------------------------------

    public synchronized void initialize() throws Exception {

        if (initialized) {
            throw new IllegalStateException(
                    "JaliDB is already initialized."
            );
        }

        try {

            mainDirectory = new DirectoryManager(storagePath);

            // Create system files if they do not exist.
            mainDirectory.createInnerFile("JaliDB_Config.bin");
            mainDirectory.createInnerFile("JaliDB_dataBaseList.bin");

            // Restore database metadata.
            loadDatabases();

            // Initialize table runtime management.
            tableRuntimeRegistry = new TableRuntimeRegistry();

            // Create the persistent instruction directory.
            DirectoryManager instructionDirectory =
                    mainDirectory.createInnerDir("instructions");

            // Create and start the complete execution system.
            instructionRuntimeManager =
                    new InstructionRuntimeManager(
                            this,
                            instructionDirectory
                    );

            // Initialization is complete only after the
            // execution system has successfully started.
            initialized = true;

        } catch (Exception startupException) {

            // Clean up the instruction runtime if it was created.
            if (instructionRuntimeManager != null) {

                try {
                    instructionRuntimeManager.shutdown();

                } catch (Exception cleanupException) {

                    startupException.addSuppressed(cleanupException);
                }

                instructionRuntimeManager = null;
            }

            // Close any table runtimes created during startup.
            if (tableRuntimeRegistry != null) {

                tableRuntimeRegistry.closeAll();
                tableRuntimeRegistry = null;
            }

            databases.clear();

            mainDirectory = null;
            initialized = false;

            throw startupException;
        }
    }

    public synchronized void shutdown() {

        if (!initialized) {
            return;
        }

        /*
         * Stop the execution system first.
         *
         * If shutdown fails, do not close table runtimes
         * while workers might still be using them.
         */
        if (instructionRuntimeManager != null) {

            instructionRuntimeManager.shutdown();

            instructionRuntimeManager = null;
        }

        /*
         * All instruction workers have stopped.
         * Table runtimes can now safely close.
         */
        if (tableRuntimeRegistry != null) {

            tableRuntimeRegistry.closeAll();
            tableRuntimeRegistry = null;
        }

        databases.clear();

        initialized = false;
        mainDirectory = null;
    }

    public boolean isInitialized() {
        return initialized;
    }

    private void ensureInitialized() {

        if (!initialized) {
            throw new IllegalStateException(
                "JaliDB has not been initialized."
            );
        }
    }

    // --------------------------------------------------
    // DATABASE LOADING
    // --------------------------------------------------

    private void loadDatabases() throws Exception {

        databases.clear();

        FileManager databaseListFile =
            mainDirectory.getFile("JaliDB_dataBaseList.bin");

        List<String> lines = databaseListFile.FileReadAllLines();

        for (String line : lines) {

            String databaseName = line.strip();

            // Ignore empty lines.
            if (databaseName.isEmpty()) {
                continue;
            }

            // Prevent duplicate database entries.
            if (findDatabase(databaseName) != null) {
                throw new IllegalStateException(
                    "Duplicate database entry found: " + databaseName
                );
            }

            databases.add(
                new DataBaseTemplates(databaseName, mainDirectory)
            );
        }
    }

    // --------------------------------------------------
    // DATABASE MANAGEMENT
    // --------------------------------------------------

    public synchronized void createDatabase(String databaseName)
            throws Exception {

        ensureInitialized();
        validateDatabaseName(databaseName);

        if (findDatabase(databaseName) != null) {
            throw new IllegalArgumentException(
                "Database already exists: " + databaseName
            );
        }

        DataBaseTemplates newDatabase =
            new DataBaseTemplates(databaseName, mainDirectory);

        try {

            FileManager databaseListFile =
                mainDirectory.getFile("JaliDB_dataBaseList.bin");

            databaseListFile.appendToFile(databaseName + "\n");

            databases.add(newDatabase);

        } catch (Exception e) {

            // Attempt to clean up the directory if persistence fails.
            try {
                newDatabase.dropDB();
            } catch (Exception cleanupException) {
                e.addSuppressed(cleanupException);
            }

            throw e;
        }
    }

    public synchronized void dropDatabase(String databaseName)
            throws Exception {

        ensureInitialized();
        validateDatabaseName(databaseName);

        DataBaseTemplates database = findDatabase(databaseName);

        if (database == null) {
            throw new IllegalArgumentException(
                "Database does not exist: " + databaseName
            );
        }

        // Close all active table runtimes belonging to this database.
        if (tableRuntimeRegistry != null) {
            tableRuntimeRegistry.closeDatabase(databaseName);
        }

        // Delete the database directory.
        database.dropDB();

        // Remove its entry from the persistent database list.
        databases.remove(database);

        saveDatabaseList();
    }

    public synchronized DataBaseTemplates getDatabase(String databaseName) {

        ensureInitialized();
        validateDatabaseName(databaseName);

        DataBaseTemplates database = findDatabase(databaseName);

        if (database == null) {
            throw new IllegalArgumentException(
                "Database does not exist: " + databaseName
            );
        }

        return database;
    }

    public synchronized List<DataBaseTemplates> getDatabases() {

        ensureInitialized();

        // Return a copy that cannot be modified by external callers.
        return Collections.unmodifiableList(
            new ArrayList<>(databases)
        );
    }

    // --------------------------------------------------
    // INTERNAL HELPERS
    // --------------------------------------------------

    private DataBaseTemplates findDatabase(String databaseName) {

        for (DataBaseTemplates database : databases) {

            if (database.getDBName().equalsIgnoreCase(databaseName)) {
                return database;
            }
        }

        return null;
    }

    private void saveDatabaseList() throws Exception {

        StringBuilder content = new StringBuilder();

        for (DataBaseTemplates database : databases) {
            content.append(database.getDBName())
                   .append(System.lineSeparator());
        }

        mainDirectory
            .getFile("JaliDB_dataBaseList.bin")
            .overwriteAllText(content.toString());
    }

    private void validateDatabaseName(String databaseName) {

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                "Database name cannot be empty."
            );
        }

        if (databaseName.equals(".") || databaseName.equals("..")
                || databaseName.contains("/")
                || databaseName.contains("\\")
                || databaseName.contains(":")) {

            throw new IllegalArgumentException(
                "Invalid database name: " + databaseName
            );
        }
    }

    // --------------------------------------------------
    // ACCESSORS
    // --------------------------------------------------

    public DirectoryManager getMainDirectory() {

        ensureInitialized();
        return mainDirectory;
    }

    public Path getStoragePath() {
        return storagePath;
    }
    
    
    public synchronized TableRuntimeRegistry getTableRuntimeRegistry() {

        ensureInitialized();

        if (tableRuntimeRegistry == null) {
            throw new IllegalStateException(
                    "Table runtime registry has not been initialized."
            );
        }

        return tableRuntimeRegistry;
    }
    
    public synchronized InstructionRuntimeManager
    getInstructionRuntimeManager() {

        ensureInitialized();

        if (instructionRuntimeManager == null) {

            throw new IllegalStateException(
                    "Instruction runtime manager has not been initialized."
            );
        }

        return instructionRuntimeManager;
    }
    
    // --------------------------------------------------
    // PUBLIC SQL QUERY API
    // --------------------------------------------------

    /**
     * Executes SQL synchronously against the specified database.
     *
     * Uses the instruction runtime's default query timeout.
     *
     * @param databaseName database against which the query executes
     * @param sql SQL statement
     * @param parameters parameter values
     * @return the execution result
     */
    public InstructionExecutionResult runQuery(
            String databaseName,
            String sql,
            String... parameters
    ) throws Exception {

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be null or empty."
            );
        }

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be null or empty."
            );
        }

        return getInstructionRuntimeManager().executeInDatabase(
                sql,
                databaseName,
                parameters
        );
    }


    /**
     * Executes SQL synchronously against the specified database
     * using an explicit timeout.
     *
     * A timeout of zero means wait indefinitely.
     *
     * A timeout does not cancel an instruction that has already
     * been submitted to the execution system.
     *
     * @param databaseName database against which the query executes
     * @param timeoutMillis maximum time to wait for completion
     * @param sql SQL statement
     * @param parameters parameter values
     * @return the execution result
     */
    public InstructionExecutionResult runQuery(
            String databaseName,
            long timeoutMillis,
            String sql,
            String... parameters
    ) throws Exception {

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be null or empty."
            );
        }

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be null or empty."
            );
        }

        if (timeoutMillis < 0) {
            throw new IllegalArgumentException(
                    "Query timeout cannot be negative."
            );
        }

        return getInstructionRuntimeManager().executeInDatabase(
                sql,
                databaseName,
                timeoutMillis,
                parameters
        );
    }
    
    
    /**
    * Executes a database-level SQL command without requiring
    * an existing database context.
    *
    * Currently supported:
    * CREATE DATABASE
    * DROP DATABASE
    *
    * All other operations are rejected by the SQL compiler
    * because they require an explicit database context.
    */
   public InstructionExecutionResult runQuery(
           String sql
   ) throws Exception {

       if (sql == null || sql.isBlank()) {
           throw new IllegalArgumentException(
                   "SQL statement cannot be null or empty."
           );
       }

       return getInstructionRuntimeManager().execute(sql);
   }
}