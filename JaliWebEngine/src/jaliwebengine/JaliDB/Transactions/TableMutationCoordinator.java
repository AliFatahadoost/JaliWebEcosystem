package jaliwebengine.JaliDB.Transactions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds deterministic table mutation payloads and coordinates
 * their durable journal state.
 *
 * The commit intent is forced before the caller applies the
 * mutation to indexes or record storage. Recovery can therefore
 * redo every committed mutation after a crash.
 */
public final class TableMutationCoordinator implements AutoCloseable {

    private final TableMutationJournal journal;

    public TableMutationCoordinator(TableMutationJournal journal) {

        if (journal == null) {
            throw new IllegalArgumentException(
                    "TableMutationJournal cannot be null."
            );
        }

        this.journal = journal;
    }

    /**
     * Creates and durably prepares an INSERT batch.
     *
     * Record IDs are assigned deterministically from firstRecordId.
     * The supplied maps must contain the final, constraint-prepared
     * values that will be written to storage.
     */
    public synchronized MutationPayload prepareInsertBatch(
            String instructionId,
            long firstRecordId,
            List<Map<String, String>> preparedRecords
    ) throws IOException {

        validateInstructionId(instructionId);

        if (firstRecordId < 0) {
            throw new IllegalArgumentException(
                    "First record ID cannot be negative."
            );
        }

        if (preparedRecords == null) {
            throw new IllegalArgumentException(
                    "Prepared records cannot be null."
            );
        }

        if (preparedRecords.isEmpty()) {
            throw new IllegalArgumentException(
                    "An INSERT batch cannot be empty."
            );
        }

        List<MutationPayload.Entry> entries =
                new ArrayList<>(preparedRecords.size());

        for (int i = 0; i < preparedRecords.size(); i++) {

            Map<String, String> values = preparedRecords.get(i);

            if (values == null) {
                throw new IllegalArgumentException(
                        "Prepared record cannot be null."
                );
            }

            long recordId = Math.addExact(firstRecordId, i);

            entries.add(
                    new MutationPayload.Entry(
                            recordId,
                            new LinkedHashMap<>(values)
                    )
            );
        }

        MutationPayload payload = new MutationPayload(
                MutationPayload.MutationType.INSERT,
                entries
        );

        journal.prepare(instructionId, payload);

        return payload;
    }

    /**
     * Forces the commit intent to the journal.
     *
     * Call this before applying the corresponding record and
     * index changes. Once this method succeeds, recovery must
     * treat the mutation as committed and redo it if necessary.
     */
    public synchronized long commitBeforeApply(
            String instructionId
    ) throws IOException {

        validateInstructionId(instructionId);

        return journal.commit(instructionId);
    }

    /**
     * Marks a prepared operation as aborted.
     *
     * Only use this when the caller knows that no table mutation
     * was applied. Never abort after the durable commit intent.
     */
    public synchronized long abortBeforeCommit(
            String instructionId
    ) throws IOException {

        validateInstructionId(instructionId);

        return journal.abort(instructionId);
    }

    /**
     * Checks whether a mutation has a durable commit intent.
     */
    public synchronized boolean isCommitted(
            String instructionId
    ) {

        return journal.isCommitted(instructionId);
    }

    /**
     * Returns the payload associated with a committed instruction.
     */
    public synchronized MutationPayload getCommittedPayload(
            String instructionId
    ) {

        TableMutationJournal.MutationState state =
                journal.getState(instructionId);

        if (state == null
                || state.getState()
                != TableMutationJournal.State.COMMITTED) {

            return null;
        }

        return state.getPayload();
    }

    /**
     * Returns committed mutations that recovery may need to replay.
     */
    public synchronized Map<String, MutationPayload>
    getCommittedMutations() {

        Map<String, MutationPayload> committed =
                new LinkedHashMap<>();

        for (Map.Entry<String, TableMutationJournal.MutationState> entry
                : journal.getStates().entrySet()) {

            TableMutationJournal.MutationState state =
                    entry.getValue();

            if (state.getState()
                    == TableMutationJournal.State.COMMITTED) {

                committed.put(
                        entry.getKey(),
                        state.getPayload()
                );
            }
        }

        return Map.copyOf(committed);
    }

    /**
     * Returns prepared mutations that have no commit intent.
     * These must not be replayed as committed operations.
     */
    public synchronized Map<String, MutationPayload>
    getUncommittedMutations() {

        Map<String, MutationPayload> pending =
                new LinkedHashMap<>();

        for (Map.Entry<String, TableMutationJournal.MutationState> entry
                : journal.getPendingMutations().entrySet()) {

            pending.put(
                    entry.getKey(),
                    entry.getValue().getPayload()
            );
        }

        return Map.copyOf(pending);
    }

    private static void validateInstructionId(String instructionId) {

        if (instructionId == null || instructionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Instruction ID cannot be blank."
            );
        }
    }

    @Override
    public void close() throws IOException {
        journal.close();
    }
}