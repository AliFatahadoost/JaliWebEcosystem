package jaliwebengine.JaliUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class FileManager {

    private final Path filePath;

    public FileManager(Path filePath) {

        if (filePath == null) {
            throw new IllegalArgumentException(
                    "File path cannot be null."
            );
        }

        this.filePath = filePath;
    }

    // ==========================================
    // BASIC FILE OPERATIONS
    // ==========================================

    public Path getPath() {
        return this.filePath;
    }

    public long getFileSize() throws IOException {
        return Files.size(filePath);
    }

    public boolean exists() {
        return Files.exists(filePath);
    }

    public void deleteFile() throws IOException {
        Files.delete(filePath);
    }

    // ==========================================
    // READING OPERATIONS
    // ==========================================

    public byte[] readAllBytes() throws IOException {
        return Files.readAllBytes(filePath);
    }

    public List<String> readAllLines() throws IOException {
        return Files.readAllLines(
                filePath,
                StandardCharsets.UTF_8
        );
    }

    // Backwards compatibility with the old method.
    public List<String> FileReadAllLines() throws IOException {
        return readAllLines();
    }

    /*
     * Reads a specific amount of bytes starting at a position.
     * If EOF is reached, returns the bytes that were available.
     */
    public byte[] readBytes(
            long startingByte,
            int dataLength
    ) throws IOException {

        if (startingByte < 0) {
            throw new IllegalArgumentException(
                    "Starting byte cannot be negative."
            );
        }

        if (dataLength < 0) {
            throw new IllegalArgumentException(
                    "Data length cannot be negative."
            );
        }

        if (dataLength == 0) {
            return new byte[0];
        }

        ByteBuffer buffer = ByteBuffer.allocate(dataLength);

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.READ
        )) {

            long position = startingByte;

            while (buffer.hasRemaining()) {

                int bytesRead = channel.read(
                        buffer,
                        position
                );

                if (bytesRead == -1) {
                    break;
                }

                if (bytesRead == 0) {
                    continue;
                }

                position += bytesRead;
            }
        }

        return Arrays.copyOf(
                buffer.array(),
                buffer.position()
        );
    }
    
    /*
    * Reads multiple byte ranges using one FileChannel.
    *
    * The map key is the starting byte position.
    * The map value is the number of bytes to read.
    *
    * Returns the data in the same order as the supplied positions.
    */
   public synchronized Map<Long, byte[]> readAtBatch(
           Map<Long, Integer> reads
   ) throws IOException {

       if (reads == null) {
           throw new IllegalArgumentException(
                   "Batch reads cannot be null."
           );
       }

       if (reads.isEmpty()) {
           return Map.of();
       }

       Map<Long, Integer> snapshot =
               new LinkedHashMap<>(reads);

       Map<Long, byte[]> results =
               new LinkedHashMap<>();

       try (FileChannel channel = FileChannel.open(
               filePath,
               StandardOpenOption.READ
       )) {

           for (Map.Entry<Long, Integer> entry
                   : snapshot.entrySet()) {

               Long position = entry.getKey();
               Integer length = entry.getValue();

               if (position == null || position < 0) {
                   throw new IllegalArgumentException(
                           "Read position cannot be null or negative."
                   );
               }

               if (length == null || length < 0) {
                   throw new IllegalArgumentException(
                           "Read length cannot be null or negative."
                   );
               }

               ByteBuffer buffer = ByteBuffer.allocate(length);

               long currentPosition = position;

               while (buffer.hasRemaining()) {

                   int bytesRead = channel.read(
                           buffer,
                           currentPosition
                   );

                   if (bytesRead == -1) {
                       break;
                   }

                   if (bytesRead == 0) {
                       throw new IOException(
                               "Batch read made no progress at position: "
                                       + currentPosition
                       );
                   }

                   currentPosition += bytesRead;
               }

               if (buffer.position() != length) {
                   throw new IOException(
                           "Incomplete batch read at position: "
                                   + position
                   );
               }

               results.put(
                       position,
                       buffer.array()
               );
           }
       }

       return results;
   }

    public String readText(
            long startingByte,
            int dataLength
    ) throws IOException {

        return new String(
                readBytes(startingByte, dataLength),
                StandardCharsets.UTF_8
        );
    }

    // Backwards compatibility with the old method.
    public String readSpecificData(
            int startingByte,
            int dataLength
    ) throws IOException {

        return readText(
                startingByte,
                dataLength
        );
    }

    // ==========================================
    // WRITING OPERATIONS
    // ==========================================

    /*
     * Writes bytes at a specific position.
     *
     * Existing bytes after the written section
     * remain untouched.
     */
    public void writeAt(
            long startingByte,
            byte[] data
    ) throws IOException {

        if (startingByte < 0) {
            throw new IllegalArgumentException(
                    "Starting byte cannot be negative."
            );
        }

        if (data == null) {
            throw new IllegalArgumentException(
                    "Data cannot be null."
            );
        }

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE
        )) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            long position = startingByte;

            while (buffer.hasRemaining()) {

                int written = channel.write(
                        buffer,
                        position
                );

                if (written == 0) {
                    throw new IOException(
                            "Write made no progress."
                    );
                }

                position += written;
            }
        }
    }

    /*
     * Writes multiple byte arrays at their specified
     * file positions using one FileChannel.
     *
     * Performs one durability force after all writes.
     *
     * The map key represents the starting byte position.
     * The map value represents the bytes to write there.
     *
     * This method does not provide transaction rollback.
     * The caller is responsible for recovery if a write fails.
     */
    public synchronized void writeAtBatchAndForce(
            Map<Long, byte[]> writes,
            boolean metadata
    ) throws IOException {

        if (writes == null) {
            throw new IllegalArgumentException(
                    "Batch writes cannot be null."
            );
        }

        if (writes.isEmpty()) {
            return;
        }

        /*
         * Snapshot the input and clone the byte arrays.
         * This prevents external modification during writing.
         */
        Map<Long, byte[]> snapshot =
                new LinkedHashMap<>();

        for (Map.Entry<Long, byte[]> entry
                : writes.entrySet()) {

            Long position = entry.getKey();
            byte[] data = entry.getValue();

            if (position == null || position < 0) {
                throw new IllegalArgumentException(
                        "Write position cannot be null or negative."
                );
            }

            if (data == null) {
                throw new IllegalArgumentException(
                        "Batch write data cannot be null."
                );
            }

            if (snapshot.containsKey(position)) {
                throw new IllegalArgumentException(
                        "Duplicate write position: " + position
                );
            }

            snapshot.put(
                    position,
                    data.clone()
            );
        }

        /*
         * Open one channel for the complete batch.
         */
        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE
        )) {

            /*
             * Write each record at its designated position.
             */
            for (Map.Entry<Long, byte[]> entry
                    : snapshot.entrySet()) {

                long position = entry.getKey();

                ByteBuffer buffer = ByteBuffer.wrap(
                        entry.getValue()
                );

                while (buffer.hasRemaining()) {

                    int written = channel.write(
                            buffer,
                            position
                    );

                    if (written == 0) {
                        throw new IOException(
                                "Batch write made no progress "
                                        + "at position: " + position
                        );
                    }

                    position += written;
                }
            }

            /*
             * Force all batch changes once.
             */
            channel.force(metadata);
        }
    }

    /*
     * Appends binary data to the end of the file.
     */
    public synchronized void appendBytes(
            byte[] data
    ) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Data cannot be null."
            );
        }

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND
        )) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer);

                if (written == 0) {
                    throw new IOException(
                            "Append made no progress."
                    );
                }
            }
        }
    }

    /*
     * Appends binary data and forces it to storage
     * using one FileChannel.
     */
    public synchronized void appendBytesAndForce(
            byte[] data,
            boolean metadata
    ) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Data cannot be null."
            );
        }

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND
        )) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer);

                if (written == 0) {
                    throw new IOException(
                            "Append made no progress."
                    );
                }
            }

            channel.force(metadata);
        }
    }

    public void appendText(String data) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Text data cannot be null."
            );
        }

        appendBytes(
                data.getBytes(StandardCharsets.UTF_8)
        );
    }

    // Backwards compatibility with the old method.
    public void appendToFile(String data) throws IOException {
        appendText(data);
    }

    // ==========================================
    // FILE REPLACEMENT
    // ==========================================

    /*
     * Completely replaces the contents of the file.
     */
    public void overwriteAll(byte[] data) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Data cannot be null."
            );
        }

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING
        )) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer);

                if (written == 0) {
                    throw new IOException(
                            "Write made no progress."
                    );
                }
            }
        }
    }

    public void overwriteAllText(String data) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Text data cannot be null."
            );
        }

        overwriteAll(
                data.getBytes(StandardCharsets.UTF_8)
        );
    }

    /*
     * Changes the file size.
     * This method can shrink a file, but cannot extend it.
     */
    public void truncate(long newSize) throws IOException {

        if (newSize < 0) {
            throw new IllegalArgumentException(
                    "File size cannot be negative."
            );
        }

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.WRITE
        )) {

            channel.truncate(newSize);
        }
    }

    // ==========================================
    // DURABILITY
    // ==========================================

    /*
     * Requests that file changes are forced to storage.
     */
    public void force(boolean metadata) throws IOException {

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.WRITE
        )) {

            channel.force(metadata);
        }
    }

    // ==========================================
    // TEXT METADATA OPERATIONS
    // ==========================================

    /*
     * Updates or removes a specific line in a text file.
     * Intended for metadata, NOT database records.
     */
    public synchronized void updateLineViaRewrite(
            int lineNumber,
            String newLine
    ) throws IOException {

        if (newLine == null) {
            throw new IllegalArgumentException(
                    "New line cannot be null."
            );
        }

        List<String> lines = readAllLines();

        if (lineNumber < 0 || lineNumber >= lines.size()) {
            throw new IndexOutOfBoundsException(
                    "Invalid line number: " + lineNumber
            );
        }

        if (newLine.isEmpty()) {
            lines.remove(lineNumber);
        } else {
            lines.set(lineNumber, newLine);
        }

        Files.write(
                filePath,
                lines,
                StandardCharsets.UTF_8,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
        );
    }

    // ==========================================
    // LEGACY COMPATIBILITY
    // ==========================================

    /*
     * Original method name.
     */
    public void overWriteFile(
            int startByte,
            String data
    ) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Data cannot be null."
            );
        }

        writeAt(
                startByte,
                data.getBytes(StandardCharsets.UTF_8)
        );
    }
}