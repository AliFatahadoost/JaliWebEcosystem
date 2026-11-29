package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Thread-safe queue for JaliDB instructions.
 *
 * This class provides the in-memory queue abstraction.
 * Persistent queue-file storage will be implemented separately.
 */
public final class InstructionQueue {

    private final Deque<JaliInstruction> queue;

    private final int maximumCapacity;


    /**
     * Creates an instruction queue with unlimited capacity.
     */
    public InstructionQueue() {
        this(0);
    }


    /**
     * Creates an instruction queue.
     *
     * @param maximumCapacity Maximum number of queued instructions.
     *                        Zero means unlimited.
     */
    public InstructionQueue(int maximumCapacity) {

        if (maximumCapacity < 0) {
            throw new IllegalArgumentException(
                    "Maximum capacity cannot be negative."
            );
        }

        this.maximumCapacity = maximumCapacity;
        this.queue = new ArrayDeque<>();
    }


    /**
     * Adds an instruction to the end of the queue.
     *
     * @return true if the instruction was added.
     */
    public synchronized boolean enqueue(
            JaliInstruction instruction
    ) {

        Objects.requireNonNull(
                instruction,
                "Instruction cannot be null."
        );

        if (maximumCapacity > 0
                && queue.size() >= maximumCapacity) {

            return false;
        }

        queue.addLast(instruction);

        notifyAll();

        return true;
    }


    /**
     * Retrieves and removes the next instruction.
     *
     * Returns null when the queue is empty.
     */
    public synchronized JaliInstruction dequeue() {

        return queue.pollFirst();
    }


    /**
     * Retrieves the next instruction without removing it.
     *
     * Returns null when the queue is empty.
     */
    public synchronized JaliInstruction peek() {

        return queue.peekFirst();
    }


    /**
     * Removes a specific instruction from the queue.
     *
     * @return true if the instruction was removed.
     */
    public synchronized boolean remove(
            JaliInstruction instruction
    ) {

        if (instruction == null) {
            return false;
        }

        return queue.remove(instruction);
    }


    /**
     * Returns the current number of queued instructions.
     */
    public synchronized int size() {

        return queue.size();
    }


    /**
     * Checks whether the queue is empty.
     */
    public synchronized boolean isEmpty() {

        return queue.isEmpty();
    }


    /**
     * Checks whether the queue has reached its capacity.
     */
    public synchronized boolean isFull() {

        return maximumCapacity > 0
                && queue.size() >= maximumCapacity;
    }


    /**
     * Returns the configured maximum capacity.
     *
     * Zero means unlimited.
     */
    public int getMaximumCapacity() {

        return maximumCapacity;
    }


    /**
     * Returns an immutable snapshot of queued instructions.
     *
     * Changes to the queue do not affect the returned list.
     */
    public synchronized List<JaliInstruction> snapshot() {

        return Collections.unmodifiableList(
                new ArrayList<>(queue)
        );
    }


    /**
     * Removes every instruction from the queue.
     */
    public synchronized void clear() {

        queue.clear();

        notifyAll();
    }
}