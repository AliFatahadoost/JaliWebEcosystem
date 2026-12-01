package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionRuntimeManager;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.InstructionQueue;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Comparator;

public final class JaliDBInstructionRuntimeLifecycleTest {

    private static final String DATABASE =
            "lifecycle_test_db";

    private static final List<Integer> EXPECTED_WORKER_IDS =
            List.of(1, 2, 3, 4);

    private static int passed = 0;
    private static int failed = 0;

    private static Path temporaryDirectory;

    private static JaliDBMainEngine databaseEngine;

    private static InstructionRuntimeManager runtimeManager;


    // ---------------------------------------------------------
    // MAIN
    // ---------------------------------------------------------

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println(" JALIDB INSTRUCTION RUNTIME LIFECYCLE TEST");
        System.out.println("==============================================");
        System.out.println();

        try {

            initializeTestEnvironment();

            runTest(
                    "L01 - Main engine initializes",
                    () -> assertTrue(
                            databaseEngine.isInitialized(),
                            "Main engine should be initialized."
                    )
            );

            runTest(
                    "L02 - Instruction runtime starts",
                    () -> {

                        runtimeManager =
                                databaseEngine.getInstructionRuntimeManager();

                        assertTrue(
                                runtimeManager.isStarted(),
                                "Instruction runtime should be started."
                        );

                        assertTrue(
                                runtimeManager.isAcceptingQueries(),
                                "Runtime should accept queries."
                        );
                    }
            );

            runTest(
                    "L03 - Four worker queues are registered",
                    () -> {

                        assertEquals(
                                4,
                                runtimeManager.getWorkerManager()
                                        .getWorkerCount(),
                                "Incorrect registered worker count."
                        );

                        assertEquals(
                                EXPECTED_WORKER_IDS,
                                runtimeManager.getWorkerManager()
                                        .getWorkerIds(),
                                "Worker IDs are incorrect."
                        );
                    }
            );

            runTest(
                    "L04 - All four worker threads start",
                    () -> {

                        waitUntil(
                                () -> runtimeManager
                                        .getWorkerManager()
                                        .getRunningWorkerCount() == 4,
                                3000
                        );

                        assertEquals(
                                4,
                                runtimeManager.getWorkerManager()
                                        .getRunningWorkerCount(),
                                "Not all workers are running."
                        );
                    }
            );

            runTest(
                    "L05 - Optimizer service starts",
                    () -> {

                        waitUntil(
                                () -> runtimeManager
                                        .getOptimizerService()
                                        .isAlive(),
                                3000
                        );

                        assertTrue(
                                runtimeManager.getOptimizerService()
                                        .isRunning(),
                                "Optimizer service is not running."
                        );

                        assertTrue(
                                runtimeManager.getOptimizerService()
                                        .isAlive(),
                                "Optimizer thread is not alive."
                        );
                    }
            );

            runTest(
                    "L06 - Real SQL executes through instruction queues",
                    () -> {

                        InstructionExecutionResult result =
                                runtimeManager.execute(
                                        "CREATE DATABASE " + DATABASE
                                );

                        assertTrue(
                                result.isSuccessful(),
                                "Database creation instruction failed."
                        );

                        assertTrue(
                                databaseEngine.getDatabase(DATABASE) != null,
                                "Database was not created."
                        );
                    }
            );
            
            InstructionRuntimeManager runtime =
            databaseEngine.getInstructionRuntimeManager();

            System.out.println();
            System.out.println("===== QUEUE DIAGNOSTICS =====");

            System.out.println(
                    "Main queue size: "
                            + runtime.getMainQueue().size()
            );

            for (JaliInstruction instruction :
                    runtime.getMainQueue().snapshot()) {

                System.out.println(
                        "MAIN: id=" + instruction.getInstructionId()
                                + ", status=" + instruction.getStatus()
                                + ", workerId=" + instruction.getWorkerId()
                                + ", operation=" + instruction.getOperation()
                );
            }

            for (Integer workerId :
                    runtime.getWorkerQueueManager().getWorkerIds()) {

                InstructionQueue queue =
                        runtime.getWorkerQueueManager().getQueue(workerId);

                System.out.println(
                        "Worker " + workerId
                                + " queue size: " + queue.size()
                );

                for (JaliInstruction instruction : queue.snapshot()) {

                    System.out.println(
                            "WORKER " + workerId
                                    + ": id=" + instruction.getInstructionId()
                                    + ", status=" + instruction.getStatus()
                                    + ", workerId=" + instruction.getWorkerId()
                                    + ", operation=" + instruction.getOperation()
                    );
                }
            }

            System.out.println("=============================");
            System.out.println();

            runTest(
                    "L07 - Persistent instruction files exist",
                    () -> {

                        Path instructionDirectory =
                                temporaryDirectory.resolve("instructions");

                        Path mainQueueFile =
                                instructionDirectory.resolve(
                                        "main_queue.bin"
                                );

                        Path workersDirectory =
                                instructionDirectory.resolve("workers");

                        assertTrue(
                                Files.exists(mainQueueFile),
                                "Main queue persistence file is missing."
                        );

                        assertTrue(
                                Files.isDirectory(workersDirectory),
                                "Worker queue directory is missing."
                        );
                    }
            );

            runTest(
                    "L08 - Main engine shuts down cleanly",
                    () -> {

                        databaseEngine.shutdown();

                        assertTrue(
                                !databaseEngine.isInitialized(),
                                "Main engine should be shut down."
                        );

                        assertTrue(
                                !runtimeManager.isStarted(),
                                "Instruction runtime should be stopped."
                        );

                        assertTrue(
                                !runtimeManager.isAcceptingQueries(),
                                "Runtime should no longer accept queries."
                        );
                    }
            );

            runTest(
                    "L09 - Optimizer and workers stop",
                    () -> {

                        assertTrue(
                                !runtimeManager.getOptimizerService()
                                        .isRunning(),
                                "Optimizer is still running."
                        );

                        assertTrue(
                                !runtimeManager.getOptimizerService()
                                        .isAlive(),
                                "Optimizer thread is still alive."
                        );

                        assertEquals(
                                0,
                                runtimeManager.getWorkerManager()
                                        .getRunningWorkerCount(),
                                "Some worker threads are still running."
                        );
                    }
            );

            runTest(
                    "L10 - Main engine restarts successfully",
                    () -> {

                        databaseEngine.initialize();

                        assertTrue(
                                databaseEngine.isInitialized(),
                                "Main engine failed to restart."
                        );

                        InstructionRuntimeManager restartedRuntime =
                                databaseEngine.getInstructionRuntimeManager();

                        assertTrue(
                                restartedRuntime.isStarted(),
                                "Restarted instruction runtime is not started."
                        );

                        assertTrue(
                                restartedRuntime.isAcceptingQueries(),
                                "Restarted runtime is not accepting queries."
                        );
                    }
            );

            runTest(
                    "L11 - Worker configuration survives restart",
                    () -> {

                        InstructionRuntimeManager restartedRuntime =
                                databaseEngine.getInstructionRuntimeManager();

                        assertEquals(
                                EXPECTED_WORKER_IDS,
                                restartedRuntime.getWorkerManager()
                                        .getWorkerIds(),
                                "Worker IDs changed after restart."
                        );

                        waitUntil(
                                () -> restartedRuntime.getWorkerManager()
                                        .getRunningWorkerCount() == 4,
                                3000
                        );

                        assertEquals(
                                4,
                                restartedRuntime.getWorkerManager()
                                        .getRunningWorkerCount(),
                                "Restarted workers did not all start."
                        );
                    }
            );

            runTest(
                    "L12 - Database metadata survives restart",
                    () -> {

                        assertTrue(
                                databaseEngine.getDatabase(DATABASE) != null,
                                "Previously created database was not recovered."
                        );
                    }
            );

            runTest(
                    "L13 - Restarted optimizer is running",
                    () -> {

                        InstructionRuntimeManager restartedRuntime =
                                databaseEngine.getInstructionRuntimeManager();

                        assertTrue(
                                restartedRuntime.getOptimizerService()
                                        .isRunning(),
                                "Restarted optimizer is not running."
                        );

                        assertTrue(
                                restartedRuntime.getOptimizerService()
                                        .isAlive(),
                                "Restarted optimizer thread is not alive."
                        );
                    }
            );

        } finally {

            cleanup();
        }

