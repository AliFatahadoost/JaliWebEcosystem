package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Templates.ColumnTemplates;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class RecordSerializer {

    private static final int NULL_MARKER_SIZE = 1;
    private static final int LENGTH_MARKER_SIZE = 4;

    /*
     * DataFile references are positive long identifiers.
     * A positive Java long requires at most 19 decimal digits.
     *
     * We reserve 20 bytes to leave a little room for future
     * reference-format changes.
     */
    private static final int DATA_FILE_REFERENCE_SIZE = 20;

    private static final byte NULL_VALUE = 0;
    private static final byte PRESENT_VALUE = 1;

    private RecordSerializer() {
    }


    /**
     * Converts a DatabaseRecord into a fixed-size byte array.
     *
     * Each column contains:
     *
     * 1 byte: NULL marker
     * 4 bytes: actual value length
     * N bytes: fixed-width field storage
     *
     * DataFile columns store references, not file contents.
     */
    public static byte[] serialize(
            DatabaseRecord record,
            List<ColumnTemplates> columns
    ) throws IOException {

        if (record == null) {
            throw new IllegalArgumentException(
                    "Record cannot be null."
            );
        }

        validateSchema(columns);

        int recordSize = calculateRecordSize(columns);

        ByteBuffer buffer = ByteBuffer.allocate(recordSize)
                .order(ByteOrder.BIG_ENDIAN);

        for (ColumnTemplates column : columns) {

            String columnName = column.getColumnName();

            if (!record.containsColumn(columnName)) {
                throw new IllegalArgumentException(
                        "Record is missing column: " + columnName
                );
            }

            String value = record.getValue(columnName);

            int fieldSize = getFieldSize(column);

            if (value == null) {

                buffer.put(NULL_VALUE);
                buffer.putInt(0);

                buffer.position(
                        buffer.position() + fieldSize
                );

                continue;
            }

            if (isDataFile(column)) {

                validateDataFileReference(
                        columnName,
                        value
                );

            } else if (!column.canStoreValue(value)) {

                throw new IllegalArgumentException(
                        "Invalid value for column: " + columnName
                );
            }

            byte[] encodedValue =
                    value.getBytes(StandardCharsets.UTF_8);

            if (encodedValue.length > fieldSize) {
                throw new IllegalArgumentException(
                        "Value exceeds storage size for column: "
                                + columnName
                );
            }

            buffer.put(PRESENT_VALUE);
            buffer.putInt(encodedValue.length);
            buffer.put(encodedValue);

            // Fill remaining field space with zero bytes.
            int padding = fieldSize - encodedValue.length;

            for (int i = 0; i < padding; i++) {
                buffer.put((byte) 0);
            }
        }

        return buffer.array();
    }


    /**
     * Reconstructs a DatabaseRecord from binary data.
     *
     * DataFile values are returned as reference identifiers.
     * The actual file contents must be retrieved separately
     * through DataFileManager.
     */
    public static DatabaseRecord deserialize(
            byte[] data,
            List<ColumnTemplates> columns
    ) throws IOException {

        if (data == null) {
            throw new IllegalArgumentException(
                    "Binary record cannot be null."
            );
        }

        validateSchema(columns);

        int expectedSize = calculateRecordSize(columns);

        if (data.length != expectedSize) {
            throw new IOException(
                    "Invalid record size. Expected "
                            + expectedSize
                            + " bytes but received "
                            + data.length
            );
        }

        ByteBuffer buffer = ByteBuffer.wrap(data)
                .order(ByteOrder.BIG_ENDIAN);

        DatabaseRecord record = new DatabaseRecord();

        for (ColumnTemplates column : columns) {

            String columnName = column.getColumnName();

            int fieldSize = getFieldSize(column);

            byte marker = buffer.get();

            int valueLength = buffer.getInt();

            if (marker == NULL_VALUE) {

                if (valueLength != 0) {
                    throw new IOException(
                            "Invalid NULL field length for column: "
                                    + columnName
                    );
                }

                buffer.position(
                        buffer.position() + fieldSize
                );

                record.setValue(columnName, null);

                continue;
            }

            if (marker != PRESENT_VALUE) {
                throw new IOException(
                        "Invalid NULL marker for column: "
                                + columnName
                );
            }

            if (valueLength < 0 || valueLength > fieldSize) {
                throw new IOException(
                        "Invalid value length for column: "
                                + columnName
                );
            }

            byte[] encodedValue = new byte[valueLength];

            buffer.get(encodedValue);

            // Skip unused field space.
            int padding = fieldSize - valueLength;

            buffer.position(
                    buffer.position() + padding
            );

            String value;

            try {

                value = StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(encodedValue))
                        .toString();

            } catch (CharacterCodingException e) {

                throw new IOException(
                        "Invalid UTF-8 data in column: " + columnName,
                        e
                );
            }

            if (isDataFile(column)) {

                try {

                    validateDataFileReference(
                            columnName,
                            value
                    );

                } catch (IllegalArgumentException e) {

                    throw new IOException(
                            "Invalid DataFile reference in column: "
                                    + columnName,
                            e
                    );
                }

            } else if (!column.canStoreValue(value)) {

                throw new IOException(
                        "Invalid stored value for column: "
                                + columnName
                );
            }

            record.setValue(columnName, value);
        }

        return record;
    }


    /**
     * Calculates the exact binary size of a record.
     */
    public static int calculateRecordSize(
            List<ColumnTemplates> columns
    ) {

        if (columns == null) {
            throw new IllegalArgumentException(
                    "Column list cannot be null."
            );
        }

        int totalSize = 0;

        try {

            for (ColumnTemplates column : columns) {

                int fieldSize = getFieldSize(column);

                totalSize = Math.addExact(
                        totalSize,
                        NULL_MARKER_SIZE
                                + LENGTH_MARKER_SIZE
                                + fieldSize
                );
            }

        } catch (ArithmeticException e) {

            throw new IllegalArgumentException(
                    "Record size exceeds supported limits.",
                    e
            );
        }

        return totalSize;
    }


    /**
     * Returns the physical field size.
     *
     * Ordinary columns use their declared size.
     * DataFile columns use the reserved reference size.
     */
    private static int getFieldSize(
            ColumnTemplates column
    ) {

        if (isDataFile(column)) {
            return DATA_FILE_REFERENCE_SIZE;
        }

        int fieldSize = column.getColumnByteSize();

        if (fieldSize < 0) {
            throw new IllegalArgumentException(
                    "Unsupported variable-size column: "
                            + column.getColumnName()
            );
        }

        return fieldSize;
    }


    /**
     * Determines whether a column is a DataFile column.
     */
    private static boolean isDataFile(
            ColumnTemplates column
    ) {

        return column.getDataType()
                .getName()
                .equalsIgnoreCase("DataFile");
    }


    /**
     * Validates a DataFile reference.
     *
     * References must:
     *
     * - Contain only decimal digits.
     * - Be positive.
     * - Fit inside a Java long.
     * - Not contain leading zeroes.
     */
    private static void validateDataFileReference(
            String columnName,
            String reference
    ) {

        if (reference == null
                || !reference.matches("[1-9][0-9]{0,18}")) {

            throw new IllegalArgumentException(
                    "Invalid DataFile reference for column: "
                            + columnName
            );
        }

        try {

            long id = Long.parseLong(reference);

            if (id <= 0) {
                throw new IllegalArgumentException(
                        "DataFile reference must be positive."
                );
            }

        } catch (NumberFormatException e) {

            throw new IllegalArgumentException(
                    "DataFile reference exceeds supported limits "
                            + "for column: " + columnName,
                    e
            );
        }
    }


    /**
     * Validates the supplied table schema.
     */
    private static void validateSchema(
            List<ColumnTemplates> columns
    ) {

        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "A record must have at least one column."
            );
        }

        Set<String> names = new HashSet<>();

        for (ColumnTemplates column : columns) {

            if (column == null) {
                throw new IllegalArgumentException(
                        "Column definition cannot be null."
                );
            }

            String name = column.getColumnName()
                    .toLowerCase(Locale.ROOT);

            if (!names.add(name)) {
                throw new IllegalArgumentException(
                        "Duplicate column name: " + name
                );
            }

            // Also validates that the column has a supported size.
            getFieldSize(column);
        }
    }
}