package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Indexing.HashIndex;
import jaliwebengine.JaliDB.Indexing.IndexFileManager;
import jaliwebengine.JaliDB.Indexing.IndexManager;
import jaliwebengine.JaliUtils.FileManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class JaliDBIndexFileManagerBatchTest {

    private static Path temporaryDirectory;

    private static int passed;
    private static int failed;

    private JaliDBIndexFileManagerBatchTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("    JALIDB INDEX FILE MANAGER BATCH TEST");
        System.out.println("==============================================");

        try {

            temporaryDirectory =
                    Files.createTempDirectory("jalidb-index-batch-");

            runTest("I01 - Single insertion compatibility",
                    JaliDBIndexFileManagerBatchTest::testSingleInsert);

            runTest("I02 - Batch insertion of 100 entries",
                    JaliDBIndexFileManagerBatchTest::testBatchInsert);

            runTest("I03 - Multiple IDs for the same non-unique key",
                    JaliDBIndexFileManagerBatchTest::testNonUniqueKeys);

            runTest("I04 - Existing unique key rejected",
                    JaliDBIndexFileManagerBatchTest::testExistingUniqueKey);

            runTest("I05 - Duplicate unique keys within batch rejected",
                    JaliDBIndexFileManagerBatchTest::testDuplicateUniqueBatch);

            runTest("I06 - Duplicate associations are not persisted twice",
                    JaliDBIndexFileManagerBatchTest::testDuplicateAssociations);

            runTest("I07 - Empty batch accepted",
                    JaliDBIndexFileManagerBatchTest::testEmptyBatch);

            runTest("I08 - Null batch rejected",
                    JaliDBIndexFileManagerBatchTest::testNullBatch);

            runTest("I09 - Invalid entries rejected without partial writes",
                    JaliDBIndexFileManagerBatchTest::testInvalidEntries);

            runTest("I10 - Batch survives reopening and recovery",
                    JaliDBIndexFileManagerBatchTest::testRecovery);

            runTest("I11 - Batch insertion works after recovery",
                    JaliDBIndexFileManagerBatchTest::testInsertAfterRecovery);

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    "IndexFileManager batch tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB INDEX FILE MANAGER BATCH TEST IS GREEN!");
    }

    // ---------------------------------------------------------
    // FIXTURE
    // ---------------------------------------------------------

    private static Fixture createFixture(
            String name,
            boolean unique
    ) throws Exception {

        Path filePath =
                temporaryDirectory.resolve(name + ".idx");

        FileManager fileManager =
                new FileManager(filePath);

        IndexManager.Index index =
                new HashIndex(unique);

        IndexFileManager manager =
                new IndexFileManager(fileManager, index);

        return new Fixture(fileManager, index, manager);
    }

    private static final class Fixture {

        private final FileManager fileManager;
        private final IndexManager.Index index;
        private final IndexFileManager manager;

        private Fixture(
                FileManager fileManager,
                IndexManager.Index index,
                IndexFileManager manager
        ) {
            this.fileManager = fileManager;
            this.index = index;
            this.manager = manager;
        }
    }

    // ---------------------------------------------------------
    // TESTS
    // ---------------------------------------------------------

    private static void testSingleInsert() throws Exception {

        Fixture fixture = createFixture("single", false);

        fixture.manager.insert("alpha", 1);

        assertTrue(
                fixture.index.search("alpha").contains(1L),
                "Single insertion was not stored."
        );

        assertEquals(
                1L,
                fixture.manager.size(),
                "Incorrect index size."
        );

        // Repeating the same association must be idempotent.
        fixture.manager.insert("alpha", 1);

        assertEquals(
                1L,
                fixture.manager.size(),
                "Duplicate association was counted twice."
        );
    }

    private static void testBatchInsert() throws Exception {

        Fixture fixture = createFixture("batch", false);

        List<Map.Entry<String, Long>> entries =
                new ArrayList<>();

        for (int i = 0; i < 100; i++) {

            entries.add(entry(
                    "key-" + i,
                    (long) i
            ));
        }

        fixture.manager.insertBatch(entries);

        assertEquals(
                100L,
                fixture.manager.size(),
                "Incorrect number of indexed associations."
        );

        for (int i = 0; i < 100; i++) {

            assertTrue(
                    fixture.index.search("key-" + i)
                            .contains((long) i),
                    "Missing indexed association for key-" + i
            );
        }
    }

    private static void testNonUniqueKeys() throws Exception {

        Fixture fixture = createFixture("non-unique", false);

        List<Map.Entry<String, Long>> entries = List.of(
                entry("shared", 1L),
                entry("shared", 2L),
                entry("shared", 3L)
        );

        fixture.manager.insertBatch(entries);

        Set<Long> result =
                fixture.index.search("shared");

        assertEquals(
                Set.of(1L, 2L, 3L),
                result,
                "Non-unique key did not retain all record IDs."
        );
    }

    private static void testExistingUniqueKey() throws Exception {

        Fixture fixture = createFixture("unique-existing", true);

        fixture.manager.insert("email@example.com", 1);

        long originalSize =
                fixture.fileManager.getFileSize();

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(
                        List.of(entry("email@example.com", 2L))
                ),
                "Existing unique key should be rejected."
        );

        assertEquals(
                originalSize,
                fixture.fileManager.getFileSize(),
                "Rejected insertion changed the index log."
        );

        assertEquals(
                Set.of(1L),
                fixture.index.search("email@example.com"),
                "Existing unique association was changed."
        );
    }

    private static void testDuplicateUniqueBatch() throws Exception {

        Fixture fixture = createFixture("unique-batch", true);

        List<Map.Entry<String, Long>> entries = List.of(
                entry("duplicate@example.com", 1L),
                entry("duplicate@example.com", 2L)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(entries),
                "Duplicate unique keys inside a batch should be rejected."
        );

        assertEquals(
                0L,
                fixture.manager.size(),
                "Rejected batch modified the in-memory index."
        );

        assertTrue(
                !fixture.fileManager.exists()
                        || fixture.fileManager.getFileSize() == 0,
                "Rejected batch wrote data to the index log."
        );
    }

    private static void testDuplicateAssociations() throws Exception {

        Fixture fixture = createFixture("duplicates", false);

        List<Map.Entry<String, Long>> entries = List.of(
                entry("alpha", 1L),
                entry("alpha", 1L),
                entry("beta", 2L),
                entry("beta", 2L)
        );

        fixture.manager.insertBatch(entries);

        assertEquals(
                2L,
                fixture.manager.size(),
                "Duplicate associations were counted more than once."
        );

        long operationsBefore =
                fixture.fileManager.getFileSize();

        fixture.manager.insertBatch(List.of(
                entry("alpha", 1L),
                entry("beta", 2L)
        ));

        assertEquals(
                operationsBefore,
                fixture.fileManager.getFileSize(),
                "Existing associations were written again."
        );
    }

    private static void testEmptyBatch() throws Exception {

        Fixture fixture = createFixture("empty", false);

        fixture.manager.insertBatch(List.of());

        assertEquals(
                0L,
                fixture.manager.size(),
                "Empty batch should not modify the index."
        );

        assertTrue(
                !fixture.fileManager.exists(),
                "Empty batch should not create an index log."
        );
    }

    private static void testNullBatch() throws Exception {

        Fixture fixture = createFixture("null", false);

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(null),
                "Null batch should be rejected."
        );

        assertEquals(
                0L,
                fixture.manager.size(),
                "Null batch modified the index."
        );
    }

    private static void testInvalidEntries() throws Exception {

        Fixture fixture = createFixture("invalid", false);

        List<Map.Entry<String, Long>> entries =
                new ArrayList<>();

        entries.add(entry("valid", 1L));
        entries.add(entry(null, 2L));

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(entries),
                "Null key should be rejected."
        );

        assertNoWrites(fixture);

        entries.clear();
        entries.add(entry("valid", 1L));
        entries.add(entry("invalid", null));

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(entries),
                "Null record ID should be rejected."
        );

        assertNoWrites(fixture);

        entries.clear();
        entries.add(entry("valid", 1L));
        entries.add(entry("invalid", -1L));

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(entries),
                "Negative record ID should be rejected."
        );

        assertNoWrites(fixture);

        entries.clear();
        entries.add(entry("valid", 1L));
        entries.add(null);

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.manager.insertBatch(entries),
                "Null entry should be rejected."
        );

        assertNoWrites(fixture);
    }

    private static void testRecovery() throws Exception {

        Fixture original = createFixture("recovery", false);

        original.manager.insert("legacy", 1);

        original.manager.insertBatch(List.of(
                entry("batch-a", 2L),
                entry("batch-b", 3L),
                entry("batch-c", 4L)
        ));

        // Create a fresh index and manager using the same log file.
        IndexManager.Index recoveredIndex =
                new HashIndex(false);

        IndexFileManager recoveredManager =
                new IndexFileManager(
                        original.fileManager,
                        recoveredIndex
                );

        assertEquals(
                Set.of(1L),
                recoveredIndex.search("legacy"),
                "Single insertion was not recovered."
        );

        assertEquals(
                Set.of(2L),
                recoveredIndex.search("batch-a"),
                "First batch entry was not recovered."
        );

        assertEquals(
                Set.of(3L),
                recoveredIndex.search("batch-b"),
                "Second batch entry was not recovered."
        );

        assertEquals(
                Set.of(4L),
                recoveredIndex.search("batch-c"),
                "Third batch entry was not recovered."
        );

        assertEquals(
                4L,
                recoveredManager.getRecoveredOperations(),
                "Incorrect recovered operation count."
        );
    }

    private static void testInsertAfterRecovery() throws Exception {

        Fixture original = createFixture("recovery-append", false);

        original.manager.insert("before", 1);

        IndexManager.Index recoveredIndex =
                new HashIndex(false);

        IndexFileManager recoveredManager =
                new IndexFileManager(
                        original.fileManager,
                        recoveredIndex
                );

        recoveredManager.insertBatch(List.of(
                entry("after-a", 2L),
                entry("after-b", 3L)
        ));

        IndexManager.Index finalIndex =
                new HashIndex(false);

        IndexFileManager finalManager =
                new IndexFileManager(
                        original.fileManager,
                        finalIndex
                );

        assertEquals(
                Set.of(1L),
                finalIndex.search("before"),
                "Original entry was lost."
        );

        assertEquals(
                Set.of(2L),
                finalIndex.search("after-a"),
                "First post-recovery entry was lost."
        );

        assertEquals(
                Set.of(3L),
                finalIndex.search("after-b"),
                "Second post-recovery entry was lost."
        );

        assertEquals(
                3L,
                finalManager.getRecoveredOperations(),
                "Incorrect operation count after recovery and append."
        );
    }

    // ---------------------------------------------------------
    // HELPERS
    // ---------------------------------------------------------

    private static Map.Entry<String, Long> entry(
            String key,
            Long recordId
    ) {
        return new AbstractMap.SimpleImmutableEntry<>(
                key,
                recordId
        );
    }

    private static void assertNoWrites(
            Fixture fixture
    ) throws Exception {

        assertEquals(
                0L,
                fixture.manager.size(),
                "Invalid batch changed the in-memory index."
        );

        assertTrue(
                !fixture.fileManager.exists()
                        || fixture.fileManager.getFileSize() == 0,
                "Invalid batch partially wrote to the index log."
        );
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