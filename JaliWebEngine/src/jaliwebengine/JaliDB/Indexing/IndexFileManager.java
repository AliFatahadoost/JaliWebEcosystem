package jaliwebengine.JaliDB.Indexing;

import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.zip.CRC32;

public final class IndexFileManager {

    private static final int MAGIC = 0x4A494458; // JIDX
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

        if (keyBytes.length > MAX_KEY_SIZE) {
            throw new IllegalArgumentException(
                    "Index key exceeds maximum supported size."
            );
        }

        appendOperation(OP_INSERT, keyBytes, recordId);

        index.insert(key, recordId);
    }


    /*
     * Removes a key-record association and persists the operation.
     */
    public synchronized void remove(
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

        if (!index.search(key).contains(recordId)) {
            return;
        }

        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);

        appendOperation(OP_REMOVE, keyBytes, recordId);

        index.remove(key, recordId);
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

        ByteBuffer buffer = ByteBuffer.allocate(
                HEADER_SIZE + keyBytes.length + CHECKSUM_SIZE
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

        fileManager.appendBytes(buffer.array());

        /*
         * Request that the operating system flush the file data.
         */
        fileManager.force(true);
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

            /*
             * An incomplete header means the final record
             * was interrupted.
             */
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
             * Apply only after the entire record has passed
             * its structural and checksum validation.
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
         * Remove an incomplete or corrupted trailing record.
         * Previously validated operations remain intact.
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
     * Replays a single operation.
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