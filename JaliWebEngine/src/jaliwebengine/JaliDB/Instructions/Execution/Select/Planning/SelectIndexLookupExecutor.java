package jaliwebengine.JaliDB.Instructions.Execution.Select.Planning;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexLookupPlanner.IndexLookupPlan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class SelectIndexLookupExecutor {

    public SelectIndexLookupExecutor() {
    }

    /**
     * Executes the supplied index lookup plans.
     *
     * IMPORTANT:
     * This method must be called while holding the table's
     * TableRuntimeRegistry lock.
     *
     * The caller remains responsible for evaluating the
     * complete WHERE expression against the returned records.
     */
    public LookupResult execute(
            TableManager manager,
            List<IndexLookupPlan> plans
    ) throws Exception {

        if (manager == null) {
            throw new IllegalArgumentException(
                    "Table manager cannot be null."
            );
        }

        if (plans == null) {
            throw new IllegalArgumentException(
                    "Index lookup plans cannot be null."
            );
        }

        if (plans.isEmpty()) {
            return LookupResult.notUsed();
        }

        /*
         * Each plan represents an equality predicate that is
         * part of an AND-compatible portion of the WHERE tree.
         *
         * Therefore, candidate record IDs can safely be
         * intersected across plans.
         */
        Set<Long> matchingRecordIds = null;

        for (IndexLookupPlan plan : plans) {

            if (plan == null) {
                continue;
            }

            Set<Long> planRecordIds =
                    executeSinglePlan(
                            manager,
                            plan
                    );

            if (matchingRecordIds == null) {

                matchingRecordIds = planRecordIds;

            } else {

                matchingRecordIds.retainAll(
                        planRecordIds
                );
            }

            /*
             * No records can satisfy the remaining AND
             * predicates once the intersection is empty.
             */
            if (matchingRecordIds.isEmpty()) {
                break;
            }
        }

        if (matchingRecordIds == null) {
            return LookupResult.notUsed();
        }

        /*
         * TreeSet guarantees ascending physical record-ID order.
         *
         * This preserves the natural record order expected
         * by the existing SELECT pipeline when no ORDER BY
         * clause is supplied.
         */
        List<DatabaseRecord> records =
                new ArrayList<>(matchingRecordIds.size());

        for (Long recordId : new TreeSet<>(matchingRecordIds)) {

            if (recordId == null) {
                continue;
            }

            DatabaseRecord record =
                    manager.getRecord(recordId);

            if (record != null) {
                records.add(record);
            }
        }

        return LookupResult.used(records);
    }

    /**
     * Executes one plan.
     *
     * Multiple lookup keys are combined using a union because
     * they represent equivalent possible stored forms of
     * the same equality value.
     */
    private Set<Long> executeSinglePlan(
            TableManager manager,
            IndexLookupPlan plan
    ) throws Exception {

        Set<Long> recordIds =
                new LinkedHashSet<>();

        for (String key : plan.getLookupKeys()) {

            if (key == null) {
                continue;
            }

            Set<Long> matches =
                    manager.searchIndex(
                            plan.getIndexName(),
                            key
                    );

            if (matches != null && !matches.isEmpty()) {
                recordIds.addAll(matches);
            }
        }

        return recordIds;
    }

    /**
     * Result of an index lookup operation.
     *
     * usedIndex distinguishes:
     *
     * - No usable index plan was supplied.
     * - An index was used but returned zero records.
     */
    public static final class LookupResult {

        private final boolean usedIndex;
        private final List<DatabaseRecord> records;

        private LookupResult(
                boolean usedIndex,
                List<DatabaseRecord> records
        ) {

            this.usedIndex = usedIndex;

            this.records = Collections.unmodifiableList(
                    new ArrayList<>(records)
            );
        }

        private static LookupResult notUsed() {

            return new LookupResult(
                    false,
                    Collections.emptyList()
            );
        }

        private static LookupResult used(
                List<DatabaseRecord> records
        ) {

            return new LookupResult(
                    true,
                    records
            );
        }

        public boolean isIndexUsed() {
            return usedIndex;
        }

        public List<DatabaseRecord> getRecords() {
            return records;
        }

        public int getRecordCount() {
            return records.size();
        }
    }
}