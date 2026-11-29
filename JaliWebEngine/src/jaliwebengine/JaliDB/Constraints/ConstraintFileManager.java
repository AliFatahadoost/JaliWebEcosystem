package jaliwebengine.JaliDB.Constraints;

import jaliwebengine.JaliUtils.FileManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import java.util.Locale;
import java.util.Map;

public final class ConstraintFileManager {

    private static final int MAGIC = 0x4A434E53; // JCNS
    private static final int VERSION = 1;

    private static final int MAX_CONSTRAINTS = 100000;
    private static final int MAX_STRING_LENGTH = 16 * 1024 * 1024;
    private static final int MAX_FILE_SIZE = 64 * 1024 * 1024;

    private final FileManager fileManager;


    public enum ConstraintType {
        NOT_NULL,
        UNIQUE,
        PRIMARY_KEY,
        AUTO_INCREMENT,
        CHECK,
        RELATED
    }


    /*
     * Immutable representation of a persisted constraint.
     */
    public static final class ConstraintDefinition {

        private final ConstraintType type;
        private final List<String> columns;

        private final String expression;
        private final String relatedTable;

        private final long startingValue;
        private final long increment;
        private final long nextValue;


        public ConstraintDefinition(
                ConstraintType type,
                List<String> columns,
                String expression,
                String relatedTable,
                long startingValue,
                long increment,
                long nextValue
        ) {

            if (type == null) {
                throw new IllegalArgumentException(
                        "Constraint type cannot be null."
                );
            }

            if (columns == null || columns.isEmpty()) {
                throw new IllegalArgumentException(
                        "A constraint must reference at least one column."
                );
            }

            List<String> copiedColumns = new ArrayList<>();

            for (String column : columns) {

                if (column == null || column.isBlank()) {
                    throw new IllegalArgumentException(
                            "Constraint column cannot be blank."
                    );
                }

                copiedColumns.add(column);
            }

            if (type != ConstraintType.UNIQUE
                    && copiedColumns.size() > 1) {

                throw new IllegalArgumentException(
                        "Only UNIQUE constraints support multiple columns."
                );
            }

            if (type == ConstraintType.CHECK
                    && (expression == null || expression.isBlank())) {

                throw new IllegalArgumentException(
                        "CHECK constraint requires an expression."
                );
            }

            if (type == ConstraintType.RELATED
                    && (relatedTable == null || relatedTable.isBlank())) {

                throw new IllegalArgumentException(
                        "RELATED constraint requires a table name."
                );
            }

            if (type == ConstraintType.AUTO_INCREMENT) {

                if (increment <= 0) {
                    throw new IllegalArgumentException(
                            "Auto-increment increment must be positive."
                    );
                }

                if (nextValue < startingValue) {
                    throw new IllegalArgumentException(
                            "Next value cannot be smaller than starting value."
                    );
                }
            }

            this.type = type;

            this.columns = Collections.unmodifiableList(
                    copiedColumns
            );

            this.expression = expression;
            this.relatedTable = relatedTable;

            this.startingValue = startingValue;
            this.increment = increment;
            this.nextValue = nextValue;
        }


        public ConstraintType getType() {
            return type;
        }


        public List<String> getColumns() {
            return columns;
        }


        public String getExpression() {
            return expression;
        }


        public String getRelatedTable() {
            return relatedTable;
        }


        public long getStartingValue() {
            return startingValue;
        }


        public long getIncrement() {
            return increment;
        }


        public long getNextValue() {
            return nextValue;
        }
    }


    /*
     * Creates the persistence manager.
     */
    public ConstraintFileManager(
            FileManager fileManager
    ) {

        if (fileManager == null) {
            throw new IllegalArgumentException(
                    "FileManager cannot be null."
            );
        }

        this.fileManager = fileManager;
    }


    /*
     * Saves all constraint definitions.
     *
     * File format:
     *
     * MAGIC          4 bytes
     * VERSION        4 bytes
     * PAYLOAD SIZE   4 bytes
     * PAYLOAD        variable
     * CHECKSUM       4 bytes
     */
    public synchronized void saveConstraints(
            List<ConstraintDefinition> constraints
    ) throws IOException {

        if (constraints == null) {
            throw new IllegalArgumentException(
                    "Constraint list cannot be null."
            );
        }

        if (constraints.size() > MAX_CONSTRAINTS) {
            throw new IllegalArgumentException(
                    "Too many constraints."
            );
        }

        byte[] payload = createPayload(constraints);

        if (payload.length > MAX_FILE_SIZE) {
            throw new IOException(
                    "Constraint metadata exceeds maximum file size."
            );
        }

        CRC32 checksum = new CRC32();

        checksum.update(payload);

        ByteArrayOutputStream byteOutput =
                new ByteArrayOutputStream();

        try (
                DataOutputStream output =
                        new DataOutputStream(byteOutput)
        ) {

            output.writeInt(MAGIC);
            output.writeInt(VERSION);

            output.writeInt(payload.length);

            output.write(payload);

            output.writeInt(
                    (int) checksum.getValue()
            );
        }

        fileManager.overwriteAll(
                byteOutput.toByteArray()
        );

        fileManager.force(true);
    }


