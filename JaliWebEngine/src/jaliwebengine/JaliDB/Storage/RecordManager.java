package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliUtils.FileManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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

        /*
         * Snapshot the input list so its structure cannot
         * change while this operation is executing.
         */
        List<DatabaseRecord> batch =
                new ArrayList<>(records);

        /*
         * Calculate the required binary buffer size.
         */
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

        /*
         * Java arrays use an integer index.
         */
        if (totalBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Record batch exceeds maximum supported "
                            + "binary buffer size."
            );
        }

        /*
         * Validate and serialize the entire batch before
         * modifying the data file.
         */
        byte[] binaryBatch =
                new byte[(int) totalBytes];

        List<Long> recordIds =
                new ArrayList<>(batch.size());

        int offset = 0;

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

                throw new java.io.IOException(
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

        /*
         * Read the original record count once.
         */
        long originalRecordCount =
                getRecordCount();

        long originalFileSize =
                calculatePosition(originalRecordCount);

        /*
         * Prepare the IDs that will be assigned to this batch.
         */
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
         * Write the complete batch.
         */
        try {

            dataFile.appendBytes(binaryBatch);

            /*
             * One durability flush for the entire batch.
             */
            dataFile.force(true);

        } catch (Exception writeException) {

            /*
             * Attempt to restore the original file size.
             *
             * This also handles a partially completed append.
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
     * Reads a record using its zero-based record number.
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

            throw new java.io.IOException(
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
     * Replaces an existing record.
     */
    public synchronized void updateRecord(
            long recordNumber,
            DatabaseRecord record
    ) throws Exception {

        if (recordNumber < 0) {
            throw new IllegalArgumentException(
                    "Record number cannot be negative."
            );
        }

        validateRecord(record);

        long recordCount = getRecordCount();

        if (recordNumber >= recordCount) {
            throw new IndexOutOfBoundsException(
                    "Cannot update nonexistent record: "
                            + recordNumber
            );
        }

        byte[] binaryRecord =
                RecordSerializer.serialize(
                        record,
                        columns
                );

        if (binaryRecord == null
                || binaryRecord.length != recordSize) {

            throw new java.io.IOException(
                    "Serialized record has an invalid size."
            );
        }

        long position =
                calculatePosition(recordNumber);

        dataFile.writeAt(position, binaryRecord);

        dataFile.force(true);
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

            throw new java.io.IOException(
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
                            java.util.Locale.ROOT
                    )
            );
        }

        Set<String> actualColumns =
                new HashSet<>(record.getValues().keySet());

        if (!expectedColumns.equals(actualColumns)) {

            throw new IllegalArgumentException(
                    "Record columns do not match the table schema."
            );
        }
    }
}