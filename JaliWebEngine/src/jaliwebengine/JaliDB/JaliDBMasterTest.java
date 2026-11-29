package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.DataFileManager;
import jaliwebengine.JaliDB.Storage.TableManager;
import jaliwebengine.JaliDB.Storage.TableStorage;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataTypeTemplates;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

public final class JaliDBMasterTest {

    private static int passed;
    private static int failed;

    private interface TestAction {
        void run(Path root) throws Exception;
    }

    private JaliDBMasterTest() {
    }

    public static void main(String[] args) {
        passed = 0;
        failed = 0;

        System.out.println();
        System.out.println("==================================================");
        System.out.println("           JALIDB MASTER TEST SUITE");
        System.out.println("==================================================");

        System.out.println();
        System.out.println("--- SECTION A: RECORD STORAGE & RECOVERY ---");

        runTest("A01 - Record append survives reconstruction",
                JaliDBMasterTest::testRecordAppendRecovery);
        runTest("A02 - Record update survives reconstruction",
                JaliDBMasterTest::testRecordUpdateRecovery);
        runTest("A03 - Truncate survives reconstruction",
                JaliDBMasterTest::testTruncateRecovery);
        runTest("A04 - Record count detects incomplete trailing bytes",
                JaliDBMasterTest::testIncompleteRecordDetection);
        runTest("A05 - Invalid record read is rejected",
                JaliDBMasterTest::testInvalidRecordRead);

        System.out.println();
        System.out.println("--- SECTION B: INDEXES & INDEX RECOVERY ---");

        runTest("B01 - B-tree index operations recover",
                JaliDBMasterTest::testBTreeIndexRecovery);
        runTest("B02 - Hash index operations recover",
                JaliDBMasterTest::testHashIndexRecovery);
        runTest("B03 - Recovered UNIQUE index rejects duplicates",
                JaliDBMasterTest::testUniqueIndexRecovery);
        runTest("B04 - Index range search returns expected records",
                JaliDBMasterTest::testBTreeRangeSearch);

        System.out.println();
        System.out.println("--- SECTION C: DATAFILE STORAGE ---");

        runTest("C01 - DataFile content can be stored and read",
                JaliDBMasterTest::testDataFileStoreRead);
        runTest("C02 - DataFile deletion is reflected by existence check",
                JaliDBMasterTest::testDataFileDelete);
        runTest("C03 - DataFile identifier counter survives reconstruction",
                JaliDBMasterTest::testDataFileCounterRecovery);

        System.out.println();
        System.out.println("--- SECTION D: RUNTIME CONSTRAINTS ---");

        runTest("D01 - Primary key auto-increment generates expected values",
                JaliDBMasterTest::testPrimaryKeyAutoIncrement);
        runTest("D02 - NOT NULL rejects null values",
                JaliDBMasterTest::testNotNull);
        runTest("D03 - UNIQUE rejects duplicate values",
                JaliDBMasterTest::testUniqueConstraint);
        runTest("D04 - Composite UNIQUE rejects duplicate combinations",
                JaliDBMasterTest::testCompositeUniqueConstraint);
        runTest("D05 - CHECK rejects invalid values",
                JaliDBMasterTest::testCheckConstraint);
        runTest("D06 - Failed duplicate insert preserves index integrity",
                JaliDBMasterTest::testDuplicateInsertIndexIntegrity);

        System.out.println();
        System.out.println("--- SECTION E: CONCURRENCY ---");

        runTest("E01 - Concurrent inserts preserve successful records",
                JaliDBMasterTest::testConcurrentInserts);
        runTest("E02 - Concurrent UNIQUE race permits one duplicate key",
                JaliDBMasterTest::testConcurrentUniqueRace);

        System.out.println();
        System.out.println("==================================================");
        System.out.println("MASTER TEST RESULTS");
        System.out.println("TESTS PASSED: " + passed);
        System.out.println("TESTS FAILED: " + failed);
        System.out.println("==================================================");

        if (failed > 0) {
            throw new AssertionError(
                    "JaliDB master test suite failed. Review failures above."
            );
        }

        System.out.println("ALL CURRENT MASTER TESTS PASSED!");
        System.out.println("BUILD/TEST RUN COMPLETED SUCCESSFULLY.");
    }

    // =========================================================
    // TEST HARNESS
    // =========================================================

