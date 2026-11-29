package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.InstructionFileManager;
import jaliwebengine.JaliDB.Instructions.InstructionQueryExecutor;
import jaliwebengine.JaliDB.Instructions.InstructionQueue;
import jaliwebengine.JaliDB.Instructions.InstructionSubmissionManager;
import jaliwebengine.JaliDB.Instructions.InstructionWorker;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.SqlInstructionPipeline;
import jaliwebengine.JaliDB.Instructions.WorkerQueueManager;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class JaliDBInstructionQueryExecutorTest {

    private static int passed = 0;
    private static int failed = 0;

    private static final int WORKER_ID = 1;
    private static final long TEST_TIMEOUT = 5000;


    public static void main(String[] args) {

        System.out.println();
        System.out.println("==================================================");
        System.out.println("    JALIDB QUERY EXECUTOR TEST SUITE");
        System.out.println("==================================================");

        runTest("Q01 - Successful synchronous execution",
                JaliDBInstructionQueryExecutorTest::successfulExecution);

        runTest("Q02 - Database context and parameter forwarding",
                JaliDBInstructionQueryExecutorTest::databaseContextAndParameters);

        runTest("Q03 - Timeout does not cancel queued instruction",
                JaliDBInstructionQueryExecutorTest::timeoutDoesNotCancel);

        runTest("Q04 - Permanent failure reaches caller",
                JaliDBInstructionQueryExecutorTest::permanentFailure);

        runTest("Q05 - Concurrent callers receive correct results",
                JaliDBInstructionQueryExecutorTest::concurrentCallers);

        runTest("Q06 - Indefinite waiting completes successfully",
                JaliDBInstructionQueryExecutorTest::indefiniteWaiting);

        System.out.println();
        System.out.println("==================================================");
        System.out.println("       QUERY EXECUTOR TEST RESULTS");
        System.out.println("TESTS PASSED: " + passed);
        System.out.println("TESTS FAILED: " + failed);
        System.out.println("==================================================");

        if (failed == 0) {
            System.out.println("ALL QUERY EXECUTOR TESTS PASSED!");
        } else {
            System.out.println("QUERY EXECUTOR TESTS FAILED!");
        }
    }


    // =========================================================
    // Q01 - SUCCESSFUL SYNCHRONOUS EXECUTION
    // =========================================================

    private static void successfulExecution() throws Exception {

        Fixture fixture = new Fixture(
                instruction -> InstructionExecutionResult.success(
                        "insert successful", 1
                ),
                2,
                TEST_TIMEOUT
        );

        try {

            CompletableFuture<InstructionExecutionResult> future =
                    executeAsync(
                            () -> fixture.executor.executeInDatabase(
                                        "INSERT INTO users (id) VALUES (?)",
                                        "testdb",
                                        "42"
                                    )
                    );

            awaitMainQueueSize(fixture, 1);

            JaliInstruction instruction =
                    fixture.mainQueue.peek();

            assertNotNull(instruction,
                    "Submitted instruction was not queued.");

            dispatchNext(fixture);

            InstructionExecutionResult result =
                    future.get(TEST_TIMEOUT, TimeUnit.MILLISECONDS);

            assertTrue(result.isSuccessful(),
                    "Execution result was not successful.");

            assertEquals("insert successful", result.getMessage(),
                    "Execution message mismatch.");

            assertEquals(1L, result.getAffectedRows(),
                    "Affected row count mismatch.");

            assertEquals(
                    JaliInstruction.ExecutionStatus.COMPLETED,
                    instruction.getStatus(),
                    "Instruction did not complete."
            );

            assertNotNull(instruction.getExecutionResult(),
                    "Instruction did not retain its result.");

        } finally {
            fixture.close();
        }
    }


    // =========================================================
    // Q02 - DATABASE CONTEXT AND PARAMETER FORWARDING
    // =========================================================

    private static void databaseContextAndParameters()
            throws Exception {

        Fixture fixture = new Fixture(
                instruction -> InstructionExecutionResult.success(
                        "database operation successful", 1
                ),
                2,
                TEST_TIMEOUT
        );

        try {

            CompletableFuture<InstructionExecutionResult> future =
                    executeAsync(
                            () -> fixture.executor.executeInDatabase(
                                    "INSERT INTO users (id) VALUES (?)",
                                    "testdb",
                                    "73"
                            )
                    );

            awaitMainQueueSize(fixture, 1);

            JaliInstruction instruction =
                    fixture.mainQueue.peek();

            assertNotNull(instruction,
                    "Instruction was not submitted.");

            assertEquals("testdb", instruction.getDatabaseName(),
                    "Database context was not forwarded.");

            assertEquals(1L, instruction.getParameters().size(),
                    "Incorrect parameter count.");

            assertEquals("73", instruction.getParameters().get(0),
                    "Parameter value was changed.");

            dispatchNext(fixture);

            InstructionExecutionResult result =
                    future.get(TEST_TIMEOUT, TimeUnit.MILLISECONDS);

            assertTrue(result.isSuccessful(),
                    "Database-context execution failed.");

        } finally {
            fixture.close();
        }
    }


    // =========================================================
    // Q03 - TIMEOUT DOES NOT CANCEL INSTRUCTION
    // =========================================================

    private static void timeoutDoesNotCancel() throws Exception {

        Fixture fixture = new Fixture(
                instruction -> InstructionExecutionResult.success("done"),
                2,
                TEST_TIMEOUT
        );

        try {

            boolean timeoutThrown = false;

            try {

                fixture.executor.executeInDatabase(
                    "INSERT INTO users (id) VALUES (?)",
                    "testdb",
                    150L,
                    "99"
                );

            } catch (TimeoutException expected) {

                timeoutThrown = true;
            }

            assertTrue(timeoutThrown,
                    "Expected TimeoutException was not thrown.");

            assertEquals(1L, fixture.mainQueue.size(),
                    "Timed-out instruction was removed from the queue.");

            JaliInstruction instruction =
                    fixture.mainQueue.peek();

            assertNotNull(instruction,
                    "Timed-out instruction was lost.");

            assertEquals(
                    JaliInstruction.ExecutionStatus.NOT_STARTED,
                    instruction.getStatus(),
                    "Timeout unexpectedly changed instruction status."
            );

            assertTrue(instruction.getWorkerId() == null,
                    "Timeout unexpectedly assigned a worker.");

        } finally {
            fixture.close();
        }
    }


    // =========================================================
    // Q04 - PERMANENT FAILURE PROPAGATION
    // =========================================================

    private static void permanentFailure() throws Exception {

        Fixture fixture = new Fixture(
                instruction -> InstructionExecutionResult.failure(
                        "simulated permanent failure"
                ),
                1,
                TEST_TIMEOUT
        );

        try {

            CompletableFuture<InstructionExecutionResult> future =
                    executeAsync(
                            () -> fixture.executor.executeInDatabase(
                                    "INSERT INTO users (id) VALUES (?)",
                                    "testdb",
                                    "100"
                                )
                    );

            awaitMainQueueSize(fixture, 1);

            JaliInstruction instruction =
                    fixture.mainQueue.peek();

            dispatchNext(fixture);

            boolean failurePropagated = false;

            try {

                future.get(TEST_TIMEOUT, TimeUnit.MILLISECONDS);

            } catch (ExecutionException expected) {

                failurePropagated =
                        expected.getCause() instanceof IllegalStateException;

                assertTrue(
                        expected.getCause().getMessage().contains(
                                "simulated permanent failure"
                        ),
                        "Failure message was not propagated correctly."
                );
            }

            assertTrue(failurePropagated,
                    "Permanent failure was not propagated to caller.");

            assertEquals(
                    JaliInstruction.ExecutionStatus.FAILED,
                    instruction.getStatus(),
                    "Instruction did not reach FAILED status."
            );

            assertEquals(1L, fixture.worker.getFailedInstructions().size(),
                    "Worker did not retain permanently failed instruction.");

        } finally {
            fixture.close();
        }
    }


    // =========================================================
    // Q05 - CONCURRENT CALLERS
    // =========================================================

    private static void concurrentCallers() throws Exception {

        final int callerCount = 8;

        Fixture fixture = new Fixture(
                instruction -> InstructionExecutionResult.success(
                        "processed-" + instruction.getParameters().get(0),
                        1
                ),
                2,
                15000
        );

        try {

            Map<String, CompletableFuture<InstructionExecutionResult>>
                    futures = new LinkedHashMap<>();

            for (int i = 0; i < callerCount; i++) {

                final String parameter = Integer.toString(i);

                CompletableFuture<InstructionExecutionResult> future =
                        executeAsync(
                                () -> fixture.executor.executeInDatabase(
                                        "INSERT INTO users (id) VALUES (?)",
                                        "testdb",
                                        parameter
                                    )
                        );

                futures.put(parameter, future);
            }

            awaitMainQueueSize(fixture, callerCount);

            assertEquals(
                    callerCount,
                    fixture.mainQueue.size(),
                    "Not all concurrent instructions were submitted."
            );

            for (int i = 0; i < callerCount; i++) {

                JaliInstruction instruction =
                        fixture.mainQueue.peek();

                assertNotNull(instruction,
                        "Expected another queued instruction.");

                String parameter =
                        instruction.getParameters().get(0);

                assertTrue(futures.containsKey(parameter),
                        "Unexpected or duplicated parameter: " + parameter);

                dispatchNext(fixture);
            }

            for (Map.Entry<String,
                    CompletableFuture<InstructionExecutionResult>> entry
                    : futures.entrySet()) {

                InstructionExecutionResult result =
                        entry.getValue().get(
                                TEST_TIMEOUT,
                                TimeUnit.MILLISECONDS
                        );

                assertTrue(result.isSuccessful(),
                        "Concurrent execution failed.");

                assertEquals(
                        "processed-" + entry.getKey(),
                        result.getMessage(),
                        "Concurrent caller received another caller's result."
                );

                assertEquals(1L, result.getAffectedRows(),
                        "Concurrent affected row count mismatch.");
            }

        } finally {
            fixture.close();
        }
    }


    // =========================================================
    // Q06 - INDEFINITE WAITING
    // =========================================================

    private static void indefiniteWaiting() throws Exception {

        Fixture fixture = new Fixture(
                instruction -> InstructionExecutionResult.success(
                        "indefinite wait completed", 1
                ),
                2,
                0
        );

        try {

            CompletableFuture<InstructionExecutionResult> future =
                    executeAsync(
                            () -> fixture.executor.executeInDatabase(
                                    "INSERT INTO users (id) VALUES (?)",
                                    "testdb",
                                    "555"
                                )
                    );

            awaitMainQueueSize(fixture, 1);

            assertTrue(!future.isDone(),
                    "Query unexpectedly completed before worker execution.");

            dispatchNext(fixture);

            InstructionExecutionResult result =
                    future.get(TEST_TIMEOUT, TimeUnit.MILLISECONDS);

            assertTrue(result.isSuccessful(),
                    "Indefinite wait execution failed.");

            assertEquals(
                    "indefinite wait completed",
                    result.getMessage(),
                    "Incorrect result after indefinite wait."
            );

        } finally {
            fixture.close();
        }
    }


    // =========================================================
    // FIXTURE
    // =========================================================

    private static final class Fixture {

        final Path root;

        final InstructionQueue mainQueue;

        final InstructionFileManager mainPersistence;

        final InstructionSubmissionManager submissionManager;

        final InstructionQueryExecutor executor;

        final WorkerQueueManager workerQueues;

        final InstructionWorker worker;


        Fixture(
                InstructionWorker.InstructionExecutor workerExecutor,
                int maximumAttempts,
                long defaultTimeout
        ) throws Exception {

            root = Files.createTempDirectory("jalidb-query-executor-");

            DirectoryManager directory =
                    new DirectoryManager(root);

            mainQueue = new InstructionQueue();

            mainPersistence = new InstructionFileManager(
                    directory.createInnerFile("main.bin")
            );

            submissionManager = new InstructionSubmissionManager(
                    new SqlInstructionPipeline(),
                    mainQueue,
                    mainPersistence
            );

            executor = new InstructionQueryExecutor(
                    submissionManager,
                    defaultTimeout
            );

            workerQueues = new WorkerQueueManager(
                    new DirectoryManager(root.resolve("workers"))
            );

            workerQueues.registerWorker(WORKER_ID);

            worker = new InstructionWorker(
                    WORKER_ID,
                    workerQueues,
                    workerExecutor,
                    maximumAttempts,
                    0
            );
        }


        void close() throws Exception {

            deleteRecursively(root);
        }
    }


    // =========================================================
    // QUEUE DISPATCH
    // =========================================================

    /**
     * Simulates the optimizer transferring one instruction
     * from the main queue to the worker queue.
     */
    private static void dispatchNext(Fixture fixture)
            throws Exception {

        JaliInstruction instruction =
                fixture.mainQueue.dequeue();

        assertNotNull(instruction,
                "Cannot dispatch: main queue is empty.");

        // Persist the updated main queue.
        fixture.mainPersistence.save(fixture.mainQueue);

        instruction.assignWorker(WORKER_ID);

        boolean enqueued =
                fixture.workerQueues.getQueue(WORKER_ID)
                        .enqueue(instruction);

        assertTrue(enqueued,
                "Worker queue rejected the instruction.");

        fixture.workerQueues.saveWorkerQueue(WORKER_ID);

        assertTrue(
                fixture.worker.executeNext(),
                "Worker did not execute the dispatched instruction."
        );
    }


    private static void awaitMainQueueSize(
            Fixture fixture,
            int expectedSize
    ) throws Exception {

        long deadline =
                System.nanoTime()
                        + TimeUnit.MILLISECONDS.toNanos(TEST_TIMEOUT);

        while (System.nanoTime() < deadline) {

            if (fixture.mainQueue.size() >= expectedSize) {
                return;
            }

            Thread.sleep(5);
        }

        throw new AssertionError(
                "Expected " + expectedSize
                        + " queued instructions, found "
                        + fixture.mainQueue.size()
        );
    }


    // =========================================================
    // ASYNC EXECUTION HELPER
    // =========================================================

    @FunctionalInterface
    private interface QueryCall {

        InstructionExecutionResult execute() throws Exception;
    }


    private static CompletableFuture<InstructionExecutionResult>
    executeAsync(QueryCall call) {

        return CompletableFuture.supplyAsync(() -> {

            try {
                return call.execute();

            } catch (Exception exception) {

                throw new CompletionException(exception);
            }
        });
    }


    // =========================================================
    // ASSERTIONS
    // =========================================================

    private static void runTest(
            String name,
            TestCase test
    ) {

        try {

            test.run();

            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable throwable) {

            failed++;

            System.out.println("[FAIL] " + name);

            throwable.printStackTrace();
        }
    }


    @FunctionalInterface
    private interface TestCase {

        void run() throws Exception;
    }


    private static void assertTrue(
            boolean condition,
            String message
    ) {

        if (!condition) {
            throw new AssertionError(message);
        }
    }


    private static void assertNotNull(
            Object value,
            String message
    ) {

        if (value == null) {
            throw new AssertionError(message);
        }
    }


    private static void assertEquals(
            Object expected,
            Object actual,
            String message
    ) {

        if (expected == null) {

            if (actual != null) {
                throw new AssertionError(message);
            }

            return;
        }

        if (!expected.equals(actual)) {

            throw new AssertionError(
                    message
                            + " Expected: " + expected
                            + ", Actual: " + actual
            );
        }
    }


    private static void assertEquals(
            long expected,
            long actual,
            String message
    ) {

        if (expected != actual) {

            throw new AssertionError(
                    message
                            + " Expected: " + expected
                            + ", Actual: " + actual
            );
        }
    }


    // =========================================================
    // TEMPORARY DIRECTORY CLEANUP
    // =========================================================

    private static void deleteRecursively(Path root)
            throws Exception {

        if (root == null || !Files.exists(root)) {
            return;
        }

        try (java.util.stream.Stream<Path> paths =
                     Files.walk(root)) {

            paths.sorted(
                    java.util.Comparator.reverseOrder()
            ).forEach(path -> {

                try {
                    Files.deleteIfExists(path);

                } catch (Exception exception) {

                    throw new RuntimeException(
                            "Could not clean test directory: " + path,
                            exception
                    );
                }
            });
        }
    }
}