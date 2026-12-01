package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

public final class JaliDBRunQueryTest {

    private static final String DATABASE_A = "run_query_db_a";
    private static final String DATABASE_B = "run_query_db_b";

    private static final AtomicInteger PASSED = new AtomicInteger();
    private static final AtomicInteger FAILED = new AtomicInteger();

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private JaliDBRunQueryTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("       JALIDB PUBLIC RUNQUERY TEST");
        System.out.println("==============================================");

        try {

            initializeEngine();

            run("Q01 - Create tables and insert through public API",
                    JaliDBRunQueryTest::testCreateAndInsert);

            run("Q02 - SELECT returns correct stored rows",
                    JaliDBRunQueryTest::testSelectResults);

            run("Q03 - Parameterized queries work",
                    JaliDBRunQueryTest::testParameterizedQuery);

            run("Q04 - Two databases operate independently",
                    JaliDBRunQueryTest::testDatabaseIsolation);

            run("Q05 - Identical table names remain isolated",
                    JaliDBRunQueryTest::testSameTableNameIsolation);

            run("Q06 - Explicit indefinite timeout works",
                    JaliDBRunQueryTest::testExplicitTimeout);

            run("Q07 - Invalid database produces a clear failure",
                    JaliDBRunQueryTest::testInvalidDatabase);

            run("Q08 - Missing table produces a clear failure",
                    JaliDBRunQueryTest::testMissingTable);

            run("Q09 - Concurrent queries preserve database isolation",
                    JaliDBRunQueryTest::testConcurrentQueries);

            run("Q10 - Data survives engine restart",
                    JaliDBRunQueryTest::testRestartRecovery);

        } finally {

            shutdownEngine();
            deleteTemporaryDirectory();
        }

        printSummary();

        if (FAILED.get() > 0) {
            throw new AssertionError(
                    "JaliDB public runQuery tests failed: "
                            + FAILED.get()
            );
        }