    private static void runTest(String name, TestAction action) {
        Path root = null;

        try {
            root = Files.createTempDirectory("jalidb-master-");
            action.run(root);
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable error) {
            failed++;
            System.err.println("[FAIL] " + name);
            error.printStackTrace();
        } finally {
            if (root != null) {
                try {
                    deleteRecursively(root);
                } catch (Exception cleanupError) {
                    failed++;
                    System.err.println("[FAIL] Temporary test cleanup");
                    cleanupError.printStackTrace();
                }
            }
        }
    }

    // =========================================================
    // SECTION A: RECORD STORAGE & RECOVERY
    // =========================================================

    private static void testRecordAppendRecovery(Path root) throws Exception {
        Path tablePath = root.resolve("table");

        TableStorage storage = new TableStorage(
                new DirectoryManager(tablePath), numericColumns()
        );

        storage.insert(record("1", "100"));
        storage.insert(record("2", "200"));
        storage.insert(record("3", "300"));

        assertEquals(3L, storage.getRecordCount(),
                "Initial record count should be three.");

        TableStorage recovered = new TableStorage(
                new DirectoryManager(tablePath), numericColumns()
        );

        assertEquals(3L, recovered.getRecordCount(),
                "All records should survive reconstruction.");
        assertEquals("1", recovered.getRecord(0).getValue("id"),
                "First record ID mismatch.");
        assertEquals("200", recovered.getRecord(1).getValue("score"),
                "Second record value mismatch.");
        assertEquals("3", recovered.getRecord(2).getValue("id"),
                "Third record ID mismatch.");
    }

    private static void testRecordUpdateRecovery(Path root) throws Exception {
        Path tablePath = root.resolve("table");

        TableStorage storage = new TableStorage(
                new DirectoryManager(tablePath), numericColumns()
        );

        storage.insert(record("1", "100"));
        storage.insert(record("2", "200"));
        storage.update(1, record("2", "999"));

        TableStorage recovered = new TableStorage(
                new DirectoryManager(tablePath), numericColumns()
        );

        assertEquals(2L, recovered.getRecordCount(),
                "Update must not change record count.");
        assertEquals("999", recovered.getRecord(1).getValue("score"),
                "Updated record was not persisted.");
    }

    private static void testTruncateRecovery(Path root) throws Exception {
        Path tablePath = root.resolve("table");

        TableStorage storage = new TableStorage(
                new DirectoryManager(tablePath), numericColumns()
        );

        storage.insert(record("1", "100"));
        storage.insert(record("2", "200"));
        storage.truncate();

        TableStorage recovered = new TableStorage(
                new DirectoryManager(tablePath), numericColumns()
        );

        assertEquals(0L, recovered.getRecordCount(),
                "Truncated records reappeared.");
    }

    private static void testIncompleteRecordDetection(Path root)
            throws Exception {
        Path tablePath = root.resolve("table");
        DirectoryManager directory = new DirectoryManager(tablePath);

        TableStorage storage = new TableStorage(directory, numericColumns());
        storage.insert(record("1", "100"));

        directory.getFile("tableData.bin").appendBytes(new byte[]{0x01});

        boolean rejected = false;
        try {
            storage.getRecordCount();
        } catch (java.io.IOException expected) {
            rejected = true;
        }

        assertTrue(rejected,
                "Storage should reject an incomplete trailing record.");
    }

    private static void testInvalidRecordRead(Path root) throws Exception {
        TableStorage storage = new TableStorage(
                new DirectoryManager(root.resolve("table")), numericColumns()
        );

        storage.insert(record("1", "100"));

        boolean negativeRejected = false;
        try {
            storage.getRecord(-1);
        } catch (IllegalArgumentException expected) {
            negativeRejected = true;
        }

        boolean missingRejected = false;
        try {
            storage.getRecord(10);
        } catch (IndexOutOfBoundsException expected) {
            missingRejected = true;
        }

        assertTrue(negativeRejected, "Negative record ID was accepted.");
        assertTrue(missingRejected, "Out-of-range record ID was accepted.");
    }

    // =========================================================
    // SECTION B: INDEXES & INDEX RECOVERY
    // =========================================================

