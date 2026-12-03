package jaliwebengine.JaliDB.Transactions;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable, versioned representation of a table mutation.
 *
 * The payload contains enough information to identify the
 * affected records and their resulting values.
 *
 * This class only serializes and deserializes mutation data.
 * It does not apply mutations to storage or indexes.
 */
public final class MutationPayload {

    private static final int MAGIC = 0x4A4D5059;
    private static final short VERSION = 1;

    private static final int MAX_RECORDS = 1_000_000;
    private static final int MAX_COLUMNS = 100_000;
    private static final int MAX_STRING_BYTES = 16 * 1024 * 1024;
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024 * 1024;

    public enum MutationType {

        INSERT((byte) 1),
        UPDATE((byte) 2);

        private final byte code;

        MutationType(byte code) {
            this.code = code;
        }

        private byte getCode() {
            return code;
        }

        private static MutationType fromCode(byte code)
                throws IOException {

            for (MutationType type : values()) {

                if (type.code == code) {
                    return type;
                }
            }

            throw new IOException(
                    "Unknown mutation type: " + code
            );
        }
    }

    /**
     * One record affected by a mutation.
     */
    public static final class Entry {

        private final long recordId;
        private final Map<String, String> values;

        public Entry(
                long recordId,
                Map<String, String> values
        ) {

            if (recordId < 0) {
                throw new IllegalArgumentException(
                        "Record ID cannot be negative."
                );
            }

            if (values == null || values.isEmpty()) {
                throw new IllegalArgumentException(
                        "Record values cannot be empty."
                );
            }

            LinkedHashMap<String, String> copy =
                    new LinkedHashMap<>();

            for (Map.Entry<String, String> value
                    : values.entrySet()) {

                if (value.getKey() == null
                        || value.getKey().isBlank()) {

                    throw new IllegalArgumentException(
                            "Column name cannot be empty."
                    );
                }

                copy.put(value.getKey(), value.getValue());
            }

            this.recordId = recordId;

            this.values = Collections.unmodifiableMap(copy);
        }

        public long getRecordId() {
            return recordId;
        }

        public Map<String, String> getValues() {
            return values;
        }

        public DatabaseRecord toDatabaseRecord() {
            return new DatabaseRecord(values);
        }
    }

    private final MutationType mutationType;
    private final List<Entry> entries;

    public MutationPayload(
            MutationType mutationType,
            List<Entry> entries
    ) {

        if (mutationType == null) {
            throw new IllegalArgumentException(
                    "Mutation type cannot be null."
            );
        }

        if (entries == null || entries.isEmpty()) {
            throw new IllegalArgumentException(
                    "Mutation entries cannot be empty."
            );
        }

        if (entries.size() > MAX_RECORDS) {
            throw new IllegalArgumentException(
                    "Mutation contains too many records."
            );
        }

        List<Entry> copy =
                new ArrayList<>(entries.size());

        for (Entry entry : entries) {

            if (entry == null) {
                throw new IllegalArgumentException(
                        "Mutation entry cannot be null."
                );
            }

            copy.add(
                    new Entry(
                            entry.getRecordId(),
                            entry.getValues()
                    )
            );
        }

        this.mutationType = mutationType;

        this.entries = Collections.unmodifiableList(copy);
    }

    public MutationType getMutationType() {
        return mutationType;
    }

    public List<Entry> getEntries() {
        return entries;
    }

    /**
     * Encodes this mutation into a versioned binary payload.
     */
    public byte[] encode() throws IOException {

        ByteArrayOutputStream byteStream =
                new ByteArrayOutputStream();

        try (DataOutputStream output =
                     new DataOutputStream(byteStream)) {

            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeByte(mutationType.getCode());
            output.writeInt(entries.size());

            for (Entry entry : entries) {

                output.writeLong(entry.getRecordId());

                Map<String, String> values =
                        entry.getValues();

                if (values.size() > MAX_COLUMNS) {
                    throw new IOException(
                            "Record contains too many columns."
                    );
                }

                output.writeInt(values.size());

                for (Map.Entry<String, String> value
                        : values.entrySet()) {

                    writeString(
                            output,
                            value.getKey(),
                            false
                    );

                    writeString(
                            output,
                            value.getValue(),
                            true
                    );
                }

                if (byteStream.size() > MAX_PAYLOAD_BYTES) {
                    throw new IOException(
                            "Mutation payload exceeds maximum size."
                    );
                }
            }
        }

        byte[] encoded = byteStream.toByteArray();

        if (encoded.length > MAX_PAYLOAD_BYTES) {
            throw new IOException(
                    "Mutation payload exceeds maximum size."
            );
        }

        return encoded;
    }

