package jaliwebengine.JaliDB.Constraints;

import jaliwebengine.JaliDB.Indexing.IndexManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class ConstraintManager {

    @FunctionalInterface
    public interface CheckEvaluator {
        boolean evaluate(Map<String, String> record);
    }

    private static final class UniqueRule {

        private final List<String> columns;
        private final String indexName;

        private UniqueRule(
                List<String> columns,
                String indexName
        ) {
            this.columns = Collections.unmodifiableList(
                    new ArrayList<>(columns)
            );
            this.indexName = indexName;
        }
    }

    private static final class AutoIncrementRule {

        private final long startingValue;
        private final long increment;
        private long nextValue;

        private AutoIncrementRule(
                long startingValue,
                long increment
        ) {
            if (increment <= 0) {
                throw new IllegalArgumentException(
                        "Auto-increment step must be greater than zero."
                );
            }

            this.startingValue = startingValue;
            this.nextValue = startingValue;
            this.increment = increment;
        }
    }

    private final TableIndexManager indexManager;
    private final Set<String> notNullColumns;
    private final List<UniqueRule> uniqueRules;
    private final Map<String, AutoIncrementRule> autoIncrementRules;
    private final Map<String, List<CheckEvaluator>> checkRules;

    public ConstraintManager(
            TableIndexManager indexManager
    ) {
        if (indexManager == null) {
            throw new IllegalArgumentException(
                    "TableIndexManager cannot be null."
            );
        }

        this.indexManager = indexManager;
        this.notNullColumns = new LinkedHashSet<>();
        this.uniqueRules = new ArrayList<>();
        this.autoIncrementRules = new LinkedHashMap<>();
        this.checkRules = new LinkedHashMap<>();
    }

    public synchronized void addNotNullConstraint(
            String columnName
    ) {
        notNullColumns.add(normalizeColumn(columnName));
    }

    public synchronized void addUniqueConstraint(
            String columnName
    ) throws Exception {
        addUniqueRule(
                Collections.singletonList(
                        normalizeColumn(columnName)
                )
        );
    }

    public synchronized void addCompositeUniqueConstraint(
            List<String> columnNames
    ) throws Exception {

        if (columnNames == null || columnNames.size() < 2) {
            throw new IllegalArgumentException(
                    "A composite UNIQUE constraint requires at least two columns."
            );
        }

        List<String> normalizedColumns = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (String column : columnNames) {

            String normalized = normalizeColumn(column);

            if (!seen.add(normalized)) {
                throw new IllegalArgumentException(
                        "Duplicate column in composite constraint: "
                                + column
                );
            }

            normalizedColumns.add(normalized);
        }

        addUniqueRule(normalizedColumns);
    }

    public synchronized void addPrimaryKeyConstraint(
            String columnName
    ) throws Exception {
        addPrimaryKeyConstraint(columnName, 1, 1);
    }

    public synchronized void addPrimaryKeyConstraint(
            String columnName,
            long startingValue,
            long increment
    ) throws Exception {

        String column = normalizeColumn(columnName);

        addNotNullConstraint(column);

        addUniqueRule(
                Collections.singletonList(column)
        );

        addAutoIncrementConstraint(
                column,
                startingValue,
                increment
        );
    }

    public synchronized void addAutoIncrementConstraint(
            String columnName,
            long startingValue,
            long increment
    ) {

        String column = normalizeColumn(columnName);

        if (autoIncrementRules.containsKey(column)) {
            throw new IllegalArgumentException(
                    "Auto-increment already exists for column: "
                            + column
            );
        }

        autoIncrementRules.put(
                column,
                new AutoIncrementRule(
                        startingValue,
                        increment
                )
        );
    }

    public synchronized void addCheckConstraint(
            String columnName,
            CheckEvaluator evaluator
    ) {

        if (evaluator == null) {
            throw new IllegalArgumentException(
                    "Check evaluator cannot be null."
            );
        }

        String column = normalizeColumn(columnName);

        checkRules.computeIfAbsent(
                column,
                key -> new ArrayList<>()
        ).add(evaluator);
    }

    public synchronized void addTableCheckConstraint(
            CheckEvaluator evaluator
    ) {

        if (evaluator == null) {
            throw new IllegalArgumentException(
                    "Check evaluator cannot be null."
            );
        }

        checkRules.computeIfAbsent(
                "*",
                key -> new ArrayList<>()
        ).add(evaluator);
    }

    /*
     * Prepares a record and generates missing auto-increment values.
     */
    public synchronized Map<String, String> prepareInsert(
            Map<String, String> values
    ) {

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        Map<String, String> prepared = normalizeRecord(values);

        for (Map.Entry<String, AutoIncrementRule> entry
                : autoIncrementRules.entrySet()) {

            String column = entry.getKey();
            AutoIncrementRule rule = entry.getValue();

            String suppliedValue = prepared.get(column);

            if (suppliedValue == null || suppliedValue.isBlank()) {

                prepared.put(
                        column,
                        Long.toString(rule.nextValue)
                );

                rule.nextValue = Math.addExact(
                        rule.nextValue,
                        rule.increment
                );

            } else {

                long suppliedNumber;

                try {
                    suppliedNumber = Long.parseLong(suppliedValue);
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException(
                            "Auto-increment column must contain an integer: "
                                    + column,
                            exception
                    );
                }

                if (suppliedNumber >= rule.nextValue) {
                    rule.nextValue = Math.addExact(
                            suppliedNumber,
                            rule.increment
                    );
                }
            }
        }

        validateRecord(prepared);

        return Collections.unmodifiableMap(prepared);
    }

    /*
     * Validates and indexes one inserted record.
     */
    public synchronized void indexInsertedRecord(
            Map<String, String> values,
            long recordId
    ) throws Exception {

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }

        Map<String, String> normalized = normalizeRecord(values);
        validateRecord(normalized);

        List<UniqueRule> insertedRules = new ArrayList<>();

        try {

            for (UniqueRule rule : uniqueRules) {

                String key = buildUniqueKey(
                        normalized,
                        rule.columns
                );

                if (key == null) {
                    continue;
                }

                Set<Long> existing = indexManager.search(
                        rule.indexName,
                        key
                );

                if (!existing.isEmpty()
                        && !existing.contains(recordId)) {

                    throw new IllegalArgumentException(
                            "Unique constraint violation on columns: "
                                    + rule.columns
                    );
                }

                indexManager.insert(
                        rule.indexName,
                        key,
                        recordId
                );

                insertedRules.add(rule);
            }

        } catch (Exception exception) {

            for (UniqueRule rule : insertedRules) {

                String key = buildUniqueKey(
                        normalized,
                        rule.columns
                );

                if (key != null) {
                    try {
                        indexManager.remove(
                                rule.indexName,
                                key,
                                recordId
                        );
                    } catch (Exception rollbackException) {
                        exception.addSuppressed(rollbackException);
                    }
                }
            }

            throw exception;
        }
    }

    /*
     * Validates and indexes multiple inserted records.
     * Each UNIQUE index receives one persistent batch.
     */
    public synchronized void indexInsertedRecords(
            List<Map<String, String>> records,
            List<Long> recordIds
    ) throws Exception {

        validateBatchArguments(records, recordIds);

        if (records.isEmpty()) {
            return;
        }

        List<Map<String, String>> normalizedRecords =
                new ArrayList<>();

        Set<Long> seenRecordIds = new LinkedHashSet<>();

        for (int i = 0; i < records.size(); i++) {

            Long recordId = recordIds.get(i);

            if (recordId == null || recordId < 0) {
                throw new IllegalArgumentException(
                        "Invalid record ID at batch position: " + i
                );
            }

            if (!seenRecordIds.add(recordId)) {
                throw new IllegalArgumentException(
                        "Duplicate record ID in batch: " + recordId
                );
            }

            Map<String, String> normalized =
                    normalizeRecord(records.get(i));

            validateRecord(normalized);
            normalizedRecords.add(normalized);
        }

        List<UniqueRule> insertedRules = new ArrayList<>();

        try {

            for (UniqueRule rule : uniqueRules) {

                List<Map.Entry<String, Long>> entries =
                        buildIndexEntries(
                                normalizedRecords,
                                recordIds,
                                rule
                        );

                if (entries.isEmpty()) {
                    continue;
                }

                indexManager.insertBatch(
                        rule.indexName,
                        entries
                );

                insertedRules.add(rule);
            }

        } catch (Exception exception) {

            /*
             * Roll back completed index batches using one removal
             * batch per UNIQUE index.
             */
            for (UniqueRule rule : insertedRules) {

                try {

                    List<Map.Entry<String, Long>> entries =
                            buildIndexEntries(
                                    normalizedRecords,
                                    recordIds,
                                    rule
                            );

                    indexManager.removeBatch(
                            rule.indexName,
                            entries
                    );

                } catch (Exception rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
            }

            throw exception;
        }
    }

    /*
     * Removes UNIQUE-index associations for one record.
     */
    public synchronized void removeRecord(
            Map<String, String> values,
            long recordId
    ) throws IOException {

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }

        Map<String, String> normalized = normalizeRecord(values);

        for (UniqueRule rule : uniqueRules) {

            String key = buildUniqueKey(
                    normalized,
                    rule.columns
            );

            if (key != null) {
                indexManager.remove(
                        rule.indexName,
                        key,
                        recordId
                );
            }
        }
    }

    /*
     * Removes UNIQUE-index associations for multiple records.
     *
     * Each UNIQUE index receives one persistent removal batch.
     * If a later index operation fails, completed removals are
     * restored using batch insert operations.
     */
    public synchronized void removeRecordsBatch(
            List<Map<String, String>> records,
            List<Long> recordIds
    ) throws Exception {

        validateBatchArguments(records, recordIds);

        if (records.isEmpty()) {
            return;
        }

        List<Map<String, String>> normalizedRecords =
                new ArrayList<>();

        Set<Long> seenRecordIds = new LinkedHashSet<>();

        for (int i = 0; i < records.size(); i++) {

            Long recordId = recordIds.get(i);

            if (recordId == null || recordId < 0) {
                throw new IllegalArgumentException(
                        "Invalid record ID at batch position: " + i
                );
            }

            if (!seenRecordIds.add(recordId)) {
                throw new IllegalArgumentException(
                        "Duplicate record ID in batch: " + recordId
                );
            }

            normalizedRecords.add(
                    normalizeRecord(records.get(i))
            );
        }

        List<UniqueRule> removedRules = new ArrayList<>();

        try {

            for (UniqueRule rule : uniqueRules) {

                List<Map.Entry<String, Long>> entries =
                        buildIndexEntries(
                                normalizedRecords,
                                recordIds,
                                rule
                        );

                if (entries.isEmpty()) {
                    continue;
                }

                indexManager.removeBatch(
                        rule.indexName,
                        entries
                );

                removedRules.add(rule);
            }

        } catch (Exception exception) {

            /*
             * Restore index associations removed by completed
             * index batches.
             */
            for (UniqueRule rule : removedRules) {

                try {

                    List<Map.Entry<String, Long>> entries =
                            buildIndexEntries(
                                    normalizedRecords,
                                    recordIds,
                                    rule
                            );

                    indexManager.insertBatch(
                            rule.indexName,
                            entries
                    );

                } catch (Exception rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
            }

            throw exception;
        }
    }

    /*
     * Validates a record without modifying indexes.
     */
    public synchronized void validateRecord(
            Map<String, String> values
    ) {

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        Map<String, String> normalized = normalizeRecord(values);

        for (String column : notNullColumns) {

            String value = normalized.get(column);

            boolean emptyText =
                    value != null
                            && value.length() == 2
                            && value.charAt(0) == '`'
                            && value.charAt(1) == '`';

            if (value == null || value.isEmpty() || emptyText) {
                throw new IllegalArgumentException(
                        "Column cannot be NULL or empty: " + column
                );
            }
        }

        for (Map.Entry<String, List<CheckEvaluator>> entry
                : checkRules.entrySet()) {

            for (CheckEvaluator evaluator : entry.getValue()) {

                if (!evaluator.evaluate(
                        Collections.unmodifiableMap(normalized)
                )) {
                    throw new IllegalArgumentException(
                            "CHECK constraint failed: "
                                    + entry.getKey()
                    );
                }
            }
        }
    }

    /*
     * Builds entries for one UNIQUE rule.
     */
    private List<Map.Entry<String, Long>> buildIndexEntries(
            List<Map<String, String>> records,
            List<Long> recordIds,
            UniqueRule rule
    ) {

        List<Map.Entry<String, Long>> entries =
                new ArrayList<>();

        for (int i = 0; i < records.size(); i++) {

            String key = buildUniqueKey(
                    records.get(i),
                    rule.columns
            );

            if (key == null) {
                continue;
            }

            entries.add(
                    new AbstractMap.SimpleImmutableEntry<>(
                            key,
                            recordIds.get(i)
                    )
            );
        }

        return entries;
    }

    private void validateBatchArguments(
            List<Map<String, String>> records,
            List<Long> recordIds
    ) {

        if (records == null) {
            throw new IllegalArgumentException(
                    "Records cannot be null."
            );
        }

        if (recordIds == null) {
            throw new IllegalArgumentException(
                    "Record IDs cannot be null."
            );
        }

        if (records.size() != recordIds.size()) {
            throw new IllegalArgumentException(
                    "Records and record IDs must have the same size."
            );
        }
    }

    /*
     * Creates an internal UNIQUE index.
     */
    private void addUniqueRule(
            List<String> columns
    ) throws Exception {

        for (UniqueRule existing : uniqueRules) {

            if (existing.columns.equals(columns)) {
                throw new IllegalArgumentException(
                        "This UNIQUE constraint already exists."
                );
            }
        }

        String indexName = generateIndexName(columns);

        if (indexManager.hasIndex(indexName)) {

            if (!indexManager.isUnique(indexName)) {
                throw new IllegalStateException(
                        "Existing index is not configured as unique."
                );
            }

        } else {

            indexManager.createHashIndex(
                    indexName,
                    true
            );
        }

        uniqueRules.add(
                new UniqueRule(
                        columns,
                        indexName
                )
        );
    }

    private String generateIndexName(
            List<String> columns
    ) {

        StringBuilder source = new StringBuilder("unique:");

        for (String column : columns) {
            source.append(column.length())
                    .append(':')
                    .append(column);
        }

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    source.toString().getBytes(StandardCharsets.UTF_8)
            );

            StringBuilder result = new StringBuilder("constraint_");

            for (int i = 0; i < 16; i++) {
                result.append(
                        String.format(
                                Locale.ROOT,
                                "%02x",
                                hash[i] & 0xFF
                        )
                );
            }

            return result.toString();

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(
                    "SHA-256 is unavailable.",
                    exception
            );
        }
    }

    /*
     * Builds a collision-safe composite UNIQUE key.
     */
    private String buildUniqueKey(
            Map<String, String> record,
            List<String> columns
    ) {

        StringBuilder key = new StringBuilder();

        for (String column : columns) {

            String value = record.get(column);

            if (value == null) {
                return null;
            }

            key.append(value.length())
                    .append(':')
                    .append(value);
        }

        return key.toString();
    }

    private Map<String, String> normalizeRecord(
            Map<String, String> values
    ) {

        if (values == null) {
            throw new IllegalArgumentException(
                    "Record values cannot be null."
            );
        }

        Map<String, String> normalized = new LinkedHashMap<>();

        for (Map.Entry<String, String> entry : values.entrySet()) {

            String column = normalizeColumn(entry.getKey());

            if (normalized.containsKey(column)) {
                throw new IllegalArgumentException(
                        "Duplicate column name: " + column
                );
            }

            normalized.put(
                    column,
                    entry.getValue()
            );
        }

        return normalized;
    }

    private String normalizeColumn(
            String columnName
    ) {

        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException(
                    "Column name cannot be blank."
            );
        }

        return columnName.toLowerCase(Locale.ROOT);
    }

    public synchronized Set<String> getNotNullColumns() {
        return Collections.unmodifiableSet(
                new LinkedHashSet<>(notNullColumns)
        );
    }

    public synchronized int getUniqueConstraintCount() {
        return uniqueRules.size();
    }

    public synchronized int getAutoIncrementCount() {
        return autoIncrementRules.size();
    }

    public synchronized int getCheckConstraintCount() {

        int count = 0;

        for (List<CheckEvaluator> evaluators : checkRules.values()) {
            count += evaluators.size();
        }

        return count;
    }

    public synchronized Map<String, Long> getAutoIncrementNextValues() {

        Map<String, Long> result = new LinkedHashMap<>();

        for (Map.Entry<String, AutoIncrementRule> entry
                : autoIncrementRules.entrySet()) {

            result.put(
                    entry.getKey(),
                    entry.getValue().nextValue
            );
        }

        return Collections.unmodifiableMap(result);
    }

    public synchronized void restoreAutoIncrementNextValue(
            String columnName,
            long nextValue
    ) {

        String column = normalizeColumn(columnName);

        AutoIncrementRule rule = autoIncrementRules.get(column);

        if (rule == null) {
            throw new IllegalArgumentException(
                    "AUTO_INCREMENT constraint does not exist for column: "
                            + columnName
            );
        }

        if (nextValue < rule.startingValue) {
            throw new IllegalArgumentException(
                    "Restored next value cannot be smaller than "
                            + "the starting value."
            );
        }

        rule.nextValue = nextValue;
    }
}