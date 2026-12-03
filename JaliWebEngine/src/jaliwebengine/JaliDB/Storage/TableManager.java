package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliDB.Constraints.ConstraintFileManager;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;

/**
 * Coordinates table storage, constraints, indexes and DataFile columns.
 */
public final class TableManager {

    private final TableStorage storage;
    private final ConstraintManager constraints;
    private final TableIndexManager indexes;
    private final ConstraintFileManager constraintFileManager;  
    private final String tableName;

    /*
     * Normalized DataFile column name -> DataFileManager.
     */
    private final Map<String, DataFileManager> dataFileManagers =
            new LinkedHashMap<>();

    private volatile boolean closed = false;


    /**
     * Creates a table manager using existing table components.
     */
    public TableManager(
            String tableName,
            TableStorage storage,
            ConstraintManager constraints,
            TableIndexManager indexes
    ) {
        this(
                tableName,
                storage,
                constraints,
                indexes,
                null
        );
    }

    public TableManager(
            String tableName,
            TableStorage storage,
            ConstraintManager constraints,
            TableIndexManager indexes,
            ConstraintFileManager constraintFileManager
    ) {

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be blank."
            );
        }

        if (storage == null) {
            throw new IllegalArgumentException(
                    "TableStorage cannot be null."
            );
        }

        if (constraints == null) {
            throw new IllegalArgumentException(
                    "ConstraintManager cannot be null."
            );
        }

        if (indexes == null) {
            throw new IllegalArgumentException(
                    "TableIndexManager cannot be null."
            );
        }

        this.tableName = tableName;
        this.storage = storage;
        this.constraints = constraints;
        this.indexes = indexes;
        this.constraintFileManager = constraintFileManager;
    }


    private void persistAutoIncrementState() throws Exception {

        if (constraintFileManager == null) {
            return;
        }

        constraintFileManager.saveAutoIncrementState(
                constraints
        );
    }
    
    /*
    * Restores the AUTO_INCREMENT sequence state captured
    * before a batch insertion attempt.
    */
   private void restoreAutoIncrementState(
           Map<String, Long> previousState,
           boolean persist
   ) throws Exception {

       for (Map.Entry<String, Long> entry
               : previousState.entrySet()) {

           constraints.restoreAutoIncrementNextValue(
                   entry.getKey(),
                   entry.getValue()
           );
       }

       /*
        * If persistence was attempted, persist the restored
        * state as well.
        */
       if (persist) {
           persistAutoIncrementState();
       }
   }
    
    /**
     * Registers the DataFileManager belonging to a DataFile column.
     *
     * The manager must point to the directory belonging to this table
     * and column.
     */
    public synchronized void registerDataFileColumn(
            String columnName,
            DataFileManager manager
    ) {

        ensureOpen();

        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException(
                    "DataFile column name cannot be blank."
            );
        }

        if (manager == null) {
            throw new IllegalArgumentException(
                    "DataFileManager cannot be null."
            );
        }

        String normalizedName = normalizeColumnName(columnName);

        if (dataFileManagers.containsKey(normalizedName)) {
            throw new IllegalArgumentException(
                    "DataFile column is already registered: "
                            + columnName
            );
        }

        dataFileManagers.put(normalizedName, manager);
    }


    /**
     * Removes a registered DataFile column manager.
     *
     * This does not delete the column directory or its contents.
     */
    public synchronized void unregisterDataFileColumn(
            String columnName
    ) {

        ensureOpen();

        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException(
                    "DataFile column name cannot be blank."
            );
        }

        dataFileManagers.remove(
                normalizeColumnName(columnName)
        );
    }


    /**
     * Inserts a normal record without supplying new DataFile contents.
     *
     * Registered DataFile columns must contain null values when using
     * this method. Use insertWithDataFiles() to insert file contents.
     */
    public synchronized long insert(
        Map<String, String> values
    ) throws Exception {

        ensureOpen();

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        validateNoUnresolvedDataFiles(values);

        Map<String, String> preparedValues =
                constraints.prepareInsert(values);
        persistAutoIncrementState();
        DatabaseRecord record =
                new DatabaseRecord(preparedValues);

        /*
         * Reserve the expected physical ID and register its unique
         * index entries BEFORE writing the record.
         *
         * Synchronizing on storage prevents another caller using the
         * same TableStorage instance from changing the next record ID
         * between the count and the insert.
         */
        synchronized (storage) {

            long expectedRecordId = storage.getRecordCount();

            constraints.indexInsertedRecord(
                    preparedValues,
                    expectedRecordId
            );

            try {

                long actualRecordId = storage.insert(record);

                if (actualRecordId != expectedRecordId) {

                    throw new IllegalStateException(
                            "Storage returned an unexpected record ID. "
                            + "Expected: " + expectedRecordId
                            + ", actual: " + actualRecordId
                    );
                }

                return actualRecordId;

            } catch (Exception exception) {

                /*
                 * Storage insertion failed. Remove the index entries
                 * registered before the attempted write.
                 */
                try {

                    constraints.removeRecord(
                            preparedValues,
                            expectedRecordId
                    );

                } catch (Exception rollbackException) {

                    exception.addSuppressed(rollbackException);
                }

                throw exception;
            }
        }
    }

    /**
    * Inserts multiple normal records as one storage batch.
    *
    * Registered DataFile columns must contain null values.
    * Use the DataFile insertion methods for records containing
    * external file contents.
    *
    * Auto-increment state is persisted once for the batch.
    * Unique indexes are registered before the physical batch write.
    *
    * If validation, index registration, or storage insertion fails,
    * previously registered indexes and auto-increment state
    * are rolled back.
    *
    * @param records records to insert
    * @return physical record IDs in input order
    */
    public synchronized List<Long> insertBatch(
            List<Map<String, String>> records
    ) throws Exception {

        ensureOpen();

        if (records == null) {
            throw new IllegalArgumentException(
                    "Records cannot be null."
            );
        }

        if (records.isEmpty()) {
            return List.of();
        }

        /*
         * Snapshot the input so the caller cannot change the
         * collection structure while the batch is being prepared.
         */
        List<Map<String, String>> inputSnapshot =
                new ArrayList<>();

        for (Map<String, String> values : records) {

            if (values == null) {
                throw new IllegalArgumentException(
                        "A batch record cannot be null."
                );
            }

            inputSnapshot.add(
                    new LinkedHashMap<>(values)
            );
        }

        for (Map<String, String> values : inputSnapshot) {
            validateNoUnresolvedDataFiles(values);
        }

        /*
         * Preserve the AUTO_INCREMENT state so failed batches
         * do not consume sequence values.
         */
        Map<String, Long> autoIncrementSnapshot =
                constraints.getAutoIncrementNextValues();

        boolean sequencePersistenceAttempted = false;
        boolean indexesRegistered = false;
        boolean storageWritten = false;

        List<Map<String, String>> preparedRecords =
                new ArrayList<>();

        List<DatabaseRecord> databaseRecords =
                new ArrayList<>();

        List<Long> expectedRecordIds =
                new ArrayList<>();

        try {

            /*
             * The storage lock protects record ID allocation and
             * prevents another writer from changing the next ID
             * while this batch is being committed.
             */
            synchronized (storage) {

                long firstRecordId = storage.getRecordCount();

                /*
                 * Prepare and validate every record.
                 */
                for (Map<String, String> values : inputSnapshot) {

                    Map<String, String> prepared =
                            constraints.prepareInsert(values);

                    preparedRecords.add(prepared);

                    databaseRecords.add(
                            new DatabaseRecord(prepared)
                    );
                }

                /*
                 * Persist sequence state once for the entire batch.
                 */
                sequencePersistenceAttempted = true;
                persistAutoIncrementState();

                /*
                 * Calculate the expected physical record IDs.
                 */
                for (int i = 0; i < preparedRecords.size(); i++) {

                    expectedRecordIds.add(
                            Math.addExact(firstRecordId, i)
                    );
                }

                /*
                 * Register all UNIQUE associations through the
                 * new ConstraintManager batch operation.
                 */
                constraints.indexInsertedRecords(
                        preparedRecords,
                        expectedRecordIds
                );

                indexesRegistered = true;

                /*
                 * Append all physical records using one storage batch.
                 */
                List<Long> actualRecordIds =
                        storage.insertBatch(databaseRecords);

                storageWritten = true;

                /*
                 * Verify that storage assigned the IDs we reserved.
                 */
                if (!expectedRecordIds.equals(actualRecordIds)) {

                    throw new IllegalStateException(
                            "Batch storage returned unexpected record IDs. "
                            + "Expected: " + expectedRecordIds
                            + ", actual: " + actualRecordIds
                    );
                }

                return List.copyOf(actualRecordIds);
            }

        } catch (Exception exception) {

            /*
             * If physical storage has not committed, remove the
             * index associations registered for this batch.
             */
            if (indexesRegistered && !storageWritten) {

                for (int i = 0; i < preparedRecords.size(); i++) {

                    try {

                        constraints.removeRecord(
                                preparedRecords.get(i),
                                expectedRecordIds.get(i)
                        );

                    } catch (Exception rollbackException) {

                        exception.addSuppressed(
                                rollbackException
                        );
                    }
                }
            }

            /*
             * Restore AUTO_INCREMENT only if storage did not commit.
             */
            if (!storageWritten) {

                try {

                    restoreAutoIncrementState(
                            autoIncrementSnapshot,
                            sequencePersistenceAttempted
                    );

                } catch (Exception rollbackException) {

                    exception.addSuppressed(
                            rollbackException
                    );
                }
            }

            throw exception;
        }
    }
    /**
     * Inserts a record containing normal values and DataFile contents.
     *
     * Normal values are supplied as String values.
     * DataFile contents are supplied as byte arrays.
     *
     * DataFile contents are stored separately. Their generated
     * references are placed inside the table record.
     */
    public synchronized long insertWithDataFiles(
            Map<String, String> values,
            Map<String, byte[]> fileContents
    ) throws Exception {

        ensureOpen();

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        if (fileContents == null) {
            throw new IllegalArgumentException(
                    "DataFile contents cannot be null."
            );
        }

        Map<String, byte[]> normalizedFiles =
                normalizeFileContents(fileContents);

        Map<String, String> preparedValues =
                new LinkedHashMap<>(values);

        validateRegisteredFileColumns(
                preparedValues,
                normalizedFiles
        );

        /*
         * Store the external files first.
         * Keep track of generated references so they can be removed
         * if the table record itself cannot be inserted.
         */
        Map<String, String> generatedReferences =
                new LinkedHashMap<>();

        try {

            for (Map.Entry<String, byte[]> entry
                    : normalizedFiles.entrySet()) {

                String columnName = entry.getKey();

                DataFileManager manager =
                        dataFileManagers.get(columnName);

                String reference = manager.store(
                        entry.getValue().clone()
                );

                generatedReferences.put(
                        columnName,
                        reference
                );

                putColumnValue(
                        preparedValues,
                        columnName,
                        reference
                );
            }

        } catch (Exception exception) {

            cleanupDataFiles(
                    generatedReferences,
                    exception
            );

            throw exception;
        }

        /*
         * Prepare and validate the record after the references
         * have been generated.
         */
        Map<String, String> finalValues;

        try {

            finalValues = constraints.prepareInsert(
                    preparedValues
            );
            persistAutoIncrementState();
            DatabaseRecord record =
                    new DatabaseRecord(finalValues);

            long recordId = storage.insert(record);

            try {

                constraints.indexInsertedRecord(
                        finalValues,
                        recordId
                );

            } catch (Exception exception) {

                /*
                 * The record exists in storage.
                 * Do not delete its DataFiles because they are
                 * still referenced by that stored record.
                 */
                throw new Exception(
                        "Record was stored, but constraint index "
                                + "registration failed. Record ID: "
                                + recordId,
                        exception
                );
            }

            return recordId;

        } catch (Exception exception) {

            /*
             * If storage insertion failed, the generated files
             * are no longer needed.
             *
             * If storage succeeded and index registration failed,
             * preserve the files because the record references them.
             */
            if (!(exception.getMessage() != null
                    && exception.getMessage().contains(
                            "Record was stored"
                    ))) {

                cleanupDataFiles(
                        generatedReferences,
                        exception
                );
            }

            throw exception;
        }
    }


    /**
     * Retrieves a record by its physical record ID.
     *
     * DataFile columns contain their stored reference identifiers.
     */
    public synchronized DatabaseRecord getRecord(
            long recordId
    ) throws Exception {

        ensureOpen();

        validateRecordId(recordId);

        return storage.getRecord(recordId);
    }


    /**
     * Retrieves a record and resolves all registered DataFile
     * references into their actual byte contents.
     */
    public synchronized RecordWithDataFiles getRecordWithDataFiles(
            long recordId
    ) throws Exception {

        ensureOpen();

        validateRecordId(recordId);

        DatabaseRecord record =
                storage.getRecord(recordId);

        if (record == null) {
            return null;
        }

        Map<String, byte[]> resolvedFiles =
                new LinkedHashMap<>();

        for (Map.Entry<String, DataFileManager> entry
                : dataFileManagers.entrySet()) {

            String columnName = entry.getKey();

            String reference =
                    record.getValue(columnName);

            if (reference == null) {
                continue;
            }

            byte[] contents = entry.getValue().read(reference);

            resolvedFiles.put(
                    columnName,
                    contents
            );
        }

        return new RecordWithDataFiles(
                record,
                resolvedFiles
        );
    }


    /**
     * Updates an existing record.
     *
     * The supplied map represents the complete replacement record,
     * not a partial set of changed columns.
     */
    public synchronized void update(
            long recordId,
            Map<String, String> newValues
    ) throws Exception {

        ensureOpen();

        validateRecordId(recordId);

        if (newValues == null) {
            throw new IllegalArgumentException(
                    "New record values cannot be null."
            );
        }

        validateNoUnresolvedDataFiles(newValues);

        DatabaseRecord oldRecord =
                storage.getRecord(recordId);

        if (oldRecord == null) {
            throw new IllegalArgumentException(
                    "Record does not exist: " + recordId
            );
        }

        Map<String, String> preparedValues =
                constraints.prepareInsert(newValues);
        persistAutoIncrementState();
        DatabaseRecord replacement =
                new DatabaseRecord(preparedValues);

        Map<String, String> oldValues =
                oldRecord.getValues();

        /*
         * Remove the old index entries first. This allows an update
         * to retain its own UNIQUE values without conflicting with
         * its existing index entries.
         */
        constraints.removeRecord(
                oldValues,
                recordId
        );

        /*
         * Register the replacement values before modifying storage.
         * If a UNIQUE constraint fails, restore the old indexes.
         */
        try {

            constraints.indexInsertedRecord(
                    preparedValues,
                    recordId
            );

        } catch (Exception exception) {

            try {

                constraints.indexInsertedRecord(
                        oldValues,
                        recordId
                );

            } catch (Exception rollbackException) {

                exception.addSuppressed(rollbackException);
            }

            throw exception;
        }

        /*
         * The new indexes are valid. Now update the physical record.
         */
        try {

            storage.update(
                    recordId,
                    replacement
            );

        } catch (Exception exception) {

            /*
             * Storage update failed. Restore the original index state.
             */
            try {

                constraints.removeRecord(
                        preparedValues,
                        recordId
                );

                constraints.indexInsertedRecord(
                        oldValues,
                        recordId
                );

            } catch (Exception rollbackException) {

                exception.addSuppressed(rollbackException);
            }

            throw exception;
        }
    }


    /**
     * Returns the number of physical records in the table.
     */
    public synchronized long getRecordCount()
            throws Exception {

        ensureOpen();

        return storage.getRecordCount();
    }


    /**
     * Returns the size of one serialized record in bytes.
     */
    public synchronized int getRecordSize()
            throws Exception {

        ensureOpen();

        return storage.getRecordSize();
    }


    /**
     * Removes all records from the table.
     *
     * This is a physical truncate operation.
     * It is not a soft delete.
     *
     * DataFile contents are also deleted.
     */
    public synchronized void truncate()
            throws Exception {

        ensureOpen();

        /*
         * Read existing records and delete their external files
         * before truncating the record storage.
         */
        long recordCount = storage.getRecordCount();

        for (long recordId = 0; recordId < recordCount; recordId++) {

            DatabaseRecord record =
                    storage.getRecord(recordId);

            if (record == null) {
                continue;
            }

            for (Map.Entry<String, DataFileManager> entry
                    : dataFileManagers.entrySet()) {

                String reference =
                        record.getValue(entry.getKey());

                if (reference != null
                        && entry.getValue().exists(reference)) {

                    entry.getValue().delete(reference);
                }
            }
        }

        storage.truncate();

        indexes.getIndexManager().clearAll();
    }


    /**
     * Searches an index by key.
     */
    public synchronized Set<Long> searchIndex(
            String indexName,
            String key
    ) throws Exception {

        ensureOpen();

        if (indexName == null || indexName.isBlank()) {
            throw new IllegalArgumentException(
                    "Index name cannot be blank."
            );
        }

        return indexes.search(indexName, key);
    }


    /**
     * Performs a range search using an index.
     *
     * Hash indexes do not support range searches.
     */
    public synchronized Set<Long> rangeSearchIndex(
            String indexName,
            String lowerBound,
            boolean includeLower,
            String upperBound,
            boolean includeUpper
    ) throws Exception {

        ensureOpen();

        return indexes.rangeSearch(
                indexName,
                lowerBound,
                includeLower,
                upperBound,
                includeUpper
        );
    }


    /**
     * Returns registered DataFile column names.
     */
    public synchronized Set<String> getDataFileColumnNames() {

        ensureOpen();

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(dataFileManagers.keySet())
        );
    }


    /**
     * Returns the table name.
     */
    public String getTableName() {
        return tableName;
    }


    /**
     * Provides access to the underlying storage component.
     */
    public TableStorage getStorage() {
        ensureOpen();

        return storage;
    }


    /**
     * Provides access to the constraint manager.
     */
    public ConstraintManager getConstraintManager() {
        ensureOpen();

        return constraints;
    }


    /**
     * Provides access to the table index manager.
     */
    public TableIndexManager getIndexManager() {
        ensureOpen();

        return indexes;
    }


    /**
     * Closes this manager.
     *
     * Does not delete table data or close shared components.
     */
    public synchronized void close() {
        closed = true;
    }


    /**
     * Checks whether this manager is closed.
     */
    public boolean isClosed() {
        return closed;
    }


    private void validateRecordId(long recordId) {

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }
    }


    private String normalizeColumnName(String columnName) {

        return columnName.toLowerCase(Locale.ROOT);
    }


    private void validateNoUnresolvedDataFiles(
            Map<String, String> values
    ) {

        for (String columnName : dataFileManagers.keySet()) {

            String value = getColumnValue(
                    values,
                    columnName
            );

            if (value != null) {
                throw new IllegalArgumentException(
                        "DataFile column '" + columnName
                                + "' requires file contents. "
                                + "Use insertWithDataFiles() instead."
                );
            }
        }
    }


    private void validateRegisteredFileColumns(
            Map<String, String> values,
            Map<String, byte[]> fileContents
    ) {

        for (String columnName : fileContents.keySet()) {

            if (!dataFileManagers.containsKey(columnName)) {
                throw new IllegalArgumentException(
                        "No DataFileManager registered for column: "
                                + columnName
                );
            }
        }

        for (String columnName : dataFileManagers.keySet()) {

            String value = getColumnValue(
                    values,
                    columnName
            );

            boolean hasFileContents =
                    fileContents.containsKey(columnName);

            if (hasFileContents && value != null) {
                throw new IllegalArgumentException(
                        "Do not provide both a DataFile reference "
                                + "and file contents for column: "
                                + columnName
                );
            }

            if (!hasFileContents && value != null) {
                throw new IllegalArgumentException(
                        "DataFile column '" + columnName
                                + "' requires file contents, not "
                                + "a manually supplied reference."
                );
            }
        }
    }


    private Map<String, byte[]> normalizeFileContents(
            Map<String, byte[]> fileContents
    ) {

        Map<String, byte[]> normalized =
                new LinkedHashMap<>();

        for (Map.Entry<String, byte[]> entry
                : fileContents.entrySet()) {

            String columnName = entry.getKey();

            if (columnName == null || columnName.isBlank()) {
                throw new IllegalArgumentException(
                        "DataFile column name cannot be blank."
                );
            }

            byte[] contents = entry.getValue();

            if (contents == null) {
                throw new IllegalArgumentException(
                        "DataFile contents cannot be null for column: "
                                + columnName
                );
            }

            String normalizedName =
                    normalizeColumnName(columnName);

            if (normalized.containsKey(normalizedName)) {
                throw new IllegalArgumentException(
                        "Duplicate DataFile column: " + columnName
                );
            }

            normalized.put(
                    normalizedName,
                    contents.clone()
            );
        }

        return normalized;
    }


    private String getColumnValue(
            Map<String, String> values,
            String normalizedColumnName
    ) {

        for (Map.Entry<String, String> entry
                : values.entrySet()) {

            if (entry.getKey() != null
                    && normalizeColumnName(entry.getKey())
                    .equals(normalizedColumnName)) {

                return entry.getValue();
            }
        }

        return null;
    }


    private void putColumnValue(
            Map<String, String> values,
            String normalizedColumnName,
            String value
    ) {

        String existingKey = null;

        for (String key : values.keySet()) {

            if (key != null
                    && normalizeColumnName(key)
                    .equals(normalizedColumnName)) {

                existingKey = key;
                break;
            }
        }

        if (existingKey != null) {
            values.put(existingKey, value);
        } else {
            values.put(normalizedColumnName, value);
        }
    }


    /**
     * Attempts to delete generated DataFiles after a failed insert.
     * Cleanup failures are attached to the original exception.
     */
    private void cleanupDataFiles(
            Map<String, String> generatedReferences,
            Exception originalException
    ) {

        for (Map.Entry<String, String> entry
                : generatedReferences.entrySet()) {

            try {

                DataFileManager manager =
                        dataFileManagers.get(entry.getKey());

                if (manager != null) {
                    manager.delete(entry.getValue());
                }

            } catch (Exception cleanupException) {

                originalException.addSuppressed(
                        cleanupException
                );
            }
        }
    }


    private void ensureOpen() {

        if (closed) {
            throw new IllegalStateException(
                    "TableManager is closed: " + tableName
            );
        }
    }


    /**
     * Contains a database record and its resolved DataFile contents.
     *
     * The DatabaseRecord retains its DataFile reference identifiers.
     */
    public static final class RecordWithDataFiles {

        private final DatabaseRecord record;
        private final Map<String, byte[]> fileContents;


        private RecordWithDataFiles(
                DatabaseRecord record,
                Map<String, byte[]> fileContents
        ) {

            this.record = record;

            Map<String, byte[]> copy =
                    new LinkedHashMap<>();

            for (Map.Entry<String, byte[]> entry
                    : fileContents.entrySet()) {

                copy.put(
                        entry.getKey(),
                        entry.getValue().clone()
                );
            }

            this.fileContents =
                    Collections.unmodifiableMap(copy);
        }


        public DatabaseRecord getRecord() {
            return record;
        }


        /**
         * Returns a defensive copy of all resolved DataFile contents.
         */
        public Map<String, byte[]> getFileContents() {

            Map<String, byte[]> copy =
                    new LinkedHashMap<>();

            for (Map.Entry<String, byte[]> entry
                    : fileContents.entrySet()) {

                copy.put(
                        entry.getKey(),
                        entry.getValue().clone()
                );
            }

            return Collections.unmodifiableMap(copy);
        }


        /**
         * Returns the resolved contents of one DataFile column.
         */
        public byte[] getFileContents(String columnName) {

            if (columnName == null) {
                return null;
            }

            byte[] contents = fileContents.get(
                    columnName.toLowerCase(Locale.ROOT)
            );

            return contents == null
                    ? null
                    : contents.clone();
        }
    }
}