package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliUtils.FileManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Persists pending JaliDB instructions in a binary file.
 *
 * Only unassigned instructions in NOT_STARTED state
 * can be persisted by this version.
 */
public final class InstructionFileManager {

    private static final int MAGIC = 0x4A494E53; // JINS
    private static final int VERSION = 1;

    private static final int MAX_INSTRUCTIONS = 1_000_000;
    private static final int MAX_STRING_SIZE = 16 * 1024 * 1024;
    private static final int MAX_FILE_SIZE = 256 * 1024 * 1024;

    private final FileManager fileManager;


    public InstructionFileManager(FileManager fileManager) {

        if (fileManager == null) {
            throw new IllegalArgumentException(
                    "FileManager cannot be null."
            );
        }

        this.fileManager = fileManager;
    }


    /**
     * Saves a snapshot of the instruction queue.
     */
    public synchronized void save(InstructionQueue queue)
            throws IOException {

        if (queue == null) {
            throw new IllegalArgumentException(
                    "InstructionQueue cannot be null."
            );
        }

        List<JaliInstruction> instructions = queue.snapshot();

        if (instructions.size() > MAX_INSTRUCTIONS) {
            throw new IOException(
                    "Instruction count exceeds the supported limit."
            );
        }

        ByteArrayOutputStream payloadBytes =
                new ByteArrayOutputStream();

        try (DataOutputStream output =
                     new DataOutputStream(payloadBytes)) {

            output.writeInt(instructions.size());

            for (JaliInstruction instruction : instructions) {

                validatePersistable(instruction);

                output.writeUTF(
                        instruction.getOperation().name()
                );

                writeNullableString(
                        output,
                        instruction.getDatabaseName()
                );

                writeNullableString(
                        output,
                        instruction.getTableName()
                );

                Map<String, String> arguments =
                        instruction.getArguments();

                output.writeInt(arguments.size());

                for (Map.Entry<String, String> entry
                        : arguments.entrySet()) {

                    writeNullableString(output, entry.getKey());
                    writeNullableString(output, entry.getValue());
                }

                List<String> parameters =
                        instruction.getParameters();

                output.writeInt(parameters.size());

                for (String parameter : parameters) {
                    writeNullableString(output, parameter);
                }
            }
        }

        byte[] payload = payloadBytes.toByteArray();

        ByteArrayOutputStream fileBytes =
                new ByteArrayOutputStream();

        try (DataOutputStream output =
                     new DataOutputStream(fileBytes)) {

            output.writeInt(MAGIC);
            output.writeInt(VERSION);
            output.writeInt(payload.length);
            output.write(payload);

            CRC32 checksum = new CRC32();
            checksum.update(payload);

            output.writeLong(checksum.getValue());
        }

        byte[] completeFile = fileBytes.toByteArray();

        if (completeFile.length > MAX_FILE_SIZE) {
            throw new IOException(
                    "Instruction queue file exceeds the maximum size."
            );
        }

        fileManager.overwriteAll(completeFile);
        fileManager.force(true);
    }


    /**
     * Loads persisted instructions into an existing queue.
     *
     * The file is completely validated before instructions
     * are added to the destination queue.
     */
    public synchronized int loadInto(InstructionQueue queue)
            throws IOException {

        if (queue == null) {
            throw new IllegalArgumentException(
                    "InstructionQueue cannot be null."
            );
        }

        if (!fileManager.exists()) {
            return 0;
        }

        byte[] fileData = fileManager.readAllBytes();

        if (fileData.length == 0) {
            return 0;
        }

        if (fileData.length > MAX_FILE_SIZE) {
            throw new IOException(
                    "Instruction queue file exceeds the maximum size."
            );
        }

        List<JaliInstruction> instructions =
                deserialize(fileData);

        int maximumCapacity = queue.getMaximumCapacity();

        if (maximumCapacity > 0
                && queue.size() + instructions.size()
                > maximumCapacity) {

            throw new IOException(
                    "Destination queue does not have enough capacity."
            );
        }

        /*
         * The complete file has already been decoded and validated.
         * Enqueueing should now succeed unless another thread changes
         * the destination queue concurrently.
         */
        for (JaliInstruction instruction : instructions) {

            if (!queue.enqueue(instruction)) {
                throw new IOException(
                        "Could not enqueue a restored instruction."
                );
            }
        }

        return instructions.size();
    }


    /**
     * Reads and validates the complete binary file.
     */
    private List<JaliInstruction> deserialize(byte[] fileData)
            throws IOException {

        try (DataInputStream input =
                     new DataInputStream(
                             new ByteArrayInputStream(fileData)
                     )) {

            int magic = input.readInt();

            if (magic != MAGIC) {
                throw new IOException(
                        "Invalid instruction file signature."
                );
            }

            int version = input.readInt();

            if (version != VERSION) {
                throw new IOException(
                        "Unsupported instruction file version: "
                                + version
                );
            }

            int payloadLength = input.readInt();

            if (payloadLength < 0
                    || payloadLength > MAX_FILE_SIZE
                    || payloadLength != fileData.length - 20) {

                throw new IOException(
                        "Invalid instruction payload length."
                );
            }

            byte[] payload = new byte[payloadLength];

            input.readFully(payload);

            long storedChecksum = input.readLong();

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing data in instruction file."
                );
            }

