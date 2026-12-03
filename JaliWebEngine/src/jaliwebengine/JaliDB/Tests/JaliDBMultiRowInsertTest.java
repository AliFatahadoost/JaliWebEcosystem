package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public final class JaliDBMultiRowInsertTest {

    private static final String DATABASE = "multi_insert_test";

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private static int passed;
    private static int failed;

    private JaliDBMultiRowInsertTest() {
    }

    public static void main(String[] args) throws Exception {

        try {

            initialize();

            run("MI01 - Single-row INSERT compatibility",
                    JaliDBMultiRowInsertTest::testSingleInsert);

            run("MI02 - Multi-row INSERT of three records",
                    JaliDBMultiRowInsertTest::testThreeRows);

            run("MI03 - Parameterized multi-row INSERT",
                    JaliDBMultiRowInsertTest::testParameterizedInsert);

            run("MI04 - Batch INSERT of 1000 records",
                    JaliDBMultiRowInsertTest::testThousandRows);

            run("MI05 - Record ordering and contents",
                    JaliDBMultiRowInsertTest::testOrdering);

            run("MI06 - Duplicate UNIQUE value rejected",
                    JaliDBMultiRowInsertTest::testDuplicateUnique);

            run("MI07 - Failed batch does not partially insert",
                    JaliDBMultiRowInsertTest::testBatchRollback);

            run("MI08 - Single INSERT after batch",
                    JaliDBMultiRowInsertTest::testSingleAfterBatch);

            run("MI09 - Batch data survives engine restart",
                    JaliDBMultiRowInsertTest::testRestartRecovery);

        } finally {

            shutdownEngine();
            deleteTemporaryDirectory();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    failed + " multi-row INSERT tests failed."
            );
        }

        System.out.println();
        System.out.println("MULTI-ROW INSERT PIPELINE IS GREEN!");
    }

    // ==================================================
    // INITIALIZATION
    // ==================================================

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-multi-insert-");

        engine = new JaliDBMainEngine(temporaryDirectory);
        engine.initialize();
        engine.createDatabase(DATABASE);

        execute(
                "CREATE TABLE users ("
                        + "id Numeric, "
                        + "name Text, "
                        + "email Text UNIQUE"
                        + ")"
        );
    }

    // ==================================================
    // MI01 - SINGLE INSERT
    // ==================================================

    private static void testSingleInsert() throws Exception {

        InstructionExecutionResult result = execute(
                "INSERT INTO users (id, name, email) "
                        + "VALUES (1, `Alice`, `alice@test.com`)"
        );

        assertEquals(1L, result.getAffectedRows(),
                "Single INSERT should affect one row.");
    }

    // ==================================================
    // MI02 - THREE ROWS
    // ==================================================

    private static void testThreeRows() throws Exception {

        InstructionExecutionResult result = execute(
                "INSERT INTO users (id, name, email) VALUES "
                        + "(2, `Bob`, `bob@test.com`), "
                        + "(3, `Cara`, `cara@test.com`), "
                        + "(4, `David`, `david@test.com`)"
        );

        assertEquals(3L, result.getAffectedRows(),
                "Multi-row INSERT should affect three rows.");

        InstructionExecutionResult selected =
                execute("SELECT * FROM users");

        assertEquals(4, selected.getReturnedRowCount(),
                "Expected four total records.");
    }

    // ==================================================
    // MI03 - PARAMETERIZED INSERT
    // ==================================================

    private static void testParameterizedInsert() throws Exception {

        InstructionExecutionResult result =
                engine.runQuery(
                        DATABASE,
                        "INSERT INTO users (id, name, email) VALUES "
                                + "(?, ?, ?), (?, ?, ?)",
                        "5",
                        "`Eva`",
                        "`eva@test.com`",
                        "6",
                        "`Frank`",
                        "`frank@test.com`"
                );

        assertSuccessful(result);

        assertEquals(2L, result.getAffectedRows(),
                "Parameterized batch should affect two rows.");

        InstructionExecutionResult selected =
                execute("SELECT * FROM users WHERE id = 5");

        assertEquals(1, selected.getReturnedRowCount(),
                "Parameterized first row was not inserted.");

        assertEquals("`Eva`",
                selected.getRows().get(0).getValue("name"),
                "Incorrect parameterized value.");
    }

    // ==================================================
    // MI04 - 1000 ROWS
    // ==================================================

    private static void testThousandRows() throws Exception {

        StringBuilder sql = new StringBuilder();

        sql.append(
                "INSERT INTO users (id, name, email) VALUES "
        );

        for (int i = 0; i < 1000; i++) {

            if (i > 0) {
                sql.append(", ");
            }

            int id = 100 + i;

            sql.append("(")
                    .append(id)
                    .append(", `User")
                    .append(id)
                    .append("`, `user")
                    .append(id)
                    .append("@test.com`)");
        }

        long start = System.nanoTime();

        InstructionExecutionResult result =
                execute(sql.toString());

        long elapsedMillis =
                (System.nanoTime() - start) / 1_000_000;

        assertEquals(1000L, result.getAffectedRows(),
                "Expected 1000 affected rows.");

        InstructionExecutionResult selected =
                execute("SELECT * FROM users");

        assertEquals(1006, selected.getReturnedRowCount(),
                "Expected 1006 total records.");

        System.out.println(
                "[INFO] 1000-row INSERT completed in "
                        + elapsedMillis + " ms."
        );
    }

    // ==================================================
    // MI05 - ORDERING
    // ==================================================

    private static void testOrdering() throws Exception {

        InstructionExecutionResult result =
                execute("SELECT * FROM users WHERE id = 102");

        assertEquals(1, result.getReturnedRowCount(),
                "Expected record 102.");

        DatabaseRecord record = result.getRows().get(0);

        assertEquals("`User102`", record.getValue("name"),
                "Record ordering or contents are incorrect.");

        assertEquals("`user102@test.com`",
                record.getValue("email"),
                "Incorrect email value.");
    }

    // ==================================================
    // MI06 - UNIQUE CONSTRAINT
    // ==================================================

    private static void testDuplicateUnique() throws Exception {

        expectQueryFailure(
                "INSERT INTO users (id, name, email) VALUES "
                        + "(2000, `UniqueA`, `duplicate@test.com`), "
                        + "(2001, `UniqueB`, `duplicate@test.com`)",
                "Duplicate UNIQUE values inside one batch must fail."
        );

        InstructionExecutionResult selected =
                execute(
                        "SELECT * FROM users "
                                + "WHERE email = `duplicate@test.com`"
                );

        assertEquals(
                0,
                selected.getReturnedRowCount(),
                "Failed batch must not leave a partially inserted row."
        );
    }

    // ==================================================
    // MI07 - ROLLBACK
    // ==================================================

    private static void testBatchRollback() throws Exception {

        expectQueryFailure(
                "INSERT INTO users (id, name, email) VALUES "
                        + "(3000, `RollbackA`, `rollback-a@test.com`), "
                        + "(3001, `RollbackB`, `alice@test.com`)",
                "Batch containing an existing UNIQUE value must fail."
        );

        InstructionExecutionResult selected =
                execute(
                        "SELECT * FROM users WHERE id = 3000"
                );

        assertEquals(
                0,
                selected.getReturnedRowCount(),
                "Earlier rows from a failed batch must not remain."
        );
    }

    // ==================================================
    // MI08 - SINGLE INSERT AFTER BATCH
    // ==================================================

    private static void testSingleAfterBatch() throws Exception {

        InstructionExecutionResult result = execute(
                "INSERT INTO users (id, name, email) "
                        + "VALUES (4000, `AfterBatch`, `after@test.com`)"
        );

        assertEquals(1L, result.getAffectedRows(),
                "Single INSERT after batch should still work.");

        InstructionExecutionResult selected =
                execute("SELECT * FROM users WHERE id = 4000");

        assertEquals(1, selected.getReturnedRowCount(),
                "Single INSERT after batch was not persisted.");
    }

    // ==================================================
    // MI09 - RESTART RECOVERY
    // ==================================================

    private static void testRestartRecovery() throws Exception {

        shutdownEngine();

        engine = new JaliDBMainEngine(temporaryDirectory);
        engine.initialize();

        InstructionExecutionResult result =
                execute("SELECT * FROM users");

        assertEquals(1007, result.getReturnedRowCount(),
                "Expected all successful inserts after restart.");

        InstructionExecutionResult batchRecord =
                execute("SELECT * FROM users WHERE id = 1099");

        assertEquals(1, batchRecord.getReturnedRowCount(),
                "Batch record was not recovered after restart.");
    }

    // ==================================================
    // QUERY HELPERS
    // ==================================================

    private static void expectQueryFailure(
            String sql,
            String message
    ) throws Exception {

        try {

            InstructionExecutionResult result =
                    engine.runQuery(DATABASE, sql);

            if (result == null || result.isSuccessful()) {
                throw new AssertionError(message);
            }

        } catch (IllegalStateException expected) {

            // Permanent instruction failure is the expected outcome.
        }
    }
    
    private static InstructionExecutionResult execute(
            String sql
    ) throws Exception {

        InstructionExecutionResult result =
                engine.runQuery(DATABASE, sql);

        assertSuccessful(result);

        return result;
    }

    private static void assertSuccessful(
            InstructionExecutionResult result
    ) {

        if (result == null || !result.isSuccessful()) {
            throw new AssertionError(
                    "SQL execution failed: "
                            + (result == null
                            ? "null result"
                            : result.getMessage())
            );
        }
    }

    private static void assertFailure(
            InstructionExecutionResult result,
            String message
    ) {

        if (result == null || result.isSuccessful()) {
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

    // ==================================================
    // TEST RUNNER
    // ==================================================

    @FunctionalInterface
    private interface TestAction {
        void execute() throws Exception;
    }

    private static void run(
            String name,
            TestAction action
    ) {

        try {

            action.execute();
            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            failed++;

            System.out.println("[FAIL] " + name);
            System.out.println("       " + exception.getMessage());

            exception.printStackTrace(System.out);
        }
    }

    // ==================================================
    // CLEANUP
    // ==================================================

    private static void shutdownEngine() {

        if (engine != null && engine.isInitialized()) {

            try {
                engine.shutdown();
            } catch (Exception exception) {
                System.out.println(
                        "[CLEANUP WARNING] "
                                + exception.getMessage()
                );
            }
        }

        engine = null;
    }

    private static void deleteTemporaryDirectory()
            throws Exception {

        if (temporaryDirectory == null
                || !Files.exists(temporaryDirectory)) {
            return;
        }

        try (Stream<Path> paths =
                     Files.walk(temporaryDirectory)) {

            paths.sorted(Comparator.reverseOrder())
                    .forEach(path -> {

                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception exception) {
                            throw new RuntimeException(exception);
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
        System.out.println("       MULTI-ROW INSERT TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println("==============================================");
    }
}