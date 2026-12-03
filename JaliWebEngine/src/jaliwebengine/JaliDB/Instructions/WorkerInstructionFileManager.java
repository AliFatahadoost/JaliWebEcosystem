package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliUtils.FileManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Persists the pending instruction queue of one worker.
 *
 * Each worker has its own file, identified by a stable worker ID.
 *
 * Version 2 stores stable instruction IDs.
 * Version 1 files remain readable for backward compatibility.
 */
public final class WorkerInstructionFileManager {

    private static final int MAGIC = 0x4A495751; // JIWQ

    private static final int VERSION_1 = 1;
    private static final int VERSION_2 = 2;
    private static final int CURRENT_VERSION = VERSION_2;

    private static final int MAX_INSTRUCTIONS = 1_000_000;
    private static final int MAX_STRING_SIZE = 16 * 1024 * 1024;
    private static final int MAX_FILE_SIZE = 256 * 1024 * 1024;

    private final FileManager fileManager;
    private final int workerId;

    public WorkerInstructionFileManager(
            FileManager fileManager,
            int workerId
    ) {

        if (fileManager == null) {
            throw new IllegalArgumentException(
                    "FileManager cannot be null."
            );
        }

        if (workerId <= 0) {
            throw new IllegalArgumentException(
                    "Worker ID must be greater than zero."
            );
        }

        this.fileManager = fileManager;
        this.workerId = workerId;
    }

    /**
     * Saves all pending instructions assigned to this worker.
     *
     * The new snapshot is written to a temporary file,
     * forced to storage, and then moved over the old file.
     *
     * Version 2 persists each instruction's stable ID.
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

            output.writeInt(workerId);
            output.writeInt(instructions.size());

            for (JaliInstruction instruction : instructions) {

                validateInstruction(instruction);

                // Version 2: persist the stable instruction ID.
                output.writeUTF(
                        instruction.getInstructionId()
                );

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

                    writeNullableString(
                            output,
                            entry.getKey()
                    );

                    writeNullableString(
                            output,
                            entry.getValue()
                    );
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
            output.writeInt(CURRENT_VERSION);
            output.writeInt(payload.length);
            output.write(payload);

            CRC32 checksum = new CRC32();
            checksum.update(payload);

            output.writeLong(checksum.getValue());
        }

        byte[] completeFile = fileBytes.toByteArray();

        if (completeFile.length > MAX_FILE_SIZE) {
            throw new IOException(
                    "Worker instruction file exceeds the maximum size."
            );
        }

        writeAtomically(completeFile);
    }

    /**
     * Writes bytes to a temporary file and replaces the destination.
     *
     * The temporary file is created in the destination directory
     * so that an atomic move is possible on supporting filesystems.
     */
    private void writeAtomically(byte[] data) throws IOException {

        Path destination = fileManager.getPath();

        if (destination == null) {
            throw new IOException(
                    "Worker instruction file path cannot be null."
            );
        }

        destination = destination.toAbsolutePath().normalize();

        Path parent = destination.getParent();

        if (parent == null) {
            throw new IOException(
                    "Worker instruction file has no parent directory."
            );
        }

        Files.createDirectories(parent);

        Path temporaryFile = null;

        try {

            temporaryFile = Files.createTempFile(
                    parent,
                    destination.getFileName().toString() + ".",
                    ".tmp"
            );

            /*
             * Write the complete snapshot and force it to storage.
             */
            try (FileChannel channel = FileChannel.open(
                    temporaryFile,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING
            )) {

                ByteBuffer buffer = ByteBuffer.wrap(data);

                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }

                channel.force(true);
            }

            /*
             * Prefer an atomic replacement.
             */
            try {

                Files.move(
                        temporaryFile,
                        destination,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );

            } catch (AtomicMoveNotSupportedException exception) {

                /*
                 * Some filesystems do not support atomic moves.
                 * Fall back to a normal replacement.
                 */
                Files.move(
                        temporaryFile,
                        destination,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }

            /*
             * The move succeeded. The temporary path no longer exists.
             */
            temporaryFile = null;

        } finally {

            /*
             * Remove an abandoned temporary file after any failure.
             */
            if (temporaryFile != null) {
                Files.deleteIfExists(temporaryFile);
            }
        }
    }

