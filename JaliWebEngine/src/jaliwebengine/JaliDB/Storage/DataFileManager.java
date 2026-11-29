package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.regex.Pattern;

public final class DataFileManager {

    private static final String COUNTER_FILE = "nextId.bin";
    private static final int COUNTER_SIZE = Long.BYTES;

    private static final Pattern VALID_REFERENCE =
            Pattern.compile("[1-9][0-9]*");

    private final DirectoryManager columnDirectory;
    private final FileManager counterFile;

    private long nextId;


    /*
     * Creates or opens the storage directory for one DataFile column.
     */
    public DataFileManager(
            DirectoryManager tableDirectory,
            String columnName
    ) throws Exception {

        if (tableDirectory == null) {
            throw new IllegalArgumentException(
                    "Table directory cannot be null."
            );
        }

        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException(
                    "Column name cannot be empty."
            );
        }

        this.columnDirectory =
                tableDirectory.createInnerDir(columnName);

        this.counterFile =
                columnDirectory.createInnerFile(COUNTER_FILE);

        initializeCounter();
    }


    /*
     * Saves binary content and returns its generated reference.
     *
     * Example returned references: "1", "2", "3".
     */
    public synchronized String store(byte[] content)
            throws Exception {

        if (content == null) {
            throw new IllegalArgumentException(
                    "Content cannot be null."
            );
        }

        if (nextId == Long.MAX_VALUE) {
            throw new IOException(
                    "DataFile identifier limit reached."
            );
        }

        long allocatedId = nextId;

        // Persist the next identifier BEFORE writing the content.
        // This prevents an identifier from being reused after a crash.
        persistNextId(allocatedId + 1);

        String reference = Long.toString(allocatedId);

        FileManager contentFile =
                columnDirectory.createInnerFile(reference);

        try {
            contentFile.overwriteAll(content);
            contentFile.force(true);
        } catch (Exception e) {
            // The identifier remains consumed.
            // This avoids accidental reuse if the write partially succeeded.
            throw new IOException(
                    "Failed to store DataFile content.",
                    e
            );
        }

        return reference;
    }


    /*
     * Reads binary content using its reference.
     */
    public synchronized byte[] read(String reference)
            throws Exception {

        validateReference(reference);

        if (!columnDirectory.hasFile(reference)) {
            throw new IOException(
                    "DataFile does not exist: " + reference
            );
        }

        FileManager contentFile =
                columnDirectory.getFile(reference);

        if (contentFile == null || !contentFile.exists()) {
            throw new IOException(
                    "DataFile is missing: " + reference
            );
        }

        return contentFile.readAllBytes();
    }


    /*
     * Deletes an individual content file.
     */
    public synchronized void delete(String reference)
            throws Exception {

        validateReference(reference);

        if (!columnDirectory.hasFile(reference)) {
            throw new IOException(
                    "DataFile does not exist: " + reference
            );
        }

        FileManager contentFile =
                columnDirectory.getFile(reference);

        if (contentFile == null) {
            throw new IOException(
                    "DataFile reference is invalid: " + reference
            );
        }

        contentFile.deleteFile();

        // Refresh the directory cache after deletion.
        columnDirectory.refreshContents();
    }


    /*
     * Checks whether a reference exists.
     */
    public synchronized boolean exists(String reference) {

        try {
            validateReference(reference);

            if (!columnDirectory.hasFile(reference)) {
                return false;
            }

            FileManager file =
                    columnDirectory.getFile(reference);

            return file != null && file.exists();

        } catch (IllegalArgumentException e) {
            return false;
        }
    }


    /*
     * Returns the directory used by this DataFile column.
     */
    public DirectoryManager getColumnDirectory() {
        return columnDirectory;
    }


    /*
     * Returns the next identifier that will be allocated.
     */
    public synchronized long getNextId() {
        return nextId;
    }


    /*
     * Initializes the identifier counter.
     *
     * A new column starts at identifier 1.
     * Existing columns load their persisted counter.
     */
    private void initializeCounter() throws Exception {

        if (counterFile.getFileSize() == 0) {
            nextId = 1;
            persistNextId(nextId);
            return;
        }

        byte[] data = counterFile.readAllBytes();

        if (data.length != COUNTER_SIZE) {
            throw new IOException(
                    "DataFile counter is corrupted."
            );
        }

        long storedNextId =
                ByteBuffer.wrap(data)
                        .order(ByteOrder.BIG_ENDIAN)
                        .getLong();

        if (storedNextId < 1) {
            throw new IOException(
                    "Invalid DataFile counter value."
            );
        }

        nextId = storedNextId;
    }


    /*
     * Persists the next identifier as an eight-byte binary number.
     */
    private void persistNextId(long id) throws Exception {

        if (id < 1) {
            throw new IllegalArgumentException(
                    "Invalid DataFile identifier."
            );
        }

        byte[] data =
                ByteBuffer.allocate(COUNTER_SIZE)
                        .order(ByteOrder.BIG_ENDIAN)
                        .putLong(id)
                        .array();

        counterFile.overwriteAll(data);
        counterFile.force(true);

        nextId = id;
    }


    /*
     * Prevents invalid filenames and directory traversal.
     */
    private void validateReference(String reference) {

        if (reference == null
                || !VALID_REFERENCE.matcher(reference).matches()) {

            throw new IllegalArgumentException(
                    "Invalid DataFile reference."
            );
        }
    }
}