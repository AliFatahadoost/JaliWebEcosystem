package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JaliDBTableManagerBatchTest {

    private static final String DATABASE = "table_manager_batch_db";
    private static final String TABLE = "records";

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private static int passed;
    private static int failed;

    private JaliDBTableManagerBatchTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("    JALIDB TABLE MANAGER BATCH TEST");
        System.out.println("==============================================");

        try {

            initialize();

            runTest("M01 - Batch insertion of 10 records",
                    JaliDBTableManagerBatchTest::testBatchInsert);

            runTest("M02 - Correct record ordering and contents",
                    JaliDBTableManagerBatchTest::testOrdering);

            runTest("M03 - Duplicate UNIQUE value rejected",
                    JaliDBTableManagerBatchTest::testDuplicateUnique);

            runTest("M04 - Failed batch rolls back indexes",
                    JaliDBTableManagerBatchTest::testIndexRollback);

            runTest("M05 - Invalid record does not write partial batch",
                    JaliDBTableManagerBatchTest::testInvalidBatch);

            runTest("M06 - Single insertion remains compatible",
                    JaliDBTableManagerBatchTest::testSingleInsert);

            runTest("M07 - Empty batch accepted",
                    JaliDBTableManagerBatchTest::testEmptyBatch);

            runTest("M08 - Null batch rejected",
                    JaliDBTableManagerBatchTest::testNullBatch);

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    "TableManager batch tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB TABLE MANAGER BATCH TEST IS GREEN!");
    }

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-table-manager-batch-");

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE);

        InstructionExecutionResult result =
                engine.runQuery(
                        DATABASE,
                        "CREATE TABLE " + TABLE
                                + " (id Numeric, email Text, name Text)"
                );

        requireSuccess(result);

        engine.getTableRuntimeRegistry().execute(
                engine.getDatabase(DATABASE),
                TABLE,
                manager -> {
                    manager.getConstraintManager()
                            .addUniqueConstraint("email");
                    return null;
                }
        );
    }

    private static void testBatchInsert() throws Exception {

        List<Map<String, String>> records = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            records.add(record(
                    Integer.toString(i + 1),
                    "user" + i + "@example.com",
                    "User" + i
            ));
        }

        List<Long> ids = execute(manager ->
                manager.insertBatch(records)
        );

        assertEquals(10, ids.size(), "Incorrect returned ID count.");

        for (int i = 0; i < 10; i++) {
            assertEquals(
                    Long.valueOf(i),
                    ids.get(i),
                    "Incorrect physical record ID at position " + i
            );
        }

        assertEquals(
                10L,
                getRecordCount(),
                "Incorrect physical record count."
        );
    }

    private static void testOrdering() throws Exception {

        DatabaseRecord first = getRecord(0);
        DatabaseRecord last = getRecord(9);

        assertEquals(
                "`User0`",
                first.getValue("name"),
                "First record was not stored correctly."
        );

        assertEquals(
                "`User9`",
                last.getValue("name"),
                "Last record was not stored correctly."
        );
    }

    private static void testDuplicateUnique() throws Exception {

        long before = getRecordCount();

        List<Map<String, String>> records = List.of(
                record("20", "duplicate@example.com", "First"),
                record("21", "duplicate@example.com", "Second")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(manager -> manager.insertBatch(records)),
                "Duplicate UNIQUE values should be rejected."
        );

        assertEquals(
                before,
                getRecordCount(),
                "Duplicate batch must not write physical records."
        );
    }

    private static void testIndexRollback() throws Exception {

        /*
         * The previous failed batch registered the first duplicate
         * index entry before the second record caused a failure.
         *
         * Reusing that value proves the first entry was rolled back.
         */
        long id = execute(manager ->
                manager.insert(
                        record(
                                "30",
                                "duplicate@example.com",
                                "Rollback verified"
                        )
                )
        );

        assertEquals(
                10L,
                id,
                "Unexpected record ID after duplicate batch rollback."
        );
    }

    private static void testInvalidBatch() throws Exception {

        long before = getRecordCount();

        Map<String, String> valid =
                record("40", "valid@example.com", "Valid");

        Map<String, String> invalid =
                new LinkedHashMap<>();

        invalid.put("id", "41");
        invalid.put("email", "invalid@example.com");

        List<Map<String, String>> records = List.of(
                valid,
                invalid
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(manager -> manager.insertBatch(records)),
                "Invalid record should reject the entire batch."
        );

        assertEquals(
                before,
                getRecordCount(),
                "Invalid batch must not leave partial records."
        );

        /*
         * The valid record's index entry must also have been removed.
         */
        long retryId = execute(manager ->
                manager.insert(
                        record(
                                "42",
                                "valid@example.com",
                                "Retry"
                        )
                )
        );

        assertEquals(
                11L,
                retryId,
                "Index rollback after invalid batch failed."
        );
    }

    private static void testSingleInsert() throws Exception {

        long id = execute(manager ->
                manager.insert(
                        record(
                                "50",
                                "single@example.com",
                                "Single"
                        )
                )
        );

        assertEquals(
                12L,
                id,
                "Single insertion returned an incorrect ID."
        );
    }

    private static void testEmptyBatch() throws Exception {

        List<Long> ids = execute(manager ->
                manager.insertBatch(List.of())
        );

        assertEquals(
                0,
                ids.size(),
                "Empty batch should return no IDs."
        );
    }

    private static void testNullBatch() throws Exception {

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(manager -> manager.insertBatch(null)),
                "Null batch should be rejected."
        );
    }

    private static Map<String, String> record(
            String id,
            String email,
            String name
    ) {

        Map<String, String> values = new LinkedHashMap<>();

        // User-defined columns
        values.put("id", id);
        values.put("email", "`" + email + "`");
        values.put("name", "`" + name + "`");

        // JaliDB system columns
        values.put("system_made_row_id", "0");
        values.put("system_made_is_deleted", "0");
        values.put("system_made_row_threadLock_id", "0");

        return values;
    }

    private static <T> T execute(
            TableRuntimeOperation<T> operation
    ) throws Exception {

        return engine.getTableRuntimeRegistry().execute(
                engine.getDatabase(DATABASE),
                TABLE,
                operation::execute
        );
    }

    private static long getRecordCount() throws Exception {
        return execute(TableManager::getRecordCount);
    }

    private static DatabaseRecord getRecord(long id) throws Exception {
        return execute(manager -> manager.getRecord(id));
    }

    private static void requireSuccess(
            InstructionExecutionResult result
    ) {

        if (result == null || !result.isSuccessful()) {
            throw new AssertionError(
                    "SQL execution failed: "
                            + (result == null ? "null result" : result.getMessage())
            );
        }
    }

    private static void assertThrows(
            Class<? extends Throwable> expected,
            TestOperation operation,
            String message
    ) throws Exception {

        try {
            operation.execute();

        } catch (Throwable actual) {

            if (expected.isInstance(actual)) {
                return;
            }

            throw new AssertionError(
                    message + " Expected " + expected.getSimpleName()
                            + " but received " + actual.getClass().getSimpleName(),
                    actual
            );
        }

        throw new AssertionError(message + " No exception was thrown.");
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
                    message + " Expected: " + expected
                            + ", actual: " + actual
            );
        }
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
            System.out.println("       " + exception.getMessage());

            exception.printStackTrace(System.out);
        }
    }

    private static void cleanup() {

        if (engine != null && engine.isInitialized()) {
            try {
                engine.shutdown();
            } catch (Exception exception) {
                System.out.println(
                        "[CLEANUP WARNING] " + exception.getMessage()
                );
            }
        }

        if (temporaryDirectory != null) {

            try (var paths = Files.walk(temporaryDirectory)) {

                paths.sorted(Comparator.reverseOrder())
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (Exception exception) {
                                throw new RuntimeException(exception);
                            }
                        });

            } catch (Exception exception) {
                System.out.println(
                        "[CLEANUP WARNING] " + exception.getMessage()
                );
            }
        }
    }

    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("             TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("Passed: " + passed);
        System.out.println("Failed: " + failed);

        System.out.println("==============================================");
    }

    @FunctionalInterface
    private interface TestOperation {
        void execute() throws Exception;
    }

    @FunctionalInterface
    private interface TableRuntimeOperation<T> {
        T execute(TableManager manager) throws Exception;
    }
}