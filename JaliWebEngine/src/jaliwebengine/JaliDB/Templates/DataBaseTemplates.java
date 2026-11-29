package jaliwebengine.JaliDB.Templates;

import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class DataBaseTemplates {

    private final String databaseName;
    private final DirectoryManager databaseDirectory;
    private final ArrayList<TableTemplates> tables;

    private final FileManager tableListFile;

    // Tracks both loaded and persisted table names.
    private final Set<String> tableNames;

    public DataBaseTemplates(
            String databaseName,
            DirectoryManager mainDirectory
    ) throws Exception {

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be empty."
            );
        }

        if (mainDirectory == null) {
            throw new IllegalArgumentException(
                    "Main directory cannot be null."
            );
        }

        this.databaseName = databaseName;
        this.tables = new ArrayList<>();
        this.tableNames = new LinkedHashSet<>();

        this.databaseDirectory =
                mainDirectory.createInnerDir(databaseName);

        this.tableListFile =
                databaseDirectory.createInnerFile("tableList.bin");

        // Load persisted names first.
        loadTableNames();

        // Reconstruct all persisted tables.
        loadTablesFromDisk();
    }

    // --------------------------------------------------
    // DATABASE INFORMATION
    // --------------------------------------------------

    public String getDBName() {
        return databaseName;
    }

    public DirectoryManager getDatabaseDirectory() {
        return databaseDirectory;
    }

    public synchronized List<TableTemplates> getTables() {

        return Collections.unmodifiableList(
                new ArrayList<>(tables)
        );
    }

    public synchronized List<String> getTableNames() {

        return Collections.unmodifiableList(
                new ArrayList<>(tableNames)
        );
    }

    // --------------------------------------------------
    // TABLE CREATION
    // --------------------------------------------------

    public synchronized TableTemplates createTable(
            String tableName,
            List<ColumnTemplates> columns,
            List<ConstraintsTemplates> constraints
    ) throws Exception {

        validateTableName(tableName);

        if (columns == null || constraints == null) {
            throw new IllegalArgumentException(
                    "Columns and constraints cannot be null."
            );
        }

        String normalizedName = normalizeName(tableName);

        if (tableNames.contains(normalizedName)) {
            throw new IllegalArgumentException(
                    "Table already exists: " + tableName
            );
        }

        // Prevent accidentally overwriting an existing directory.
        if (databaseDirectory.getDir(tableName) != null) {
            throw new IllegalStateException(
                    "A table directory already exists for: " + tableName
            );
        }

        TableTemplates newTable = null;

        try {

            newTable = new TableTemplates(
                    tableName,
                    new ArrayList<>(columns),
                    databaseDirectory,
                    new ArrayList<>(constraints)
            );

            tables.add(newTable);
            tableNames.add(normalizedName);

            // Persist the updated table list.
            saveTableList();

            return newTable;

        } catch (Exception exception) {

            if (newTable != null) {
                tables.remove(newTable);
            }

            tableNames.remove(normalizedName);

            // Clean up a partially created table directory.
            try {

                DirectoryManager createdDirectory =
                        databaseDirectory.getDir(tableName);

                if (createdDirectory != null) {
                    createdDirectory.deleteDir();
                }

            } catch (Exception cleanupException) {
                exception.addSuppressed(cleanupException);
            }

            // Restore the previous persistent table list.
            try {
                saveTableList();
            } catch (Exception persistenceException) {
                exception.addSuppressed(persistenceException);
            }

            throw exception;
        }
    }

    // --------------------------------------------------
    // TABLE LOADING
    // --------------------------------------------------

    private void loadTablesFromDisk() throws Exception {

        tables.clear();

        for (String normalizedName : tableNames) {

            DirectoryManager tableDirectory =
                    databaseDirectory.getDir(normalizedName);

            if (tableDirectory == null) {
                throw new IOException(
                        "Table is listed in database metadata, "
                        + "but its directory is missing: "
                        + normalizedName
                );
            }

            // Use the directory's original name.
            // The table metadata may preserve its original capitalization.
            String actualTableName =
                    tableDirectory.getDirectoryName();

            TableTemplates loadedTable =
                    TableTemplates.loadFromDisk(
                            actualTableName,
                            databaseDirectory
                    );

            if (!normalizeName(loadedTable.getTableName())
                    .equals(normalizedName)) {

                throw new IOException(
                        "Loaded table name does not match its "
                        + "database metadata entry: "
                        + normalizedName
                );
            }

            tables.add(loadedTable);
        }
    }

    // --------------------------------------------------
    // TABLE RETRIEVAL
    // --------------------------------------------------

    public synchronized TableTemplates getTable(
            String tableName
    ) {

        validateTableName(tableName);

        String normalizedName = normalizeName(tableName);

        if (!tableNames.contains(normalizedName)) {
            throw new IllegalArgumentException(
                    "Table does not exist: " + tableName
            );
        }

        for (TableTemplates table : tables) {

            if (normalizeName(table.getTableName())
                    .equals(normalizedName)) {

                return table;
            }
        }

        // This should not happen after successful initialization.
        throw new IllegalStateException(
                "Table is registered but not loaded into memory: "
                + tableName
        );
    }

    public synchronized boolean hasTable(String tableName) {

        validateTableName(tableName);

        return tableNames.contains(normalizeName(tableName));
    }

    public synchronized boolean isTableLoaded(String tableName) {

        validateTableName(tableName);

        String normalizedName = normalizeName(tableName);

        for (TableTemplates table : tables) {

            if (normalizeName(table.getTableName())
                    .equals(normalizedName)) {

                return true;
            }
        }

        return false;
    }

    // --------------------------------------------------
    // TABLE DELETION
    // --------------------------------------------------

    public synchronized void dropTable(
            String tableName
    ) throws Exception {

        validateTableName(tableName);

        String normalizedName = normalizeName(tableName);

        if (!tableNames.contains(normalizedName)) {
            throw new IllegalArgumentException(
                    "Table does not exist: " + tableName
            );
        }

        // Tables are now loaded during initialization.
        TableTemplates table = getTable(tableName);

        // Remove from memory.
        tables.remove(table);
        tableNames.remove(normalizedName);

        try {

            // Persist metadata removal first.
            saveTableList();

        } catch (Exception exception) {

            // Restore memory if persistence fails.
            tables.add(table);
            tableNames.add(normalizedName);

            throw exception;
        }

        // Metadata removal succeeded.
        // Now remove the physical table directory.
        try {

            table.getTableBaseDir().deleteDir();

        } catch (Exception exception) {

            throw new Exception(
                    "Table was removed from database metadata, "
                    + "but its physical directory could not be deleted: "
                    + tableName,
                    exception
            );
        }
    }

    // --------------------------------------------------
    // TABLE LIST PERSISTENCE
    // --------------------------------------------------

    private void loadTableNames() throws Exception {

        tableNames.clear();

        List<String> savedNames =
                tableListFile.readAllLines();

        for (String savedName : savedNames) {

            String name = savedName.strip();

            if (name.isEmpty()) {
                continue;
            }

            validateTableName(name);

            String normalizedName = normalizeName(name);

            if (!tableNames.add(normalizedName)) {
                throw new IllegalStateException(
                        "Duplicate table name in persistent metadata: "
                        + name
                );
            }
        }
    }

    private void saveTableList() throws Exception {

        StringBuilder content = new StringBuilder();

        for (String tableName : tableNames) {

            content.append(tableName)
                   .append(System.lineSeparator());
        }

        tableListFile.overwriteAllText(content.toString());

        // Force updated metadata to storage.
        tableListFile.force(true);
    }

    // --------------------------------------------------
    // VALIDATION
    // --------------------------------------------------

    private void validateTableName(String tableName) {

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be empty."
            );
        }

        if (tableName.equals(".")
                || tableName.equals("..")
                || tableName.contains("/")
                || tableName.contains("\\")
                || tableName.contains(":")) {

            throw new IllegalArgumentException(
                    "Invalid table name: " + tableName
            );
        }
    }

    private String normalizeName(String name) {

        return name.trim().toLowerCase(Locale.ROOT);
    }

    // --------------------------------------------------
    // DATABASE MANAGEMENT
    // --------------------------------------------------

    public synchronized void dropDB() throws Exception {

        databaseDirectory.deleteDir();

        tables.clear();
        tableNames.clear();
    }
}