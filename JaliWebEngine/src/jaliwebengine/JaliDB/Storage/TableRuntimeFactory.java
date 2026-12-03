package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Constraints.ConstraintFileManager;
import jaliwebengine.JaliDB.Constraints.ConstraintFileManager.ConstraintDefinition;
import jaliwebengine.JaliDB.Constraints.ConstraintFileManager.ConstraintType;
import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.ConstraintsTemplates;
import jaliwebengine.JaliDB.Templates.TableTemplates;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;
import jaliwebengine.JaliDB.Storage.TableWriteAheadLog;
import jaliwebengine.JaliDB.Transactions.TableMutationJournal;
import jaliwebengine.JaliDB.Transactions.TableMutationCoordinator;
import java.io.IOException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;


/**
 * Constructs the runtime components belonging to one table.
 *
 * TableTemplates remains the source of schema definitions.
 * ConstraintFileManager stores the live AUTO_INCREMENT sequence state.
 */
public final class TableRuntimeFactory {

    private static final String CONSTRAINT_FILE =
            "constraints.bin";
    private static final String MUTATION_LOG_FILE =
        "table-mutations.wal";

    private TableRuntimeFactory() {
        // Utility class.
    }


    /**
     * Opens a table and reconstructs its runtime components.
     *
     * This method:
     * 1. Validates that all constraints are supported.
     * 2. Opens persistent indexes.
     * 3. Reconstructs runtime constraints.
     * 4. Initializes or restores AUTO_INCREMENT state.
     * 5. Opens binary table storage.
     * 6. Registers DataFile columns.
     *
     * @param table persisted table schema
     * @return initialized table manager
     */
    public static TableManager open(
            TableTemplates table
    ) throws Exception {

        if (table == null) {
            throw new IllegalArgumentException(
                    "TableTemplates cannot be null."
            );
        }

        List<ColumnTemplates> columns =
                table.getColumns();

        List<ConstraintsTemplates> definitions =
                table.getConstraints();

        DirectoryManager tableDirectory =
                table.getTableBaseDir();

        validateSupportedConstraints(definitions);

        TableIndexManager indexes =
                new TableIndexManager(tableDirectory);

        ConstraintManager constraints =
                new ConstraintManager(indexes);

        List<ConstraintDefinition> expectedAutoIncrement =
                registerConstraints(
                        definitions,
                        constraints
                );

        FileManager constraintFile =
                tableDirectory.createInnerFile(
                        CONSTRAINT_FILE
                );

        ConstraintFileManager constraintFileManager =
                new ConstraintFileManager(constraintFile);

        initializeOrRestoreAutoIncrement(
                constraintFile,
                constraintFileManager,
                constraints,
                expectedAutoIncrement
        );

        TableStorage storage =
                new TableStorage(
                        tableDirectory,
                        columns
                );
        
        TableMutationJournal mutationJournal =
        new TableMutationJournal(
                tableDirectory.getPath().resolve(MUTATION_LOG_FILE)
        );

        TableMutationCoordinator mutationCoordinator =
                new TableMutationCoordinator(mutationJournal);

        TableManager manager =
                new TableManager(
                        table.getTableName(),
                        storage,
                        constraints,
                        indexes,
                        constraintFileManager,
                        mutationCoordinator
                );

        try {

            registerDataFileColumns(
                    manager,
                    tableDirectory,
                    columns
            );

            return manager;

        } catch (Exception exception) {

            manager.close();

            throw exception;
        }
    }


    /**
     * Rejects constraints whose runtime enforcement is not
     * currently implemented by ConstraintManager.
     */
    private static void validateSupportedConstraints(
            List<ConstraintsTemplates> definitions
    ) {

        for (ConstraintsTemplates definition : definitions) {

            if (definition == null) {
                throw new IllegalArgumentException(
                        "Table contains a null constraint."
                );
            }

            switch (definition.constraint) {

                case Check:

                    throw new UnsupportedOperationException(
                            "Cannot open table with CHECK constraints "
                                    + "until CHECK expression execution "
                                    + "is integrated."
                    );

                case Related:

                    throw new UnsupportedOperationException(
                            "Cannot open table with RELATED constraints "
                                    + "until relationship enforcement "
                                    + "is implemented."
                    );

                default:
                    break;
            }
        }
    }


