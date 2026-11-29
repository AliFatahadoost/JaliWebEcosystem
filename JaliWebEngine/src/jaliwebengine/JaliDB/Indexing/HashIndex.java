package jaliwebengine.JaliDB.Indexing;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class HashIndex implements IndexManager.Index {

    /*
     * Maps each indexed value to the record IDs containing it.
     */
    private final Map<String, LinkedHashSet<Long>> index;

    /*
     * Whether duplicate keys are forbidden.
     */
    private final boolean unique;

    /*
     * Total number of key-record associations.
     */
    private long totalEntries;


    /*
     * Default constructor.
     * Allows duplicate keys.
     */
    public HashIndex() {
        this(false);
    }


    /*
     * @param unique true to enforce unique indexed values.
     */
    public HashIndex(boolean unique) {

        this.unique = unique;
        this.index = new HashMap<>();
        this.totalEntries = 0;
    }


    /*
     * Inserts a key and its associated record ID.
     */
    @Override
    public synchronized void insert(
            String key,
            long recordId
    ) {

        validateKey(key);
        validateRecordId(recordId);

        LinkedHashSet<Long> recordIds = index.get(key);

        if (recordIds == null) {

            recordIds = new LinkedHashSet<>();

            recordIds.add(recordId);

            index.put(key, recordIds);

            totalEntries++;

            return;
        }

        /*
         * Unique indexes cannot associate different records
         * with the same key.
         */
        if (unique
                && !recordIds.contains(recordId)
                && !recordIds.isEmpty()) {

            throw new IllegalArgumentException(
                    "Duplicate key is not allowed: " + key
            );
        }

        /*
         * Avoid counting duplicate insertions twice.
         */
        if (recordIds.add(recordId)) {
            totalEntries++;
        }
    }


    /*
     * Removes a record ID from a key.
     */
    @Override
    public synchronized void remove(
            String key,
            long recordId
    ) {

        validateKey(key);
        validateRecordId(recordId);

        LinkedHashSet<Long> recordIds = index.get(key);

        if (recordIds == null) {
            return;
        }

        if (!recordIds.remove(recordId)) {
            return;
        }

        totalEntries--;

        /*
         * Remove the key entirely when no records reference it.
         */
        if (recordIds.isEmpty()) {
            index.remove(key);
        }
    }


    /*
     * Returns all record IDs associated with an exact key.
     */
    @Override
    public synchronized Set<Long> search(String key) {

        validateKey(key);

        LinkedHashSet<Long> recordIds = index.get(key);

        if (recordIds == null) {
            return Collections.emptySet();
        }

        /*
         * Return a defensive copy so callers cannot modify
         * the internal index.
         */
        return Collections.unmodifiableSet(
                new LinkedHashSet<>(recordIds)
        );
    }


    /*
     * Hash indexes do not support ordered range searches.
     */
    @Override
    public synchronized Set<Long> rangeSearch(
            String lowerBound,
            boolean includeLower,
            String upperBound,
            boolean includeUpper
    ) {

        throw new UnsupportedOperationException(
                "Range searches are not supported by HashIndex. "
                + "Use BTreeIndex for ordered numeric searches."
        );
    }


    /*
     * Removes every indexed key and record reference.
     */
    @Override
    public synchronized void clear() {

        index.clear();

        totalEntries = 0;
    }


    /*
     * Returns the number of key-record associations.
     */
    @Override
    public synchronized long size() {

        return totalEntries;
    }


    /*
     * Returns whether this index enforces uniqueness.
     */
    @Override
    public boolean isUnique() {

        return unique;
    }


    /*
     * Returns the number of distinct indexed keys.
     */
    public synchronized int getDistinctKeyCount() {

        return index.size();
    }


    /*
     * Returns whether a key exists.
     */
    public synchronized boolean containsKey(String key) {

        validateKey(key);

        return index.containsKey(key);
    }


    /*
     * Returns whether a particular record is indexed
     * under a particular key.
     */
    public synchronized boolean contains(
            String key,
            long recordId
    ) {

        validateKey(key);
        validateRecordId(recordId);

        Set<Long> recordIds = index.get(key);

        return recordIds != null
                && recordIds.contains(recordId);
    }


    /*
     * Returns an immutable snapshot of all indexed keys.
     */
    public synchronized Set<String> getKeys() {

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(index.keySet())
        );
    }


    /*
     * Returns the number of records associated with a key.
     */
    public synchronized int getRecordCount(String key) {

        validateKey(key);

        Set<Long> recordIds = index.get(key);

        return recordIds == null
                ? 0
                : recordIds.size();
    }


    /*
     * Validates indexed keys.
     */
    private void validateKey(String key) {

        if (key == null) {

            throw new IllegalArgumentException(
                    "Hash index key cannot be null."
            );
        }
    }


    /*
     * Validates record identifiers.
     */
    private void validateRecordId(long recordId) {

        if (recordId < 0) {

            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }
    }
}