package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.InstructionRuntimeManager;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

public class JaliDBBootstrapTest {

    private static final AtomicInteger passed = new AtomicInteger();
    private static final AtomicInteger failed = new AtomicInteger();

    private static Path storagePath;
    private static JaliDBMainEngine engine;

    public static void main(String[] args) {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("          JALIDB BOOTSTRAP TEST");
        System.out.println("==============================================");

        try {
            initializeFreshEngine();

            runTest("B01 - Initialize empty storage", 
                    JaliDBBootstrapTest::testEmptyStorage);

            runTest("B02 - Create first database without context",
                    JaliDBBootstrapTest::testCreateFirstDatabase);

            runTest("B03 - Verify first database registration",
                    JaliDBBootstrapTest::testDatabaseRegistration);

            runTest("B04 - Create table in first database",
                    JaliDBBootstrapTest::testCreateTable);

            runTest("B05 - Insert and retrieve records",
                    JaliDBBootstrapTest::testInsertAndRetrieve);

            runTest("B06 - Create second database without context",
                    JaliDBBootstrapTest::testCreateSecondDatabase);

            runTest("B07 - Drop database without context",
                    JaliDBBootstrapTest::testDropSecondDatabase);

            runTest("B08 - Reject SELECT without database context",
                    JaliDBBootstrapTest::testRejectMissingContext);

            runTest("B09 - Restart engine successfully",
                    JaliDBBootstrapTest::testRestart);

            runTest("B10 - Recover database and records after restart",
                    JaliDBBootstrapTest::testRecovery);

        } catch (Exception exception) {

            failed.incrementAndGet();

            System.out.println("[FATAL] " + exception.getMessage());

            exception.printStackTrace();

        } finally {

            shutdownEngine();
            deleteTemporaryStorage();
            printSummary();
        }
    }

    // --------------------------------------------------
    // SETUP
    // --------------------------------------------------

    private static void initializeFreshEngine() throws Exception {

        storagePath = Files.createTempDirectory(
                "jalidb-bootstrap-test-"
        );

        engine = new JaliDBMainEngine(storagePath);

        engine.initialize();

        System.out.println("[SETUP] Fresh storage initialized.");
        System.out.println("[SETUP] Initial database count: "
                + engine.getDatabases().size());
    }

    // --------------------------------------------------
    // B01
    // --------------------------------------------------

    private static void testEmptyStorage() {

        assertTrue(
                engine.isInitialized(),
                "Engine should be initialized."
        );

        assertEquals(
                0,
                engine.getDatabases().size(),
                "Fresh installation should contain zero databases."
        );
    }

    // --------------------------------------------------
    // B02
    // --------------------------------------------------

    private static void testCreateFirstDatabase() throws Exception {

        InstructionExecutionResult result =
                engine.runQuery("CREATE DATABASE shop");

        assertSuccess(result);

    }

    // --------------------------------------------------
    // B03
    // --------------------------------------------------

    private static void testDatabaseRegistration() throws Exception {

        DataBaseTemplates database =
                engine.getDatabase("shop");

        assertTrue(
                database != null,
                "The first database should be registered."
        );

        assertEquals(
                1,
                engine.getDatabases().size(),
                "Exactly one database should exist."
        );
    }

    // --------------------------------------------------
    // B04
    // --------------------------------------------------

    private static void testCreateTable() throws Exception {

        InstructionExecutionResult result =
                engine.runQuery(
                        "shop",
                        "CREATE TABLE users "
                                + "(id Numeric, name Text)"
                );

        assertSuccess(result);

        assertTrue(
                engine.getDatabase("shop").getTable("users") != null,
                "Users table should exist."
        );
    }

    // --------------------------------------------------
    // B05
    // --------------------------------------------------

    private static void testInsertAndRetrieve() throws Exception {

        InstructionExecutionResult insertResult =
                engine.runQuery(
                        "shop",
                        "INSERT INTO users (id, name) "
                                + "VALUES (1, `Alice`)"
                );

        assertSuccess(insertResult);

        InstructionExecutionResult selectResult =
                engine.runQuery(
                        "shop",
                        "SELECT * FROM users"
                );

        assertSuccess(selectResult);

        assertEquals(
                1,
                selectResult.getReturnedRowCount(),
                "Expected one returned record."
        );

        List<DatabaseRecord> rows =
                selectResult.getRows();

        assertEquals(
                "`Alice`",
                rows.get(0).getValue("name"),
                "Unexpected user name."
        );
    }

    // --------------------------------------------------
    // B06
    // --------------------------------------------------

    private static void testCreateSecondDatabase() throws Exception {

        InstructionExecutionResult result =
                engine.runQuery("CREATE DATABASE second_shop");

        assertSuccess(result);

        assertEquals(
                2,
                engine.getDatabases().size(),
                "Two databases should now exist."
        );
    }

    // --------------------------------------------------
    // B07
    // --------------------------------------------------