    /**
     * Reconstructs runtime constraints and builds the expected
     * persisted AUTO_INCREMENT definitions.
     */
    private static List<ConstraintDefinition> registerConstraints(
            List<ConstraintsTemplates> definitions,
            ConstraintManager manager
    ) throws Exception {

        Map<String, ConstraintsTemplates> identityByColumn =
                new HashMap<>();

        Set<String> primaryKeyColumns =
                new HashSet<>();

        /*
         * First collect IDENTITY definitions.
         * PRIMARY KEY may also define the sequence configuration.
         */
        for (ConstraintsTemplates definition : definitions) {

            if (definition.constraint
                    != ConstraintsTemplates.ConstraintsEnum.AutoIncrement) {

                continue;
            }

            String column = requireSingleColumn(definition);

            String normalized = normalize(column);

            if (identityByColumn.put(normalized, definition) != null) {
                throw new IllegalArgumentException(
                        "Multiple IDENTITY constraints exist for column: "
                                + column
                );
            }
        }

        List<ConstraintDefinition> autoIncrementDefinitions =
                new ArrayList<>();

        /*
         * Register PRIMARY KEY constraints first.
         *
         * The existing ConstraintManager API treats PRIMARY KEY
         * as NOT NULL, UNIQUE, and AUTO_INCREMENT.
         *
         * If an IDENTITY definition also exists on the same column,
         * its configured starting value and increment are used.
         */
        for (ConstraintsTemplates definition : definitions) {

            if (definition.constraint
                    != ConstraintsTemplates.ConstraintsEnum.PrimaryKey) {

                continue;
            }

            String column = requireSingleColumn(definition);

            String normalized = normalize(column);

            if (!primaryKeyColumns.add(normalized)) {
                throw new IllegalArgumentException(
                        "Multiple PRIMARY KEY constraints reference column: "
                                + column
                );
            }

            ConstraintsTemplates identity =
                    identityByColumn.remove(normalized);

            long startingValue =
                    identity == null
                            ? 1L
                            : identity.getStartingIndex();

            long increment =
                    identity == null
                            ? 1L
                            : identity.getCountIndexBy();

            manager.addPrimaryKeyConstraint(
                    column,
                    startingValue,
                    increment
            );

            autoIncrementDefinitions.add(
                    createAutoIncrementDefinition(
                            column,
                            startingValue,
                            increment
                    )
            );
        }

        /*
         * Register standalone IDENTITY constraints.
         */
        for (Map.Entry<String, ConstraintsTemplates> entry
                : identityByColumn.entrySet()) {

            ConstraintsTemplates identity = entry.getValue();

            String column = requireSingleColumn(identity);

            long startingValue =
                    identity.getStartingIndex();

            long increment =
                    identity.getCountIndexBy();

            manager.addAutoIncrementConstraint(
                    column,
                    startingValue,
                    increment
            );

            autoIncrementDefinitions.add(
                    createAutoIncrementDefinition(
                            column,
                            startingValue,
                            increment
                    )
            );
        }

        /*
         * Register remaining NOT NULL and UNIQUE constraints.
         */
        for (ConstraintsTemplates definition : definitions) {

            switch (definition.constraint) {

                case NotNull: {

                    String column = requireSingleColumn(definition);

                    if (!primaryKeyColumns.contains(normalize(column))) {
                        manager.addNotNullConstraint(column);
                    }

                    break;
                }

                case Unique: {

                    List<String> uniqueColumns =
                            getColumnNames(definition);

                    if (uniqueColumns.size() == 1
                            && primaryKeyColumns.contains(
                                    normalize(uniqueColumns.get(0))
                            )) {

                        // PRIMARY KEY already provides uniqueness.
                        break;
                    }

                    if (uniqueColumns.size() == 1) {

                        manager.addUniqueConstraint(
                                uniqueColumns.get(0)
                        );

                    } else {

                        manager.addCompositeUniqueConstraint(
                                uniqueColumns
                        );
                    }

                    break;
                }

                default:
                    break;
            }
        }

        return autoIncrementDefinitions;
    }