    /**
     * Decodes a mutation payload.
     *
     * Rejects unsupported versions, malformed records,
     * invalid lengths, duplicate columns, and trailing bytes.
     */
    public static MutationPayload decode(byte[] encoded)
            throws IOException {

        if (encoded == null || encoded.length == 0) {
            throw new IllegalArgumentException(
                    "Encoded mutation cannot be empty."
            );
        }

        if (encoded.length > MAX_PAYLOAD_BYTES) {
            throw new IOException(
                    "Mutation payload exceeds maximum size."
            );
        }

        try (DataInputStream input =
                     new DataInputStream(
                             new ByteArrayInputStream(encoded)
                     )) {

            int magic = input.readInt();

            if (magic != MAGIC) {
                throw new IOException(
                        "Invalid mutation payload magic."
                );
            }

            short version = input.readShort();

            if (version != VERSION) {
                throw new IOException(
                        "Unsupported mutation payload version: "
                                + version
                );
            }

            MutationType mutationType =
                    MutationType.fromCode(input.readByte());

            int recordCount = input.readInt();

            if (recordCount <= 0
                    || recordCount > MAX_RECORDS) {

                throw new IOException(
                        "Invalid mutation record count."
                );
            }

            List<Entry> entries =
                    new ArrayList<>(recordCount);

            for (int recordIndex = 0;
                    recordIndex < recordCount;
                    recordIndex++) {

                long recordId = input.readLong();

                if (recordId < 0) {
                    throw new IOException(
                            "Invalid mutation record ID."
                    );
                }

                int columnCount = input.readInt();

                if (columnCount <= 0
                        || columnCount > MAX_COLUMNS) {

                    throw new IOException(
                            "Invalid mutation column count."
                    );
                }

                Map<String, String> values =
                        new LinkedHashMap<>();

                for (int columnIndex = 0;
                        columnIndex < columnCount;
                        columnIndex++) {

                    String columnName =
                            readString(input, false);

                    String columnValue =
                            readString(input, true);

                    if (values.containsKey(columnName)) {
                        throw new IOException(
                                "Duplicate column in mutation payload: "
                                        + columnName
                        );
                    }

                    values.put(
                            columnName,
                            columnValue
                    );
                }

                entries.add(
                        new Entry(recordId, values)
                );
            }

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing bytes in mutation payload."
                );
            }

            return new MutationPayload(
                    mutationType,
                    entries
            );

        } catch (EOFException exception) {

            throw new IOException(
                    "Mutation payload is incomplete.",
                    exception
            );
        } catch (IllegalArgumentException exception) {

            throw new IOException(
                    "Mutation payload contains invalid data.",
                    exception
            );
        }
    }

    private static void writeString(
            DataOutputStream output,
            String value,
            boolean nullable
    ) throws IOException {

        if (value == null) {

            if (!nullable) {
                throw new IOException(
                        "Required mutation string cannot be null."
                );
            }

            output.writeInt(-1);
            return;
        }

        byte[] bytes =
                value.getBytes(StandardCharsets.UTF_8);

        if (bytes.length > MAX_STRING_BYTES) {
            throw new IOException(
                    "Mutation string exceeds maximum size."
            );
        }

        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static String readString(
            DataInputStream input,
            boolean nullable
    ) throws IOException {

        int length = input.readInt();

        if (length == -1 && nullable) {
            return null;
        }

        if (length < 0 || length > MAX_STRING_BYTES) {
            throw new IOException(
                    "Invalid mutation string length."
            );
        }

        byte[] bytes = new byte[length];

        input.readFully(bytes);

        return new String(
                bytes,
                StandardCharsets.UTF_8
        );
    }
}