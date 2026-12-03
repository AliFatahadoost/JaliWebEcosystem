package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.util.List;
import java.util.Map;

public final class TableStorage {

    private static final String DATA_FILE_NAME = "tableData.bin";

    private final DirectoryManager tableDirectory;
    private final FileManager dataFile;
    private final RecordManager recordManager;

    /*
     * Connects this storage manager to a table directory
     * and its column definitions.
     */
    public TableStorage(
            DirectoryManager tableDirectory,
            List<ColumnTemplates> columns
    ) throws Exception {

        if (tableDirectory == null) {
            throw new IllegalArgumentException(
                    "Table directory cannot be null."
            );
        }

        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "Table must have at least one column."
            );
        }

        this.tableDirectory = tableDirectory;

        // Create the table's binary data file if it doesn't exist.
        this.dataFile =
                tableDirectory.createInnerFile(DATA_FILE_NAME);

        // Connect the binary file to the record manager.
        this.recordManager =
                new RecordManager(dataFile, columns);
    }

    /*
     * Inserts a single record and returns its record number.
     */
    public synchronized long insert(DatabaseRecord record)
            throws Exception {

        return recordManager.appendRecord(record);
    }

    /*
     * Inserts multiple records in one batch.
     *
     * Returns the assigned zero-based record IDs
     * in the same order as the supplied records.
     */
    public synchronized List<Long> insertBatch(
            List<DatabaseRecord> records
    ) throws Exception {

        return recordManager.appendRecords(records);
    }

    /*
     * Inserts or replays a batch at predetermined record IDs.
     *
     * This method is intended for durable mutation recovery.
     *
     * Existing matching records are not inserted again.
     * A partially written matching batch is completed.
     * Conflicting records and unexpected record gaps
     * are rejected by RecordManager.
     *
     * Returns the predetermined record IDs.
     */
    public synchronized List<Long> insertBatchAt(
            long firstRecordNumber,
            List<DatabaseRecord> records
    ) throws Exception {

        return recordManager.appendRecordsAt(
                firstRecordNumber,
                records
        );
    }

    /*
     * Retrieves a record using its zero-based record number.
     */
    public synchronized DatabaseRecord getRecord(long recordNumber)
            throws Exception {

        return recordManager.readRecord(recordNumber);
    }

    /*
     * Retrieves a contiguous range of records in one batch.
     *
     * Opens one file channel through RecordManager,
     * reads the binary range and deserializes the records.
     *
     * Returns records in ascending record-number order.
     */
    public synchronized List<DatabaseRecord> getRecords(
            long startRecordNumber,
            int maximumRecords
    ) throws Exception {

        return recordManager.readRecords(
                startRecordNumber,
                maximumRecords
        );
    }

    /*
     * Updates an existing record.
     */
    public synchronized void update(
            long recordNumber,
            DatabaseRecord record
    ) throws Exception {

        recordManager.updateRecord(recordNumber, record);
    }

    /*
     * Updates multiple existing records in one batch.
     *
     * All replacements are passed to RecordManager,
     * which validates, serializes, writes and forces
     * the complete batch.
     */
    public synchronized void updateBatch(
            Map<Long, DatabaseRecord> updates
    ) throws Exception {

        recordManager.updateRecordsBatch(updates);
    }

    /*
     * Returns the total number of stored records.
     */
    public synchronized long getRecordCount()
            throws Exception {

        return recordManager.getRecordCount();
    }

    /*
     * Returns the fixed binary size of each record.
     */
    public int getRecordSize() {

        return recordManager.getRecordSize();
    }

    /*
     * Returns the table's directory manager.
     */
    public DirectoryManager getTableDirectory() {

        return tableDirectory;
    }

    /*
     * Removes all records from the table.
     */
    public synchronized void truncate()
            throws Exception {

        recordManager.truncate();
    }
}