package jaliwebengine.JaliDB.Indexing;

import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

public final class IndexFileManager {

    private static final int MAGIC = 0x4A494458;
    private static final byte VERSION = 1;

    private static final byte OP_INSERT = 1;
    private static final byte OP_REMOVE = 2;
    private static final byte OP_CLEAR = 3;

    private static final int HEADER_SIZE = 18;
    private static final int CHECKSUM_SIZE = 4;
    private static final int MAX_KEY_SIZE = 16 * 1024 * 1024;

    private final FileManager fileManager;
    private final IndexManager.Index index;

    private long recoveredOperations;

    private static final class PendingInsert {

        private final String key;
        private final byte[] keyBytes;
        private final long recordId;

        private PendingInsert(
                String key,
                byte[] keyBytes,
                long recordId
        ) {
            this.key = key;
            this.keyBytes = keyBytes;
            this.recordId = recordId;
        }
    }

    private static final class PendingRemove {

        private final String key;
        private final byte[] keyBytes;
        private final long recordId;

        private PendingRemove(
                String key,
                byte[] keyBytes,
                long recordId
        ) {
            this.key = key;
            this.keyBytes = keyBytes;
            this.recordId = recordId;
        }
    }

    /*
     * Creates the manager and restores the index from disk.
     */
    public IndexFileManager(
            FileManager fileManager,
            IndexManager.Index index
    ) throws IOException {

        if (fileManager == null || index == null) {
            throw new IllegalArgumentException(
                    "FileManager and Index cannot be null."
            );
        }

        this.fileManager = fileManager;
        this.index = index;
        this.recoveredOperations = 0;

        recover();
    }

    /*
     * Inserts a key-record association and persists the operation.
     */
    public synchronized void insert(
            String key,
            long recordId
    ) throws IOException {

        if (key == null) {
            throw new IllegalArgumentException(
                    "Index key cannot be null."
            );
        }

        if (recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID cannot be negative."
            );
        }

        Set<Long> existing = index.search(key);

        if (existing.contains(recordId)) {
            return;
        }