    /*
     * Loads and validates all constraint definitions.
     */
    public synchronized List<ConstraintDefinition> loadConstraints()
            throws IOException {

        if (!fileManager.exists()) {
            return Collections.emptyList();
        }

        byte[] fileData = fileManager.readAllBytes();

        if (fileData.length == 0) {
            return Collections.emptyList();
        }

        if (fileData.length > MAX_FILE_SIZE + 16) {
            throw new IOException(
                    "Constraint metadata file is too large."
            );
        }

        try (
                DataInputStream input = new DataInputStream(
                        new ByteArrayInputStream(fileData)
                )
        ) {

            int magic = input.readInt();

            int version = input.readInt();

            int payloadLength = input.readInt();

            if (magic != MAGIC) {
                throw new IOException(
                        "Invalid constraint metadata file."
                );
            }

            if (version != VERSION) {
                throw new IOException(
                        "Unsupported constraint metadata version: "
                        + version
                );
            }

            if (payloadLength < 0
                    || payloadLength > MAX_FILE_SIZE) {

                throw new IOException(
                        "Invalid constraint metadata payload length."
                );
            }

            if (payloadLength != input.available() - 4) {
                throw new IOException(
                        "Constraint metadata has an invalid length."
                );
            }

            byte[] payload = new byte[payloadLength];

            input.readFully(payload);

            int storedChecksum = input.readInt();

            CRC32 checksum = new CRC32();

            checksum.update(payload);

            if (storedChecksum != (int) checksum.getValue()) {
                throw new IOException(
                        "Constraint metadata checksum mismatch."
                );
            }

            return readPayload(payload);

        } catch (IOException exception) {

            throw new IOException(
                    "Unable to load constraint metadata: "
                    + exception.getMessage(),
                    exception
            );
        }
    }


    /*
     * Encodes constraint definitions into binary payload.
     */
    private byte[] createPayload(
            List<ConstraintDefinition> constraints
    ) throws IOException {

        ByteArrayOutputStream byteOutput =
                new ByteArrayOutputStream();

        try (
                DataOutputStream output =
                        new DataOutputStream(byteOutput)
        ) {

            output.writeInt(constraints.size());

            for (ConstraintDefinition constraint : constraints) {

                if (constraint == null) {
                    throw new IllegalArgumentException(
                            "Constraint definition cannot be null."
                    );
                }

                output.writeByte(
                        constraint.type.ordinal()
                );

                output.writeInt(
                        constraint.columns.size()
                );

                for (String column : constraint.columns) {
                    writeString(output, column);
                }

                writeNullableString(
                        output,
                        constraint.expression
                );

                writeNullableString(
                        output,
                        constraint.relatedTable
                );

                output.writeLong(
                        constraint.startingValue
                );

                output.writeLong(
                        constraint.increment
                );

                output.writeLong(
                        constraint.nextValue
                );
            }
        }

        return byteOutput.toByteArray();
    }