    private static void testBTreeIndexRecovery(Path root) throws Exception {
        Path tablePath = root.resolve("table");

        TableIndexManager indexes = new TableIndexManager(
                new DirectoryManager(tablePath)
        );

        indexes.createBTreeIndex("score_idx", false);
        indexes.insert("score_idx", "100", 0);
        indexes.insert("score_idx", "200", 1);
        indexes.insert("score_idx", "300", 2);
        indexes.remove("score_idx", "200", 1);

        TableIndexManager recovered = new TableIndexManager(
                new DirectoryManager(tablePath)
        );

        assertTrue(recovered.hasIndex("score_idx"),
                "B-tree definition was not recovered.");
        assertTrue(recovered.search("score_idx", "100").contains(0L),
                "First association was not recovered.");
        assertTrue(recovered.search("score_idx", "200").isEmpty(),
                "Removed association reappeared.");
        assertTrue(recovered.search("score_idx", "300").contains(2L),
                "Third association was not recovered.");
        assertEquals(2L, recovered.getIndexSize("score_idx"),
                "Recovered B-tree size is incorrect.");
    }

    private static void testHashIndexRecovery(Path root) throws Exception {
        Path tablePath = root.resolve("table");

        TableIndexManager indexes = new TableIndexManager(
                new DirectoryManager(tablePath)
        );

        indexes.createHashIndex("email_idx", false);
        indexes.insert("email_idx", "`a@example.com`", 4);
        indexes.insert("email_idx", "`b@example.com`", 5);

        TableIndexManager recovered = new TableIndexManager(
                new DirectoryManager(tablePath)
        );

        assertTrue(recovered.hasIndex("email_idx"),
                "Hash index definition was not recovered.");
        assertTrue(recovered.search("email_idx", "`a@example.com`")
                        .contains(4L),
                "Hash index association was not recovered.");
        assertTrue(recovered.search("email_idx", "`b@example.com`")
                        .contains(5L),
                "Second hash index association was not recovered.");
    }

    private static void testUniqueIndexRecovery(Path root) throws Exception {
        Path tablePath = root.resolve("table");

        TableIndexManager indexes = new TableIndexManager(
                new DirectoryManager(tablePath)
        );

        indexes.createHashIndex("email_unique", true);
        indexes.insert("email_unique", "`alpha@example.com`", 0);

        TableIndexManager recovered = new TableIndexManager(
                new DirectoryManager(tablePath)
        );

        assertTrue(recovered.hasIndex("email_unique"),
                "Unique index definition was not recovered.");
        assertTrue(recovered.isUnique("email_unique"),
                "Recovered index lost its UNIQUE property.");

        boolean duplicateRejected = false;
        try {
            recovered.insert(
                    "email_unique", "`alpha@example.com`", 1
            );
        } catch (IllegalArgumentException expected) {
            duplicateRejected = true;
        }

        assertTrue(duplicateRejected,
                "Recovered UNIQUE index accepted a duplicate.");
        assertEquals(1L,
                recovered.search("email_unique", "`alpha@example.com`").size(),
                "Rejected duplicate changed the index.");
    }

    private static void testBTreeRangeSearch(Path root) throws Exception {
        TableIndexManager indexes = new TableIndexManager(
                new DirectoryManager(root.resolve("table"))
        );

        indexes.createBTreeIndex("numbers", false);
        indexes.insert("numbers", "10", 0);
        indexes.insert("numbers", "20", 1);
        indexes.insert("numbers", "30", 2);
        indexes.insert("numbers", "40", 3);

        Set<Long> result = indexes.rangeSearch(
                "numbers", "20", true, "30", true
        );

        assertEquals(2L, result.size(),
                "Inclusive range should return two records.");
        assertTrue(result.contains(1L) && result.contains(2L),
                "Range search returned incorrect record IDs.");
    }

    // =========================================================
    // SECTION C: DATAFILE STORAGE
    // =========================================================

    private static void testDataFileStoreRead(Path root) throws Exception {
        DirectoryManager tableDirectory =
                new DirectoryManager(root.resolve("table"));
        DataFileManager dataFiles =
                new DataFileManager(tableDirectory, "document");

        byte[] expected = "JaliDB DataFile payload"
                .getBytes(StandardCharsets.UTF_8);

        String reference = dataFiles.store(expected);

        assertTrue(dataFiles.exists(reference),
                "Stored DataFile reference should exist.");
        assertTrue(Arrays.equals(expected, dataFiles.read(reference)),
                "Read DataFile content differs from stored content.");
    }

