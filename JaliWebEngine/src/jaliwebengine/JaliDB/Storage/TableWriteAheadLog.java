package jaliwebengine.JaliDB.Storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Append-only, checksummed write-ahead journal.
 *
 * Each journal entry contains:
 * - A monotonically increasing sequence number.
 * - A record type.
 * - The originating instruction ID.
 * - An opaque payload supplied by the caller.
 *
 * This class provides durable journal storage and recovery
 * of complete journal entries. It does not itself execute
 * database mutations or decide transaction outcomes.
 */
public final class TableWriteAheadLog {

    private static final int MAGIC = 0x4A57414C;
    private static final byte VERSION = 1;

    private static final int HEADER_SIZE = 20;
    private static final int CHECKSUM_SIZE = 4;

    private static final int MAX_INSTRUCTION_ID_BYTES = 128;
    private static final int MAX_PAYLOAD_SIZE = 64 * 1024 * 1024;

    private final Path filePath;

    private long nextSequence;

    /**
     * Types of records supported by the journal.
     */
    public enum RecordType {

        PREPARE((byte) 1),
        COMMIT((byte) 2),
        ABORT((byte) 3),
        CHECKPOINT((byte) 4);

        private final byte code;

        RecordType(byte code) {
            this.code = code;
        }

        private byte getCode() {
            return code;
        }

        private static RecordType fromCode(byte code)
                throws IOException {

            for (RecordType type : values()) {

                if (type.code == code) {
                    return type;
                }
            }

            throw new IOException(
                    "Unknown write-ahead log record type: " + code
            );
        }
    }

    /**
     * Immutable recovered journal entry.
     */
    public static final class JournalRecord {

        private final long sequence;
        private final RecordType type;
        private final String instructionId;
        private final byte[] payload;

        private JournalRecord(
                long sequence,
                RecordType type,
                String instructionId,
                byte[] payload) {

            this.sequence = sequence;
            this.type = type;
            this.instructionId = instructionId;
            this.payload = payload.clone();
        }

        public long getSequence() {
            return sequence;
        }

        public RecordType getType() {
            return type;
        }

        public String getInstructionId() {
            return instructionId;
        }

        public byte[] getPayload() {
            return payload.clone();
        }
    }

    /**
     * Opens or creates a journal file.
     *
     * The journal's existing records are scanned to determine
     * the next sequence number.
     */
    public TableWriteAheadLog(Path filePath) throws IOException {

        if (filePath == null) {
            throw new IllegalArgumentException(
                    "Journal file path cannot be null."
            );
        }

        this.filePath = filePath.toAbsolutePath().normalize();

        Path parent = this.filePath.getParent();

        if (parent != null) {
            Files.createDirectories(parent);
        }

        if (!Files.exists(this.filePath)) {
            Files.createFile(this.filePath);
        }

        this.nextSequence = 1;

        List<JournalRecord> recovered = scanAndRepairTail();

        if (!recovered.isEmpty()) {

            long lastSequence =
                    recovered.get(recovered.size() - 1).getSequence();

            if (lastSequence == Long.MAX_VALUE) {
                throw new IOException(
                        "Journal sequence number is exhausted."
                );
            }

            this.nextSequence = lastSequence + 1;
        }
    }

    /**
     * Appends one journal record and forces it to storage
     * before returning.
     *
     * The caller must append its PREPARE record before applying
     * the associated database mutations.
     */
    public synchronized long append(
            RecordType type,
            String instructionId,
            byte[] payload
    ) throws IOException {

        if (type == null) {
            throw new IllegalArgumentException(
                    "Journal record type cannot be null."
            );
        }

        if (instructionId == null || instructionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Instruction ID cannot be blank."
            );
        }

        if (payload == null) {
            throw new IllegalArgumentException(
                    "Journal payload cannot be null."
            );
        }

        byte[] instructionIdBytes =
                instructionId.getBytes(StandardCharsets.UTF_8);

        if (instructionIdBytes.length == 0
                || instructionIdBytes.length > MAX_INSTRUCTION_ID_BYTES) {

            throw new IllegalArgumentException(
                    "Instruction ID exceeds the journal limit."
            );
        }

        if (payload.length > MAX_PAYLOAD_SIZE) {
            throw new IllegalArgumentException(
                    "Journal payload exceeds the maximum size."
            );
        }

        if (nextSequence == Long.MAX_VALUE) {
            throw new IOException(
                    "Journal sequence number is exhausted."
            );
        }

        long sequence = nextSequence;

        long totalLength =
                (long) HEADER_SIZE
                        + instructionIdBytes.length
                        + payload.length
                        + CHECKSUM_SIZE;

        if (totalLength > Integer.MAX_VALUE) {
            throw new IOException(
                    "Journal record is too large."
            );
        }

        ByteBuffer buffer =
                ByteBuffer.allocate((int) totalLength);

        buffer.putInt(MAGIC);
        buffer.put(VERSION);
        buffer.put(type.getCode());
        buffer.putLong(sequence);
        buffer.putShort((short) instructionIdBytes.length);
        buffer.putInt(payload.length);

        buffer.put(instructionIdBytes);
        buffer.put(payload);

        CRC32 checksum = new CRC32();

        checksum.update(
                buffer.array(),
                0,
                buffer.position()
        );