    /*
     * Decodes binary payload into constraint definitions.
     */
    private List<ConstraintDefinition> readPayload(
            byte[] payload
    ) throws IOException {

        List<ConstraintDefinition> constraints =
                new ArrayList<>();

        try (
                DataInputStream input = new DataInputStream(
                        new ByteArrayInputStream(payload)
                )
        ) {

            int count = input.readInt();

            if (count < 0 || count > MAX_CONSTRAINTS) {
                throw new IOException(
                        "Invalid constraint count."
                );
            }

            for (int i = 0; i < count; i++) {

                int typeOrdinal = input.readUnsignedByte();

                if (typeOrdinal >= ConstraintType.values().length) {
                    throw new IOException(
                            "Unknown constraint type."
                    );
                }

                ConstraintType type =
                        ConstraintType.values()[typeOrdinal];

                int columnCount = input.readInt();

                if (columnCount <= 0
                        || columnCount > MAX_CONSTRAINTS) {

                    throw new IOException(
                            "Invalid constraint column count."
                    );
                }

                List<String> columns = new ArrayList<>();

                for (int j = 0; j < columnCount; j++) {
                    columns.add(readString(input));
                }

                String expression =
                        readNullableString(input);

                String relatedTable =
                        readNullableString(input);

                long startingValue = input.readLong();

                long increment = input.readLong();

                long nextValue = input.readLong();

                try {

                    constraints.add(
                            new ConstraintDefinition(
                                    type,
                                    columns,
                                    expression,
                                    relatedTable,
                                    startingValue,
                                    increment,
                                    nextValue
                            )
                    );

                } catch (IllegalArgumentException exception) {

                    throw new IOException(
                            "Invalid constraint definition.",
                            exception
                    );
                }
            }

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing data in constraint metadata."
                );
            }
        }

        return Collections.unmodifiableList(constraints);
    }


    /*
     * Writes a UTF-8 string with a length prefix.
     */
    private void writeString(
            DataOutputStream output,
            String value
    ) throws IOException {

        if (value == null) {
            throw new IllegalArgumentException(
                    "String cannot be null."
            );
        }

        byte[] data = value.getBytes(StandardCharsets.UTF_8);

        if (data.length > MAX_STRING_LENGTH) {
            throw new IllegalArgumentException(
                    "String exceeds maximum supported size."
            );
        }

        output.writeInt(data.length);

        output.write(data);
    }


    /*
     * Reads a UTF-8 string with a length prefix.
     */
    private String readString(
            DataInputStream input
    ) throws IOException {

        int length = input.readInt();

        if (length < 0 || length > MAX_STRING_LENGTH) {
            throw new IOException(
                    "Invalid string length."
            );
        }

        byte[] data = new byte[length];

        input.readFully(data);

        return new String(
                data,
                StandardCharsets.UTF_8
        );
    }


    /*
     * Writes an optional string.
     */
    private void writeNullableString(
            DataOutputStream output,
            String value
    ) throws IOException {

        output.writeBoolean(value != null);

        if (value != null) {
            writeString(output, value);
        }
    }


    /*
     * Reads an optional string.
     */
    private String readNullableString(
            DataInputStream input
    ) throws IOException {

        if (!input.readBoolean()) {
            return null;
        }

        return readString(input);
    }

    /*
    * Saves the current AUTO_INCREMENT sequence state.
    *
    * Existing constraint definitions are preserved.
    * Only the nextValue of AUTO_INCREMENT definitions changes.
    */
    public synchronized void saveAutoIncrementState(
           ConstraintManager manager
    ) throws IOException {

       if (manager == null) {
           throw new IllegalArgumentException(
                   "ConstraintManager cannot be null."
           );
       }

       Map<String, Long> nextValues =
               manager.getAutoIncrementNextValues();

       List<ConstraintDefinition> existing =
               loadConstraints();

       List<ConstraintDefinition> updated =
               new ArrayList<>();

       int matched = 0;

       for (ConstraintDefinition definition : existing) {

           if (definition.getType() == ConstraintType.AUTO_INCREMENT) {

               String column = definition.getColumns()
                       .get(0)
                       .toLowerCase(Locale.ROOT);

               Long nextValue = nextValues.get(column);

               if (nextValue == null) {
                   throw new IOException(
                           "Missing runtime AUTO_INCREMENT state for column: "
                                   + column
                   );
               }

               updated.add(
                       new ConstraintDefinition(
                               definition.getType(),
                               definition.getColumns(),
                               definition.getExpression(),
                               definition.getRelatedTable(),
                               definition.getStartingValue(),
                               definition.getIncrement(),
                               nextValue
                       )
               );

               matched++;

           } else {

               updated.add(definition);
           }
       }

       if (matched != nextValues.size()) {
           throw new IOException(
                   "Runtime and persisted AUTO_INCREMENT constraints "
                           + "do not match."
           );
       }

       saveConstraints(updated);
    }


   /*
    * Restores AUTO_INCREMENT sequence state into a runtime manager.
    */
    public synchronized void restoreAutoIncrementState(
           ConstraintManager manager
    ) throws IOException {

       if (manager == null) {
           throw new IllegalArgumentException(
                   "ConstraintManager cannot be null."
           );
       }

       List<ConstraintDefinition> definitions =
               loadConstraints();

       int restored = 0;

       for (ConstraintDefinition definition : definitions) {

           if (definition.getType() != ConstraintType.AUTO_INCREMENT) {
               continue;
           }

           String column = definition.getColumns().get(0);

           try {

               manager.restoreAutoIncrementNextValue(
                       column,
                       definition.getNextValue()
               );

           } catch (IllegalArgumentException exception) {

               throw new IOException(
                       "Unable to restore AUTO_INCREMENT state for column: "
                               + column,
                       exception
               );
           }

           restored++;
       }

       if (restored != manager.getAutoIncrementNextValues().size()) {
           throw new IOException(
                   "Runtime and persisted AUTO_INCREMENT constraints "
                           + "do not match."
           );
       }
    }

    /*
     * Checks whether the metadata file exists.
     */
    public synchronized boolean exists() {
        return fileManager.exists();
    }


    /*
     * Removes all persisted constraint definitions.
     */
    public synchronized void clear() throws IOException {

        fileManager.overwriteAll(new byte[0]);

        fileManager.force(true);
    }


    /*
     * Returns the underlying file manager.
     */
    public FileManager getFileManager() {
        return fileManager;
    }
}