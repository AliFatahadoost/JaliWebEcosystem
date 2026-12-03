package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class RecordManager {

    private final FileManager dataFile;
    private final List<ColumnTemplates> columns;
    private final int recordSize;

    private final Set<String> expectedColumnNames;

    /*
     * Multiple readers may access the table concurrently.
     * Writers retain exclusive access.
     */
    private final ReentrantReadWriteLock accessLock =
            new ReentrantReadWriteLock();

    private final Lock readLock =
            accessLock.readLock();

    private final Lock writeLock =
            accessLock.writeLock();

    /*
     * Connects a RecordManager to a table data file.
     */
    public RecordManager(
            FileManager dataFile,
            List<ColumnTemplates> columns
    ) {

        if (dataFile == null) {
            throw new IllegalArgumentException(
                    "Data file cannot be null."
            );
        }

        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "Table must contain at least one column."
            );
        }

        this.dataFile = dataFile;
        this.columns = List.copyOf(columns);

        this.recordSize =
                RecordSerializer.calculateRecordSize(this.columns);

        Set<String> columnNames = new HashSet<>();

        for (ColumnTemplates column : this.columns) {

            columnNames.add(
                    column.getColumnName().toLowerCase(Locale.ROOT)
            );
        }

        this.expectedColumnNames = Set.copyOf(columnNames);
    }

    /*
     * Appends a single record.
     *
     * Returns the new record's zero-based record number.
     */
    public long appendRecord(
            DatabaseRecord record
    ) throws Exception {

        List<Long> recordIds = appendRecords(
                java.util.Collections.singletonList(record)
        );

        return recordIds.get(0);
    }
    
    /*
     * Appends a mutation batch at predetermined record IDs.
     *
     * This method is intended for durable mutation replay.
     *
     * Replay behavior:
     * - If no records from the batch exist, append the entire batch.
     * - If a matching prefix exists, append only the missing suffix.
     * - If the complete matching batch already exists, do nothing.
     * - If existing records differ from the mutation, reject replay.
     *
     * The caller must replay mutations in their original commit order.
     */
    public List<Long> appendRecordsAt(
            long firstRecordNumber,
            List<DatabaseRecord> records
    ) throws Exception {

        writeLock.lock();

        try {

            if (firstRecordNumber < 0) {
                throw new IllegalArgumentException(
                        "First record number cannot be negative."
                );
            }

            if (records == null) {
                throw new IllegalArgumentException(
                        "Record list cannot be null."
                );
            }

            if (records.isEmpty()) {
                return List.of();
            }

            List<DatabaseRecord> batch =
                    new ArrayList<>(records);

            long endRecordNumber;

            try {

                endRecordNumber = Math.addExact(
                        firstRecordNumber,
                        (long) batch.size()
                );

            } catch (ArithmeticException exception) {

                throw new IllegalArgumentException(
                        "Record ID range exceeds supported limits.",
                        exception
                );
            }

            byte[] binaryBatch =
                    serializeRecordBatch(batch);

            /*
             * Determine the number of complete records.
             */
            long fileSize =
                    dataFile.getFileSize();

            long incompleteBytes =
                    fileSize % recordSize;

            long completeRecordCount =
                    fileSize / recordSize;

            /*
             * An incomplete trailing record can only be repaired
             * when it belongs to the expected mutation batch.
             *
             * Never silently truncate unrelated trailing data.
             */
            if (incompleteBytes != 0) {

                if (completeRecordCount < firstRecordNumber
                        || completeRecordCount >= endRecordNumber) {

                    throw new IOException(
                            "Incomplete trailing data is outside "
                                    + "the expected mutation batch."
                    );
                }

                long repairedFileSize =
                        calculatePosition(completeRecordCount);

                dataFile.truncate(repairedFileSize);
                dataFile.force(true);

                fileSize = repairedFileSize;
            }

            long currentRecordCount =
                    fileSize / recordSize;

            if (currentRecordCount < firstRecordNumber) {

                throw new IOException(
                        "Cannot replay mutation because the data "
                                + "file contains a record gap. Expected "
                                + "first record: " + firstRecordNumber
                                + ", current record count: "
                                + currentRecordCount
                );
            }

            /*
             * Determine how many records from this mutation
             * are already present.
             */
            long existingMutationRecords =
                    Math.min(
                            currentRecordCount - firstRecordNumber,
                            (long) batch.size()
                    );

            int existingBytes;

            try {

                existingBytes = Math.toIntExact(
                        Math.multiplyExact(
                                existingMutationRecords,
                                (long) recordSize
                        )
                );

            } catch (ArithmeticException exception) {

                throw new IOException(
                        "Existing mutation data exceeds supported "
                                + "binary buffer size.",
                        exception
                );
            }

            /*
             * Verify every existing record against the exact
             * serialized mutation bytes.
             *
             * This prevents replay from silently accepting
             * conflicting records.
             */
            if (existingBytes > 0) {

                long existingPosition =
                        calculatePosition(firstRecordNumber);

                byte[] existingData =
                        dataFile.readBytes(
                                existingPosition,
                                existingBytes
                        );

                if (existingData == null
                        || existingData.length != existingBytes) {

                    throw new IOException(
                            "Could not read existing mutation "
                                    + "records completely."
                    );
                }

                for (int i = 0; i < existingBytes; i++) {

                    if (existingData[i] != binaryBatch[i]) {

                        throw new IOException(
                                "Mutation replay conflict at byte "
                                        + i
                                        + " for first record "
                                        + firstRecordNumber
                        );
                    }
                }
            }

            /*
             * If the complete batch already exists,
             * replay is an idempotent no-op.
             */
            if (existingMutationRecords == batch.size()) {

                return createRecordIds(
                        firstRecordNumber,
                        batch.size()
                );
            }

            /*
             * Append only the missing suffix.
             */
            int remainingBytes =
                    binaryBatch.length - existingBytes;

            byte[] remainingData =
                    Arrays.copyOfRange(
                            binaryBatch,
                            existingBytes,
                            binaryBatch.length
                    );

            long originalFileSize = fileSize;

            try {

                dataFile.appendBytesAndForce(
                        remainingData,
                        true
                );

            } catch (Exception writeException) {

                /*
                 * Attempt to restore the file to its state
                 * immediately before this append attempt.
                 */
                try {

                    dataFile.truncate(originalFileSize);
                    dataFile.force(true);

                } catch (Exception rollbackException) {

                    writeException.addSuppressed(
                            rollbackException
                    );
                }

                throw writeException;
            }

            return createRecordIds(
                    firstRecordNumber,
                    batch.size()
            );

        } finally {

            writeLock.unlock();
        }
    }


    /*
     * Serializes a complete record batch into one binary buffer.
     */
    private byte[] serializeRecordBatch(
            List<DatabaseRecord> records
    ) throws Exception {

        long totalBytes;

        try {

            totalBytes = Math.multiplyExact(
                    (long) records.size(),
                    (long) recordSize
            );

        } catch (ArithmeticException exception) {

            throw new IllegalArgumentException(
                    "Record batch exceeds supported size.",
                    exception
            );
        }

        if (totalBytes > Integer.MAX_VALUE) {

            throw new IllegalArgumentException(
                    "Record batch exceeds maximum supported "
                            + "binary buffer size."
            );
        }

        byte[] binaryBatch =
                new byte[(int) totalBytes];

        int offset = 0;

        for (DatabaseRecord record : records) {

            validateRecord(record);

            byte[] binaryRecord =
                    RecordSerializer.serialize(
                            record,
                            columns
                    );

            if (binaryRecord == null
                    || binaryRecord.length != recordSize) {

                throw new IOException(
                        "Serialized record has an invalid size."
                );
            }

            System.arraycopy(
                    binaryRecord,
                    0,
                    binaryBatch,
                    offset,
                    recordSize
            );

            offset += recordSize;
        }

        return binaryBatch;
    }


    /*
     * Builds the deterministic record ID list for a mutation.
     */
    private List<Long> createRecordIds(
            long firstRecordNumber,
            int recordCount
    ) {

        List<Long> recordIds =
                new ArrayList<>(recordCount);

        for (int i = 0; i < recordCount; i++) {

            recordIds.add(
                    firstRecordNumber + i
            );
        }

        return List.copyOf(recordIds);
    }

    /*
     * Appends multiple records using one binary write
     * and one durability flush.
     *
     * Returns the zero-based record IDs in insertion order.
     *
     * If the write or flush fails, attempts to restore
     * the original data-file length.
     */
    public List<Long> appendRecords(
            List<DatabaseRecord> records
    ) throws Exception {

        writeLock.lock();

        try {

            if (records == null) {
                throw new IllegalArgumentException(
                        "Record list cannot be null."
                );
            }

            if (records.isEmpty()) {
                return List.of();
            }

            List<DatabaseRecord> batch =
                    new ArrayList<>(records);

            long totalBytes;

            try {

                totalBytes = Math.multiplyExact(
                        (long) batch.size(),
                        (long) recordSize
                );

            } catch (ArithmeticException exception) {

                throw new IllegalArgumentException(
                        "Record batch exceeds supported size.",
                        exception
                );
            }

            if (totalBytes > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(
                        "Record batch exceeds maximum supported "
                                + "binary buffer size."
                );
            }

            byte[] binaryBatch =
                    new byte[(int) totalBytes];

            List<Long> recordIds =
                    new ArrayList<>(batch.size());

            int offset = 0;

            /*
             * Validate and serialize the complete batch
             * before modifying the data file.
             */
            for (int i = 0; i < batch.size(); i++) {

                DatabaseRecord record = batch.get(i);

                validateRecord(record);

                byte[] binaryRecord =
                        RecordSerializer.serialize(
                                record,
                                columns
                        );

                if (binaryRecord == null
                        || binaryRecord.length != recordSize) {

                    throw new IOException(
                            "Serialized record has an invalid size."
                    );
                }

                System.arraycopy(
                        binaryRecord,
                        0,
                        binaryBatch,
                        offset,
                        recordSize
                );

                offset += recordSize;
            }

            long originalRecordCount =
                    getRecordCountUnlocked();

            long originalFileSize =
                    calculatePosition(originalRecordCount);

            for (int i = 0; i < batch.size(); i++) {

                try {

                    recordIds.add(
                            Math.addExact(
                                    originalRecordCount,
                                    (long) i
                            )
                    );

                } catch (ArithmeticException exception) {

                    throw new IllegalStateException(
                            "Record ID limit reached.",
                            exception
                    );
                }
            }

            /*
             * Persist the complete batch.
             * Durability is preserved.
             */
            try {

                dataFile.appendBytesAndForce(
                        binaryBatch,
                        true
                );

            } catch (Exception writeException) {

                /*
                 * Attempt to restore the original file length.
                 */
                try {

                    dataFile.truncate(originalFileSize);
                    dataFile.force(true);

                } catch (Exception rollbackException) {

                    writeException.addSuppressed(
                            rollbackException
                    );
                }

                throw writeException;
            }

            return List.copyOf(recordIds);

        } finally {

            writeLock.unlock();
        }
    }

    /*
     * Reads one record using its zero-based record number.
     *
     * Multiple readers can execute concurrently.
     */
    public DatabaseRecord readRecord(
            long recordNumber
    ) throws Exception {

        readLock.lock();

        try {

            if (recordNumber < 0) {
                throw new IllegalArgumentException(
                        "Record number cannot be negative."
                );
            }

            long recordCount =
                    getRecordCountUnlocked();

            if (recordNumber >= recordCount) {
                throw new IndexOutOfBoundsException(
                        "Record does not exist: " + recordNumber
                );
            }

            long position =
                    calculatePosition(recordNumber);

            byte[] binaryRecord =
                    dataFile.readBytes(position, recordSize);

            if (binaryRecord == null
                    || binaryRecord.length != recordSize) {

                throw new IOException(
                        "Incomplete record read at position: "
                                + recordNumber
                );
            }

            return RecordSerializer.deserialize(
                    binaryRecord,
                    columns
            );

        } finally {

            readLock.unlock();
        }
    }

    /*
     * Reads a contiguous range of records using one
     * FileManager read operation.
     *
     * Records are returned in ascending record-number order.
     *
     * If fewer than maximumRecords remain, all remaining
     * records are returned.
     *
     * startRecordNumber == recordCount returns an empty list.
     */
    public List<DatabaseRecord> readRecords(
            long startRecordNumber,
            int maximumRecords
    ) throws Exception {

        readLock.lock();

        try {

            if (startRecordNumber < 0) {
                throw new IllegalArgumentException(
                        "Starting record number cannot be negative."
                );
            }

            if (maximumRecords < 0) {
                throw new IllegalArgumentException(
                        "Maximum records cannot be negative."
                );
            }

            if (maximumRecords == 0) {
                return List.of();
            }

            /*
             * Read the record count once.
             */
            long recordCount =
                    getRecordCountUnlocked();

            if (startRecordNumber > recordCount) {
                throw new IndexOutOfBoundsException(
                        "Starting record does not exist: "
                                + startRecordNumber
                );
            }

            if (startRecordNumber == recordCount) {
                return List.of();
            }

            long availableRecords =
                    recordCount - startRecordNumber;

            int recordsToRead = (int) Math.min(
                    availableRecords,
                    (long) maximumRecords
            );

            long totalBytes;

            try {

                totalBytes = Math.multiplyExact(
                        (long) recordsToRead,
                        (long) recordSize
                );

            } catch (ArithmeticException exception) {

                throw new IllegalArgumentException(
                        "Read batch exceeds supported size.",
                        exception
                );
            }

            if (totalBytes > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(
                        "Read batch exceeds maximum supported "
                                + "binary buffer size. Reduce "
                                + "maximumRecords."
                );
            }

            long startingPosition =
                    calculatePosition(startRecordNumber);

            /*
             * Read the complete contiguous binary range.
             */
            byte[] binaryBatch =
                    dataFile.readBytes(
                            startingPosition,
                            (int) totalBytes
                    );

            if (binaryBatch == null
                    || binaryBatch.length != (int) totalBytes) {

                throw new IOException(
                        "Incomplete batch read. Expected "
                                + totalBytes
                                + " bytes but received "
                                + (binaryBatch == null
                                        ? 0
                                        : binaryBatch.length)
                                + "."
                );
            }

            /*
             * Deserialize the records in memory.
             */
            List<DatabaseRecord> records =
                    new ArrayList<>(recordsToRead);

            for (int i = 0; i < recordsToRead; i++) {

                int offset = i * recordSize;

                byte[] binaryRecord =
                        Arrays.copyOfRange(
                                binaryBatch,
                                offset,
                                offset + recordSize
                        );

                DatabaseRecord record =
                        RecordSerializer.deserialize(
                                binaryRecord,
                                columns
                        );

                records.add(record);
            }

            return List.copyOf(records);

        } finally {

            readLock.unlock();
        }
    }

    /*
     * Replaces one existing record.
     */
    public void updateRecord(
            long recordNumber,
            DatabaseRecord record
    ) throws Exception {

        Map<Long, DatabaseRecord> updates =
                new LinkedHashMap<>();

        updates.put(
                recordNumber,
                record
        );

        updateRecordsBatch(updates);
    }

    /*
     * Replaces multiple existing records.
     *
     * Every record is validated and serialized before
     * the data file is modified.
     *
     * Original bytes are captured before writing so that
     * a failed batch can attempt to restore the previous
     * physical records.
     *
     * All replacements are written through one FileChannel
     * and followed by one durability force.
     *
     * This provides best-effort rollback for reported I/O
     * failures. It does not provide crash-atomic transactions.
     */
    public void updateRecordsBatch(
            Map<Long, DatabaseRecord> updates
    ) throws Exception {

        writeLock.lock();

        try {

            if (updates == null) {
                throw new IllegalArgumentException(
                        "Update batch cannot be null."
                );
            }

            if (updates.isEmpty()) {
                return;
            }

            /*
             * Snapshot the input map.
             */
            Map<Long, DatabaseRecord> batch =
                    new LinkedHashMap<>(updates);

            long recordCount =
                    getRecordCountUnlocked();

            Map<Long, byte[]> replacementBytes =
                    new LinkedHashMap<>();

            Map<Long, byte[]> originalBytes =
                    new LinkedHashMap<>();

            /*
             * Validate and serialize every replacement
             * before writing anything.
             */
            for (Map.Entry<Long, DatabaseRecord> entry
                    : batch.entrySet()) {

                Long recordNumber = entry.getKey();

                if (recordNumber == null || recordNumber < 0) {
                    throw new IllegalArgumentException(
                            "Record number cannot be null or negative."
                    );
                }

                if (recordNumber >= recordCount) {
                    throw new IndexOutOfBoundsException(
                            "Cannot update nonexistent record: "
                                    + recordNumber
                    );
                }

                DatabaseRecord record = entry.getValue();

                validateRecord(record);

                byte[] binaryRecord =
                        RecordSerializer.serialize(
                                record,
                                columns
                        );

                if (binaryRecord == null
                        || binaryRecord.length != recordSize) {

                    throw new IOException(
                            "Serialized record has an invalid size "
                                    + "for record: " + recordNumber
                    );
                }

                long position =
                        calculatePosition(recordNumber);

                /*
                 * Capture the original physical record.
                 */
                byte[] originalRecord =
                        dataFile.readBytes(
                                position,
                                recordSize
                        );

                if (originalRecord == null
                        || originalRecord.length != recordSize) {

                    throw new IOException(
                            "Could not read the complete original "
                                    + "record for rollback. Record: "
                                    + recordNumber
                    );
                }

                replacementBytes.put(
                        position,
                        binaryRecord
                );

                originalBytes.put(
                        position,
                        originalRecord
                );
            }

            /*
             * Persist the complete update batch.
             */
            try {

                dataFile.writeAtBatchAndForce(
                        replacementBytes,
                        true
                );

            } catch (Exception writeException) {

                /*
                 * Attempt to restore all original records.
                 */
                try {

                    dataFile.writeAtBatchAndForce(
                            originalBytes,
                            true
                    );

                } catch (Exception rollbackException) {

                    writeException.addSuppressed(
                            rollbackException
                    );
                }

                throw writeException;
            }

        } finally {

            writeLock.unlock();
        }
    }

    /*
     * Returns the number of complete records in the file.
     *
     * Detects incomplete trailing records.
     */
    public long getRecordCount() throws Exception {

        readLock.lock();

        try {

            return getRecordCountUnlocked();

        } finally {

            readLock.unlock();
        }
    }

    /*
     * Internal record-count method.
     *
     * The caller must already hold either the read lock
     * or the write lock.
     */
    private long getRecordCountUnlocked()
            throws Exception {

        long fileSize =
                dataFile.getFileSize();

        if (fileSize % recordSize != 0) {

            throw new IOException(
                    "Data file contains incomplete record data. "
                            + "File size: " + fileSize
                            + ", record size: " + recordSize
            );
        }

        return fileSize / recordSize;
    }

    /*
     * Returns the fixed size of each record.
     */
    public int getRecordSize() {
        return recordSize;
    }

    /*
     * Returns the columns associated with this manager.
     */
    public List<ColumnTemplates> getColumns() {
        return columns;
    }

    /*
     * Removes all records from the data file.
     */
    public void truncate() throws Exception {

        writeLock.lock();

        try {

            dataFile.truncate(0);
            dataFile.force(true);

        } finally {

            writeLock.unlock();
        }
    }

    /*
     * Calculates the byte position of a record.
     */
    private long calculatePosition(long recordNumber) {

        try {

            return Math.multiplyExact(
                    recordNumber,
                    (long) recordSize
            );

        } catch (ArithmeticException exception) {

            throw new IllegalArgumentException(
                    "Record position exceeds supported limits.",
                    exception
            );
        }
    }

    /*
     * Ensures that the record matches this table's schema.
     */
    private void validateRecord(DatabaseRecord record) {

        if (record == null) {
            throw new IllegalArgumentException(
                    "Record cannot be null."
            );
        }

        Set<String> actualColumns =
                new HashSet<>();

        for (String columnName : record.getValues().keySet()) {

            if (columnName == null) {
                throw new IllegalArgumentException(
                        "Record contains a null column name."
                );
            }

            actualColumns.add(
                    columnName.toLowerCase(Locale.ROOT)
            );
        }

        if (!expectedColumnNames.equals(actualColumns)) {

            throw new IllegalArgumentException(
                    "Record columns do not match the table schema."
            );
        }
    }
}