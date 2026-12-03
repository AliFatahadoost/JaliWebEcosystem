package jaliwebengine.JaliDB.Instructions.Execution.Select.Support;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.util.ArrayList;
import java.util.List;

public final class SelectRecordReader {

    private static final int READ_BATCH_SIZE = 256;

    private final JaliDBMainEngine databaseEngine;

    public SelectRecordReader(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;
    }

    /**
     * Reads a consistent snapshot of the records currently
     * visible through the table runtime.
     *
     * Records are retrieved in bounded batches to reduce
     * individual storage read operations.
     *
     * The table runtime lock is held only while the snapshot
     * is being constructed.
     */
    public List<DatabaseRecord> snapshotTableRecords(
            DataBaseTemplates database,
            String tableName
    ) throws Exception {

        if (database == null) {
            throw new IllegalArgumentException(
                    "Database cannot be null."
            );
        }

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be empty."
            );
        }

        return databaseEngine.getTableRuntimeRegistry().execute(
                database,
                tableName,
                manager -> {

                    long recordCount = manager.getRecordCount();

                    List<DatabaseRecord> snapshot =
                            new ArrayList<>();

                    for (long startRecordId = 0;
                            startRecordId < recordCount;
                            startRecordId += READ_BATCH_SIZE) {

                        int batchSize = (int) Math.min(
                                READ_BATCH_SIZE,
                                recordCount - startRecordId
                        );

                        List<DatabaseRecord> records =
                                manager.getRecords(
                                        startRecordId,
                                        batchSize
                                );

                        if (records == null) {
                            continue;
                        }

                        for (DatabaseRecord record : records) {

                            if (record != null) {
                                snapshot.add(
                                        new DatabaseRecord(
                                                record.getValues()
                                        )
                                );
                            }
                        }
                    }

                    return snapshot;
                }
        );
    }

    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}