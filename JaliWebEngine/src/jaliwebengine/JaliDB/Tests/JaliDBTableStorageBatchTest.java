package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableStorage;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataTypeTemplates;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class JaliDBTableStorageBatchTest {

    private static int passed = 0;
    private static int failed = 0;

    private static Path temporaryDirectory;
    private static DirectoryManager directory;
    private static TableStorage storage;

    private static List<ColumnTemplates> columns;


    private JaliDBTableStorageBatchTest() {
    }


    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("      JALIDB TABLE STORAGE BATCH TEST");
        System.out.println("==============================================");

        try {

            initialize();

            runTest(
                    "T01 - Single record compatibility",
                    JaliDBTableStorageBatchTest::testSingleInsert
            );

            runTest(
                    "T02 - Batch insertion of 10 records",
                    JaliDBTableStorageBatchTest::testBatchTen
            );

            runTest(
                    "T03 - Batch insertion of 1000 records",
                    JaliDBTableStorageBatchTest::testBatchOneThousand
            );

            runTest(
                    "T04 - Sequential IDs across single and batch inserts",
                    JaliDBTableStorageBatchTest::testSequentialIds
            );

            runTest(
                    "T05 - Batch ordering and contents",
                    JaliDBTableStorageBatchTest::testOrdering
            );

            runTest(
                    "T06 - Empty batch",
                    JaliDBTableStorageBatchTest::testEmptyBatch
            );

            runTest(
                    "T07 - Null batch rejected",
                    JaliDBTableStorageBatchTest::testNullBatch
            );

            runTest(
                    "T08 - Invalid batch does not write records",
                    JaliDBTableStorageBatchTest::testInvalidBatch
            );

            runTest(
                    "T09 - Records survive storage reopen",
                    JaliDBTableStorageBatchTest::testReopen
            );

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {

            throw new AssertionError(
                    failed + " TableStorage batch tests failed."
            );
        }

        System.out.println();
        System.out.println(
                "JALIDB TABLE STORAGE BATCH TEST IS GREEN!"
        );
    }


    // =====================================================
    // INITIALIZATION
    // =====================================================

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-table-storage-batch-");

        directory = new DirectoryManager(temporaryDirectory);

        columns = List.of(
                new ColumnTemplates(
                        "id",
                        DataTypeTemplates.getDataTypeObj("Numeric")
                ),
                new ColumnTemplates(
                        "name",
                        DataTypeTemplates.getDataTypeObj("Text", 64)
                )
        );

        storage = new TableStorage(directory, columns);
    }


    // =====================================================
    // TESTS
    // =====================================================

    private static void testSingleInsert() throws Exception {

        long id = storage.insert(
                record("1", "single-record")
        );

        assertEquals(0L, id, "First record ID");

        DatabaseRecord result = storage.getRecord(id);

        assertEquals("1", result.getValue("id"), "Stored ID");
        assertEquals(
                "`single-record`",
                result.getValue("name"),
                "Stored name"
        );
    }


    private static void testBatchTen() throws Exception {

        List<DatabaseRecord> records = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            records.add(
                    record(
                            String.valueOf(i + 10),
                            "batch-" + i
                    )
            );
        }

        List<Long> ids = storage.insertBatch(records);

        assertEquals(10, ids.size(), "Returned ID count");

        for (int i = 0; i < 10; i++) {

            assertEquals(
                    Long.valueOf(i + 1),
                    ids.get(i),
                    "Batch record ID at position " + i
            );
        }

        assertEquals(
                11L,
                storage.getRecordCount(),
                "Record count after batch"
        );
    }


    private static void testBatchOneThousand() throws Exception {

        List<DatabaseRecord> records = new ArrayList<>();

        for (int i = 0; i < 1000; i++) {

            records.add(
                    record(
                            String.valueOf(i + 100),
                            "large-batch-" + i
                    )
            );
        }

        List<Long> ids = storage.insertBatch(records);

        assertEquals(
                1000,
                ids.size(),
                "Number of returned IDs"
        );

        assertEquals(
                Long.valueOf(11),
                ids.get(0),
                "First ID in large batch"
        );

        assertEquals(
                Long.valueOf(1010),
                ids.get(999),
                "Last ID in large batch"
        );

        assertEquals(
                1011L,
                storage.getRecordCount(),
                "Total record count"
        );
    }


    private static void testSequentialIds() throws Exception {

        long singleId = storage.insert(
                record("2000", "after-batch")
        );

        List<Long> batchIds = storage.insertBatch(
                Arrays.asList(
                        record("2001", "sequence-a"),
                        record("2002", "sequence-b")
                )
        );

        assertEquals(
                1011L,
                singleId,
                "Single insertion ID"
        );

        assertEquals(
                Long.valueOf(1012),
                batchIds.get(0),
                "First subsequent batch ID"
        );

        assertEquals(
                Long.valueOf(1013),
                batchIds.get(1),
                "Second subsequent batch ID"
        );
    }


    private static void testOrdering() throws Exception {

        DatabaseRecord first = storage.getRecord(1012);
        DatabaseRecord second = storage.getRecord(1013);

        assertEquals(
                "`sequence-a`",
                first.getValue("name"),
                "First batch record"
        );

        assertEquals(
                "`sequence-b`",
                second.getValue("name"),
                "Second batch record"
        );
    }


    private static void testEmptyBatch() throws Exception {

        long before = storage.getRecordCount();

        List<Long> ids = storage.insertBatch(
                List.of()
        );

        assertEquals(
                0,
                ids.size(),
                "Empty batch result"
        );

        assertEquals(
                before,
                storage.getRecordCount(),
                "Record count after empty batch"
        );
    }


    private static void testNullBatch() {

        assertThrows(
                IllegalArgumentException.class,
                () -> storage.insertBatch(null)
        );
    }


    private static void testInvalidBatch() throws Exception {

        long before = storage.getRecordCount();

        List<DatabaseRecord> invalidRecords = Arrays.asList(
                record("3000", "valid-before-invalid"),
                new DatabaseRecord(
                        Map.of("id", "3001")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> storage.insertBatch(invalidRecords)
        );

        assertEquals(
                before,
                storage.getRecordCount(),
                "Invalid batch must not change record count"
        );
    }


    private static void testReopen() throws Exception {

        long expectedCount = storage.getRecordCount();

        DirectoryManager reopenedDirectory =
                new DirectoryManager(temporaryDirectory);

        TableStorage reopenedStorage =
                new TableStorage(reopenedDirectory, columns);

        assertEquals(
                expectedCount,
                reopenedStorage.getRecordCount(),
                "Record count after reopen"
        );

        DatabaseRecord record =
                reopenedStorage.getRecord(1012);

        assertEquals(
                "`sequence-a`",
                record.getValue("name"),
                "Recovered batch record"
        );

        DatabaseRecord lastRecord =
                reopenedStorage.getRecord(1013);

        assertEquals(
                "`sequence-b`",
                lastRecord.getValue("name"),
                "Recovered final batch record"
        );
    }


    // =====================================================
    // RECORD FIXTURE
    // =====================================================

    private static DatabaseRecord record(
            String id,
            String name
    ) {

        Map<String, String> values = new LinkedHashMap<>();

        values.put("id", id);
        values.put("name", "`" + name + "`");

        return new DatabaseRecord(values);
    }


    // =====================================================
    // ASSERTIONS
    // =====================================================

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
                            + " | Expected: " + expected
                            + " | Actual: " + actual
            );
        }
    }


    private static void assertThrows(
            Class<? extends Throwable> expectedType,
            TestOperation operation
    ) {

        try {

            operation.execute();

        } catch (Throwable exception) {

            if (expectedType.isInstance(exception)) {
                return;
            }

            throw new AssertionError(
                    "Expected " + expectedType.getSimpleName()
                            + " but received "
                            + exception.getClass().getSimpleName(),
                    exception
            );
        }

        throw new AssertionError(
                "Expected " + expectedType.getSimpleName()
                        + " but no exception was thrown."
        );
    }


    // =====================================================
    // TEST RUNNER
    // =====================================================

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


    // =====================================================
    // CLEANUP
    // =====================================================

    private static void cleanup() {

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

                            throw new RuntimeException(exception);
                        }
                    });

        } catch (Exception exception) {

            System.out.println(
                    "[CLEANUP WARNING] "
                            + exception.getMessage()
            );
        }
    }


    // =====================================================
    // SUMMARY
    // =====================================================

    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("          TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("Passed: " + passed);
        System.out.println("Failed: " + failed);

        System.out.println("==============================================");
    }
}