    private static void testDataFileDelete(Path root) throws Exception {
        DataFileManager dataFiles = new DataFileManager(
                new DirectoryManager(root.resolve("table")), "document"
        );

        String reference = dataFiles.store(
                "temporary".getBytes(StandardCharsets.UTF_8)
        );

        assertTrue(dataFiles.exists(reference),
                "DataFile should exist before deletion.");

        dataFiles.delete(reference);

        assertTrue(!dataFiles.exists(reference),
                "DataFile still exists after deletion.");

        boolean missingReadRejected = false;
        try {
            dataFiles.read(reference);
        } catch (java.io.IOException expected) {
            missingReadRejected = true;
        }

        assertTrue(missingReadRejected,
                "Reading a deleted DataFile should fail.");
    }

    private static void testDataFileCounterRecovery(Path root)
            throws Exception {
        Path tablePath = root.resolve("table");
        DirectoryManager firstDirectory = new DirectoryManager(tablePath);
        DataFileManager first = new DataFileManager(firstDirectory, "document");

        String firstReference = first.store(new byte[]{1, 2, 3});
        assertEquals("1", firstReference,
                "First DataFile reference should start at one.");

        DataFileManager recovered = new DataFileManager(
                new DirectoryManager(tablePath), "document"
        );

        String secondReference = recovered.store(new byte[]{4, 5, 6});

        assertEquals("2", secondReference,
                "DataFile identifier was reused or not recovered.");
        assertTrue(Arrays.equals(new byte[]{1, 2, 3},
                        recovered.read(firstReference)),
                "Previously stored DataFile was not readable after recovery.");
    }

    // =========================================================
    // SECTION D: RUNTIME CONSTRAINTS & TABLE MANAGER
    // =========================================================

