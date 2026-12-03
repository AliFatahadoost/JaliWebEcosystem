package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Indexing.IndexManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class JaliDBTableIndexManagerBatchTest {

    private static Path temporaryDirectory;

    private static int passed;
    private static int failed;

    private JaliDBTableIndexManagerBatchTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("    JALIDB TABLE INDEX MANAGER BATCH TEST");
        System.out.println("==============================================");

        try {

            temporaryDirectory =
                    Files.createTempDirectory("jalidb-table-index-batch-");

            runTest("T01 - Create and batch insert into HASH index",
                    JaliDBTableIndexManagerBatchTest::testHashBatch);

            runTest("T02 - Batch insert into BTREE index",
                    JaliDBTableIndexManagerBatchTest::testBTreeBatch);

            runTest("T03 - Multiple IDs for non-unique key",
                    JaliDBTableIndexManagerBatchTest::testNonUnique);

            runTest("T04 - Unique index rejects duplicate key",
                    JaliDBTableIndexManagerBatchTest::testUniqueDuplicate);

            runTest("T05 - Duplicate unique keys inside batch rejected",
                    JaliDBTableIndexManagerBatchTest::testUniqueBatchDuplicate);

            runTest("T06 - Invalid batch rejected without partial changes",
                    JaliDBTableIndexManagerBatchTest::testInvalidBatch);

            runTest("T07 - Existing associations remain idempotent",
                    JaliDBTableIndexManagerBatchTest::testDuplicateAssociations);

            runTest("T08 - Empty batch accepted",
                    JaliDBTableIndexManagerBatchTest::testEmptyBatch);

            runTest("T09 - Null batch rejected",
                    JaliDBTableIndexManagerBatchTest::testNullBatch);

            runTest("T10 - Index definitions and entries survive reopening",
                    JaliDBTableIndexManagerBatchTest::testRecovery);

            runTest("T11 - Batch insertion works after reopening",
                    JaliDBTableIndexManagerBatchTest::testInsertAfterRecovery);

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    "TableIndexManager batch tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB TABLE INDEX MANAGER BATCH TEST IS GREEN!");
    }

    // ---------------------------------------------------------
    // FIXTURE
    // ---------------------------------------------------------

    private static TableIndexManager createManager(
            String directoryName
    ) throws Exception {

        Path path = temporaryDirectory.resolve(directoryName);

        DirectoryManager directory =
                new DirectoryManager(path);

        return new TableIndexManager(directory);
    }

    private static Map.Entry<String, Long> entry(
            String key,
            Long recordId
    ) {

        return new AbstractMap.SimpleImmutableEntry<>(
                key,
                recordId
        );
    }

    // ---------------------------------------------------------
    // TESTS
    // ---------------------------------------------------------

    private static void testHashBatch() throws Exception {

        TableIndexManager manager =
                createManager("hash");

        manager.createHashIndex("email_index", false);

        manager.insertBatch(
                "email_index",
                List.of(
                        entry("a@example.com", 1L),
                        entry("b@example.com", 2L),
                        entry("c@example.com", 3L)
                )
        );

        assertEquals(
                Set.of(1L),
                manager.search("email_index", "a@example.com"),
                "Incorrect first HASH index entry."
        );

        assertEquals(
                Set.of(2L),
                manager.search("email_index", "b@example.com"),
                "Incorrect second HASH index entry."
        );

        assertEquals(
                3L,
                manager.getIndexSize("email_index"),
                "Incorrect HASH index size."
        );
    }

    private static void testBTreeBatch() throws Exception {

        TableIndexManager manager =
                createManager("btree");

        manager.createBTreeIndex("number_index", false);

        manager.insertBatch(
                "number_index",
                List.of(
                        entry("10", 1L),
                        entry("20", 2L),
                        entry("30", 3L),
                        entry("40", 4L)
                )
        );

        assertEquals(
                Set.of(2L),
                manager.search("number_index", "20"),
                "Incorrect BTREE index entry."
        );

        assertEquals(
                4L,
                manager.getIndexSize("number_index"),
                "Incorrect BTREE index size."
        );
    }

    private static void testNonUnique() throws Exception {

        TableIndexManager manager =
                createManager("non-unique");

        manager.createHashIndex("shared_index", false);

        manager.insertBatch(
                "shared_index",
                List.of(
                        entry("shared", 1L),
                        entry("shared", 2L),
                        entry("shared", 3L)
                )
        );

        assertEquals(
                Set.of(1L, 2L, 3L),
                manager.search("shared_index", "shared"),
                "Non-unique index did not retain all record IDs."
        );

        assertEquals(
                3L,
                manager.getIndexSize("shared_index"),
                "Incorrect non-unique index size."
        );
    }

    private static void testUniqueDuplicate() throws Exception {

        TableIndexManager manager =
                createManager("unique-existing");

        manager.createHashIndex("unique_index", true);

        manager.insert(
                "unique_index",
                "duplicate@example.com",
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> manager.insertBatch(
                        "unique_index",
                        List.of(
                                entry("duplicate@example.com", 2L)
                        )
                ),
                "Existing unique key should be rejected."
        );

        assertEquals(
                Set.of(1L),
                manager.search(
                        "unique_index",
                        "duplicate@example.com"
                ),
                "Existing unique association was modified."
        );
    }

    private static void testUniqueBatchDuplicate() throws Exception {

        TableIndexManager manager =
                createManager("unique-batch");

        manager.createBTreeIndex("unique_index", true);

        assertThrows(
                IllegalArgumentException.class,
                () -> manager.insertBatch(
                        "unique_index",
                        List.of(
                                entry("same", 1L),
                                entry("same", 2L)
                        )
                ),
                "Duplicate unique keys inside batch should be rejected."
        );

        assertEquals(
                0L,
                manager.getIndexSize("unique_index"),
                "Rejected batch modified the index."
        );
    }

    private static void testInvalidBatch() throws Exception {

        TableIndexManager manager =
                createManager("invalid");

        manager.createHashIndex("test_index", false);

        assertThrows(
                IllegalArgumentException.class,
                () -> manager.insertBatch(
                        "test_index",
                        List.of(
                                entry("valid", 1L),
                                entry(null, 2L)
                        )
                ),
                "Null key should be rejected."
        );

        assertEquals(
                0L,
                manager.getIndexSize("test_index"),
                "Invalid batch partially modified the index."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> manager.insertBatch(
                        "test_index",
                        List.of(
                                entry("valid", 1L),
                                entry("invalid", -1L)
                        )
                ),
                "Negative record ID should be rejected."
        );

        assertEquals(
                0L,
                manager.getIndexSize("test_index"),
                "Invalid record ID modified the index."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> manager.insertBatch(
                        "test_index",
                        null
                ),
                "Null batch should be rejected."
        );
    }

    private static void testDuplicateAssociations() throws Exception {

        TableIndexManager manager =
                createManager("duplicates");

        manager.createHashIndex("test_index", false);

        manager.insertBatch(
                "test_index",
                List.of(
                        entry("alpha", 1L),
                        entry("alpha", 1L),
                        entry("beta", 2L)
                )
        );

        assertEquals(
                2L,
                manager.getIndexSize("test_index"),
                "Duplicate associations were counted twice."
        );

        manager.insertBatch(
                "test_index",
                List.of(
                        entry("alpha", 1L),
                        entry("beta", 2L)
                )
        );

        assertEquals(
                2L,
                manager.getIndexSize("test_index"),
                "Repeated associations changed the index."
        );
    }

    private static void testEmptyBatch() throws Exception {

        TableIndexManager manager =
                createManager("empty");

        manager.createHashIndex("test_index", false);

        manager.insertBatch(
                "test_index",
                List.of()
        );

        assertEquals(
                0L,
                manager.getIndexSize("test_index"),
                "Empty batch modified the index."
        );
    }

    private static void testNullBatch() throws Exception {

        TableIndexManager manager =
                createManager("null");

        manager.createHashIndex("test_index", false);

        assertThrows(
                IllegalArgumentException.class,
                () -> manager.insertBatch("test_index", null),
                "Null batch should be rejected."
        );

        assertEquals(
                0L,
                manager.getIndexSize("test_index"),
                "Null batch modified the index."
        );
    }

    private static void testRecovery() throws Exception {

        Path path =
                temporaryDirectory.resolve("recovery");

        DirectoryManager directory =
                new DirectoryManager(path);

        TableIndexManager original =
                new TableIndexManager(directory);

        original.createHashIndex("email_index", false);
        original.createBTreeIndex("number_index", false);

        original.insertBatch(
                "email_index",
                List.of(
                        entry("a@example.com", 1L),
                        entry("b@example.com", 2L)
                )
        );

        original.insertBatch(
                "number_index",
                List.of(
                        entry("10", 3L),
                        entry("20", 4L)
                )
        );

        // Reopen the same table index directory.
        TableIndexManager recovered =
                new TableIndexManager(
                        new DirectoryManager(path)
                );

        assertTrue(
                recovered.hasIndex("email_index"),
                "HASH index definition was not recovered."
        );

        assertTrue(
                recovered.hasIndex("number_index"),
                "BTREE index definition was not recovered."
        );

        assertEquals(
                Set.of(1L),
                recovered.search("email_index", "a@example.com"),
                "HASH index entry was not recovered."
        );

        assertEquals(
                Set.of(2L),
                recovered.search("email_index", "b@example.com"),
                "Second HASH entry was not recovered."
        );

        assertEquals(
                Set.of(3L),
                recovered.search("number_index", "10"),
                "BTREE index entry was not recovered."
        );

        assertEquals(
                Set.of(4L),
                recovered.search("number_index", "20"),
                "Second BTREE entry was not recovered."
        );

        assertEquals(
                2L,
                recovered.getIndexSize("email_index"),
                "Incorrect recovered HASH index size."
        );

        assertEquals(
                2L,
                recovered.getIndexSize("number_index"),
                "Incorrect recovered BTREE index size."
        );
    }

    private static void testInsertAfterRecovery() throws Exception {

        Path path =
                temporaryDirectory.resolve("recovery-append");

        TableIndexManager original =
                new TableIndexManager(
                        new DirectoryManager(path)
                );

        original.createHashIndex("test_index", false);

        original.insertBatch(
                "test_index",
                List.of(
                        entry("before-a", 1L),
                        entry("before-b", 2L)
                )
        );

        TableIndexManager recovered =
                new TableIndexManager(
                        new DirectoryManager(path)
                );

        recovered.insertBatch(
                "test_index",
                List.of(
                        entry("after-a", 3L),
                        entry("after-b", 4L)
                )
        );

        TableIndexManager finalManager =
                new TableIndexManager(
                        new DirectoryManager(path)
                );

        assertEquals(
                Set.of(1L),
                finalManager.search("test_index", "before-a"),
                "Original entry was lost."
        );

        assertEquals(
                Set.of(2L),
                finalManager.search("test_index", "before-b"),
                "Second original entry was lost."
        );

        assertEquals(
                Set.of(3L),
                finalManager.search("test_index", "after-a"),
                "First new entry was not recovered."
        );

        assertEquals(
                Set.of(4L),
                finalManager.search("test_index", "after-b"),
                "Second new entry was not recovered."
        );

        assertEquals(
                4L,
                finalManager.getIndexSize("test_index"),
                "Incorrect final index size."
        );
    }

    // ---------------------------------------------------------
    // ASSERTIONS
    // ---------------------------------------------------------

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
                            + " Expected " + expected.getSimpleName()
                            + " but received "
                            + actual.getClass().getSimpleName(),
                    actual
            );
        }

        throw new AssertionError(
                message + " No exception was thrown."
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
    // RUNNER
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
            System.out.println("       " + exception.getMessage());

            exception.printStackTrace(System.out);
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

    // ---------------------------------------------------------
    // CLEANUP
    // ---------------------------------------------------------

    private static void cleanup() {

        if (temporaryDirectory == null) {
            return;
        }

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

    @FunctionalInterface
    private interface TestOperation {
        void execute() throws Exception;
    }
}