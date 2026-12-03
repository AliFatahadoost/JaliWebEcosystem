package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class JaliDBTableManagerBatchIntegrationTest {

    private static final String DATABASE = "batch_integration_db";

    private static final String TABLE = "records";

    private static final String SEQUENCE_TABLE = "sequence_records";

    private static Path temporaryDirectory;

    private static JaliDBMainEngine engine;

    private static int passed;
    private static int failed;

    private JaliDBTableManagerBatchIntegrationTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("================================================");
        System.out.println(" JALIDB TABLE MANAGER BATCH INTEGRATION TEST");
        System.out.println("================================================");

        try {

            initialize();

            runTest("B01 - Insert 1,000 records in one batch",
                    JaliDBTableManagerBatchIntegrationTest::testLargeBatch);

            runTest("B02 - Verify large batch contents",
                    JaliDBTableManagerBatchIntegrationTest::testLargeBatchContents);

            runTest("B03 - Concurrent batches receive unique record IDs",
                    JaliDBTableManagerBatchIntegrationTest::testConcurrentBatches);

            runTest("B04 - Single insert after batch receives correct ID",
                    JaliDBTableManagerBatchIntegrationTest::testSingleAfterBatch);

            runTest("B05 - AUTO_INCREMENT batch generates correct values",
                    JaliDBTableManagerBatchIntegrationTest::testAutoIncrementBatch);

            runTest("B06 - Failed batch restores AUTO_INCREMENT state",
                    JaliDBTableManagerBatchIntegrationTest::testAutoIncrementRollback);

            runTest("B07 - AUTO_INCREMENT continues after rollback",
                    JaliDBTableManagerBatchIntegrationTest::testAutoIncrementAfterRollback);

            runTest("B08 - Restart engine and recover stored records",
                    JaliDBTableManagerBatchIntegrationTest::testRestartRecovery);

            runTest("B09 - UNIQUE indexes survive engine restart",
                    JaliDBTableManagerBatchIntegrationTest::testIndexRecovery);

            runTest("B10 - AUTO_INCREMENT state survives engine restart",
                    JaliDBTableManagerBatchIntegrationTest::testAutoIncrementRecovery);

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    "Batch integration tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB BATCH INTEGRATION TEST IS GREEN!");
    }

    // ========================================================
    // INITIALIZATION
    // ========================================================

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-batch-integration-");

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE);

        InstructionExecutionResult result =
                engine.runQuery(
                        DATABASE,
                        "CREATE TABLE " + TABLE
                                + " (id Numeric, email Text UNIQUE, name Text)"
                );

        

        /*
         * IDENTITY(100, 5):
         * First generated value = 100
         * Increment = 5
         */
        result = engine.runQuery(
                DATABASE,
                "CREATE TABLE " + SEQUENCE_TABLE
                        + " (id Numeric IDENTITY(100, 5), "
                        + "email Text UNIQUE, "
                        + "name Text)"
        );

        requireSuccess(result);

        System.out.println("[SETUP] Temporary database initialized.");
        System.out.println("[SETUP] Main table created.");
        System.out.println("[SETUP] AUTO_INCREMENT table created.");
    }

    // ========================================================
    // B01 - LARGE BATCH
    // ========================================================

    private static List<Long> largeBatchIds;

    private static long initialRecordCount;

    private static void testLargeBatch() throws Exception {

        initialRecordCount = getRecordCount(TABLE);

        List<Map<String, String>> records =
                new ArrayList<>();

        for (int i = 0; i < 1000; i++) {

            records.add(
                    record(
                            Integer.toString(10000 + i),
                            "large" + i + "@example.com",
                            "LargeUser" + i
                    )
            );
        }

        largeBatchIds = execute(
                TABLE,
                manager -> manager.insertBatch(records)
        );

        assertEquals(
                1000,
                largeBatchIds.size(),
                "Incorrect number of returned IDs."
        );

        for (int i = 0; i < largeBatchIds.size(); i++) {

            assertEquals(
                    initialRecordCount + i,
                    largeBatchIds.get(i),
                    "Physical record IDs are not sequential."
            );
        }

        assertEquals(
                initialRecordCount + 1000,
                getRecordCount(TABLE),
                "Incorrect physical record count after large batch."
        );
    }

    // ========================================================
    // B02 - LARGE BATCH CONTENTS
    // ========================================================

    private static void testLargeBatchContents() throws Exception {

        DatabaseRecord first = getRecord(
                TABLE,
                largeBatchIds.get(0)
        );

        DatabaseRecord middle = getRecord(
                TABLE,
                largeBatchIds.get(500)
        );

        DatabaseRecord last = getRecord(
                TABLE,
                largeBatchIds.get(999)
        );

        assertEquals(
                "`LargeUser0`",
                first.getValue("name"),
                "First record contents are incorrect."
        );

        assertEquals(
                "`LargeUser500`",
                middle.getValue("name"),
                "Middle record contents are incorrect."
        );

        assertEquals(
                "`LargeUser999`",
                last.getValue("name"),
                "Last record contents are incorrect."
        );
    }

    // ========================================================
    // B03 - CONCURRENT BATCHES
    // ========================================================

    private static void testConcurrentBatches() throws Exception {

        final int threadCount = 4;
        final int recordsPerThread = 50;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CountDownLatch startSignal =
                new CountDownLatch(1);

        try {

            List<Future<List<Long>>> futures =
                    new ArrayList<>();

            for (int thread = 0; thread < threadCount; thread++) {

                final int threadNumber = thread;

                futures.add(
                        executor.submit(() -> {

                            startSignal.await();

                            List<Map<String, String>> records =
                                    new ArrayList<>();

                            for (int i = 0; i < recordsPerThread; i++) {

                                int value =
                                        threadNumber * recordsPerThread + i;

                                records.add(
                                        record(
                                                Integer.toString(20000 + value),
                                                "concurrent"
                                                        + value
                                                        + "@example.com",
                                                "Concurrent"
                                                        + value
                                        )
                                );
                            }

                            return execute(
                                    TABLE,
                                    manager -> manager.insertBatch(records)
                            );
                        })
                );
            }

            startSignal.countDown();

            Set<Long> allIds = new HashSet<>();

            for (Future<List<Long>> future : futures) {

                List<Long> ids = future.get();

                assertEquals(
                        recordsPerThread,
                        ids.size(),
                        "Concurrent batch returned incorrect ID count."
                );

                for (Long id : ids) {

                    if (!allIds.add(id)) {
                        throw new AssertionError(
                                "Duplicate physical record ID detected: " + id
                        );
                    }
                }
            }

            assertEquals(
                    threadCount * recordsPerThread,
                    allIds.size(),
                    "Concurrent batches did not produce unique IDs."
            );

            assertEquals(
                    initialRecordCount + 1000 + 200,
                    getRecordCount(TABLE),
                    "Incorrect record count after concurrent batches."
            );

        } finally {

            executor.shutdownNow();
        }
    }

    // ========================================================
    // B04 - SINGLE INSERT AFTER BATCH
    // ========================================================

    private static void testSingleAfterBatch() throws Exception {

        long expectedId = getRecordCount(TABLE);

        long actualId = execute(
                TABLE,
                manager -> manager.insert(
                        record(
                                "30000",
                                "afterbatch@example.com",
                                "AfterBatch"
                        )
                )
        );

        assertEquals(
                expectedId,
                actualId,
                "Single insert returned an incorrect physical ID."
        );

        assertEquals(
                expectedId + 1,
                getRecordCount(TABLE),
                "Record count did not increase correctly."
        );
    }

    // ========================================================
    // B05 - AUTO_INCREMENT BATCH
    // ========================================================

    private static void testAutoIncrementBatch() throws Exception {

        List<Map<String, String>> records = List.of(
                sequenceRecord("sequence1@example.com", "Sequence1"),
                sequenceRecord("sequence2@example.com", "Sequence2"),
                sequenceRecord("sequence3@example.com", "Sequence3")
        );

        List<Long> physicalIds = execute(
                SEQUENCE_TABLE,
                manager -> manager.insertBatch(records)
        );

        assertEquals(
                3,
                physicalIds.size(),
                "Incorrect number of physical IDs."
        );

        assertEquals(
                "100",
                getRecord(SEQUENCE_TABLE, physicalIds.get(0))
                        .getValue("id"),
                "Incorrect first AUTO_INCREMENT value."
        );

        assertEquals(
                "105",
                getRecord(SEQUENCE_TABLE, physicalIds.get(1))
                        .getValue("id"),
                "Incorrect second AUTO_INCREMENT value."
        );

        assertEquals(
                "110",
                getRecord(SEQUENCE_TABLE, physicalIds.get(2))
                        .getValue("id"),
                "Incorrect third AUTO_INCREMENT value."
        );
    }

    // ========================================================
    // B06 - AUTO_INCREMENT ROLLBACK
    // ========================================================

    private static void testAutoIncrementRollback() throws Exception {

        long before = getRecordCount(SEQUENCE_TABLE);

        List<Map<String, String>> records = List.of(
                sequenceRecord(
                        "rollback-new@example.com",
                        "RollbackNew"
                ),
                sequenceRecord(
                        "sequence1@example.com",
                        "DuplicateEmail"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(
                        SEQUENCE_TABLE,
                        manager -> manager.insertBatch(records)
                ),
                "Duplicate UNIQUE value should reject the batch."
        );

        assertEquals(
                before,
                getRecordCount(SEQUENCE_TABLE),
                "Failed batch wrote physical records."
        );
    }

    // ========================================================
    // B07 - AUTO_INCREMENT AFTER ROLLBACK
    // ========================================================

    private static void testAutoIncrementAfterRollback()
            throws Exception {

        List<Long> ids = execute(
                SEQUENCE_TABLE,
                manager -> manager.insertBatch(
                        List.of(
                                sequenceRecord(
                                        "sequence4@example.com",
                                        "Sequence4"
                                )
                        )
                )
        );

        DatabaseRecord record = getRecord(
                SEQUENCE_TABLE,
                ids.get(0)
        );

        assertEquals(
                "115",
                record.getValue("id"),
                "AUTO_INCREMENT state was not restored after failure."
        );
    }

    // ========================================================
    // B08 - RESTART RECOVERY
    // ========================================================

    private static void testRestartRecovery() throws Exception {

        long expectedMainCount = getRecordCount(TABLE);

        long expectedSequenceCount =
                getRecordCount(SEQUENCE_TABLE);

        engine.shutdown();

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        assertEquals(
                expectedMainCount,
                getRecordCount(TABLE),
                "Main table records were not recovered."
        );

        assertEquals(
                expectedSequenceCount,
                getRecordCount(SEQUENCE_TABLE),
                "Sequence table records were not recovered."
        );
    }

    // ========================================================
    // B09 - INDEX RECOVERY
    // ========================================================

    private static void testIndexRecovery() throws Exception {

        assertThrows(
                IllegalArgumentException.class,
                () -> execute(
                        TABLE,
                        manager -> manager.insert(
                                record(
                                        "40000",
                                        "large500@example.com",
                                        "DuplicateAfterRestart"
                                )
                        )
                ),
                "UNIQUE index did not reject a duplicate after restart."
        );

        long id = execute(
                TABLE,
                manager -> manager.insert(
                        record(
                                "40001",
                                "newafterrestart@example.com",
                                "NewAfterRestart"
                        )
                )
        );

        assertTrue(
                id >= 0,
                "Valid insertion failed after restart."
        );
    }

    // ========================================================
    // B10 - AUTO_INCREMENT RECOVERY
    // ========================================================

    private static void testAutoIncrementRecovery() throws Exception {

        List<Long> ids = execute(
                SEQUENCE_TABLE,
                manager -> manager.insertBatch(
                        List.of(
                                sequenceRecord(
                                        "sequence5@example.com",
                                        "Sequence5"
                                )
                        )
                )
        );

        DatabaseRecord record = getRecord(
                SEQUENCE_TABLE,
                ids.get(0)
        );

        assertEquals(
                "120",
                record.getValue("id"),
                "AUTO_INCREMENT state was not recovered correctly."
        );
    }

    // ========================================================
    // RECORD HELPERS
    // ========================================================

    private static Map<String, String> record(
            String id,
            String email,
            String name
    ) {

        Map<String, String> values =
                new LinkedHashMap<>();

        values.put("id", id);
        values.put("email", "`" + email + "`");
        values.put("name", "`" + name + "`");

        values.put("system_made_row_id", "0");
        values.put("system_made_is_deleted", "0");
        values.put("system_made_row_threadLock_id", "0");

        return values;
    }

    private static Map<String, String> sequenceRecord(
            String email,
            String name
    ) {

        Map<String, String> values =
                new LinkedHashMap<>();

        /*
         * Intentionally omit id.
         * ConstraintManager should generate it.
         */

        values.put("email", "`" + email + "`");
        values.put("name", "`" + name + "`");

        values.put("system_made_row_id", "0");
        values.put("system_made_is_deleted", "0");
        values.put("system_made_row_threadLock_id", "0");

        return values;
    }

    // ========================================================
    // TABLE ACCESS
    // ========================================================

    private static <T> T execute(
            String tableName,
            TableRuntimeOperation<T> operation
    ) throws Exception {

        return engine.getTableRuntimeRegistry().execute(
                engine.getDatabase(DATABASE),
                tableName,
                operation::execute
        );
    }

    private static long getRecordCount(
            String tableName
    ) throws Exception {

        return execute(
                tableName,
                TableManager::getRecordCount
        );
    }

    private static DatabaseRecord getRecord(
            String tableName,
            long id
    ) throws Exception {

        return execute(
                tableName,
                manager -> manager.getRecord(id)
        );
    }

    // ========================================================
    // ASSERTIONS
    // ========================================================

    private static void requireSuccess(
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
                    message
                            + " Expected "
                            + expected.getSimpleName()
                            + " but received "
                            + actual.getClass().getSimpleName(),
                    actual
            );
        }

        throw new AssertionError(
                message + " No exception was thrown."
        );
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
                            + " Expected: "
                            + expected
                            + ", actual: "
                            + actual
            );
        }
    }

    private static void assertTrue(
            boolean condition,
            String message
    ) {

        if (!condition) {
            throw new AssertionError(message);
        }
    }

    // ========================================================
    // TEST RUNNER
    // ========================================================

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

        System.out.println("================================================");
        System.out.println("                 TEST SUMMARY");
        System.out.println("================================================");

        System.out.println("Passed: " + passed);
        System.out.println("Failed: " + failed);

        System.out.println("================================================");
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