    private static void testPrimaryKeyAutoIncrement(Path root)
            throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, true, false, false);

        long first = fixture.manager.insert(
                values(null, "`one@example.com`", "21")
        );
        long second = fixture.manager.insert(
                values(null, "`two@example.com`", "22")
        );

        assertEquals(0L, first, "First physical record ID should be zero.");
        assertEquals(1L, second, "Second physical record ID should be one.");

        assertEquals("100", fixture.manager.getRecord(first).getValue("id"),
                "First generated primary key should be 100.");
        assertEquals("105", fixture.manager.getRecord(second).getValue("id"),
                "Second generated primary key should be 105.");
    }

    private static void testNotNull(Path root) throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, false, true, false);

        boolean rejected = false;
        try {
            fixture.manager.insert(values("1", null, "20"));
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }

        assertTrue(rejected, "NOT NULL accepted a null value.");

        boolean emptyTextRejected = false;
        try {
            fixture.manager.insert(values("2", "``", "20"));
        } catch (IllegalArgumentException expected) {
            emptyTextRejected = true;
        }

        assertTrue(emptyTextRejected, "NOT NULL accepted empty text.");
        assertEquals(0L, fixture.manager.getRecordCount(),
                "Rejected records should not be stored.");
    }

    private static void testUniqueConstraint(Path root) throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, false, false, true);

        fixture.manager.insert(values("1", "`same@example.com`", "20"));

        boolean duplicateRejected = false;
        try {
            fixture.manager.insert(values("2", "`same@example.com`", "21"));
        } catch (IllegalArgumentException expected) {
            duplicateRejected = true;
        }

        assertTrue(duplicateRejected, "UNIQUE accepted a duplicate email.");
        assertEquals(1L, fixture.manager.getRecordCount(),
                "Duplicate row should not be stored.");
    }

    private static void testCompositeUniqueConstraint(Path root)
            throws Exception {
        Path tablePath = root.resolve("table");
        DirectoryManager directory = new DirectoryManager(tablePath);
        List<ColumnTemplates> columns = runtimeColumns();

        TableStorage storage = new TableStorage(directory, columns);
        TableIndexManager indexes = new TableIndexManager(directory);
        ConstraintManager constraints = new ConstraintManager(indexes);
        constraints.addCompositeUniqueConstraint(
                Arrays.asList("first_name", "last_name")
        );

        TableManager manager = new TableManager(
                "people", storage, constraints, indexes
        );

        manager.insert(personValues("1", "`Ada`", "`Lovelace`"));
        manager.insert(personValues("2", "`Grace`", "`Hopper`"));

        boolean duplicateRejected = false;
        try {
            manager.insert(personValues("3", "`Ada`", "`Lovelace`"));
        } catch (IllegalArgumentException expected) {
            duplicateRejected = true;
        }

        assertTrue(duplicateRejected,
                "Composite UNIQUE accepted an identical combination.");
        assertEquals(2L, manager.getRecordCount(),
                "Composite duplicate changed stored record count.");
    }

    private static void testCheckConstraint(Path root) throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, false, false, false);

        fixture.constraints.addCheckConstraint(
                "age",
                row -> {
                    String age = row.get("age");
                    return age != null && Integer.parseInt(age) >= 18;
                }
        );

        boolean rejected = false;
        try {
            fixture.manager.insert(
                    values("1", "`adult@example.com`", "17")
            );
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }

        assertTrue(rejected, "CHECK accepted age below 18.");

        fixture.manager.insert(values("2", "`valid@example.com`", "18"));
        assertEquals(1L, fixture.manager.getRecordCount(),
                "Valid CHECK row was not stored.");
    }

    private static void testDuplicateInsertIndexIntegrity(Path root)
            throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, false, false, true);

        long originalId = fixture.manager.insert(
                values("1", "`same@example.com`", "20")
        );

        boolean rejected = false;
        try {
            fixture.manager.insert(
                    values("2", "`same@example.com`", "30")
            );
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }

        assertTrue(rejected, "Duplicate insert was not rejected.");
        assertEquals(1L, fixture.manager.getRecordCount(),
                "Duplicate insert left an unexpected physical record.");

        String indexName = uniqueIndexName("email");
        String uniqueKey = "`same@example.com`".length()
                + ":`same@example.com`";
        Set<Long> matches = fixture.indexes.search(indexName, uniqueKey);

        assertEquals(1L, matches.size(),
                "Unique index contains an unexpected number of entries.");
        assertTrue(matches.contains(originalId),
                "Original unique index association was damaged.");
    }

    // =========================================================
    // SECTION E: CONCURRENCY
    // =========================================================

    private static void testConcurrentInserts(Path root) throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, false, false, false);

        int threadCount = 8;
        int insertsPerThread = 40;
        int expected = threadCount * insertsPerThread;

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);
        AtomicInteger errors = new AtomicInteger();

        for (int t = 0; t < threadCount; t++) {
            final int threadId = t;

            pool.execute(() -> {
                try {
                    start.await();

                    for (int i = 0; i < insertsPerThread; i++) {
                        int id = threadId * insertsPerThread + i;
                        fixture.manager.insert(
                                values(Integer.toString(id),
                                        "`user" + id + "@example.com`",
                                        "25")
                        );
                    }
                } catch (Throwable error) {
                    error.printStackTrace();
                    errors.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS),
                "Concurrent insert test timed out.");

        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS),
                "Executor did not shut down.");

        assertEquals(0L, errors.get(),
                "One or more concurrent inserts failed.");
        assertEquals(expected, fixture.manager.getRecordCount(),
                "Final record count differs from successful insert count.");
    }

    private static void testConcurrentUniqueRace(Path root) throws Exception {
        RuntimeFixture fixture = runtimeFixture(root, false, false, true);

        int threadCount = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger unexpected = new AtomicInteger();

        for (int i = 0; i < threadCount; i++) {
            final int id = i;

            pool.execute(() -> {
                try {
                    start.await();
                    fixture.manager.insert(
                            values(Integer.toString(id),
                                    "`race@example.com`", "25")
                    );
                    successes.incrementAndGet();
                } catch (IllegalArgumentException expected) {
                    rejected.incrementAndGet();
                } catch (Throwable error) {
                    error.printStackTrace();
                    unexpected.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS),
                "Concurrent UNIQUE race timed out.");

        pool.shutdown();
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS),
                "Executor did not shut down.");

        assertEquals(1L, successes.get(),
                "Exactly one duplicate-key insert should succeed.");
        assertEquals(threadCount - 1, rejected.get(),
                "All other duplicate-key inserts should be rejected.");
        assertEquals(0L, unexpected.get(),
                "Unexpected exception occurred during UNIQUE race.");
        assertEquals(1L, fixture.manager.getRecordCount(),
                "UNIQUE race stored an incorrect number of records.");
    }

    // =========================================================
    // FIXTURES & ASSERTIONS
    // =========================================================

    private static final class RuntimeFixture {
        final TableManager manager;
        final ConstraintManager constraints;
        final TableIndexManager indexes;

        RuntimeFixture(
                TableManager manager,
                ConstraintManager constraints,
                TableIndexManager indexes
        ) {
            this.manager = manager;
            this.constraints = constraints;
            this.indexes = indexes;
        }
    }

    private static RuntimeFixture runtimeFixture(
            Path root,
            boolean primaryKey,
            boolean notNull,
            boolean uniqueEmail
    ) throws Exception {
        DirectoryManager directory =
                new DirectoryManager(root.resolve("table"));

        TableStorage storage = new TableStorage(directory, runtimeColumns());
        TableIndexManager indexes = new TableIndexManager(directory);
        ConstraintManager constraints = new ConstraintManager(indexes);

        if (primaryKey) {
            constraints.addPrimaryKeyConstraint("id", 100, 5);
        }

        if (notNull) {
            constraints.addNotNullConstraint("email");
        }

        if (uniqueEmail) {
            constraints.addUniqueConstraint("email");
        }

        return new RuntimeFixture(
                new TableManager("runtime_test", storage, constraints, indexes),
                constraints,
                indexes
        );
    }

    private static String uniqueIndexName(String columnName)
            throws NoSuchAlgorithmException {
        String normalized = columnName.toLowerCase(
                java.util.Locale.ROOT
        );
        String source = "unique:" + normalized.length() + ":" + normalized;
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8));

        StringBuilder result = new StringBuilder("constraint_");
        for (int i = 0; i < 16; i++) {
            result.append(String.format(
                    java.util.Locale.ROOT, "%02x", hash[i] & 0xFF
            ));
        }
        return result.toString();
    }

    private static List<ColumnTemplates> numericColumns()
            throws Exception {
        return Arrays.asList(
                new ColumnTemplates(
                        "id",
                        DataTypeTemplates.loadDataTypeFromMetaData("Numeric(10)")
                ),
                new ColumnTemplates(
                        "score",
                        DataTypeTemplates.loadDataTypeFromMetaData("Numeric(10)")
                )
        );
    }

    private static List<ColumnTemplates> runtimeColumns()
            throws Exception {
        return Arrays.asList(
                new ColumnTemplates(
                        "id",
                        DataTypeTemplates.loadDataTypeFromMetaData("Numeric(10)")
                ),
                new ColumnTemplates(
                        "email",
                        DataTypeTemplates.loadDataTypeFromMetaData("Text(50)")
                ),
                new ColumnTemplates(
                        "age",
                        DataTypeTemplates.loadDataTypeFromMetaData("Numeric(10)")
                ),
                new ColumnTemplates(
                        "first_name",
                        DataTypeTemplates.loadDataTypeFromMetaData("Text(50)")
                ),
                new ColumnTemplates(
                        "last_name",
                        DataTypeTemplates.loadDataTypeFromMetaData("Text(50)")
                )
        );
    }

    private static DatabaseRecord record(String id, String score) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("score", score);
        return new DatabaseRecord(values);
    }

    private static Map<String, String> values(
            String id,
            String email,
            String age
    ) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("email", email);
        values.put("age", age);
        values.put("first_name", "`Test`");
        values.put("last_name", "`User`");
        return values;
    }

    private static Map<String, String> personValues(
            String id,
            String firstName,
            String lastName
    ) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("id", id);
        values.put("email", "`" + id + "@example.com`");
        values.put("age", "30");
        values.put("first_name", firstName);
        values.put("last_name", lastName);
        return values;
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(
            long expected,
            long actual,
            String message
    ) {
        if (expected != actual) {
            throw new AssertionError(
                    message + " Expected: " + expected + ", actual: " + actual
            );
        }
    }

    private static void assertEquals(
            String expected,
            String actual,
            String message
    ) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                    message + " Expected: " + expected + ", actual: " + actual
            );
        }
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted((left, right) -> right.compareTo(left))
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception error) {
                            throw new RuntimeException(error);
                        }
                    });
        }
    }
}