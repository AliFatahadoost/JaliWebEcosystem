package jaliwebengine.JaliDB.Indexing;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class IndexManager {

    /*
     * Contract that every index implementation must follow.
     *
     * BTreeIndex and HashIndex will implement this interface.
     */
    public interface Index {

        void insert(String key, long recordId);

        void remove(String key, long recordId);

        Set<Long> search(String key);

        Set<Long> rangeSearch(
                String lowerBound,
                boolean includeLower,
                String upperBound,
                boolean includeUpper
        );

        void clear();

        long size();

        boolean isUnique();
    }


    /*
     * Maps index names to their implementations.
     */
    private final Map<String, Index> indexes;


    public IndexManager() {
        this.indexes = new LinkedHashMap<>();
    }


    /*
     * Registers an index.
     */
    public synchronized void registerIndex(
            String indexName,
            Index index
    ) {

        String normalizedName = normalizeName(indexName);

        if (index == null) {
            throw new IllegalArgumentException(
                    "Index cannot be null."
            );
        }

        if (indexes.containsKey(normalizedName)) {
            throw new IllegalArgumentException(
                    "An index with this name already exists: "
                            + indexName
            );
        }

        indexes.put(normalizedName, index);
    }


    /*
     * Removes an index from the manager.
     */
    public synchronized void unregisterIndex(
            String indexName
    ) {

        String normalizedName = normalizeName(indexName);

        if (!indexes.containsKey(normalizedName)) {
            throw new IllegalArgumentException(
                    "Index does not exist: " + indexName
            );
        }

        indexes.remove(normalizedName);
    }


    /*
     * Checks whether an index is registered.
     */
    public synchronized boolean hasIndex(
            String indexName
    ) {

        return indexes.containsKey(
                normalizeName(indexName)
        );
    }


    /*
     * Inserts a record reference into an index.
     */
    public synchronized void insert(
            String indexName,
            String key,
            long recordId
    ) {

        validateRecordId(recordId);

        getIndex(indexName).insert(key, recordId);
    }


    /*
     * Removes a record reference from an index.
     */
    public synchronized void remove(
            String indexName,
            String key,
            long recordId
    ) {

        validateRecordId(recordId);

        getIndex(indexName).remove(key, recordId);
    }


    /*
     * Searches for records matching an exact key.
     */
    public synchronized Set<Long> search(
            String indexName,
            String key
    ) {

        Set<Long> result =
                getIndex(indexName).search(key);

        return immutableCopy(result);
    }


    /*
     * Searches for records inside a key range.
     *
     * Whether this operation is supported depends on
     * the registered index implementation.
     */
    public synchronized Set<Long> rangeSearch(
            String indexName,
            String lowerBound,
            boolean includeLower,
            String upperBound,
            boolean includeUpper
    ) {

        Set<Long> result =
                getIndex(indexName).rangeSearch(
                        lowerBound,
                        includeLower,
                        upperBound,
                        includeUpper
                );

        return immutableCopy(result);
    }


    /*
     * Clears the contents of an index without unregistering it.
     */
    public synchronized void clearIndex(
            String indexName
    ) {

        getIndex(indexName).clear();
    }


    /*
     * Returns the number of entries in an index.
     */
    public synchronized long getIndexSize(
            String indexName
    ) {

        return getIndex(indexName).size();
    }


    /*
     * Checks whether an index enforces uniqueness.
     */
    public synchronized boolean isUnique(
            String indexName
    ) {

        return getIndex(indexName).isUnique();
    }


    /*
     * Returns the number of registered indexes.
     */
    public synchronized int getIndexCount() {

        return indexes.size();
    }


    /*
     * Returns a snapshot of registered index names.
     */
    public synchronized Set<String> getIndexNames() {

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(indexes.keySet())
        );
    }


    /*
     * Removes all registered indexes.
     */
    public synchronized void clearAll() {

        for (Index index : indexes.values()) {
            index.clear();
        }

        indexes.clear();
    }


    /*
     * Retrieves an index or throws an exception.
     */
    private Index getIndex(String indexName) {

        String normalizedName = normalizeName(indexName);

        Index index = indexes.get(normalizedName);

        if (index == null) {
            throw new IllegalArgumentException(
                    "Index does not exist: " + indexName
            );
        }

        return index;
    }


    /*
     * Normalizes index names for case-insensitive lookup.
     */
    private String normalizeName(String name) {

        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(
                    "Index name cannot be empty."
            );
        }

        return name.strip().toLowerCase(Locale.ROOT);
    }


    /*
     * Prevents invalid record identifiers.
     */
    private void validateRecordId(long recordId) {

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }
    }


    /*
     * Returns a safe, immutable result.
     */
    private Set<Long> immutableCopy(Set<Long> result) {

        if (result == null) {
            throw new IllegalStateException(
                    "Index returned a null search result."
            );
        }

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(result)
        );
    }
}