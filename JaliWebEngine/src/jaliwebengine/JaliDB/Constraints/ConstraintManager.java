package jaliwebengine.JaliDB.Constraints;

import jaliwebengine.JaliDB.Indexing.IndexManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;


public final class ConstraintManager {

    /*
     * Allows callers to provide their own CHECK expression evaluator.
     */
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


    /*
     * Creates a constraint manager for one table.
     */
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


    /*
     * Registers a NOT NULL constraint.
     */
    public synchronized void addNotNullConstraint(
            String columnName
    ) {

        notNullColumns.add(normalizeColumn(columnName));
    }


    /*
     * Registers a UNIQUE constraint on one column.
     */
    public synchronized void addUniqueConstraint(
            String columnName
    ) throws Exception {

        addUniqueRule(
                Collections.singletonList(
                        normalizeColumn(columnName)
                )
        );
    }


    /*
     * Registers a composite UNIQUE constraint.
     */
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


    /*
     * Registers a PRIMARY KEY constraint.
     *
     * A primary key is NOT NULL and UNIQUE.
     * This overload also enables auto-increment starting at 1.
     */
    public synchronized void addPrimaryKeyConstraint(
            String columnName
    ) throws Exception {

        addPrimaryKeyConstraint(
                columnName,
                1,
                1
        );
    }


    /*
     * Registers a PRIMARY KEY with configurable auto-increment.
     */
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


    /*
     * Registers an AUTO_INCREMENT constraint.
     */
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


    /*
     * Registers a CHECK constraint.
     *
     * The evaluator is responsible for evaluating the expression.
     */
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


    /*
     * Registers a CHECK constraint involving multiple columns.
     */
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
     * Prepares an inserted record.
     *
     * Missing auto-increment values are generated automatically.
     * Explicit auto-increment values advance the sequence when needed.
     *
     * Returns a new map and does not modify the caller's map.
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
     * Validates and indexes a new record.
     *
     * The record should already have been written to table storage.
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

                /*
                 * SQL-style behavior:
                 * if any component is NULL, this row is not
                 * added to the unique index.
                 */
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

            /*
             * Roll back index entries added during this operation.
             */
            for (UniqueRule rule : insertedRules) {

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

            throw exception;
        }
    }

    /*
    * Validates and indexes multiple inserted records.
    *
    * All records are validated before any index is modified.
    * Each UNIQUE index receives one persistent batch operation.
    *
    * Record IDs must be unique within the supplied batch.
    */
   public synchronized void indexInsertedRecords(
           List<Map<String, String>> records,
           List<Long> recordIds
   ) throws Exception {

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

       if (records.isEmpty()) {
           return;
       }

       /*
        * Normalize and validate the complete batch before
        * performing any persistent index operation.
        */
       List<Map<String, String>> normalizedRecords =
               new ArrayList<>();

       Set<Long> seenRecordIds =
               new LinkedHashSet<>();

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

       /*
        * Track completed index batches so they can be rolled back
        * if a later UNIQUE index operation fails.
        */
       List<UniqueRule> insertedRules =
               new ArrayList<>();

       try {

           for (UniqueRule rule : uniqueRules) {

               List<Map.Entry<String, Long>> entries =
                       new ArrayList<>();

               /*
                * Build all associations for this UNIQUE constraint.
                */
               for (int i = 0; i < normalizedRecords.size(); i++) {

                   String key = buildUniqueKey(
                           normalizedRecords.get(i),
                           rule.columns
                   );

                   /*
                    * SQL-style NULL behavior:
                    * records containing NULL in any component
                    * are excluded from the UNIQUE index.
                    */
                   if (key == null) {
                       continue;
                   }

                   entries.add(
                           new java.util.AbstractMap.SimpleImmutableEntry<>(
                                   key,
                                   recordIds.get(i)
                           )
                   );
               }

               if (entries.isEmpty()) {
                   continue;
               }

               /*
                * Persist all associations for this constraint
                * through one batch operation.
                */
               indexManager.insertBatch(
                       rule.indexName,
                       entries
               );

               insertedRules.add(rule);
           }

       } catch (Exception exception) {

           /*
            * Roll back previously completed index batches.
            */
           for (UniqueRule rule : insertedRules) {

               for (int i = 0; i < normalizedRecords.size(); i++) {

                   String key = buildUniqueKey(
                           normalizedRecords.get(i),
                           rule.columns
                   );

                   if (key == null) {
                       continue;
                   }

                   try {

                       indexManager.remove(
                               rule.indexName,
                               key,
                               recordIds.get(i)
                       );

                   } catch (Exception rollbackException) {

                       exception.addSuppressed(
                               rollbackException
                       );
                   }
               }
           }

           throw exception;
       }
   }
    
    /*
     * Removes a record's unique-index associations.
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

        /*
         * NOT NULL validation.
         */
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

        /*
         * CHECK validation.
         */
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
     * Creates the internal UNIQUE index.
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


    /*
     * Generates a collision-resistant index name.
     */
    private String generateIndexName(
            List<String> columns
    ) {

        StringBuilder source = new StringBuilder();

        source.append("unique:");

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
     * Builds a collision-safe composite index key.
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


    /*
     * Normalizes record column names.
     */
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


    /*
     * Normalizes a column name.
     */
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


    /*
     * Returns registered NOT NULL columns.
     */
    public synchronized Set<String> getNotNullColumns() {

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(notNullColumns)
        );
    }


    /*
     * Returns the number of UNIQUE rules.
     */
    public synchronized int getUniqueConstraintCount() {
        return uniqueRules.size();
    }


    /*
     * Returns the number of AUTO_INCREMENT rules.
     */
    public synchronized int getAutoIncrementCount() {
        return autoIncrementRules.size();
    }


    /*
     * Returns the number of CHECK rules.
     */
    public synchronized int getCheckConstraintCount() {

        int count = 0;

        for (List<CheckEvaluator> evaluators : checkRules.values()) {
            count += evaluators.size();
        }

        return count;
    }
    
    /*
    * Returns the next value for every AUTO_INCREMENT column.
    */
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
 

   /*
    * Restores the next value of an existing AUTO_INCREMENT column.
    */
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