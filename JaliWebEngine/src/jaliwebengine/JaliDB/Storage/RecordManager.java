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

public final class RecordManager {

    private final FileManager dataFile;
    private final List<ColumnTemplates> columns;
    private final int recordSize;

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
    }

    /*
     * Appends a single record.
     *
     * Returns the new record's zero-based record number.
     */
    public synchronized long appendRecord(
            DatabaseRecord record
    ) throws Exception {

        List<Long> recordIds = appendRecords(
                java.util.Collections.singletonList(record)
        );

        return recordIds.get(0);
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
    public synchronized List<Long> appendRecords(
            List<DatabaseRecord> records
    ) throws Exception {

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
                getRecordCount();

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
    }

    /*
     * Reads one record using its zero-based record number.
     */
    public synchronized DatabaseRecord readRecord(
            long recordNumber
    ) throws Exception {

        if (recordNumber < 0) {
            throw new IllegalArgumentException(
                    "Record number cannot be negative."
            );
        }

        long recordCount = getRecordCount();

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
     *
     * This method reduces repeated FileChannel openings
     * and individual file-read operations.
     */
    public synchronized List<DatabaseRecord> readRecords(
            long startRecordNumber,
            int maximumRecords
    ) throws Exception {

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
                getRecordCount();

        if (startRecordNumber > recordCount) {
            throw new IndexOutOfBoundsException(
                    "Starting record does not exist: "
                            + startRecordNumber
            );
        }

        /*
         * Nothing remains to read.
         */
        if (startRecordNumber == recordCount) {
            return List.of();
        }

        /*
         * Calculate how many records are actually available.
         */
        long availableRecords =
                recordCount - startRecordNumber;

        int recordsToRead = (int) Math.min(
                availableRecords,
                (long) maximumRecords
        );

        /*
         * Calculate the total binary read size safely.
         */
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

        /*
         * Calculate the starting byte position.
         */
        long startingPosition =
                calculatePosition(startRecordNumber);

        /*
         * Read the complete contiguous binary range.
         *
         * This opens one FileChannel rather than opening
         * a separate channel for every record.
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
    }

    /*
     * Replaces one existing record.
     *
     * Uses the batch update implementation so that
     * single-record and multi-record writes share
     * the same validation and persistence logic.
     */
    public synchronized void updateRecord(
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
    public synchronized void updateRecordsBatch(
            Map<Long, DatabaseRecord> updates
    ) throws Exception {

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

        /*
         * Read the record count once.
         */
        long recordCount =
                getRecordCount();

        /*
         * New binary records to write.
         */
        Map<Long, byte[]> replacementBytes =
                new LinkedHashMap<>();

        /*
         * Original binary records for rollback.
         */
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
             *
             * Some replacement writes may already have reached
             * the file before the failure occurred.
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
    }

    /*
     * Returns the number of complete records in the file.
     *
     * Detects incomplete trailing records.
     */
    public synchronized long getRecordCount()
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
    public synchronized void truncate() throws Exception {

        dataFile.truncate(0);
        dataFile.force(true);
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

        Set<String> expectedColumns =
                new HashSet<>();

        for (ColumnTemplates column : columns) {

            expectedColumns.add(
                    column.getColumnName().toLowerCase(
                            Locale.ROOT
                    )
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

        if (!expectedColumns.equals(actualColumns)) {

            throw new IllegalArgumentException(
                    "Record columns do not match the table schema."
            );
        }
    }
}