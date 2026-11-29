package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.InstructionWorker;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.WorkerQueueManager;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

public final class JaliDBWorkerLifecycleTest {

    private static int passed;
    private static int failed;

    private interface TestAction {
        void run(Path root) throws Exception;
    }

    private JaliDBWorkerLifecycleTest() {
    }

    public static void main(String[] args) {

        passed = 0;
        failed = 0;

        System.out.println();
        System.out.println("==================================================");
        System.out.println("       JALIDB WORKER LIFECYCLE TEST SUITE");
        System.out.println("==================================================");

        runTest("W01 - Successful execution retains result and wakes waiter",
                JaliDBWorkerLifecycleTest::successfulExecution);

        runTest("W02 - Temporary failure does not wake waiter",
                JaliDBWorkerLifecycleTest::temporaryFailure);

        runTest("W03 - Successful retry wakes waiter and retains result",
                JaliDBWorkerLifecycleTest::successfulRetry);

        runTest("W04 - Permanent failure wakes waiter",
                JaliDBWorkerLifecycleTest::permanentFailure);

        runTest("W05 - Timed wait returns false on timeout",
                JaliDBWorkerLifecycleTest::timedWait);

        runTest("W06 - Indefinite wait wakes after completion",
                JaliDBWorkerLifecycleTest::indefiniteWait);

        System.out.println();
        System.out.println("==================================================");
        System.out.println("WORKER LIFECYCLE TEST RESULTS");
        System.out.println("TESTS PASSED: " + passed);
        System.out.println("TESTS FAILED: " + failed);
        System.out.println("==================================================");

        if (failed > 0) {
            throw new AssertionError(
                    "Worker lifecycle tests failed."
            );
        }

        System.out.println("ALL WORKER LIFECYCLE TESTS PASSED!");
    }


    // =========================================================
    // TEST HARNESS
    // =========================================================

    private static void runTest(String name, TestAction action) {

        Path root = null;

        try {
            root = Files.createTempDirectory("jalidb-worker-test-");

            action.run(root);

            passed++;
            System.out.println("[PASS] " + name);

        } catch (Throwable error) {

            failed++;
            System.err.println("[FAIL] " + name);
            error.printStackTrace();

        } finally {

            if (root != null) {
                try {
                    deleteRecursively(root);
                } catch (Exception cleanupError) {
                    failed++;
                    System.err.println("[FAIL] Temporary directory cleanup");
                    cleanupError.printStackTrace();
                }
            }
        }
    }


    // =========================================================
    // W01 - SUCCESSFUL EXECUTION
    // =========================================================

