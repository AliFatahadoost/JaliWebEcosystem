package jaliwebengine.JaliDB.Transactions;

import jaliwebengine.JaliDB.Storage.TableWriteAheadLog;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Coordinates instruction-level mutation states in a table journal.
 *
 * State transitions:
 *
 *   PREPARE -> COMMIT
 *   PREPARE -> ABORT
 *
 * A committed instruction cannot be prepared or aborted again.
 *
 * This class records transaction state but does not apply
 * mutations to table storage or indexes.
 */
public final class TableMutationJournal implements AutoCloseable {

    private static final byte[] EMPTY_PAYLOAD = new byte[0];

    private final TableWriteAheadLog log;

    private final Map<String, MutationState> states =
            new LinkedHashMap<>();

    public enum State {
        PREPARED,
        COMMITTED,
        ABORTED
    }

    /**
     * Recovered state for one instruction.
     */
    public static final class MutationState {

        private final String instructionId;
        private final State state;
        private final MutationPayload payload;
        private final long prepareSequence;
        private final long terminalSequence;

        private MutationState(
                String instructionId,
                State state,
                MutationPayload payload,
                long prepareSequence,
                long terminalSequence) {

            this.instructionId = instructionId;
            this.state = state;
            this.payload = payload;
            this.prepareSequence = prepareSequence;
            this.terminalSequence = terminalSequence;
        }

        public String getInstructionId() {
            return instructionId;
        }

        public State getState() {
            return state;
        }

        public MutationPayload getPayload() {
            return payload;
        }

        public long getPrepareSequence() {
            return prepareSequence;
        }

        public long getTerminalSequence() {
            return terminalSequence;
        }
    }

    public TableMutationJournal(Path journalPath)
            throws IOException {

        this.log = new TableWriteAheadLog(journalPath);

        recoverStates();
    }

    /**
     * Writes and forces a PREPARE record.
     *
     * Repeating the same instruction ID with the same payload
     * is idempotent while the instruction is already prepared
     * or committed.
     */
    public synchronized long prepare(
            String instructionId,
            MutationPayload payload
    ) throws IOException {

        validateInstructionId(instructionId);

        if (payload == null) {
            throw new IllegalArgumentException(
                    "Mutation payload cannot be null."
            );
        }

        MutationState existing = states.get(instructionId);

        byte[] encoded = payload.encode();

        if (existing != null) {

            byte[] existingPayload =
                    existing.payload.encode();

            if (!Arrays.equals(existingPayload, encoded)) {
                throw new IOException(
                        "Instruction ID already exists with a different payload: "
                                + instructionId
                );
            }

            if (existing.state == State.ABORTED) {
                throw new IOException(
                        "Aborted instruction cannot be prepared again: "
                                + instructionId
                );
            }

            return existing.prepareSequence;
        }

        long sequence = log.append(
                TableWriteAheadLog.RecordType.PREPARE,
                instructionId,
                encoded
        );

        states.put(
                instructionId,
                new MutationState(
                        instructionId,
                        State.PREPARED,
                        payload,
                        sequence,
                        0
                )
        );

        return sequence;
    }

    /**
     * Writes and forces a COMMIT record.
     *
     * A commit is accepted only for an existing prepared mutation.
     */
    public synchronized long commit(String instructionId)
            throws IOException {

        validateInstructionId(instructionId);

        MutationState existing = states.get(instructionId);

        if (existing == null) {
            throw new IOException(
                    "Cannot commit an instruction without PREPARE: "
                            + instructionId
            );
        }

        if (existing.state == State.COMMITTED) {
            return existing.terminalSequence;
        }

        if (existing.state == State.ABORTED) {
            throw new IOException(
                    "Cannot commit an aborted instruction: "
                            + instructionId
            );
        }

        long sequence = log.append(
                TableWriteAheadLog.RecordType.COMMIT,
                instructionId,
                EMPTY_PAYLOAD
        );

        states.put(
                instructionId,
                new MutationState(
                        instructionId,
                        State.COMMITTED,
                        existing.payload,
                        existing.prepareSequence,
                        sequence
                )
        );

        return sequence;
    }