        System.out.println();
        System.out.println("JALIDB PUBLIC RUNQUERY IS GREEN!");
    }


    // ==================================================
    // INITIALIZATION
    // ==================================================

    private static void initializeEngine() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-runquery-test-");

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE_A);
        engine.createDatabase(DATABASE_B);

        System.out.println("[SETUP] Temporary database storage created.");
        System.out.println("[SETUP] Database A created.");
        System.out.println("[SETUP] Database B created.");
    }


    private static void shutdownEngine() {

        if (engine != null && engine.isInitialized()) {

            try {
                engine.shutdown();
            } catch (Exception exception) {
                System.out.println(
                        "[CLEANUP ERROR] Engine shutdown: "
                                + exception.getMessage()
                );
            }
        }

        engine = null;
    }


    // ==================================================
    // TEST RUNNER
    // ==================================================

    private static void run(
            String name,
            TestAction action
    ) {

        try {

            action.execute();

            PASSED.incrementAndGet();

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            FAILED.incrementAndGet();

            System.out.println("[FAIL] " + name);
            System.out.println(
                    "       " + exception.getClass().getSimpleName()
                            + ": " + exception.getMessage()
            );

            exception.printStackTrace(System.out);
        }
    }


    @FunctionalInterface
    private interface TestAction {
        void execute() throws Exception;
    }


    // ==================================================
    // Q01 - CREATE TABLE AND INSERT
    // ==================================================

    private static void testCreateAndInsert() throws Exception {

        executeSuccessfully(
                DATABASE_A,
                "CREATE TABLE users (id Numeric, name Text)"
        );

        InstructionExecutionResult insert =
                executeSuccessfully(
                        DATABASE_A,
                        "INSERT INTO users (id, name) "
                                + "VALUES (1, `Alice`)"
                );

        assertEquals(
                1L,
                insert.getAffectedRows(),
                "INSERT should report one affected row."
        );

        executeSuccessfully(
                DATABASE_B,
                "CREATE TABLE users (id Numeric, name Text)"
        );

        InstructionExecutionResult secondInsert =
                executeSuccessfully(
                        DATABASE_B,
                        "INSERT INTO users (id, name) "
                                + "VALUES (1, `Bob`)"
                );

        assertEquals(
                1L,
                secondInsert.getAffectedRows(),
                "Second database INSERT should affect one row."
        );
    }


    // ==================================================
    // Q02 - SELECT RESULTS
    // ==================================================

    private static void testSelectResults() throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        DATABASE_A,
                        "SELECT id, name FROM users"
                );

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Expected one user in database A."
        );

        DatabaseRecord record = result.getRows().get(0);

        assertEquals(
                "1",
                record.getValue("id"),
                "Incorrect user ID."
        );

        assertEquals(
                "`Alice`",
                record.getValue("name"),
                "Incorrect user name."
        );
    }


    // ==================================================
    // Q03 - PARAMETERIZED QUERY
    // ==================================================

    private static void testParameterizedQuery() throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        DATABASE_A,
                        "SELECT id, name FROM users WHERE id = ?",
                        "1"
                );

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Parameterized SELECT should return one row."
        );

        assertEquals(
                "`Alice`",
                result.getRows().get(0).getValue("name"),
                "Parameterized query returned incorrect data."
        );
    }


    // ==================================================
    // Q04 - DATABASE ISOLATION
    // ==================================================

    private static void testDatabaseIsolation() throws Exception {

        InstructionExecutionResult resultA =
                executeSuccessfully(
                        DATABASE_A,
                        "SELECT id, name FROM users"
                );

        InstructionExecutionResult resultB =
                executeSuccessfully(
                        DATABASE_B,
                        "SELECT id, name FROM users"
                );

        assertEquals(
                "`Alice`",
                resultA.getRows().get(0).getValue("name"),
                "Database A returned data belonging to another database."
        );

        assertEquals(
                "`Bob`",
                resultB.getRows().get(0).getValue("name"),
                "Database B returned data belonging to another database."
        );
    }


    // ==================================================
    // Q05 - SAME TABLE NAME ISOLATION
    // ==================================================

    private static void testSameTableNameIsolation() throws Exception {

        InstructionExecutionResult resultA =
                executeSuccessfully(
                        DATABASE_A,
                        "SELECT * FROM users WHERE id = 1"
                );

        InstructionExecutionResult resultB =
                executeSuccessfully(
                        DATABASE_B,
                        "SELECT * FROM users WHERE id = 1"
                );

        assertEquals(
                1,
                resultA.getReturnedRowCount(),
                "Database A should contain one matching record."
        );

        assertEquals(
                1,
                resultB.getReturnedRowCount(),
                "Database B should contain one matching record."
        );

        assertEquals(
                "`Alice`",
                resultA.getRows().get(0).getValue("name"),
                "Database A returned the wrong record."
        );

        assertEquals(
                "`Bob`",
                resultB.getRows().get(0).getValue("name"),
                "Database B returned the wrong record."
        );
    }


    // ==================================================
    // Q06 - EXPLICIT TIMEOUT
    // ==================================================

    private static void testExplicitTimeout() throws Exception {

        InstructionExecutionResult result =
                engine.runQuery(
                        DATABASE_A,
                        0,
                        "SELECT * FROM users"
                );

        assertSuccessful(result);

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Indefinite-wait query returned an incorrect row count."
        );
    }


    // ==================================================
    // Q07 - INVALID DATABASE
    // ==================================================

    private static void testInvalidDatabase() throws Exception {

        assertThrows(
                IllegalStateException.class,
                () -> engine.runQuery(
                        "database_that_does_not_exist",
                        "SELECT * FROM users"
                ),
                "Query against a nonexistent database should fail."
        );
    }


    // ==================================================
    // Q08 - MISSING TABLE
    // ==================================================

    private static void testMissingTable() throws Exception {

        assertThrows(
                IllegalStateException.class,
                () -> engine.runQuery(
                        DATABASE_A,
                        "SELECT * FROM table_that_does_not_exist"
                ),
                "Query against a nonexistent table should fail."
        );
    }


    // ==================================================
    // Q09 - CONCURRENT DATABASE QUERIES
    // ==================================================

    private static void testConcurrentQueries() throws Exception {

        final int queryCount = 20;

        ExecutorService executor =
                Executors.newFixedThreadPool(8);

        try {

            List<Future<Boolean>> futures =
                    new ArrayList<>();

            for (int i = 0; i < queryCount; i++) {

                final boolean useDatabaseA = (i % 2 == 0);

                Callable<Boolean> task = () -> {

                    String databaseName =
                            useDatabaseA
                                    ? DATABASE_A
                                    : DATABASE_B;

                    String expectedName =
                            useDatabaseA
                                    ? "`Alice`"
                                    : "`Bob`";

                    InstructionExecutionResult result =
                            engine.runQuery(
                                    databaseName,
                                    "SELECT id, name FROM users WHERE id = ?",
                                    "1"
                            );

                    if (!result.isSuccessful()) {
                        return false;
                    }

                    if (result.getReturnedRowCount() != 1) {
                        return false;
                    }

                    return expectedName.equals(
                            result.getRows()
                                    .get(0)
                                    .getValue("name")
                    );
                };

                futures.add(executor.submit(task));
            }

            for (Future<Boolean> future : futures) {

                assertEquals(
                        Boolean.TRUE,
                        future.get(30, TimeUnit.SECONDS),
                        "Concurrent query returned incorrect database data."
                );
            }

        } finally {

            executor.shutdownNow();

            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException(
                        "Concurrent query test executor did not terminate."
                );
            }
        }
    }


    // ==================================================
    // Q10 - RESTART RECOVERY
    // ==================================================

    private static void testRestartRecovery() throws Exception {

        shutdownEngine();

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        InstructionExecutionResult resultA =
                executeSuccessfully(
                        DATABASE_A,
                        "SELECT * FROM users"
                );

        InstructionExecutionResult resultB =
                executeSuccessfully(
                        DATABASE_B,
                        "SELECT * FROM users"
                );

        assertEquals(
                1,
                resultA.getReturnedRowCount(),
                "Database A data was not recovered after restart."
        );

        assertEquals(
                1,
                resultB.getReturnedRowCount(),
                "Database B data was not recovered after restart."
        );

        assertEquals(
                "`Alice`",
                resultA.getRows().get(0).getValue("name"),
                "Database A recovered incorrect data."
        );

        assertEquals(
                "`Bob`",
                resultB.getRows().get(0).getValue("name"),
                "Database B recovered incorrect data."
        );
    }


    // ==================================================
    // QUERY HELPERS
    // ==================================================

    private static InstructionExecutionResult executeSuccessfully(
            String databaseName,
            String sql,
            String... parameters
    ) throws Exception {

        InstructionExecutionResult result =
                engine.runQuery(
                        databaseName,
                        sql,
                        parameters
                );

        assertSuccessful(result);

        return result;
    }


    private static void assertSuccessful(
            InstructionExecutionResult result
    ) {

        if (result == null) {
            throw new AssertionError(
                    "Execution result cannot be null."
            );
        }

        if (!result.isSuccessful()) {
            throw new AssertionError(
                    "Query failed: " + result.getMessage()
            );
        }
    }


    // ==================================================
    // ASSERTION HELPERS
    // ==================================================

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


    private static void assertThrows(
            Class<? extends Throwable> expectedType,
            TestAction action,
            String message
    ) throws Exception {

        try {

            action.execute();

        } catch (Throwable actual) {

            if (expectedType.isInstance(actual)) {
                return;
            }

            throw new AssertionError(
                    message
                            + " Expected exception: "
                            + expectedType.getSimpleName()
                            + ", actual: "
                            + actual.getClass().getSimpleName(),
                    actual
            );
        }

        throw new AssertionError(
                message + " No exception was thrown."
        );
    }


    // ==================================================
    // CLEANUP
    // ==================================================

    private static void deleteTemporaryDirectory()
            throws Exception {

        if (temporaryDirectory == null
                || !Files.exists(temporaryDirectory)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(temporaryDirectory)) {

            paths.sorted(Comparator.reverseOrder())
                    .forEach(path -> {

                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception exception) {
                            throw new RuntimeException(
                                    "Could not delete test file: " + path,
                                    exception
                            );
                        }
                    });
        }
    }


    // ==================================================
    // SUMMARY
    // ==================================================

    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("       PUBLIC RUNQUERY TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + PASSED.get());
        System.out.println("FAILED: " + FAILED.get());
        System.out.println("TOTAL:  " + (PASSED.get() + FAILED.get()));

        System.out.println("==============================================");
    }
}