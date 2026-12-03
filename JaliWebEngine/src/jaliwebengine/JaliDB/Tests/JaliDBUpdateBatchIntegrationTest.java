package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class JaliDBUpdateBatchIntegrationTest {

    private static final String DATABASE = "update_batch_test_db";
    private static final String TABLE = "records";
    private static final String SWAP_TABLE = "swap_records";

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private static int passed;
    private static int failed;

    private JaliDBUpdateBatchIntegrationTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("================================================");
        System.out.println("      JALIDB UPDATE BATCH INTEGRATION TEST");
        System.out.println("================================================");

        try {

            initialize();

            runTest("U01 - Single-row SQL UPDATE",
                    JaliDBUpdateBatchIntegrationTest::testSingleRowUpdate);

            runTest("U02 - Multi-row SQL UPDATE with WHERE",
                    JaliDBUpdateBatchIntegrationTest::testMultiRowUpdate);

            runTest("U03 - Parameterized SQL UPDATE",
                    JaliDBUpdateBatchIntegrationTest::testParameterizedUpdate);

            runTest("U04 - SQL UPDATE without WHERE",
                    JaliDBUpdateBatchIntegrationTest::testUpdateWithoutWhere);

            runTest("U05 - UNIQUE constraint rejects duplicate update",
                    JaliDBUpdateBatchIntegrationTest::testUniqueConstraint);

            runTest("U06 - Failed batch leaves original records unchanged",
                    JaliDBUpdateBatchIntegrationTest::testFailedBatchRollback);

            runTest("U07 - Batch update permits UNIQUE value swaps",
                    JaliDBUpdateBatchIntegrationTest::testUniqueValueSwap);

            runTest("U08 - Soft-deleted records are not updated",
                    JaliDBUpdateBatchIntegrationTest::testSoftDeletedRecord);

            runTest("U09 - Updated records survive engine restart",
                    JaliDBUpdateBatchIntegrationTest::testRestartRecovery);

        } finally {

            shutdownEngine();
            deleteTemporaryDirectory();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    "UPDATE batch integration tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB UPDATE BATCH INTEGRATION TEST IS GREEN!");
    }

    // ========================================================
    // INITIALIZATION
    // ========================================================

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-update-batch-");

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE);

        executeSuccessfully(
                "CREATE TABLE " + TABLE
                        + " ("
                        + "id Numeric, "
                        + "email Text UNIQUE, "
                        + "name Text, "
                        + "category Text, "
                        + "score Numeric, "
                        + "status Text"
                        + ")"
        );

        executeSuccessfully(
                "CREATE TABLE " + SWAP_TABLE
                        + " ("
                        + "id Numeric, "
                        + "email Text UNIQUE, "
                        + "name Text"
                        + ")"
        );

        executeSuccessfully(
                "INSERT INTO " + TABLE
                        + " (id, email, name, category, score, status) "
                        + "VALUES "
                        + "(1, `a@example.com`, `Alice`, `red`, 10, `new`), "
                        + "(2, `b@example.com`, `Bob`, `red`, 20, `new`), "
                        + "(3, `c@example.com`, `Cara`, `blue`, 30, `new`), "
                        + "(4, `d@example.com`, `Dan`, `blue`, 40, `new`)"
        );

        executeSuccessfully(
                "INSERT INTO " + SWAP_TABLE
                        + " (id, email, name) "
                        + "VALUES "
                        + "(1, `first@example.com`, `First`), "
                        + "(2, `second@example.com`, `Second`)"
        );

        System.out.println("[SETUP] Temporary database initialized.");
        System.out.println("[SETUP] UPDATE test records inserted.");
        System.out.println("[SETUP] UNIQUE swap records inserted.");
    }

    // ========================================================
    // U01 - SINGLE ROW UPDATE
    // ========================================================

    private static void testSingleRowUpdate() throws Exception {

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET name = `Alicia` WHERE id = 1"
        );

        assertRowValue(
                TABLE,
                1,
                "name",
                "`Alicia`"
        );

        assertRowValue(
                TABLE,
                2,
                "name",
                "`Bob`"
        );
    }

    // ========================================================
    // U02 - MULTI ROW UPDATE
    // ========================================================

    private static void testMultiRowUpdate() throws Exception {

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET category = `updated` "
                        + "WHERE score >= 20"
        );

        assertRowValue(
                TABLE,
                1,
                "category",
                "`red`"
        );

        assertRowValue(
                TABLE,
                2,
                "category",
                "`updated`"
        );

        assertRowValue(
                TABLE,
                3,
                "category",
                "`updated`"
        );

        assertRowValue(
                TABLE,
                4,
                "category",
                "`updated`"
        );
    }

    // ========================================================
    // U03 - PARAMETERIZED UPDATE
    // ========================================================

    private static void testParameterizedUpdate() throws Exception {

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET name = ? WHERE id = ?",
                "Bobby",
                "2"
        );

        assertRowValue(
                TABLE,
                2,
                "name",
                "`Bobby`"
        );

        assertRowValue(
                TABLE,
                1,
                "name",
                "`Alicia`"
        );
    }

    // ========================================================
    // U04 - UPDATE WITHOUT WHERE
    // ========================================================

    private static void testUpdateWithoutWhere() throws Exception {

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET status = `processed`"
        );

        for (long recordId = 0; recordId < 4; recordId++) {

            assertRecordValue(
                    TABLE,
                    recordId,
                    "status",
                    "`processed`"
            );
        }
    }

    // ========================================================
    // U05 - UNIQUE CONSTRAINT
    // ========================================================

    private static void testUniqueConstraint() throws Exception {

        InstructionExecutionResult result =
                execute(
                        "UPDATE " + TABLE
                                + " SET email = `a@example.com` "
                                + "WHERE id = 2"
                );

        assertFailure(
                result,
                "Duplicate UNIQUE value should have been rejected."
        );

        assertRowValue(
                TABLE,
                1,
                "email",
                "`a@example.com`"
        );

        assertRowValue(
                TABLE,
                2,
                "email",
                "`b@example.com`"
        );

        /*
         * Confirm that the original unique index entry
         * still works after the rejected update.
         */
        InstructionExecutionResult select =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `b@example.com`"
                                
                );

        assertEquals(
                1,
                select.getReturnedRowCount(),
                "Original UNIQUE index entry was not preserved."
        );
    }

    // ========================================================
    // U06 - FAILED BATCH ROLLBACK
    // ========================================================

    private static void testFailedBatchRollback() throws Exception {

        Map<String, String> originalRow1 =
                getRawRecord(TABLE, 0);

        Map<String, String> originalRow2 =
                getRawRecord(TABLE, 1);

        Map<String, String> originalRow3 =
                getRawRecord(TABLE, 2);

        Map<String, String> originalRow4 =
                getRawRecord(TABLE, 3);

        /*
         * All four rows would receive the same UNIQUE value.
         * The batch must fail without leaving partial updates.
         */
        InstructionExecutionResult result =
                execute(
                        "UPDATE " + TABLE
                                + " SET email = `duplicate@example.com`"
                );

        assertFailure(
                result,
                "An invalid multi-row UNIQUE update should fail."
        );

        assertEquals(
                originalRow1.get("email"),
                getRawRecord(TABLE, 0).get("email"),
                "First record changed after failed batch."
        );

        assertEquals(
                originalRow2.get("email"),
                getRawRecord(TABLE, 1).get("email"),
                "Second record changed after failed batch."
        );

        assertEquals(
                originalRow3.get("email"),
                getRawRecord(TABLE, 2).get("email"),
                "Third record changed after failed batch."
        );

        assertEquals(
                originalRow4.get("email"),
                getRawRecord(TABLE, 3).get("email"),
                "Fourth record changed after failed batch."
        );

        /*
         * Check additional columns too. A failed operation
         * must not partially modify unrelated values.
         */
        assertEquals(
                originalRow1.get("name"),
                getRawRecord(TABLE, 0).get("name"),
                "First record name changed after failed batch."
        );
    }

    // ========================================================
    // U07 - UNIQUE VALUE SWAP
    // ========================================================

    private static void testUniqueValueSwap() throws Exception {

        executeOnTable(
                SWAP_TABLE,
                manager -> {

                    DatabaseRecord first =
                            manager.getRecord(0);

                    DatabaseRecord second =
                            manager.getRecord(1);

                    Map<String, String> firstValues =
                            new LinkedHashMap<>(first.getValues());

                    Map<String, String> secondValues =
                            new LinkedHashMap<>(second.getValues());

                    firstValues.put(
                            "email",
                            "`second@example.com`"
                    );

                    secondValues.put(
                            "email",
                            "`first@example.com`"
                    );

                    Map<Long, Map<String, String>> updates =
                            new LinkedHashMap<>();

                    updates.put(0L, firstValues);
                    updates.put(1L, secondValues);

                    manager.updateBatch(updates);

                    return null;
                }
        );

        assertRecordValue(
                SWAP_TABLE,
                0,
                "email",
                "`second@example.com`"
        );

        assertRecordValue(
                SWAP_TABLE,
                1,
                "email",
                "`first@example.com`"
        );

        /*
         * Verify the swapped UNIQUE index entries.
         */
        InstructionExecutionResult firstLookup =
                executeSuccessfully(
                        "SELECT id FROM " + SWAP_TABLE
                                + " WHERE email = `second@example.com`"
                                
                );

        InstructionExecutionResult secondLookup =
                executeSuccessfully(
                        "SELECT id FROM " + SWAP_TABLE
                                + " WHERE email = `first@example.com`"
                                
                );

        assertEquals(
                1,
                firstLookup.getReturnedRowCount(),
                "First swapped UNIQUE index lookup failed."
        );

        assertEquals(
                1,
                secondLookup.getReturnedRowCount(),
                "Second swapped UNIQUE index lookup failed."
        );
    }

    // ========================================================
    // U08 - SOFT DELETED RECORD
    // ========================================================

    private static void testSoftDeletedRecord() throws Exception {

        final long deletedRecordId = 2;

        executeOnTable(
                TABLE,
                manager -> {

                    DatabaseRecord record =
                            manager.getRecord(deletedRecordId);

                    if (record == null) {
                        throw new AssertionError(
                                "Test record does not exist."
                        );
                    }

                    Map<String, String> values =
                            new LinkedHashMap<>(record.getValues());

                    values.put(
                            "system_made_is_deleted",
                            "1"
                    );

                    manager.update(
                            deletedRecordId,
                            values
                    );

                    return null;
                }
        );

        Map<String, String> before =
                getRawRecord(TABLE, deletedRecordId);

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET name = `UpdatedByMassUpdate`"
        );

        Map<String, String> after =
                getRawRecord(TABLE, deletedRecordId);

        assertEquals(
                before.get("name"),
                after.get("name"),
                "SQL UPDATE modified a soft-deleted record."
        );

        assertEquals(
                "1",
                after.get("system_made_is_deleted"),
                "Soft-delete marker was unexpectedly changed."
        );

        /*
         * Active records should still have been updated.
         */
        assertRecordValue(
                TABLE,
                0,
                "name",
                "`UpdatedByMassUpdate`"
        );
    }

    // ========================================================
    // U09 - RESTART RECOVERY
    // ========================================================

    private static void testRestartRecovery() throws Exception {

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET status = `restart_verified` "
                        + "WHERE id = 1"
        );

        shutdownEngine();

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT id, status FROM " + TABLE
                                + " WHERE id = 1"
                );

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Updated record was not recovered after restart."
        );

        assertEquals(
                "`restart_verified`",
                result.getRows().get(0).getValue("status"),
                "Updated value did not survive engine restart."
        );

        /*
         * Also verify that the UNIQUE index remains usable
         * after recovering the updated table.
         */
        InstructionExecutionResult uniqueLookup =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `a@example.com`"
                                
                );

        assertEquals(
                1,
                uniqueLookup.getReturnedRowCount(),
                "UNIQUE index lookup failed after restart."
        );
    }

    // ========================================================
    // SQL HELPERS
    // ========================================================

    private static InstructionExecutionResult execute(
            String sql,
            String... parameters
    ) throws Exception {

        try {

            return engine.runQuery(
                    DATABASE,
                    sql,
                    parameters
            );

        } catch (IllegalStateException expectedExecutionFailure) {

            /*
             * The synchronous query executor reports permanently
             * failed instructions by throwing IllegalStateException.
             * The failure tests verify that the operation was rejected
             * and that the original records remain unchanged.
             */
            return null;
        }
    }

    private static InstructionExecutionResult executeSuccessfully(
            String sql,
            String... parameters
    ) throws Exception {

        InstructionExecutionResult result =
                execute(sql, parameters);

        requireSuccess(result);

        return result;
    }

    private static void requireSuccess(
            InstructionExecutionResult result
    ) {

        if (result == null) {
            throw new AssertionError(
                    "SQL execution returned a null result."
            );
        }

        if (!result.isSuccessful()) {
            throw new AssertionError(
                    "SQL execution failed: " + result.getMessage()
            );
        }
    }

    private static void assertFailure(
            InstructionExecutionResult result,
            String message
    ) {

        /*
         * A null result here means runQuery threw because the
         * instruction failed permanently.
         */
        if (result == null) {
            return;
        }

        if (result.isSuccessful()) {
            throw new AssertionError(
                    message + " The operation unexpectedly succeeded."
            );
        }
    }

    // ========================================================
    // TABLE RUNTIME HELPERS
    // ========================================================

    @FunctionalInterface
    private interface TableOperation<T> {
        T execute(TableManager manager) throws Exception;
    }

    private static <T> T executeOnTable(
            String tableName,
            TableOperation<T> operation
    ) throws Exception {

        return engine.getTableRuntimeRegistry().execute(
                engine.getDatabase(DATABASE),
                tableName,
                operation::execute
        );
    }

    private static Map<String, String> getRawRecord(
            String tableName,
            long recordId
    ) throws Exception {

        return executeOnTable(
                tableName,
                manager -> {

                    DatabaseRecord record =
                            manager.getRecord(recordId);

                    if (record == null) {
                        throw new AssertionError(
                                "Record does not exist: " + recordId
                        );
                    }

                    return new LinkedHashMap<>(
                            record.getValues()
                    );
                }
        );
    }

    private static void assertRowValue(
            String tableName,
            long logicalId,
            String column,
            String expected
    ) throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT " + column
                                + " FROM " + tableName
                                + " WHERE id = " + logicalId
                );

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Expected one row for logical ID " + logicalId
        );

        assertEquals(
                expected,
                result.getRows().get(0).getValue(column),
                "Incorrect value for " + column
                        + " on logical ID " + logicalId
        );
    }

    private static void assertRecordValue(
            String tableName,
            long recordId,
            String column,
            String expected
    ) throws Exception {

        Map<String, String> values =
                getRawRecord(tableName, recordId);

        assertEquals(
                expected,
                values.get(column),
                "Incorrect stored value for record "
                        + recordId + ", column " + column
        );
    }

    // ========================================================
    // ASSERTIONS
    // ========================================================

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

    // ========================================================
    // TEST RUNNER
    // ========================================================

    @FunctionalInterface
    private interface TestOperation {
        void execute() throws Exception;
    }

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

    // ========================================================
    // CLEANUP
    // ========================================================

    private static void shutdownEngine() {

        if (engine != null && engine.isInitialized()) {

            try {

                engine.shutdown();

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] Engine shutdown: "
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

                            throw new RuntimeException(
                                    "Could not delete test file: " + path,
                                    exception
                            );
                        }
                    });
        }
    }

    // ========================================================
    // SUMMARY
    // ========================================================

    private static void printSummary() {

        System.out.println();

        System.out.println("================================================");
        System.out.println("          UPDATE BATCH TEST SUMMARY");
        System.out.println("================================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println("================================================");
    }
}