    /**
     * Restores pending instructions assigned to this worker.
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
                    "Worker instruction file exceeds the maximum size."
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
     * Validates the binary file and extracts its instructions.
     */
    private List<JaliInstruction> deserialize(byte[] fileData)
            throws IOException {

        try (DataInputStream input =
                     new DataInputStream(
                             new ByteArrayInputStream(fileData)
                     )) {

            if (input.readInt() != MAGIC) {
                throw new IOException(
                        "Invalid worker instruction file signature."
                );
            }

            int version = input.readInt();

            if (version != VERSION_1
                    && version != VERSION_2) {

                throw new IOException(
                        "Unsupported worker instruction file version: "
                                + version
                );
            }

            int payloadLength = input.readInt();

            if (payloadLength < 0
                    || payloadLength > MAX_FILE_SIZE
                    || payloadLength != fileData.length - 20) {

                throw new IOException(
                        "Invalid worker instruction payload length."
                );
            }

            byte[] payload = new byte[payloadLength];
            input.readFully(payload);

            long storedChecksum = input.readLong();

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing data in worker file."
                );
            }

            CRC32 checksum = new CRC32();
            checksum.update(payload);

            if (checksum.getValue() != storedChecksum) {
                throw new IOException(
                        "Worker instruction checksum validation failed."
                );
            }

            return deserializePayload(payload, version);
        }
    }

    /**
     * Deserializes the worker instruction payload.
     *
     * Version 1 did not store instruction IDs.
     * Version 2 restores the original instruction IDs.
     */
    private List<JaliInstruction> deserializePayload(
            byte[] payload,
            int version
    ) throws IOException {

        List<JaliInstruction> instructions =
                new ArrayList<>();

        try (DataInputStream input =
                     new DataInputStream(
                             new ByteArrayInputStream(payload)
                     )) {

            int storedWorkerId = input.readInt();

            if (storedWorkerId != workerId) {
                throw new IOException(
                        "Worker ID in file does not match this manager."
                );
            }

            int instructionCount = input.readInt();

            if (instructionCount < 0
                    || instructionCount > MAX_INSTRUCTIONS) {

                throw new IOException(
                        "Invalid worker instruction count."
                );
            }

            for (int i = 0; i < instructionCount; i++) {

                String instructionId = null;

                if (version >= VERSION_2) {

                    instructionId = input.readUTF();

                    if (instructionId.isBlank()
                            || instructionId.length() > 128) {

                        throw new IOException(
                                "Invalid instruction ID in worker file."
                        );
                    }
                }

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
                    parameters.add(readNullableString(input));
                }

                JaliInstruction instruction;

                try {

                    if (version >= VERSION_2) {

                        instruction = new JaliInstruction(
                                instructionId,
                                operation,
                                databaseName,
                                tableName,
                                arguments,
                                parameters
                        );

                    } else {

                        // Version 1 had no persisted instruction ID.
                        instruction = new JaliInstruction(
                                operation,
                                databaseName,
                                tableName,
                                arguments,
                                parameters
                        );
                    }

                } catch (IllegalArgumentException exception) {

                    throw new IOException(
                            "Invalid instruction in worker file.",
                            exception
                    );
                }

                instruction.assignWorker(workerId);

                instructions.add(instruction);
            }

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected data after worker instruction payload."
                );
            }
        }

        return instructions;
    }

    /**
     * Validates an instruction before persistence.
     */
    private void validateInstruction(
            JaliInstruction instruction
    ) throws IOException {

        if (instruction == null) {
            throw new IOException(
                    "Worker queue contains a null instruction."
            );
        }

        if (instruction.getStatus()
                != JaliInstruction.ExecutionStatus.NOT_STARTED) {

            throw new IOException(
                    "Only NOT_STARTED instructions can be persisted."
            );
        }

        Integer assignedWorker = instruction.getWorkerId();

        if (assignedWorker == null
                || assignedWorker != workerId) {

            throw new IOException(
                    "Instruction is not assigned to worker "
                            + workerId
            );
        }

        String instructionId = instruction.getInstructionId();

        if (instructionId == null
                || instructionId.isBlank()
                || instructionId.length() > 128) {

            throw new IOException(
                    "Instruction has an invalid ID."
            );
        }
    }

    /**
     * Writes a nullable UTF-8 string.
     */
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

    /**
     * Reads a nullable UTF-8 string.
     */
    private String readNullableString(
            DataInputStream input
    ) throws IOException {

        int length = input.readInt();

        if (length == -1) {
            return null;
        }

        if (length < 0 || length > MAX_STRING_SIZE) {
            throw new IOException(
                    "Invalid string length in worker instruction file."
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
     * Clears the persisted worker queue.
     */
    public synchronized void clear() throws IOException {

        writeAtomically(new byte[0]);
    }

    /**
     * Checks whether this worker has persisted instructions.
     */
    public synchronized boolean hasSavedInstructions()
            throws IOException {

        return fileManager.exists()
                && fileManager.getFileSize() > 0;
    }

    public int getWorkerId() {
        return workerId;
    }

    public FileManager getFileManager() {
        return fileManager;
    }
}