            CRC32 checksum = new CRC32();
            checksum.update(payload);

            if (checksum.getValue() != storedChecksum) {
                throw new IOException(
                        "Instruction file checksum validation failed."
                );
            }

            return deserializePayload(payload);
        }
    }


    /**
     * Decodes the instruction payload.
     */
    private List<JaliInstruction> deserializePayload(
            byte[] payload
    ) throws IOException {

        List<JaliInstruction> instructions =
                new ArrayList<>();

        try (DataInputStream input =
                     new DataInputStream(
                             new ByteArrayInputStream(payload)
                     )) {

            int instructionCount = input.readInt();

            if (instructionCount < 0
                    || instructionCount > MAX_INSTRUCTIONS) {

                throw new IOException(
                        "Invalid instruction count."
                );
            }

            for (int i = 0; i < instructionCount; i++) {

                String operationName = input.readUTF();

                JaliInstruction.Operation operation;

                try {

                    operation =
                            JaliInstruction.Operation.valueOf(
                                    operationName
                            );

                } catch (IllegalArgumentException exception) {

                    throw new IOException(
                            "Unknown instruction operation: "
                                    + operationName,
                            exception
                    );
                }

                String databaseName =
                        readNullableString(input);

                String tableName =
                        readNullableString(input);

                int argumentCount = input.readInt();

                if (argumentCount < 0
                        || argumentCount > MAX_INSTRUCTIONS) {

                    throw new IOException(
                            "Invalid instruction argument count."
                    );
                }

                Map<String, String> arguments =
                        new LinkedHashMap<>();

                for (int j = 0; j < argumentCount; j++) {

                    String key = readNullableString(input);
                    String value = readNullableString(input);

                    if (key == null || arguments.containsKey(key)) {
                        throw new IOException(
                                "Invalid or duplicate instruction argument."
                        );
                    }

                    arguments.put(key, value);
                }

                int parameterCount = input.readInt();

                if (parameterCount < 0
                        || parameterCount > MAX_INSTRUCTIONS) {

                    throw new IOException(
                            "Invalid instruction parameter count."
                    );
                }

                List<String> parameters =
                        new ArrayList<>();

                for (int j = 0; j < parameterCount; j++) {

                    parameters.add(
                            readNullableString(input)
                    );
                }

                instructions.add(
                        new JaliInstruction(
                                operation,
                                databaseName,
                                tableName,
                                arguments,
                                parameters
                        )
                );
            }

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected data after instruction payload."
                );
            }
        }

        return instructions;
    }


    /**
     * Ensures only pending, unassigned instructions are saved.
     */
    private void validatePersistable(
            JaliInstruction instruction
    ) throws IOException {

        if (instruction == null) {
            throw new IOException(
                    "Instruction queue contains a null instruction."
            );
        }

        if (instruction.getStatus()
                != JaliInstruction.ExecutionStatus.NOT_STARTED) {

            throw new IOException(
                    "Only NOT_STARTED instructions can be persisted."
            );
        }

        if (instruction.getWorkerId() != null) {
            throw new IOException(
                    "Assigned instructions cannot be saved "
                            + "in the main queue."
            );
        }
    }


    private void writeNullableString(
            DataOutputStream output,
            String value
    ) throws IOException {

        if (value == null) {
            output.writeInt(-1);
            return;
        }

        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);

        if (bytes.length > MAX_STRING_SIZE) {
            throw new IOException(
                    "String exceeds the supported size."
            );
        }

        output.writeInt(bytes.length);
        output.write(bytes);
    }


    private String readNullableString(
            DataInputStream input
    ) throws IOException {

        int length = input.readInt();

        if (length == -1) {
            return null;
        }

        if (length < 0 || length > MAX_STRING_SIZE) {
            throw new IOException(
                    "Invalid string length in instruction file."
            );
        }

        byte[] bytes = new byte[length];

        input.readFully(bytes);

        return new String(
                bytes,
                StandardCharsets.UTF_8
        );
    }


    /**
     * Clears the persisted queue file.
     */
    public synchronized void clear() throws IOException {

        fileManager.overwriteAll(new byte[0]);
        fileManager.force(true);
    }


    /**
     * Checks whether a persisted queue file contains data.
     */
    public synchronized boolean hasSavedInstructions()
            throws IOException {

        return fileManager.exists()
                && fileManager.getFileSize() > 0;
    }


    public FileManager getFileManager() {
        return fileManager;
    }
}