    /**
     * Initializes a new sequence file or restores an existing one.
     *
     * A non-empty file must match the schema's AUTO_INCREMENT
     * definitions. Existing sequence values are never reset.
     */
    private static void initializeOrRestoreAutoIncrement(
            FileManager constraintFile,
            ConstraintFileManager constraintFileManager,
            ConstraintManager constraints,
            List<ConstraintDefinition> expectedDefinitions
    ) throws Exception {

        long fileSize = constraintFile.getFileSize();

        if (fileSize == 0) {

            constraintFileManager.saveConstraints(
                    expectedDefinitions
            );

            return;
        }

        List<ConstraintDefinition> persistedDefinitions =
                constraintFileManager.loadConstraints();

        validatePersistedAutoIncrementDefinitions(
                expectedDefinitions,
                persistedDefinitions
        );

        constraintFileManager.restoreAutoIncrementState(
                constraints
        );
    }


    /**
     * Ensures the persisted AUTO_INCREMENT schema matches the
     * current table schema before restoring sequence positions.
     *
     * Other persisted constraint definitions are left untouched.
     */
    private static void validatePersistedAutoIncrementDefinitions(
            List<ConstraintDefinition> expected,
            List<ConstraintDefinition> persisted
    ) throws IOException {

        Map<String, ConstraintDefinition> expectedByColumn =
                new HashMap<>();

        Map<String, ConstraintDefinition> persistedByColumn =
                new HashMap<>();

        for (ConstraintDefinition definition : expected) {

            String column = normalize(
                    definition.getColumns().get(0)
            );

            expectedByColumn.put(column, definition);
        }

        for (ConstraintDefinition definition : persisted) {

            if (definition.getType() != ConstraintType.AUTO_INCREMENT) {
                continue;
            }

            if (definition.getColumns().size() != 1) {
                throw new IOException(
                        "Persisted AUTO_INCREMENT constraint "
                                + "must reference exactly one column."
                );
            }

            String column = normalize(
                    definition.getColumns().get(0)
            );

            if (persistedByColumn.put(column, definition) != null) {
                throw new IOException(
                        "Duplicate persisted AUTO_INCREMENT constraint "
                                + "for column: " + column
                );
            }
        }

        if (!expectedByColumn.keySet().equals(
                persistedByColumn.keySet()
        )) {

            throw new IOException(
                    "Persisted AUTO_INCREMENT definitions do not "
                            + "match the table schema."
            );
        }

        for (String column : expectedByColumn.keySet()) {

            ConstraintDefinition expectedDefinition =
                    expectedByColumn.get(column);

            ConstraintDefinition persistedDefinition =
                    persistedByColumn.get(column);

            if (expectedDefinition.getStartingValue()
                    != persistedDefinition.getStartingValue()
                    || expectedDefinition.getIncrement()
                    != persistedDefinition.getIncrement()) {

                throw new IOException(
                        "Persisted AUTO_INCREMENT configuration "
                                + "does not match the table schema "
                                + "for column: " + column
                );
            }
        }
    }


    /**
     * Registers the separate storage manager for every DataFile column.
     */
    private static void registerDataFileColumns(
            TableManager manager,
            DirectoryManager tableDirectory,
            List<ColumnTemplates> columns
    ) throws Exception {

        for (ColumnTemplates column : columns) {

            if (!column.isVariableLength()) {
                continue;
            }

            DataFileManager dataFileManager =
                    new DataFileManager(
                            tableDirectory,
                            column.getColumnName()
                    );

            manager.registerDataFileColumn(
                    column.getColumnName(),
                    dataFileManager
            );
        }
    }


    private static ConstraintDefinition createAutoIncrementDefinition(
            String column,
            long startingValue,
            long increment
    ) {

        return new ConstraintDefinition(
                ConstraintType.AUTO_INCREMENT,
                java.util.Collections.singletonList(column),
                null,
                null,
                startingValue,
                increment,
                startingValue
        );
    }


    private static String requireSingleColumn(
            ConstraintsTemplates definition
    ) {

        List<ColumnTemplates> columns =
                definition.getColumns();

        if (columns.size() != 1) {
            throw new IllegalArgumentException(
                    definition.constraint.getName()
                            + " requires exactly one column."
            );
        }

        return columns.get(0).getColumnName();
    }


    private static List<String> getColumnNames(
            ConstraintsTemplates definition
    ) {

        List<String> names = new ArrayList<>();

        for (ColumnTemplates column : definition.getColumns()) {
            names.add(column.getColumnName());
        }

        return names;
    }


    private static String normalize(String columnName) {

        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException(
                    "Column name cannot be blank."
            );
        }

        return columnName.trim().toLowerCase(Locale.ROOT);
    }
}