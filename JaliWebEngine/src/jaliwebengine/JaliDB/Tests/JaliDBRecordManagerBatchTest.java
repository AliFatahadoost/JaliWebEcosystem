package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.RecordManager;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataTypeTemplates;
import jaliwebengine.JaliUtils.FileManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class JaliDBRecordManagerBatchTest {

    private static int passed = 0;
    private static int failed = 0;

    private static Path filePath;
    private static FileManager fileManager;
    private static RecordManager recordManager;

    private static List<ColumnTemplates> columns;


    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("       JALIDB RECORD MANAGER BATCH TEST");
        System.out.println("==============================================");

        try {

            initialize();

            runTest("R01 - Single record compatibility",
                    JaliDBRecordManagerBatchTest::testSingleRecord);

            runTest("R02 - Batch insertion of 10 records",
                    JaliDBRecordManagerBatchTest::testBatchOfTen);

            runTest("R03 - Batch insertion of 1000 records",
                    JaliDBRecordManagerBatchTest::testBatchOfOneThousand);

            runTest("R04 - Sequential record IDs",
                    JaliDBRecordManagerBatchTest::testSequentialIds);

            runTest("R05 - Record ordering and contents",
                    JaliDBRecordManagerBatchTest::testRecordOrdering);

            runTest("R06 - Empty batch",
                    JaliDBRecordManagerBatchTest::testEmptyBatch);

            runTest("R07 - Null batch rejected",
                    JaliDBRecordManagerBatchTest::testNullBatch);

            runTest("R08 - Invalid records rejected without writing",
                    JaliDBRecordManagerBatchTest::testInvalidRecords);

            runTest("R09 - File reopen and recovery",
                    JaliDBRecordManagerBatchTest::testReopenRecovery);

            runTest("R10 - Out-of-range reads rejected",
                    JaliDBRecordManagerBatchTest::testOutOfRangeRead);

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    failed + " RecordManager tests failed."
            );
        }
    }


    // =====================================================
    // INITIALIZATION
    // =====================================================

    private static void initialize() throws Exception {

        filePath = Files.createTempFile(
                "jalidb-record-manager-test-",
                ".bin"
        );

        fileManager = new FileManager(filePath);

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

        recordManager = new RecordManager(
                fileManager,
                columns
        );
    }


    // =====================================================
    // R01 - SINGLE RECORD
    // =====================================================

    private static void testSingleRecord() throws Exception {

        long id = recordManager.appendRecord(
                record("1", "single")
        );

        assertEquals(0L, id,
                "First record ID must be zero.");

        DatabaseRecord stored =
                recordManager.readRecord(0);

        assertEquals("1", stored.getValue("id"),
                "Stored ID is incorrect.");

        assertEquals("`single`", stored.getValue("name"),
                "Stored name is incorrect.");
    }


    // =====================================================
    // R02 - BATCH OF TEN
    // =====================================================

    private static void testBatchOfTen() throws Exception {

        List<DatabaseRecord> batch = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            batch.add(
                    record(
                            String.valueOf(i + 2),
                            "batch-" + i
                    )
            );
        }

        List<Long> ids =
                recordManager.appendRecords(batch);

        assertEquals(10, ids.size(),
                "Batch should return ten record IDs.");

        assertEquals(1L, ids.get(0),
                "First batch ID is incorrect.");

        assertEquals(10L, ids.get(9),
                "Last batch ID is incorrect.");

        assertEquals(11L, recordManager.getRecordCount(),
                "Record count after batch of ten is incorrect.");
    }


    // =====================================================
    // R03 - BATCH OF ONE THOUSAND
    // =====================================================

    private static void testBatchOfOneThousand()
            throws Exception {

        List<DatabaseRecord> batch =
                new ArrayList<>(1000);

        for (int i = 0; i < 1000; i++) {

            batch.add(
                    record(
                            String.valueOf(i + 100),
                            "large-batch-" + i
                    )
            );
        }

        List<Long> ids =
                recordManager.appendRecords(batch);

        assertEquals(1000, ids.size(),
                "Expected 1000 returned IDs.");

        assertEquals(11L, ids.get(0),
                "First large-batch ID is incorrect.");

        assertEquals(1010L, ids.get(999),
                "Last large-batch ID is incorrect.");

        assertEquals(1011L, recordManager.getRecordCount(),
                "Record count after large batch is incorrect.");
    }


    // =====================================================
    // R04 - SEQUENTIAL IDS
    // =====================================================

    private static void testSequentialIds() throws Exception {

        List<Long> ids =
                recordManager.appendRecords(
                        List.of(
                                record("2001", "sequence-a"),
                                record("2002", "sequence-b"),
                                record("2003", "sequence-c")
                        )
                );

        assertEquals(
                List.of(1011L, 1012L, 1013L),
                ids,
                "Batch IDs must be sequential."
        );
    }


    // =====================================================
    // R05 - ORDERING
    // =====================================================

    private static void testRecordOrdering() throws Exception {

        DatabaseRecord first =
                recordManager.readRecord(1011);

        DatabaseRecord second =
                recordManager.readRecord(1012);

        DatabaseRecord third =
                recordManager.readRecord(1013);

        assertEquals("2001", first.getValue("id"),
                "First record is out of order.");

        assertEquals("`sequence-a`", first.getValue("name"),
                "First record content is incorrect.");

        assertEquals("2002", second.getValue("id"),
                "Second record is out of order.");

        assertEquals("`sequence-b`", second.getValue("name"),
                "Second record content is incorrect.");

        assertEquals("2003", third.getValue("id"),
                "Third record is out of order.");

        assertEquals("`sequence-c`", third.getValue("name"),
                "Third record content is incorrect.");
    }


    // =====================================================
    // R06 - EMPTY BATCH
    // =====================================================

    private static void testEmptyBatch() throws Exception {

        long before =
                recordManager.getRecordCount();

        List<Long> ids =
                recordManager.appendRecords(List.of());

        long after =
                recordManager.getRecordCount();

        assertEquals(0, ids.size(),
                "Empty batch must return an empty ID list.");

        assertEquals(before, after,
                "Empty batch must not modify storage.");
    }


    // =====================================================
    // R07 - NULL BATCH
    // =====================================================

    private static void testNullBatch() throws Exception {

        long before =
                recordManager.getRecordCount();

        assertThrows(
                IllegalArgumentException.class,
                () -> recordManager.appendRecords(null),
                "Null batch must be rejected."
        );

        assertEquals(before, recordManager.getRecordCount(),
                "Null batch must not modify storage.");
    }


    // =====================================================
    // R08 - INVALID RECORDS
    // =====================================================

    private static void testInvalidRecords() throws Exception {

        long before =
                recordManager.getRecordCount();

        DatabaseRecord valid =
                record("3001", "valid");

        DatabaseRecord invalid =
                new DatabaseRecord(
                        Map.of("id", "3002")
                );

        assertThrows(
                IllegalArgumentException.class,
                () -> recordManager.appendRecords(
                        List.of(valid, invalid)
                ),
                "Batch containing an invalid record must fail."
        );

        assertEquals(before, recordManager.getRecordCount(),
                "Invalid batch must not append any records.");

        assertThrows(
                IllegalArgumentException.class,
                () -> recordManager.appendRecords(
                        Arrays.asList(
                                valid,
                                null
                        )
                ),
                "Batch containing a null record must fail."
        );

        assertEquals(before, recordManager.getRecordCount(),
                "Null record must not modify storage.");
    }


    // =====================================================
    // R09 - REOPEN AND RECOVERY
    // =====================================================

    private static void testReopenRecovery() throws Exception {

        RecordManager reopenedManager =
                new RecordManager(
                        new FileManager(filePath),
                        columns
                );

        assertEquals(
                recordManager.getRecordCount(),
                reopenedManager.getRecordCount(),
                "Reopened record count is incorrect."
        );

        DatabaseRecord recovered =
                reopenedManager.readRecord(1012);

        assertEquals("2002", recovered.getValue("id"),
                "Recovered record ID is incorrect.");

        assertEquals("`sequence-b`", recovered.getValue("name"),
                "Recovered record content is incorrect.");
    }


    // =====================================================
    // R10 - OUT OF RANGE
    // =====================================================

    private static void testOutOfRangeRead() throws Exception {

        long count =
                recordManager.getRecordCount();

        assertThrows(
                IndexOutOfBoundsException.class,
                () -> recordManager.readRecord(count),
                "Reading beyond the final record must fail."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> recordManager.readRecord(-1),
                "Negative record number must fail."
        );
    }


    // =====================================================
    // HELPERS
    // =====================================================

    private static DatabaseRecord record(String id, String name) {

        Map<String, String> values = new LinkedHashMap<>();

        values.put("id", id);
        values.put("name", "`" + name + "`");

        return new DatabaseRecord(values);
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
                            + ", Actual: " + actual
            );
        }
    }


    private static void assertThrows(
            Class<? extends Throwable> expectedType,
            TestOperation operation,
            String message
    ) throws Exception {

        try {

            operation.execute();

        } catch (Throwable exception) {

            if (expectedType.isInstance(exception)) {
                return;
            }

            throw new AssertionError(
                    message
                            + " Expected exception: "
                            + expectedType.getSimpleName()
                            + ", actual: "
                            + exception.getClass().getSimpleName(),
                    exception
            );
        }

        throw new AssertionError(
                message
                        + " Expected exception: "
                        + expectedType.getSimpleName()
        );
    }


    private static void cleanup() {

        try {

            if (filePath != null) {
                Files.deleteIfExists(filePath);
            }

        } catch (Exception exception) {

            System.out.println(
                    "[WARNING] Could not delete temporary test file: "
                            + exception.getMessage()
            );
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
}