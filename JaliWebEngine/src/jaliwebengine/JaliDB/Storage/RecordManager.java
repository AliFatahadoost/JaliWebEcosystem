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
     * Appends a record to the end of the data file.
     *
     * Returns the new record's zero-based record number.
     */
    public synchronized long appendRecord(
            DatabaseRecord record
    ) throws Exception {

        validateRecord(record);

        // Check existing storage before modifying it.
        long recordCount = getRecordCount();

        byte[] binaryRecord =
                RecordSerializer.serialize(record, columns);

        dataFile.appendBytes(binaryRecord);

        // Request that the operating system flush the file.
        dataFile.force(true);

        return recordCount;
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

        long position = calculatePosition(recordNumber);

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
                RecordSerializer.serialize(record, columns);

        long position = calculatePosition(recordNumber);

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

        long fileSize = dataFile.getFileSize();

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

        } catch (ArithmeticException e) {

            throw new IllegalArgumentException(
                    "Record position exceeds supported limits.",
                    e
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

        Set<String> expectedColumns = new HashSet<>();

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