    private static void testDropSecondDatabase() throws Exception {

        InstructionExecutionResult result =
                engine.runQuery("DROP DATABASE second_shop");

        assertSuccess(result);

        assertEquals(
                1,
                engine.getDatabases().size(),
                "Only one database should remain."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> engine.getDatabase("second_shop"),
                "Dropped database should no longer exist."
        );
    }

    // --------------------------------------------------
    // B08
    // --------------------------------------------------

    private static void testRejectMissingContext() throws Exception {

        assertThrows(
                IllegalArgumentException.class,
                () -> engine.runQuery("SELECT * FROM users"),
                "SELECT without database context should be rejected."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> engine.runQuery(
                        "CREATE TABLE invalid_table (id Numeric)"
                ),
                "CREATE TABLE without database context should be rejected."
        );
    }

    // --------------------------------------------------
    // B09
    // --------------------------------------------------

    private static void testRestart() {

        engine.shutdown();

        assertTrue(
                !engine.isInitialized(),
                "Engine should be shut down."
        );

        engine = new JaliDBMainEngine(storagePath);

        try {

            engine.initialize();

        } catch (Exception exception) {

            throw new AssertionError(
                    "Engine restart failed.",
                    exception
            );
        }

        assertTrue(
                engine.isInitialized(),
                "Engine should initialize after restart."
        );
    }

    // --------------------------------------------------
    // B10
    // --------------------------------------------------

    private static void testRecovery() throws Exception {

        assertEquals(
                1,
                engine.getDatabases().size(),
                "Only shop should be recovered."
        );

        assertTrue(
                engine.getDatabase("shop").getTable("users") != null,
                "Users table should survive restart."
        );

        InstructionExecutionResult result =
                engine.runQuery(
                        "shop",
                        "SELECT * FROM users"
                );

        assertSuccess(result);

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Expected one recovered record."
        );

        assertEquals(
                "`Alice`",
                result.getRows().get(0).getValue("name"),
                "Recovered record data does not match."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> engine.getDatabase("second_shop"),
                "Dropped database must not reappear after restart."
        );
    }

    // --------------------------------------------------
    // TEST HELPERS
    // --------------------------------------------------

    private static void runTest(
            String name,
            TestOperation operation
    ) {

        try {

            operation.execute();

            passed.incrementAndGet();

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            failed.incrementAndGet();

            System.out.println("[FAIL] " + name);
            System.out.println("       " + exception.getMessage());

        }
    }

    private static void assertSuccess(
            InstructionExecutionResult result
    ) {

        assertTrue(
                result != null,
                "Execution result cannot be null."
        );

        assertTrue(
                result.isSuccessful(),
                "SQL execution failed: " + result.getMessage()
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
            Object expected,
            Object actual,
            String message
    ) {

        if (expected == null ? actual != null : !expected.equals(actual)) {

            throw new AssertionError(
                    message
                            + " Expected: " + expected
                            + ", Actual: " + actual
            );
        }
    }

    private static void assertThrows(
            Class<? extends Throwable> expectedException,
            TestOperation operation,
            String message
    ) throws Exception {

        try {

            operation.execute();

        } catch (Throwable actualException) {

            if (expectedException.isInstance(actualException)) {
                return;
            }

            throw new AssertionError(
                    message
                            + " Expected "
                            + expectedException.getSimpleName()
                            + " but received "
                            + actualException.getClass().getSimpleName(),
                    actualException
            );
        }

        throw new AssertionError(
                message + " No exception was thrown."
        );
    }

    // --------------------------------------------------
    // SHUTDOWN AND CLEANUP
    // --------------------------------------------------

    private static void shutdownEngine() {

        if (engine != null && engine.isInitialized()) {

            try {

                engine.shutdown();

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] " + exception.getMessage()
                );
            }
        }
    }

    private static void deleteTemporaryStorage() {

        if (storagePath == null) {
            return;
        }

        try (Stream<Path> paths = Files.walk(storagePath)) {

            paths.sorted(Comparator.reverseOrder())
                    .forEach(path -> {

                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception exception) {
                            System.out.println(
                                    "[CLEANUP WARNING] "
                                            + exception.getMessage()
                            );
                        }
                    });

        } catch (Exception exception) {

            System.out.println(
                    "[CLEANUP WARNING] " + exception.getMessage()
            );
        }
    }

    // --------------------------------------------------
    // SUMMARY
    // --------------------------------------------------

    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("          BOOTSTRAP TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + passed.get());
        System.out.println("FAILED: " + failed.get());
        System.out.println("TOTAL:  "
                + (passed.get() + failed.get()));

        System.out.println("==============================================");

        if (failed.get() == 0) {

            System.out.println("JALIDB BOOTSTRAP IS GREEN!");

        } else {

            System.out.println("JALIDB BOOTSTRAP NEEDS ATTENTION.");

        }

        System.out.println("==============================================");
    }

    @FunctionalInterface
    private interface TestOperation {
        void execute() throws Exception;
    }
}