        buffer.putInt((int) checksum.getValue());
        buffer.flip();

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.WRITE,
                StandardOpenOption.APPEND
        )) {

            while (buffer.hasRemaining()) {

                int written = channel.write(buffer);

                if (written == 0) {
                    throw new IOException(
                            "Journal append made no progress."
                    );
                }
            }

            /*
             * Journal records must be durable before the
             * corresponding database mutation proceeds.
             */
            channel.force(true);
        }

        nextSequence++;

        return sequence;
    }

    /**
     * Reads all valid journal records.
     *
     * An incomplete trailing record is treated as a torn write
     * and removed. A checksum mismatch or malformed complete
     * record is reported as corruption.
     */
    public synchronized List<JournalRecord> readAllRecords()
            throws IOException {

        return Collections.unmodifiableList(
                scanAndRepairTail()
        );
    }

    /**
     * Returns the journal file path.
     */
    public Path getFilePath() {
        return filePath;
    }

    /**
     * Returns the next sequence number that will be assigned.
     */
    public synchronized long getNextSequence() {
        return nextSequence;
    }

    /**
     * Scans records in sequence order and repairs only an
     * incomplete trailing record.
     */
    private List<JournalRecord> scanAndRepairTail()
            throws IOException {

        List<JournalRecord> records =
                new ArrayList<>();

        try (FileChannel channel = FileChannel.open(
                filePath,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        )) {

            long fileSize = channel.size();
            long position = 0;
            long expectedSequence = 1;

            while (position < fileSize) {

                long remaining = fileSize - position;

                /*
                 * A partial header can only be a trailing
                 * incomplete write.
                 */
                if (remaining < HEADER_SIZE) {
                    repairTrailingBytes(channel, position);
                    break;
                }

                ByteBuffer header =
                        ByteBuffer.allocate(HEADER_SIZE);

                readFully(channel, header, position);

                header.flip();

                int magic = header.getInt();
                byte version = header.get();
                byte typeCode = header.get();
                long sequence = header.getLong();

                int instructionIdLength =
                        Short.toUnsignedInt(header.getShort());

                int payloadLength = header.getInt();

                if (magic != MAGIC) {
                    throw new IOException(
                            "Invalid journal magic at byte " + position
                    );
                }

                if (version != VERSION) {
                    throw new IOException(
                            "Unsupported journal version: " + version
                    );
                }

                RecordType type =
                        RecordType.fromCode(typeCode);

                if (sequence != expectedSequence) {
                    throw new IOException(
                            "Invalid journal sequence at byte " + position
                    );
                }

                if (instructionIdLength == 0
                        || instructionIdLength > MAX_INSTRUCTION_ID_BYTES) {

                    throw new IOException(
                            "Invalid instruction ID length at byte "
                                    + position
                    );
                }

                if (payloadLength < 0
                        || payloadLength > MAX_PAYLOAD_SIZE) {

                    throw new IOException(
                            "Invalid journal payload length at byte "
                                    + position
                    );
                }

                long recordLength =
                        (long) HEADER_SIZE
                                + instructionIdLength
                                + payloadLength
                                + CHECKSUM_SIZE;

                if (recordLength > remaining) {

                    repairTrailingBytes(channel, position);
                    break;
                }

                int bodyLength =
                        instructionIdLength + payloadLength;

                ByteBuffer body =
                        ByteBuffer.allocate(
                                bodyLength + CHECKSUM_SIZE
                        );

                readFully(
                        channel,
                        body,
                        position + HEADER_SIZE
                );

                body.flip();

                byte[] instructionIdBytes =
                        new byte[instructionIdLength];

                body.get(instructionIdBytes);

                byte[] payload =
                        new byte[payloadLength];

                body.get(payload);

                int storedChecksum = body.getInt();

                CRC32 checksum = new CRC32();

                ByteBuffer checksumHeader =
                        ByteBuffer.allocate(HEADER_SIZE);

                checksumHeader.putInt(magic);
                checksumHeader.put(version);
                checksumHeader.put(typeCode);
                checksumHeader.putLong(sequence);
                checksumHeader.putShort(
                        (short) instructionIdLength
                );
                checksumHeader.putInt(payloadLength);

                checksum.update(
                        checksumHeader.array(),
                        0,
                        HEADER_SIZE
                );

                checksum.update(instructionIdBytes);
                checksum.update(payload);

                if ((int) checksum.getValue() != storedChecksum) {
                    throw new IOException(
                            "Journal checksum mismatch at byte "
                                    + position
                    );
                }

                String instructionId =
                        new String(
                                instructionIdBytes,
                                StandardCharsets.UTF_8
                        );

                if (instructionId.isBlank()) {
                    throw new IOException(
                            "Journal contains a blank instruction ID."
                    );
                }

                records.add(
                        new JournalRecord(
                                sequence,
                                type,
                                instructionId,
                                payload
                        )
                );

                position += recordLength;
                expectedSequence++;
            }
        }

        return records;
    }

    /**
     * Removes incomplete trailing bytes and forces the repaired
     * file length to storage.
     */
    private void repairTrailingBytes(
            FileChannel channel,
            long validLength
    ) throws IOException {

        channel.truncate(validLength);
        channel.force(true);
    }

    /**
     * Reads the requested buffer completely using positional reads.
     */
    private void readFully(
            FileChannel channel,
            ByteBuffer buffer,
            long position
    ) throws IOException {

        long currentPosition = position;

        while (buffer.hasRemaining()) {

            int bytesRead = channel.read(
                    buffer,
                    currentPosition
            );

            if (bytesRead < 0) {
                throw new IOException(
                        "Unexpected end of journal file."
                );
            }

            if (bytesRead == 0) {
                throw new IOException(
                        "Journal read made no progress."
                );
            }

            currentPosition += bytesRead;
        }
    }
}