    private static void successfulExecution(Path root) throws Exception {

        WorkerQueueManager queues = createWorkerQueue(root);

        JaliInstruction instruction = sampleInstruction("success");

        enqueueInstruction(queues, instruction);

        InstructionWorker worker = new InstructionWorker(
                1,
                queues,
                ignored -> InstructionExecutionResult.success("done", 1),
                2,
                0
        );

        CompletableFuture<Boolean> waiter =
                CompletableFuture.supplyAsync(() -> {
                    try {
                        return instruction.awaitCompletion(5000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                });

        assertTrue(
                worker.executeNext(),
                "Worker did not execute instruction."
        );

        assertTrue(
                waiter.get(5, TimeUnit.SECONDS),
                "Waiting caller was not notified."
        );

        assertEquals(
                JaliInstruction.ExecutionStatus.COMPLETED,
                instruction.getStatus(),
                "Instruction did not complete."
        );

        assertTrue(
                instruction.getExecutionResult() != null,
                "Execution result was not retained."
        );

        assertEquals(
                "done",
                instruction.getExecutionResult().getMessage(),
                "Retained execution result message is incorrect."
        );

        assertEquals(
                1L,
                instruction.getExecutionResult().getAffectedRows(),
                "Retained affected-row count is incorrect."
        );
    }


    // =========================================================
    // W02 - TEMPORARY FAILURE
    // =========================================================

    private static void temporaryFailure(Path root) throws Exception {

        WorkerQueueManager queues = createWorkerQueue(root);

        JaliInstruction instruction = sampleInstruction("temporary");

        enqueueInstruction(queues, instruction);

        InstructionWorker worker = new InstructionWorker(
                1,
                queues,
                ignored -> InstructionExecutionResult.failure(
                        "temporary failure"
                ),
                2,
                0
        );

        worker.executeNext();

        assertEquals(
                JaliInstruction.ExecutionStatus.NOT_STARTED,
                instruction.getStatus(),
                "Instruction was not reset for retry."
        );

        assertEquals(
                1L,
                worker.getPendingInstructionCount(),
                "Instruction was not requeued."
        );

        assertTrue(
                !instruction.awaitCompletion(100),
                "Waiter was incorrectly notified of a temporary failure."
        );
    }


    // =========================================================
    // W03 - SUCCESSFUL RETRY
    // =========================================================

    private static void successfulRetry(Path root) throws Exception {

        WorkerQueueManager queues = createWorkerQueue(root);

        JaliInstruction instruction = sampleInstruction("retry");

        enqueueInstruction(queues, instruction);

        InstructionWorker worker = new InstructionWorker(
                1,
                queues,
                new InstructionWorker.InstructionExecutor() {

                    private int attempts = 0;

                    @Override
                    public InstructionExecutionResult execute(
                            JaliInstruction ignored) {

                        attempts++;

                        if (attempts == 1) {
                            return InstructionExecutionResult.failure(
                                    "temporary failure"
                            );
                        }

                        return InstructionExecutionResult.success(
                                "retry succeeded",
                                1
                        );
                    }
                },
                2,
                0
        );

        worker.executeNext();

        assertTrue(
                !instruction.awaitCompletion(100),
                "Waiter was notified before retry completed."
        );

        worker.executeNext();

        assertTrue(
                instruction.awaitCompletion(5000),
                "Waiter was not notified after successful retry."
        );

        assertEquals(
                JaliInstruction.ExecutionStatus.COMPLETED,
                instruction.getStatus(),
                "Retried instruction did not complete."
        );

        assertTrue(
                instruction.getExecutionResult() != null,
                "Retry execution result was not retained."
        );

        assertEquals(
                "retry succeeded",
                instruction.getExecutionResult().getMessage(),
                "Retry result message is incorrect."
        );

        assertEquals(
                0L,
                worker.getPendingInstructionCount(),
                "Completed retry remains pending."
        );
    }


    // =========================================================
    // W04 - PERMANENT FAILURE
    // =========================================================

    private static void permanentFailure(Path root) throws Exception {

        WorkerQueueManager queues = createWorkerQueue(root);

        JaliInstruction instruction = sampleInstruction("permanent");

        enqueueInstruction(queues, instruction);

        InstructionWorker worker = new InstructionWorker(
                1,
                queues,
                ignored -> InstructionExecutionResult.failure(
                        "permanent failure"
                ),
                1,
                0
        );

        worker.executeNext();

        assertTrue(
                instruction.awaitCompletion(5000),
                "Waiter was not notified of permanent failure."
        );

        assertEquals(
                JaliInstruction.ExecutionStatus.FAILED,
                instruction.getStatus(),
                "Instruction should remain FAILED."
        );

        assertEquals(
                1L,
                worker.getFailedInstructions().size(),
                "Permanently failed instruction was not retained."
        );

        assertEquals(
                0L,
                worker.getPendingInstructionCount(),
                "Permanently failed instruction remains pending."
        );
    }


    // =========================================================
    // W05 - TIMED WAIT
    // =========================================================

    private static void timedWait(Path root) throws Exception {

        JaliInstruction instruction = sampleInstruction("timeout");

        long start = System.nanoTime();

        boolean completed = instruction.awaitCompletion(150);

        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - start
        );

        assertTrue(
                !completed,
                "Timed wait should return false when no terminal state exists."
        );

        assertTrue(
                elapsedMillis >= 100,
                "Timed wait returned significantly earlier than expected."
        );
    }


    // =========================================================
    // W06 - INDEFINITE WAIT
    // =========================================================

    private static void indefiniteWait(Path root) throws Exception {

        JaliInstruction instruction = sampleInstruction("indefinite");

        instruction.assignWorker(1);
        instruction.markRunning();

        CountDownLatch waiterStarted = new CountDownLatch(1);

        CompletableFuture<Boolean> waiter =
                CompletableFuture.supplyAsync(() -> {

                    waiterStarted.countDown();

                    try {
                        return instruction.awaitCompletion(0);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                });

        assertTrue(
                waiterStarted.await(5, TimeUnit.SECONDS),
                "Waiting thread did not start."
        );

        assertTrue(
                !waiter.isDone(),
                "Indefinite wait returned before terminal state."
        );

        instruction.markCompleted(
                InstructionExecutionResult.success("finished", 1)
        );

        assertTrue(
                waiter.get(5, TimeUnit.SECONDS),
                "Indefinite waiter did not wake after completion."
        );

        assertEquals(
                JaliInstruction.ExecutionStatus.COMPLETED,
                instruction.getStatus(),
                "Instruction did not reach COMPLETED status."
        );
    }


    // =========================================================
    // HELPERS
    // =========================================================

    private static WorkerQueueManager createWorkerQueue(Path root)
            throws Exception {

        WorkerQueueManager queues = new WorkerQueueManager(
                new DirectoryManager(root.resolve("workers"))
        );

        queues.registerWorker(1);

        return queues;
    }


    private static void enqueueInstruction(
            WorkerQueueManager queues,
            JaliInstruction instruction
    ) throws Exception {

        instruction.assignWorker(1);

        queues.getQueue(1).enqueue(instruction);

        queues.saveWorkerQueue(1);
    }


    private static JaliInstruction sampleInstruction(String parameter) {

        Map<String, String> arguments = new LinkedHashMap<>();

        arguments.put("statementType", "INSERT");

        arguments.put(
                "encodedSql",
                "INSERT INTO users (id) VALUES (enc(#1))"
        );

        return new JaliInstruction(
                JaliInstruction.Operation.INSERT,
                "testdb",
                "users",
                arguments,
                Collections.singletonList(parameter)
        );
    }


    private static void assertTrue(
            boolean condition,
            String message
    ) {

        if (!condition) {
            throw new AssertionError(message);
        }
    }


    private static void assertEquals(
            long expected,
            long actual,
            String message
    ) {

        if (expected != actual) {
            throw new AssertionError(
                    message + " Expected " + expected + ", got " + actual
            );
        }
    }


    private static void assertEquals(
            Object expected,
            Object actual,
            String message
    ) {

        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                    message + " Expected " + expected + ", got " + actual
            );
        }
    }


    private static void deleteRecursively(Path root) throws Exception {

        if (!Files.exists(root)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(root)) {

            paths.sorted((a, b) -> b.compareTo(a)).forEach(path -> {

                try {
                    Files.deleteIfExists(path);
                } catch (Exception error) {
                    throw new RuntimeException(error);
                }
            });
        }
    }
}