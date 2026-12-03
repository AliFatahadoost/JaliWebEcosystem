package jaliwebengine.JaliDB.Instructions.Execution.Select.Support;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexLookupExecutor;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexLookupPlanner.IndexLookupPlan;

import java.util.ArrayList;
import java.util.List;

public final class SelectRecordReader {

    private static final int READ_BATCH_SIZE = 256;

    private final JaliDBMainEngine databaseEngine;

    private final SelectIndexLookupExecutor indexLookupExecutor;

    public SelectRecordReader(
            JaliDBMainEngine databaseEngine
    ) {

        if (databaseEngine == null) {
            throw new IllegalArgumentException(
                    "Database engine cannot be null."
            );
        }

        this.databaseEngine = databaseEngine;

        this.indexLookupExecutor =
                new SelectIndexLookupExecutor();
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
                                snapshot.add(record);
                            }
                        }
                    }

                    return snapshot;
                }
        );
    }

    /**
     * Retrieves records through one or more planned index lookups.
     *
     * The lookup and record retrieval are executed under the
     * same table runtime lock, preventing concurrent operations
     * against this table from interleaving with the lookup.
     *
     * The returned result indicates whether an index was used.
     * An empty result with isIndexUsed() == true means the index
     * was successfully searched but no records matched.
     *
     * This method does not evaluate the complete WHERE expression.
     * The SELECT executor must still apply the normal WHERE filter.
     */
    public SelectIndexLookupExecutor.LookupResult snapshotTableRecordsByIndex(
            DataBaseTemplates database,
            String tableName,
            List<IndexLookupPlan> lookupPlans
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

        if (lookupPlans == null) {
            throw new IllegalArgumentException(
                    "Index lookup plans cannot be null."
            );
        }

        return databaseEngine.getTableRuntimeRegistry().execute(
                database,
                tableName,
                manager -> indexLookupExecutor.execute(
                        manager,
                        lookupPlans
                )
        );
    }

    public JaliDBMainEngine getDatabaseEngine() {
        return databaseEngine;
    }
}