    /**
     * Writes and forces an ABORT record.
     *
     * A committed mutation cannot be aborted.
     */
    public synchronized long abort(String instructionId)
            throws IOException {

        validateInstructionId(instructionId);

        MutationState existing = states.get(instructionId);

        if (existing == null) {
            throw new IOException(
                    "Cannot abort an instruction without PREPARE: "
                            + instructionId
            );
        }

        if (existing.state == State.ABORTED) {
            return existing.terminalSequence;
        }

        if (existing.state == State.COMMITTED) {
            throw new IOException(
                    "Cannot abort a committed instruction: "
                            + instructionId
            );
        }

        long sequence = log.append(
                TableWriteAheadLog.RecordType.ABORT,
                instructionId,
                EMPTY_PAYLOAD
        );

        states.put(
                instructionId,
                new MutationState(
                        instructionId,
                        State.ABORTED,
                        existing.payload,
                        existing.prepareSequence,
                        sequence
                )
        );

        return sequence;
    }

    /**
     * Returns true if the instruction has a durable COMMIT record.
     */
    public synchronized boolean isCommitted(String instructionId) {

        MutationState state = states.get(instructionId);

        return state != null
                && state.state == State.COMMITTED;
    }

    /**
     * Returns the recovered state for an instruction, or null.
     */
    public synchronized MutationState getState(String instructionId) {

        return states.get(instructionId);
    }

    /**
     * Returns an immutable snapshot of all known instruction states.
     */
    public synchronized Map<String, MutationState> getStates() {

        return Collections.unmodifiableMap(
                new LinkedHashMap<>(states)
        );
    }

    /**
     * Returns all mutations that have PREPARE but no terminal record.
     */
    public synchronized Map<String, MutationState> getPendingMutations() {

        Map<String, MutationState> pending =
                new LinkedHashMap<>();

        for (Map.Entry<String, MutationState> entry
                : states.entrySet()) {

            if (entry.getValue().state == State.PREPARED) {
                pending.put(
                        entry.getKey(),
                        entry.getValue()
                );
            }
        }

        return Collections.unmodifiableMap(pending);
    }

    /**
     * Returns the number of known instruction IDs.
     */
    public synchronized int size() {
        return states.size();
    }

    /**
     * Reconstructs instruction states from the durable log.
     */
    private void recoverStates() throws IOException {

        for (TableWriteAheadLog.JournalRecord record
                : log.readAllRecords()) {

            String instructionId =
                    record.getInstructionId();

            MutationState existing =
                    states.get(instructionId);

            switch (record.getType()) {

                case PREPARE -> {

                    if (existing != null) {
                        throw new IOException(
                                "Duplicate PREPARE record for instruction: "
                                        + instructionId
                        );
                    }

                    MutationPayload payload =
                            MutationPayload.decode(
                                    record.getPayload()
                            );

                    states.put(
                            instructionId,
                            new MutationState(
                                    instructionId,
                                    State.PREPARED,
                                    payload,
                                    record.getSequence(),
                                    0
                            )
                    );
                }

                case COMMIT -> {

                    if (existing == null
                            || existing.state != State.PREPARED) {

                        throw new IOException(
                                "COMMIT without a matching PREPARE: "
                                        + instructionId
                        );
                    }

                    if (record.getPayload().length != 0) {
                        throw new IOException(
                                "COMMIT record must not contain a payload."
                        );
                    }

                    states.put(
                            instructionId,
                            new MutationState(
                                    instructionId,
                                    State.COMMITTED,
                                    existing.payload,
                                    existing.prepareSequence,
                                    record.getSequence()
                            )
                    );
                }

                case ABORT -> {

                    if (existing == null
                            || existing.state != State.PREPARED) {

                        throw new IOException(
                                "ABORT without a matching PREPARE: "
                                        + instructionId
                        );
                    }

                    if (record.getPayload().length != 0) {
                        throw new IOException(
                                "ABORT record must not contain a payload."
                        );
                    }

                    states.put(
                            instructionId,
                            new MutationState(
                                    instructionId,
                                    State.ABORTED,
                                    existing.payload,
                                    existing.prepareSequence,
                                    record.getSequence()
                            )
                    );
                }

                case CHECKPOINT -> throw new IOException(
                        "CHECKPOINT records are not supported by this "
                                + "journal coordinator yet."
                );
            }
        }
    }

    private static void validateInstructionId(String instructionId) {

        if (instructionId == null || instructionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Instruction ID cannot be blank."
            );
        }

        if (instructionId.getBytes(StandardCharsets.UTF_8).length > 128) {
            throw new IllegalArgumentException(
                    "Instruction ID exceeds maximum length."
            );
        }
    }

    @Override
    public synchronized void close() throws IOException {
        // The log currently opens and closes its channel per operation.
        // No persistent channel needs to be closed here.
    }
}