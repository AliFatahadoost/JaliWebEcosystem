package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliDB.Constraints.ConstraintFileManager;
import jaliwebengine.JaliDB.Transactions.TableMutationCoordinator;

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

    private static final int UPDATE_READ_BATCH_SIZE = 256;

    private final TableStorage storage;
    private final ConstraintManager constraints;
    private final TableIndexManager indexes;
    private final ConstraintFileManager constraintFileManager;
    private final String tableName;
    private final TableMutationCoordinator mutationCoordinator;
    
    /*
     * Normalized DataFile column name -> DataFileManager.
     */
    private final Map<String, DataFileManager> dataFileManagers =
            new LinkedHashMap<>();

    private volatile boolean closed = false;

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
                null,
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
        this(
                tableName,
                storage,
                constraints,
                indexes,
                constraintFileManager,
                null
        );
    }

    public TableManager(
            String tableName,
            TableStorage storage,
            ConstraintManager constraints,
            TableIndexManager indexes,
            ConstraintFileManager constraintFileManager,
            TableMutationCoordinator mutationCoordinator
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
        this.mutationCoordinator = mutationCoordinator;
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
     * Restores the AUTO_INCREMENT state captured before an operation.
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

        if (persist) {
            persistAutoIncrementState();
        }
    }

    /**
     * Registers the DataFileManager belonging to a DataFile column.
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

            synchronized (storage) {

                long firstRecordId = storage.getRecordCount();

                for (Map<String, String> values : inputSnapshot) {

                    Map<String, String> prepared =
                            constraints.prepareInsert(values);

                    preparedRecords.add(prepared);

                    databaseRecords.add(
                            new DatabaseRecord(prepared)
                    );
                }

                sequencePersistenceAttempted = true;
                persistAutoIncrementState();

                for (int i = 0; i < preparedRecords.size(); i++) {

                    expectedRecordIds.add(
                            Math.addExact(firstRecordId, i)
                    );
                }

                constraints.indexInsertedRecords(
                        preparedRecords,
                        expectedRecordIds
                );

                indexesRegistered = true;

                List<Long> actualRecordIds =
                        storage.insertBatch(databaseRecords);

                storageWritten = true;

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

            if (indexesRegistered && !storageWritten) {

                try {

                    constraints.removeRecordsBatch(
                            preparedRecords,
                            expectedRecordIds
                    );

                } catch (Exception rollbackException) {

                    exception.addSuppressed(rollbackException);
                }
            }

            if (!storageWritten) {

                try {

                    restoreAutoIncrementState(
                            autoIncrementSnapshot,
                            sequencePersistenceAttempted
                    );

                } catch (Exception rollbackException) {

                    exception.addSuppressed(rollbackException);
                }
            }

            throw exception;
        }
    }

    /**
     * Inserts a record containing normal values and DataFile contents.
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

        try {

            Map<String, String> finalValues =
                    constraints.prepareInsert(preparedValues);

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

                throw new Exception(
                        "Record was stored, but constraint index "
                                + "registration failed. Record ID: "
                                + recordId,
                        exception
                );
            }

            return recordId;

        } catch (Exception exception) {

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
     */
    public synchronized DatabaseRecord getRecord(
            long recordId
    ) throws Exception {

        ensureOpen();
        validateRecordId(recordId);

        return storage.getRecord(recordId);
    }

    /**
     * Retrieves a contiguous range of records by physical record ID.
     *
     * Records are returned in ascending record-ID order.
     * The method returns up to maximumRecords records.
     *
     * This method retrieves stored records only. It does not resolve
     * DataFile references or filter soft-deleted records.
     */
    public synchronized List<DatabaseRecord> getRecords(
            long startRecordId,
            int maximumRecords
    ) throws Exception {

        ensureOpen();

        if (startRecordId < 0) {
            throw new IllegalArgumentException(
                    "Starting record ID cannot be negative."
            );
        }

        if (maximumRecords < 0) {
            throw new IllegalArgumentException(
                    "Maximum records cannot be negative."
            );
        }

        return storage.getRecords(
                startRecordId,
                maximumRecords
        );
    }

    /**
     * Retrieves a record and resolves its DataFile references.
     */
    public synchronized RecordWithDataFiles getRecordWithDataFiles(
            long recordId
    ) throws Exception {

        ensureOpen();
        validateRecordId(recordId);

        DatabaseRecord record = storage.getRecord(recordId);

        if (record == null) {
            return null;
        }

        Map<String, byte[]> resolvedFiles =
                new LinkedHashMap<>();

        for (Map.Entry<String, DataFileManager> entry
                : dataFileManagers.entrySet()) {

            String columnName = entry.getKey();

            String reference = record.getValue(columnName);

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
     * The supplied map represents the complete replacement record.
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

        constraints.removeRecord(
                oldValues,
                recordId
        );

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

        try {

            storage.update(
                    recordId,
                    replacement
            );

        } catch (Exception exception) {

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
     * Updates multiple existing records using batched index and storage I/O.
     *
     * The supplied maps must contain complete replacement records.
     * Record IDs are preserved.
     */
    public synchronized void updateBatch(
            Map<Long, Map<String, String>> updates
    ) throws Exception {

        ensureOpen();

        if (updates == null) {
            throw new IllegalArgumentException(
                    "Updates cannot be null."
            );
        }

        if (updates.isEmpty()) {
            return;
        }

        /*
         * Snapshot the input to prevent caller-side mutation
         * during the update operation.
         */
        Map<Long, Map<String, String>> inputSnapshot =
                new LinkedHashMap<>();

        for (Map.Entry<Long, Map<String, String>> entry
                : updates.entrySet()) {

            Long recordId = entry.getKey();
            Map<String, String> values = entry.getValue();

            if (recordId == null || recordId < 0) {
                throw new IllegalArgumentException(
                        "Update contains an invalid record ID."
                );
            }

            if (values == null) {
                throw new IllegalArgumentException(
                        "Replacement values cannot be null."
                );
            }

            inputSnapshot.put(
                    recordId,
                    new LinkedHashMap<>(values)
            );
        }

        for (Map<String, String> values : inputSnapshot.values()) {
            validateNoUnresolvedDataFiles(values);
        }

        Map<String, Long> autoIncrementSnapshot =
                constraints.getAutoIncrementNextValues();

        boolean sequencePersistenceAttempted = false;
        boolean oldIndexesRemoved = false;
        boolean newIndexesRegistered = false;
        boolean storageWritten = false;

        List<Long> recordIds =
                new ArrayList<>(inputSnapshot.keySet());

        List<Map<String, String>> oldRecords =
                new ArrayList<>();

        List<Map<String, String>> preparedRecords =
                new ArrayList<>();

        Map<Long, DatabaseRecord> physicalUpdates =
                new LinkedHashMap<>();

        try {

            synchronized (storage) {

                /*
                 * Sort record IDs so nearby IDs can be retrieved
                 * together using contiguous storage reads.
                 */
                List<Long> sortedRecordIds =
                        new ArrayList<>(recordIds);

                Collections.sort(sortedRecordIds);

                /*
                 * Store original records by their physical record ID.
                 */
                Map<Long, Map<String, String>> oldRecordsById =
                        new LinkedHashMap<>();

                int windowStartIndex = 0;

                while (windowStartIndex < sortedRecordIds.size()) {

                    long windowStartRecordId =
                            sortedRecordIds.get(windowStartIndex);

                    int windowEndIndex =
                            windowStartIndex + 1;

                    /*
                     * Group nearby IDs into a maximum 256-record
                     * contiguous read window.
                     */
                    while (windowEndIndex < sortedRecordIds.size()) {

                        long candidateRecordId =
                                sortedRecordIds.get(windowEndIndex);

                        long recordDistance =
                                candidateRecordId - windowStartRecordId;

                        if (recordDistance >= UPDATE_READ_BATCH_SIZE) {
                            break;
                        }

                        windowEndIndex++;
                    }

                    long lastRecordId =
                            sortedRecordIds.get(windowEndIndex - 1);

                    int recordsToRead =
                            Math.toIntExact(
                                    lastRecordId
                                            - windowStartRecordId
                                            + 1
                            );

                    List<DatabaseRecord> recordBatch =
                            storage.getRecords(
                                    windowStartRecordId,
                                    recordsToRead
                            );

                    if (recordBatch == null) {
                        throw new IllegalStateException(
                                "Storage returned a null record batch."
                        );
                    }

                    if (recordBatch.size() > recordsToRead) {
                        throw new IllegalStateException(
                                "Storage returned more records than requested."
                        );
                    }

                    /*
                     * Associate every returned record with its
                     * physical record ID.
                     */
                    for (int i = 0; i < recordBatch.size(); i++) {

                        DatabaseRecord oldRecord =
                                recordBatch.get(i);

                        if (oldRecord == null) {
                            continue;
                        }

                        long recordId =
                                windowStartRecordId + i;

                        oldRecordsById.put(
                                recordId,
                                new LinkedHashMap<>(
                                        oldRecord.getValues()
                                )
                        );
                    }

                    windowStartIndex = windowEndIndex;
                }

                /*
                 * Restore the original input order before preparing
                 * replacement records. This keeps recordIds,
                 * oldRecords and preparedRecords aligned.
                 */
                for (Map.Entry<Long, Map<String, String>> entry
                        : inputSnapshot.entrySet()) {

                    long recordId = entry.getKey();

                    if (!oldRecordsById.containsKey(recordId)) {
                        throw new IllegalArgumentException(
                                "Record does not exist: " + recordId
                        );
                    }

                    Map<String, String> oldValues =
                            oldRecordsById.get(recordId);

                    Map<String, String> preparedValues =
                            new LinkedHashMap<>(
                                    constraints.prepareInsert(
                                            entry.getValue()
                                    )
                            );

                    oldRecords.add(oldValues);
                    preparedRecords.add(preparedValues);

                    physicalUpdates.put(
                            recordId,
                            new DatabaseRecord(preparedValues)
                    );
                }

                /*
                 * Persist any auto-increment sequence changes once.
                 */
                sequencePersistenceAttempted = true;
                persistAutoIncrementState();

                /*
                 * Remove all old UNIQUE associations in batches.
                 * This permits swaps of unique values between rows.
                 */
                constraints.removeRecordsBatch(
                        oldRecords,
                        recordIds
                );

                oldIndexesRemoved = true;

                /*
                 * Register all replacement UNIQUE associations in batches.
                 */
                constraints.indexInsertedRecords(
                        preparedRecords,
                        recordIds
                );

                newIndexesRegistered = true;

                /*
                 * Persist all physical record replacements together.
                 */
                storage.updateBatch(physicalUpdates);

                storageWritten = true;
            }

        } catch (Exception exception) {

            /*
             * If storage did not commit, restore the previous index state.
             */
            if (!storageWritten) {

                if (newIndexesRegistered) {

                    try {

                        constraints.removeRecordsBatch(
                                preparedRecords,
                                recordIds
                        );

                    } catch (Exception rollbackException) {

                        exception.addSuppressed(rollbackException);
                    }
                }

                if (oldIndexesRemoved) {

                    try {

                        constraints.indexInsertedRecords(
                                oldRecords,
                                recordIds
                        );

                    } catch (Exception rollbackException) {

                        exception.addSuppressed(rollbackException);
                    }
                }

                try {

                    restoreAutoIncrementState(
                            autoIncrementSnapshot,
                            sequencePersistenceAttempted
                    );

                } catch (Exception rollbackException) {

                    exception.addSuppressed(rollbackException);
                }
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
     */
    public synchronized void truncate()
            throws Exception {

        ensureOpen();

        long recordCount = storage.getRecordCount();

        for (long recordId = 0; recordId < recordCount; recordId++) {

            DatabaseRecord record = storage.getRecord(recordId);

            if (record == null) {
                continue;
            }

            for (Map.Entry<String, DataFileManager> entry
                    : dataFileManagers.entrySet()) {

                String reference = record.getValue(entry.getKey());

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

    public String getTableName() {
        return tableName;
    }

    public TableStorage getStorage() {
        ensureOpen();
        return storage;
    }

    public ConstraintManager getConstraintManager() {
        ensureOpen();
        return constraints;
    }

    public TableIndexManager getIndexManager() {
        ensureOpen();
        return indexes;
    }

    /**
     * Closes this manager without deleting table data.
     */
    public synchronized void close() {

        if (closed) {
            return;
        }

        closed = true;

        if (mutationCoordinator != null) {
            try {
                mutationCoordinator.close();
            } catch (Exception exception) {
                throw new IllegalStateException(
                        "Could not close the table mutation coordinator.",
                        exception
                );
            }
        }
    }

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
    
    public TableMutationCoordinator getMutationCoordinator() {
        ensureOpen();
        return mutationCoordinator;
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