package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class JaliDBMainEngine {

    private final Path storagePath;

    private DirectoryManager mainDirectory;
    private final ArrayList<DataBaseTemplates> databases;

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
            throw new IllegalStateException("JaliDB is already initialized.");
        }

        mainDirectory = new DirectoryManager(storagePath);

        // Create system files if they do not exist.
        mainDirectory.createInnerFile("JaliDB_Config.bin");
        mainDirectory.createInnerFile("JaliDB_dataBaseList.bin");

        loadDatabases();

        initialized = true;
    }

    public synchronized void shutdown() {

        if (!initialized) {
            return;
        }

        // Future:
        // 1. Stop accepting new queries.
        // 2. Finish or safely suspend running instructions.
        // 3. Flush storage buffers.
        // 4. Stop worker threads.
        // 5. Close storage resources.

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

        // Delete the database directory first.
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
}