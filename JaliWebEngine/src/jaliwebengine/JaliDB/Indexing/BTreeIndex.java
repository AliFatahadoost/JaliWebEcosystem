package jaliwebengine.JaliDB.Indexing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class BTreeIndex implements IndexManager.Index {

    /*
     * Minimum number of children for a non-root node.
     *
     * Maximum keys per node = 2 * MIN_DEGREE - 1.
     */
    private static final int MIN_DEGREE = 8;

    private final boolean unique;

    private Node root;

    /*
     * Total number of record references stored in the index.
     * A key associated with three records contributes three.
     */
    private long totalEntries;


    /*
     * One numeric key can reference multiple records.
     */
    private static final class Entry {

        private final BigDecimal key;
        private final LinkedHashSet<Long> recordIds;

        private Entry(BigDecimal key) {
            this.key = key;
            this.recordIds = new LinkedHashSet<>();
        }
    }


    /*
     * A B-tree node.
     */
    private static final class Node {

        private final ArrayList<Entry> keys;
        private final ArrayList<Node> children;

        private boolean leaf;

        private Node(boolean leaf) {
            this.leaf = leaf;
            this.keys = new ArrayList<>();
            this.children = new ArrayList<>();
        }
    }


    /*
     * Default constructor:
     * duplicate numeric values are allowed.
     */
    public BTreeIndex() {
        this(false);
    }


    /*
     * @param unique true if duplicate numeric keys are forbidden.
     */
    public BTreeIndex(boolean unique) {

        this.unique = unique;
        this.root = new Node(true);
        this.totalEntries = 0;
    }


    /*
     * Inserts a numeric key and its record ID.
     */
    @Override
    public synchronized void insert(
            String key,
            long recordId
    ) {

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }

        BigDecimal numericKey = parseKey(key);

        Entry existing = findEntry(root, numericKey);

        if (existing != null) {

            if (unique && !existing.recordIds.isEmpty()
                    && !existing.recordIds.contains(recordId)) {

                throw new IllegalArgumentException(
                        "Duplicate key is not allowed: " + key
                );
            }

            if (existing.recordIds.add(recordId)) {
                totalEntries++;
            }

            return;
        }

        /*
         * Split the root when it is full.
         */
        if (root.keys.size() == (2 * MIN_DEGREE) - 1) {

            Node newRoot = new Node(false);

            newRoot.children.add(root);

            splitChild(newRoot, 0);

            root = newRoot;
        }

        insertNonFull(root, numericKey, recordId);

        totalEntries++;
    }


    /*
     * Inserts into a node that is not full.
     */
    private void insertNonFull(
            Node node,
            BigDecimal key,
            long recordId
    ) {

        int index = node.keys.size() - 1;

        if (node.leaf) {

            Entry newEntry = new Entry(key);
            newEntry.recordIds.add(recordId);

            node.keys.add(null);

            while (index >= 0
                    && key.compareTo(node.keys.get(index).key) < 0) {

                node.keys.set(
                        index + 1,
                        node.keys.get(index)
                );

                index--;
            }

            node.keys.set(index + 1, newEntry);

        } else {

            while (index >= 0
                    && key.compareTo(node.keys.get(index).key) < 0) {

                index--;
            }

            index++;

            if (node.children.get(index).keys.size()
                    == (2 * MIN_DEGREE) - 1) {

                splitChild(node, index);

                if (key.compareTo(node.keys.get(index).key) > 0) {
                    index++;
                }
            }

            insertNonFull(
                    node.children.get(index),
                    key,
                    recordId
            );
        }
    }


    /*
     * Splits a full child into two nodes.
     */
    private void splitChild(
            Node parent,
            int childIndex
    ) {

        Node fullChild = parent.children.get(childIndex);

        Node newChild = new Node(fullChild.leaf);

        int medianIndex = MIN_DEGREE - 1;

        Entry median = fullChild.keys.get(medianIndex);

        /*
         * Move keys after the median into the new node.
         */
        for (int i = MIN_DEGREE;
             i < fullChild.keys.size();
             i++) {

            newChild.keys.add(fullChild.keys.get(i));
        }

        /*
         * Remove moved keys and median from the original node.
         */
        while (fullChild.keys.size() > medianIndex) {
            fullChild.keys.remove(fullChild.keys.size() - 1);
        }

        /*
         * Move children when this is an internal node.
         */
        if (!fullChild.leaf) {

            for (int i = MIN_DEGREE;
                 i < fullChild.children.size();
                 i++) {

                newChild.children.add(
                        fullChild.children.get(i)
                );
            }

            while (fullChild.children.size() > MIN_DEGREE) {
                fullChild.children.remove(
                        fullChild.children.size() - 1
                );
            }
        }

        parent.children.add(
                childIndex + 1,
                newChild
        );

        parent.keys.add(
                childIndex,
                median
        );
    }


    /*
     * Exact numeric-key search.
     */
    @Override
    public synchronized Set<Long> search(String key) {

        BigDecimal numericKey = parseKey(key);

        Entry entry = findEntry(root, numericKey);

        if (entry == null) {
            return Collections.emptySet();
        }

        return Collections.unmodifiableSet(
                new LinkedHashSet<>(entry.recordIds)
        );
    }


    /*
     * Searches for an entry in the B-tree.
     */
    private Entry findEntry(
            Node node,
            BigDecimal key
    ) {

        int index = 0;

        while (index < node.keys.size()
                && key.compareTo(node.keys.get(index).key) > 0) {

            index++;
        }

        if (index < node.keys.size()
                && key.compareTo(node.keys.get(index).key) == 0) {

            return node.keys.get(index);
        }

        if (node.leaf) {
            return null;
        }

        return findEntry(
                node.children.get(index),
                key
        );
    }


    /*
     * Removes a record reference from a numeric key.
     */
    @Override
    public synchronized void remove(
            String key,
            long recordId
    ) {

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }

        BigDecimal numericKey = parseKey(key);

        Entry entry = findEntry(root, numericKey);

        if (entry == null) {
            return;
        }

        /*
         * Remove only the specified record reference.
         */
        if (!entry.recordIds.remove(recordId)) {
            return;
        }

        totalEntries--;

        /*
         * Keep the numeric key if other records still reference it.
         */
        if (!entry.recordIds.isEmpty()) {
            return;
        }

        deleteKey(root, numericKey);

        /*
         * Collapse the root when it becomes empty.
         */
        if (root.keys.isEmpty()) {

            if (root.leaf) {
                root = new Node(true);
            } else {
                root = root.children.get(0);
            }
        }
    }


    /*
     * B-tree deletion.
     */
    private void deleteKey(
            Node node,
            BigDecimal key
    ) {

        int index = findKeyPosition(node, key);

        /*
         * Key exists in this node.
         */
        if (index < node.keys.size()
                && node.keys.get(index).key.compareTo(key) == 0) {

            if (node.leaf) {

                node.keys.remove(index);

            } else {

                deleteFromInternalNode(
                        node,
                        index
                );
            }

            return;
        }

        /*
         * Key does not exist in this node.
         */
        if (node.leaf) {
            return;
        }

        boolean wasLastChild =
                index == node.keys.size();

        /*
         * Ensure the child has enough keys before descending.
         */
        if (node.children.get(index).keys.size()
                < MIN_DEGREE) {

            fillChild(node, index);
        }

        /*
         * A merge may have changed the child position.
         */
        if (wasLastChild && index > node.keys.size()) {
            deleteKey(
                    node.children.get(index - 1),
                    key
            );
        } else {
            deleteKey(
                    node.children.get(index),
                    key
            );
        }
    }


    /*
     * Deletes a key located inside an internal node.
     */
    private void deleteFromInternalNode(
            Node node,
            int index
    ) {

        Entry target = node.keys.get(index);

        Node leftChild = node.children.get(index);
        Node rightChild = node.children.get(index + 1);

        /*
         * Case 1: left child has enough keys.
         */
        if (leftChild.keys.size() >= MIN_DEGREE) {

            Entry predecessor = getPredecessor(leftChild);

            node.keys.set(index, predecessor);

            deleteKey(
                    leftChild,
                    predecessor.key
            );

        }

        /*
         * Case 2: right child has enough keys.
         */
        else if (rightChild.keys.size() >= MIN_DEGREE) {

            Entry successor = getSuccessor(rightChild);

            node.keys.set(index, successor);

            deleteKey(
                    rightChild,
                    successor.key
            );

        }

        /*
         * Case 3: both children have minimum keys.
         * Merge them with the target key.
         */
        else {

            mergeChildren(node, index);

            deleteKey(
                    leftChild,
                    target.key
            );
        }
    }


    /*
     * Gets the largest entry in a subtree.
     */
    private Entry getPredecessor(Node node) {

        while (!node.leaf) {
            node = node.children.get(
                    node.children.size() - 1
            );
        }

        return node.keys.get(
                node.keys.size() - 1
        );
    }


    /*
     * Gets the smallest entry in a subtree.
     */
    private Entry getSuccessor(Node node) {

        while (!node.leaf) {
            node = node.children.get(0);
        }

        return node.keys.get(0);
    }


    /*
     * Ensures a child has enough keys before descending.
     */
    private void fillChild(
            Node parent,
            int index
    ) {

        /*
         * Borrow from the previous sibling.
         */
        if (index > 0
                && parent.children.get(index - 1).keys.size()
                >= MIN_DEGREE) {

            borrowFromPrevious(parent, index);
        }

        /*
         * Borrow from the next sibling.
         */
        else if (index < parent.keys.size()
                && parent.children.get(index + 1).keys.size()
                >= MIN_DEGREE) {

            borrowFromNext(parent, index);
        }

        /*
         * Merge with the next sibling.
         */
        else if (index < parent.keys.size()) {

            mergeChildren(parent, index);
        }

        /*
         * Merge with the previous sibling.
         */
        else {

            mergeChildren(parent, index - 1);
        }
    }


    /*
     * Borrows a key from the previous sibling.
     */
    private void borrowFromPrevious(
            Node parent,
            int index
    ) {

        Node child = parent.children.get(index);
        Node sibling = parent.children.get(index - 1);

        child.keys.add(
                0,
                parent.keys.get(index - 1)
        );

        parent.keys.set(
                index - 1,
                sibling.keys.remove(
                        sibling.keys.size() - 1
                )
        );

        if (!child.leaf) {

            child.children.add(
                    0,
                    sibling.children.remove(
                            sibling.children.size() - 1
                    )
            );
        }
    }


    /*
     * Borrows a key from the next sibling.
     */
    private void borrowFromNext(
            Node parent,
            int index
    ) {

        Node child = parent.children.get(index);
        Node sibling = parent.children.get(index + 1);

        child.keys.add(
                parent.keys.get(index)
        );

        parent.keys.set(
                index,
                sibling.keys.remove(0)
        );

        if (!child.leaf) {

            child.children.add(
                    sibling.children.remove(0)
            );
        }
    }


    /*
     * Merges two children using the separating parent key.
     */
    private void mergeChildren(
            Node parent,
            int index
    ) {

        Node leftChild = parent.children.get(index);
        Node rightChild = parent.children.get(index + 1);

        leftChild.keys.add(
                parent.keys.remove(index)
        );

        leftChild.keys.addAll(rightChild.keys);

        if (!leftChild.leaf) {
            leftChild.children.addAll(rightChild.children);
        }

        parent.children.remove(index + 1);
    }


    /*
     * Finds the first position whose key is >= the requested key.
     */
    private int findKeyPosition(
            Node node,
            BigDecimal key
    ) {

        int index = 0;

        while (index < node.keys.size()
                && node.keys.get(index).key.compareTo(key) < 0) {

            index++;
        }

        return index;
    }


    /*
     * Range search.
     *
     * A null lower or upper bound means unbounded.
     */
    @Override
    public synchronized Set<Long> rangeSearch(
            String lowerBound,
            boolean includeLower,
            String upperBound,
            boolean includeUpper
    ) {

        BigDecimal lower = lowerBound == null
                ? null
                : parseKey(lowerBound);

        BigDecimal upper = upperBound == null
                ? null
                : parseKey(upperBound);

        if (lower != null && upper != null
                && lower.compareTo(upper) > 0) {

            throw new IllegalArgumentException(
                    "Lower bound cannot be greater than upper bound."
            );
        }

        LinkedHashSet<Long> results = new LinkedHashSet<>();

        collectRange(
                root,
                lower,
                includeLower,
                upper,
                includeUpper,
                results
        );

        return Collections.unmodifiableSet(results);
    }


    /*
     * Traverses the B-tree in sorted order and collects matching IDs.
     */
    private void collectRange(
            Node node,
            BigDecimal lower,
            boolean includeLower,
            BigDecimal upper,
            boolean includeUpper,
            Set<Long> results
    ) {

        for (int i = 0; i < node.keys.size(); i++) {

            if (!node.leaf) {

                collectRange(
                        node.children.get(i),
                        lower,
                        includeLower,
                        upper,
                        includeUpper,
                        results
                );
            }

            Entry entry = node.keys.get(i);

            boolean aboveLower =
                    lower == null
                    || entry.key.compareTo(lower) > 0
                    || (includeLower
                        && entry.key.compareTo(lower) == 0);

            boolean belowUpper =
                    upper == null
                    || entry.key.compareTo(upper) < 0
                    || (includeUpper
                        && entry.key.compareTo(upper) == 0);

            if (aboveLower && belowUpper) {
                results.addAll(entry.recordIds);
            }
        }

        if (!node.leaf) {

            collectRange(
                    node.children.get(node.children.size() - 1),
                    lower,
                    includeLower,
                    upper,
                    includeUpper,
                    results
            );
        }
    }


    /*
     * Removes all keys and record references.
     */
    @Override
    public synchronized void clear() {

        root = new Node(true);
        totalEntries = 0;
    }


    /*
     * Returns the total number of record references.
     */
    @Override
    public synchronized long size() {
        return totalEntries;
    }


    /*
     * Returns whether this index enforces unique keys.
     */
    @Override
    public boolean isUnique() {
        return unique;
    }


    /*
     * Returns the number of distinct numeric keys.
     */
    public synchronized int getDistinctKeyCount() {

        return countKeys(root);
    }


    private int countKeys(Node node) {

        int count = node.keys.size();

        if (!node.leaf) {

            for (Node child : node.children) {
                count += countKeys(child);
            }
        }

        return count;
    }


    /*
     * Converts a string into a validated numeric key.
     */
    private BigDecimal parseKey(String key) {

        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException(
                    "Numeric index key cannot be empty."
            );
        }

        try {
            return new BigDecimal(key.strip());
        } catch (NumberFormatException exception) {

            throw new IllegalArgumentException(
                    "Invalid numeric index key: " + key,
                    exception
            );
        }
    }
}