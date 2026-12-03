package jaliwebengine.JaliUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

public class FileManager {

    private final Path filePath;

    public FileManager(Path filePath) {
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

    // Read the entire file as binary data.
    public byte[] readAllBytes() throws IOException {
        return Files.readAllBytes(filePath);
    }

    // Read the entire file as text.
    public List<String> readAllLines() throws IOException {
        return Files.readAllLines(filePath, StandardCharsets.UTF_8);
    }

    // Backwards compatibility with the old method.
    public List<String> FileReadAllLines() throws IOException {
        return readAllLines();
    }

    // Read a specific amount of bytes starting at a position.
    // If EOF is reached, returns the bytes that were available.
    public byte[] readBytes(long startingByte, int dataLength)
            throws IOException {

        if (startingByte < 0)
            throw new IllegalArgumentException("Starting byte cannot be negative");

        if (dataLength < 0)
            throw new IllegalArgumentException("Data length cannot be negative");

        if (dataLength == 0)
            return new byte[0];

        ByteBuffer buffer = ByteBuffer.allocate(dataLength);

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.READ)) {

            long position = startingByte;

            while (buffer.hasRemaining()) {

                int bytesRead = channel.read(buffer, position);

                if (bytesRead == -1)
                    break;

                if (bytesRead == 0)
                    continue;

                position += bytesRead;
            }
        }

        return Arrays.copyOf(buffer.array(), buffer.position());
    }

    // Read a specific amount of bytes and decode them as UTF-8.
    public String readText(long startingByte, int dataLength)
            throws IOException {

        return new String(
                readBytes(startingByte, dataLength),
                StandardCharsets.UTF_8
        );
    }

    // Backwards compatibility with the old method.
    public String readSpecificData(int startingByte, int dataLength)
            throws IOException {

        return readText(startingByte, dataLength);
    }

    // ==========================================
    // WRITING OPERATIONS
    // ==========================================

    // Write bytes at a specific position.
    // Existing bytes after the written section remain untouched.
    public void writeAt(long startingByte, byte[] data)
            throws IOException {

        if (startingByte < 0)
            throw new IllegalArgumentException("Starting byte cannot be negative");

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE)) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            long position = startingByte;

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer, position);

                if (written == 0)
                    throw new IOException("Write made no progress");

                position += written;
            }
        }
    }

    // Append binary data to the end of the file.
    public synchronized void appendBytes(byte[] data)
            throws IOException {

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND)) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer);

                if (written == 0)
                    throw new IOException("Append made no progress");
            }
        }
    }
    
    /*
     * Appends binary data and forces it to storage
     * using one FileChannel.
     *
     * This avoids opening a separate channel for append
     * and durability operations.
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
                StandardOpenOption.APPEND)) {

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

    // Append text to the end of the file.
    public void appendText(String data) throws IOException {

        appendBytes(data.getBytes(StandardCharsets.UTF_8));
    }

    // Backwards compatibility with the old method.
    public void appendToFile(String data) throws IOException {

        appendText(data);
    }

    // ==========================================
    // FILE REPLACEMENT
    // ==========================================

    // Completely replace the contents of the file.
    public void overwriteAll(byte[] data) throws IOException {

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {

            ByteBuffer buffer = ByteBuffer.wrap(data);

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer);

                if (written == 0)
                    throw new IOException("Write made no progress");
            }
        }
    }

    // Replace the contents of the file with UTF-8 text.
    public void overwriteAllText(String data) throws IOException {

        overwriteAll(data.getBytes(StandardCharsets.UTF_8));
    }

    // Change the file size.
    // This method can shrink a file, but cannot extend it.
    public void truncate(long newSize) throws IOException {

        if (newSize < 0)
            throw new IllegalArgumentException("File size cannot be negative");

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.WRITE)) {

            channel.truncate(newSize);
        }
    }

    // ==========================================
    // DURABILITY
    // ==========================================

    // Request that file changes are forced to storage.
    public void force(boolean metadata) throws IOException {

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.WRITE)) {

            channel.force(metadata);
        }
    }

    // ==========================================
    // TEXT METADATA OPERATIONS
    // ==========================================

    // Update or remove a specific line in a text file.
    // This method is intended for metadata, NOT database records.
    public synchronized void updateLineViaRewrite(
            int lineNumber,
            String newLine) throws IOException {

        List<String> lines = readAllLines();

        if (lineNumber < 0 || lineNumber >= lines.size())
            throw new IndexOutOfBoundsException(
                    "Invalid line number: " + lineNumber
            );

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

    // Original method name.
    public void overWriteFile(int startByte, String data)
            throws IOException {

        writeAt(
                startByte,
                data.getBytes(StandardCharsets.UTF_8)
        );
    }
}