        if (index.isUnique() && !existing.isEmpty()) {
            throw new IllegalArgumentException(
                    "Duplicate key is not allowed: " + key
            );
        }

        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);

        validateKeySize(keyBytes);

        appendOperation(OP_INSERT, keyBytes, recordId);

        index.insert(key, recordId);
    }

    /*
     * Inserts multiple key-record associations using one
     * persistent append and one durability force.
     */
    public synchronized void insertBatch(
            List<Map.Entry<String, Long>> entries
    ) throws IOException {

        if (entries == null) {
            throw new IllegalArgumentException(
                    "Index entries cannot be null."
            );
        }

        if (entries.isEmpty()) {
            return;
        }

        Map<String, Set<Long>> pendingByKey =
                new LinkedHashMap<>();

        List<PendingInsert> pending =
                new ArrayList<>();

        long totalBytes = 0;

        for (Map.Entry<String, Long> entry : entries) {

            if (entry == null) {
                throw new IllegalArgumentException(
                        "Index entry cannot be null."
                );
            }

            String key = entry.getKey();
            Long recordId = entry.getValue();

            validateKeyAndRecordId(key, recordId);

            byte[] keyBytes =
                    key.getBytes(StandardCharsets.UTF_8);

            validateKeySize(keyBytes);

            Set<Long> existing = index.search(key);

            Set<Long> batchIds =
                    pendingByKey.computeIfAbsent(
                            key,
                            ignored -> new LinkedHashSet<>()
                    );

            if (existing.contains(recordId)
                    || batchIds.contains(recordId)) {
                continue;
            }

            if (index.isUnique()
                    && (!existing.isEmpty() || !batchIds.isEmpty())) {

                throw new IllegalArgumentException(
                        "Duplicate key is not allowed: " + key
                );
            }

            batchIds.add(recordId);

            pending.add(
                    new PendingInsert(
                            key,
                            keyBytes,
                            recordId
                    )
            );

            totalBytes = addOperationSize(
                    totalBytes,
                    keyBytes.length
            );
        }

        if (pending.isEmpty()) {
            return;
        }

        ByteBuffer batchBuffer =
                ByteBuffer.allocate((int) totalBytes);

        for (PendingInsert operation : pending) {

            batchBuffer.put(
                    serializeOperation(
                            OP_INSERT,
                            operation.keyBytes,
                            operation.recordId
                    )
            );
        }

        persistBatch(batchBuffer.array());

        /*
         * Update memory only after the complete batch
         * has been persisted successfully.
         */
        for (PendingInsert operation : pending) {

            index.insert(
                    operation.key,
                    operation.recordId
            );
        }
    }

    /*
     * Removes one key-record association and persists the operation.
     */
    public synchronized void remove(
            String key,
            long recordId
    ) throws IOException {

        validateKeyAndRecordId(key, recordId);

        if (!index.search(key).contains(recordId)) {
            return;
        }

        byte[] keyBytes =
                key.getBytes(StandardCharsets.UTF_8);

        validateKeySize(keyBytes);

        appendOperation(
                OP_REMOVE,
                keyBytes,
                recordId
        );

        index.remove(key, recordId);
    }

    /*
     * Removes multiple key-record associations using one
     * persistent append and one durability force.
     *
     * Duplicate requests and associations that do not exist
     * are ignored.
     *
     * The index is changed in memory only after persistence
     * succeeds.
     */
    public synchronized void removeBatch(
            List<Map.Entry<String, Long>> entries
    ) throws IOException {

        if (entries == null) {
            throw new IllegalArgumentException(
                    "Index entries cannot be null."
            );
        }

        if (entries.isEmpty()) {
            return;
        }

        Map<String, Set<Long>> pendingByKey =
                new LinkedHashMap<>();

        List<PendingRemove> pending =
                new ArrayList<>();

        long totalBytes = 0;

        for (Map.Entry<String, Long> entry : entries) {

            if (entry == null) {
                throw new IllegalArgumentException(
                        "Index entry cannot be null."
                );
            }

            String key = entry.getKey();
            Long recordId = entry.getValue();

            validateKeyAndRecordId(key, recordId);

            byte[] keyBytes =
                    key.getBytes(StandardCharsets.UTF_8);

            validateKeySize(keyBytes);

            Set<Long> pendingIds =
                    pendingByKey.computeIfAbsent(
                            key,
                            ignored -> new LinkedHashSet<>()
                    );

            /*
             * Avoid duplicate removal operations.
             */
            if (!pendingIds.add(recordId)) {
                continue;
            }

            /*
             * Only persist removals for associations
             * that currently exist.
             */
            if (!index.search(key).contains(recordId)) {
                continue;
            }

            pending.add(
                    new PendingRemove(
                            key,
                            keyBytes,
                            recordId
                    )
            );

            totalBytes = addOperationSize(
                    totalBytes,
                    keyBytes.length
            );
        }

        if (pending.isEmpty()) {
            return;
        }

        /*
         * Serialize every removal before touching the file.
         */
        ByteBuffer batchBuffer =
                ByteBuffer.allocate((int) totalBytes);

        for (PendingRemove operation : pending) {

            batchBuffer.put(
                    serializeOperation(
                            OP_REMOVE,
                            operation.keyBytes,
                            operation.recordId
                    )
            );
        }

        /*
         * Persist the entire removal batch.
         */
        persistBatch(batchBuffer.array());

        /*
         * Update memory only after persistence succeeds.
         */
        for (PendingRemove operation : pending) {

            index.remove(
                    operation.key,
                    operation.recordId
            );
        }
    }

    /*
     * Clears the index and persists the operation.
     */
    public synchronized void clear() throws IOException {

        appendOperation(
                OP_CLEAR,
                new byte[0],
                -1
        );

        index.clear();
    }

    /*
     * Returns the number of operations recovered from disk.
     */
    public synchronized long getRecoveredOperations() {
        return recoveredOperations;
    }

    /*
     * Returns the number of indexed record references.
     */
    public synchronized long size() {
        return index.size();
    }

    /*
     * Returns the underlying index.
     */
    public IndexManager.Index getIndex() {
        return index;
    }

    /*
     * Persists an already serialized batch.
     *
     * Attempts to restore the original log length if
     * an append or force operation fails.
     */
    private void persistBatch(
            byte[] batchBytes
    ) throws IOException {

        if (batchBytes == null || batchBytes.length == 0) {
            return;
        }

        long originalFileSize =
                fileManager.exists()
                        ? fileManager.getFileSize()
                        : 0L;

        try {

            fileManager.appendBytesAndForce(
                    batchBytes,
                    true
            );

        } catch (IOException exception) {

            try {

                if (fileManager.exists()) {

                    fileManager.truncate(originalFileSize);

                    fileManager.force(true);
                }

            } catch (Exception rollbackException) {

                exception.addSuppressed(rollbackException);
            }

            throw exception;
        }
    }

    /*
     * Adds the serialized size of one operation safely.
     */
    private long addOperationSize(
            long currentTotal,
            int keyLength
    ) {

        long operationSize =
                (long) HEADER_SIZE
                        + keyLength
                        + CHECKSUM_SIZE;

        long newTotal;

        try {

            newTotal = Math.addExact(
                    currentTotal,
                    operationSize
            );

        } catch (ArithmeticException exception) {

            throw new IllegalArgumentException(
                    "Index batch size exceeds supported limits.",
                    exception
            );
        }

        if (newTotal > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "Index batch exceeds maximum supported size."
            );
        }

        return newTotal;
    }

    /*
     * Validates a key and record ID.
     */
    private void validateKeyAndRecordId(
            String key,
            Long recordId
    ) {

        if (key == null) {
            throw new IllegalArgumentException(
                    "Index key cannot be null."
            );
        }

        if (recordId == null || recordId < 0) {
            throw new IllegalArgumentException(
                    "Record ID must be non-negative."
            );
        }
    }

    /*
     * Validates the encoded key size.
     */
    private void validateKeySize(byte[] keyBytes) {

        if (keyBytes.length > MAX_KEY_SIZE) {
            throw new IllegalArgumentException(
                    "Index key exceeds maximum supported size."
            );
        }
    }

    /*
     * Writes one operation to the binary log.
     *
     * Format:
     *
     * MAGIC          4 bytes
     * VERSION        1 byte
     * OPERATION      1 byte
     * KEY LENGTH     4 bytes
     * RECORD ID      8 bytes
     * KEY DATA       variable
     * CHECKSUM       4 bytes
     */
    private void appendOperation(
            byte operation,
            byte[] keyBytes,
            long recordId
    ) throws IOException {

        byte[] operationBytes = serializeOperation(
                operation,
                keyBytes,
                recordId
        );

        fileManager.appendBytesAndForce(
                operationBytes,
                true
        );
    }

    /*
     * Serializes one operation using the existing log format.
     */
    private byte[] serializeOperation(
            byte operation,
            byte[] keyBytes,
            long recordId
    ) {

        ByteBuffer buffer = ByteBuffer.allocate(
                HEADER_SIZE
                        + keyBytes.length
                        + CHECKSUM_SIZE
        );

        buffer.putInt(MAGIC);
        buffer.put(VERSION);
        buffer.put(operation);
        buffer.putInt(keyBytes.length);
        buffer.putLong(recordId);
        buffer.put(keyBytes);

        CRC32 checksum = new CRC32();

        checksum.update(
                buffer.array(),
                4,
                HEADER_SIZE - 4 + keyBytes.length
        );

        buffer.putInt((int) checksum.getValue());

        return buffer.array();
    }

    /*
     * Reconstructs the index by replaying the binary log.
     */
    private synchronized void recover() throws IOException {

        if (!fileManager.exists()) {
            return;
        }

        byte[] data;

        try {

            data = fileManager.readAllBytes();

        } catch (Exception exception) {

            throw new IOException(
                    "Unable to read index file.",
                    exception
            );
        }

        int position = 0;
        int validLength = 0;

        while (position < data.length) {

            if (data.length - position < HEADER_SIZE) {
                break;
            }

            ByteBuffer buffer = ByteBuffer.wrap(
                    data,
                    position,
                    data.length - position
            );

            int magic = buffer.getInt();
            byte version = buffer.get();
            byte operation = buffer.get();
            int keyLength = buffer.getInt();
            long recordId = buffer.getLong();

            if (magic != MAGIC || version != VERSION) {
                break;
            }

            if (keyLength < 0 || keyLength > MAX_KEY_SIZE) {
                break;
            }

            if (!isValidOperation(operation)) {
                break;
            }

            if (operation == OP_CLEAR) {

                if (keyLength != 0 || recordId != -1) {
                    break;
                }

            } else {

                if (recordId < 0) {
                    break;
                }
            }

            long requiredLength =
                    (long) HEADER_SIZE
                            + keyLength
                            + CHECKSUM_SIZE;

            if (requiredLength > data.length - position) {
                break;
            }

            byte[] keyBytes = new byte[keyLength];

            buffer.get(keyBytes);

            int storedChecksum = buffer.getInt();

            CRC32 checksum = new CRC32();

            checksum.update(
                    data,
                    position + 4,
                    HEADER_SIZE - 4 + keyLength
            );

            if (storedChecksum != (int) checksum.getValue()) {
                break;
            }

            String key = new String(
                    keyBytes,
                    StandardCharsets.UTF_8
            );

            /*
             * Apply an operation only after the complete
             * record passes structural and checksum validation.
             */
            try {

                applyOperation(
                        operation,
                        key,
                        recordId
                );

            } catch (RuntimeException exception) {

                throw new IOException(
                        "Index recovery failed at byte position "
                                + position + ".",
                        exception
                );
            }

            position += (int) requiredLength;

            validLength = position;

            recoveredOperations++;
        }

        /*
         * Remove an incomplete or corrupted trailing operation.
         */
        if (validLength < data.length) {

            try {

                fileManager.truncate(validLength);
                fileManager.force(true);

            } catch (Exception exception) {

                throw new IOException(
                        "Unable to truncate damaged index log.",
                        exception
                );
            }
        }
    }

    /*
     * Replays one operation.
     */
    private void applyOperation(
            byte operation,
            String key,
            long recordId
    ) {

        switch (operation) {

            case OP_INSERT:

                index.insert(key, recordId);
                break;

            case OP_REMOVE:

                index.remove(key, recordId);
                break;

            case OP_CLEAR:

                index.clear();
                break;

            default:

                throw new IllegalArgumentException(
                        "Unknown index operation."
                );
        }
    }

    /*
     * Checks whether an operation code is supported.
     */
    private boolean isValidOperation(byte operation) {

        return operation == OP_INSERT
                || operation == OP_REMOVE
                || operation == OP_CLEAR;
    }
}