        printSummary();
    }


    // ---------------------------------------------------------
    // TEST ENVIRONMENT
    // ---------------------------------------------------------

    private static void initializeTestEnvironment()
            throws Exception {

        temporaryDirectory =
                Files.createTempDirectory(
                        "jalidb-runtime-lifecycle-"
                );

        databaseEngine =
                new JaliDBMainEngine(temporaryDirectory);

        databaseEngine.initialize();
    }


    // ---------------------------------------------------------
    // TEST RUNNER
    // ---------------------------------------------------------

    private static void runTest(
            String name,
            TestOperation operation
    ) {

        try {

            operation.execute();

            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            failed++;

            System.out.println("[FAIL] " + name);

            System.out.println(
                    "       " + exception.getMessage()
            );

            exception.printStackTrace(System.out);
        }
    }


    // ---------------------------------------------------------
    // ASSERTIONS
    // ---------------------------------------------------------

    private static void assertTrue(
            boolean condition,
            String message
    ) {

        if (!condition) {
            throw new AssertionError(message);
        }
    }


    private static void assertEquals(
            Object expected,
            Object actual,
            String message
    ) {

        if (expected == null
                ? actual != null
                : !expected.equals(actual)) {

            throw new AssertionError(
                    message
                            + " Expected: " + expected
                            + ", actual: " + actual
            );
        }
    }


    // ---------------------------------------------------------
    // WAITING
    // ---------------------------------------------------------

    private static void waitUntil(
            TestCondition condition,
            long timeoutMillis
    ) throws Exception {

        long deadline =
                System.nanoTime()
                        + timeoutMillis * 1_000_000L;

        while (!condition.evaluate()) {

            if (System.nanoTime() >= deadline) {

                throw new AssertionError(
                        "Condition was not satisfied within "
                                + timeoutMillis + " ms."
                );
            }

            Thread.sleep(10);
        }
    }


    // ---------------------------------------------------------
    // CLEANUP
    // ---------------------------------------------------------

    private static void cleanup() {

        if (databaseEngine != null
                && databaseEngine.isInitialized()) {

            try {

                databaseEngine.shutdown();

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] "
                                + exception.getMessage()
                );
            }
        }

        if (temporaryDirectory != null
                && Files.exists(temporaryDirectory)) {

            try {

                Files.walk(temporaryDirectory)
                        .sorted(Comparator.reverseOrder())
                        .forEach(path -> {

                            try {
                                Files.deleteIfExists(path);

                            } catch (Exception exception) {

                                throw new RuntimeException(exception);
                            }
                        });

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] Could not delete temporary "
                                + "directory: "
                                + exception.getMessage()
                );
            }
        }
    }


    // ---------------------------------------------------------
    // SUMMARY
    // ---------------------------------------------------------

    private static void printSummary() {

        System.out.println();

        System.out.println("==============================================");
        System.out.println(" LIFECYCLE TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println();

        if (failed == 0) {

            System.out.println(
                    "ALL INSTRUCTION RUNTIME LIFECYCLE TESTS PASSED!"
            );

        } else {

            System.out.println(
                    "SOME INSTRUCTION RUNTIME LIFECYCLE TESTS FAILED."
            );
        }

        System.out.println("==============================================");
    }


    // ---------------------------------------------------------
    // FUNCTIONAL INTERFACES
    // ---------------------------------------------------------

    @FunctionalInterface
    private interface TestOperation {
        void execute() throws Exception;
    }


    @FunctionalInterface
    private interface TestCondition {
        boolean evaluate() throws Exception;
    }
}