package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class JaliDBConstraintManagerBatchTest {

    private static Path temporaryDirectory;

    private static int passed;
    private static int failed;

    private JaliDBConstraintManagerBatchTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("     JALIDB CONSTRAINT MANAGER BATCH TEST");
        System.out.println("==============================================");

        try {

            temporaryDirectory =
                    Files.createTempDirectory("jalidb-constraint-batch-");

            runTest("C01 - Batch insertion with one UNIQUE constraint",
                    JaliDBConstraintManagerBatchTest::testSingleUniqueBatch);

            runTest("C02 - Batch insertion with multiple UNIQUE constraints",
                    JaliDBConstraintManagerBatchTest::testMultipleUniqueBatch);

            runTest("C03 - Duplicate unique values inside batch rejected",
                    JaliDBConstraintManagerBatchTest::testDuplicateInsideBatch);

            runTest("C04 - Existing unique values rejected",
                    JaliDBConstraintManagerBatchTest::testExistingDuplicate);

            runTest("C05 - Earlier index batch rolled back after later failure",
                    JaliDBConstraintManagerBatchTest::testCrossIndexRollback);

            runTest("C06 - NULL values excluded from UNIQUE indexes",
                    JaliDBConstraintManagerBatchTest::testNullValues);

            runTest("C07 - Invalid records rejected before index changes",
                    JaliDBConstraintManagerBatchTest::testInvalidRecords);

            runTest("C08 - Composite UNIQUE constraint batch",
                    JaliDBConstraintManagerBatchTest::testCompositeUnique);

            runTest("C09 - Duplicate record IDs rejected",
                    JaliDBConstraintManagerBatchTest::testDuplicateRecordIds);

            runTest("C10 - Mismatched batch sizes rejected",
                    JaliDBConstraintManagerBatchTest::testMismatchedSizes);

            runTest("C11 - Empty and null batch handling",
                    JaliDBConstraintManagerBatchTest::testEmptyAndNull);

            runTest("C12 - Single-record indexing remains compatible",
                    JaliDBConstraintManagerBatchTest::testSingleRecordCompatibility);

        } finally {

            cleanup();
        }

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    "ConstraintManager batch tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB CONSTRAINT MANAGER BATCH TEST IS GREEN!");
    }

    // ---------------------------------------------------------
    // FIXTURE
    // ---------------------------------------------------------

    private static final class Fixture {

        private final TableIndexManager indexes;
        private final ConstraintManager constraints;

        private Fixture(String name) throws Exception {

            Path path = temporaryDirectory.resolve(name);

            DirectoryManager directory =
                    new DirectoryManager(path);

            indexes = new TableIndexManager(directory);

            constraints = new ConstraintManager(indexes);
        }
    }

    private static Map<String, String> record(
            String email,
            String username
    ) {

        Map<String, String> values = new LinkedHashMap<>();

        values.put("email", email);
        values.put("username", username);

        return values;
    }

    private static List<Map<String, String>> records(
            Map<String, String>... values
    ) {

        return new ArrayList<>(List.of(values));
    }

    private static List<Long> ids(Long... values) {

        return new ArrayList<>(List.of(values));
    }

    /*
     * Reproduces ConstraintManager's deterministic UNIQUE
     * index naming so tests can inspect the underlying indexes.
     */
    private static String uniqueIndexName(
            String... columns
    ) throws Exception {

        StringBuilder source = new StringBuilder("unique:");

        for (String column : columns) {

            String normalized = column.toLowerCase(
                    java.util.Locale.ROOT
            );

            source.append(normalized.length())
                    .append(':')
                    .append(normalized);
        }

        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(source.toString().getBytes(StandardCharsets.UTF_8));

        StringBuilder result = new StringBuilder("constraint_");

        for (int i = 0; i < 16; i++) {

            result.append(
                    String.format(
                            java.util.Locale.ROOT,
                            "%02x",
                            hash[i] & 0xFF
                    )
            );
        }

        return result.toString();
    }

    private static String compositeKey(String... values) {

        StringBuilder key = new StringBuilder();

        for (String value : values) {

            key.append(value.length())
                    .append(':')
                    .append(value);
        }

        return key.toString();
    }

    // ---------------------------------------------------------
    // TESTS
    // ---------------------------------------------------------

    private static void testSingleUniqueBatch() throws Exception {

        Fixture fixture = new Fixture("single-unique");

        fixture.constraints.addUniqueConstraint("email");

        fixture.constraints.indexInsertedRecords(
                records(
                        record("alice@example.com", "alice"),
                        record("bob@example.com", "bob"),
                        record("carol@example.com", "carol")
                ),
                ids(1L, 2L, 3L)
        );

        String index = uniqueIndexName("email");

        assertEquals(
                Set.of(1L),
                fixture.indexes.search(
                        index,
                        compositeKey("alice@example.com")
                ),
                "Incorrect Alice index entry."
        );

        assertEquals(
                Set.of(2L),
                fixture.indexes.search(
                        index,
                        compositeKey("bob@example.com")
                ),
                "Incorrect Bob index entry."
        );

        assertEquals(
                3L,
                fixture.indexes.getIndexSize(index),
                "Incorrect UNIQUE index size."
        );
    }

    private static void testMultipleUniqueBatch() throws Exception {

        Fixture fixture = new Fixture("multiple-unique");

        fixture.constraints.addUniqueConstraint("email");
        fixture.constraints.addUniqueConstraint("username");

        fixture.constraints.indexInsertedRecords(
                records(
                        record("alice@example.com", "alice"),
                        record("bob@example.com", "bob"),
                        record("carol@example.com", "carol")
                ),
                ids(1L, 2L, 3L)
        );

        String emailIndex = uniqueIndexName("email");
        String usernameIndex = uniqueIndexName("username");

        assertEquals(
                3L,
                fixture.indexes.getIndexSize(emailIndex),
                "Incorrect email index size."
        );

        assertEquals(
                3L,
                fixture.indexes.getIndexSize(usernameIndex),
                "Incorrect username index size."
        );

        assertEquals(
                Set.of(2L),
                fixture.indexes.search(
                        usernameIndex,
                        compositeKey("bob")
                ),
                "Incorrect username index entry."
        );
    }

    private static void testDuplicateInsideBatch() throws Exception {

        Fixture fixture = new Fixture("duplicate-inside");

        fixture.constraints.addUniqueConstraint("email");

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        records(
                                record("same@example.com", "first"),
                                record("same@example.com", "second")
                        ),
                        ids(1L, 2L)
                ),
                "Duplicate email values should be rejected."
        );

        assertEquals(
                0L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Rejected batch left partial index entries."
        );
    }

    private static void testExistingDuplicate() throws Exception {

        Fixture fixture = new Fixture("existing-duplicate");

        fixture.constraints.addUniqueConstraint("email");

        fixture.constraints.indexInsertedRecord(
                record("existing@example.com", "existing"),
                1L
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        records(
                                record("new@example.com", "new"),
                                record("existing@example.com", "duplicate")
                        ),
                        ids(2L, 3L)
                ),
                "Existing unique email should be rejected."
        );

        assertEquals(
                1L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Existing index was unexpectedly modified."
        );
    }

    private static void testCrossIndexRollback() throws Exception {

        Fixture fixture = new Fixture("cross-index-rollback");

        fixture.constraints.addUniqueConstraint("email");
        fixture.constraints.addUniqueConstraint("username");

        /*
         * Seed an existing record in both UNIQUE indexes.
         */
        fixture.constraints.indexInsertedRecord(
                record("seed@example.com", "taken"),
                100L
        );

        String emailIndex = uniqueIndexName("email");
        String usernameIndex = uniqueIndexName("username");

        /*
         * The new email entries are valid.
         * The username batch conflicts with the seeded record.
         *
         * The email batch must be rolled back.
         */
        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        records(
                                record("new-a@example.com", "free-a"),
                                record("new-b@example.com", "taken")
                        ),
                        ids(101L, 102L)
                ),
                "Second UNIQUE index should reject the batch."
        );

        assertEquals(
                1L,
                fixture.indexes.getIndexSize(emailIndex),
                "Earlier successful index batch was not rolled back."
        );

        assertEquals(
                1L,
                fixture.indexes.getIndexSize(usernameIndex),
                "Failed index batch modified existing entries."
        );

        assertEquals(
                Set.of(100L),
                fixture.indexes.search(
                        emailIndex,
                        compositeKey("seed@example.com")
                ),
                "Seed email association was lost."
        );

        assertEquals(
                Set.of(100L),
                fixture.indexes.search(
                        usernameIndex,
                        compositeKey("taken")
                ),
                "Seed username association was lost."
        );
    }

    private static void testNullValues() throws Exception {

        Fixture fixture = new Fixture("null-values");

        fixture.constraints.addUniqueConstraint("email");

        fixture.constraints.indexInsertedRecords(
                records(
                        record(null, "first"),
                        record(null, "second"),
                        record("valid@example.com", "third")
                ),
                ids(1L, 2L, 3L)
        );

        assertEquals(
                1L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "NULL values should not be added to UNIQUE indexes."
        );

        assertEquals(
                Set.of(3L),
                fixture.indexes.search(
                        uniqueIndexName("email"),
                        compositeKey("valid@example.com")
                ),
                "Valid non-NULL entry was not indexed."
        );
    }

    private static void testInvalidRecords() throws Exception {

        Fixture fixture = new Fixture("invalid-records");

        fixture.constraints.addUniqueConstraint("email");
        fixture.constraints.addNotNullConstraint("username");

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        records(
                                record("valid@example.com", "valid"),
                                record("invalid@example.com", null)
                        ),
                        ids(1L, 2L)
                ),
                "Invalid NOT NULL value should reject the batch."
        );

        assertEquals(
                0L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Validation failure left index entries behind."
        );
    }

    private static void testCompositeUnique() throws Exception {

        Fixture fixture = new Fixture("composite-unique");

        fixture.constraints.addCompositeUniqueConstraint(
                List.of("first_name", "last_name")
        );

        Map<String, String> first = new LinkedHashMap<>();
        first.put("first_name", "John");
        first.put("last_name", "Smith");

        Map<String, String> second = new LinkedHashMap<>();
        second.put("first_name", "John");
        second.put("last_name", "Jones");

        fixture.constraints.indexInsertedRecords(
                List.of(first, second),
                ids(1L, 2L)
        );

        String index = uniqueIndexName(
                "first_name",
                "last_name"
        );

        assertEquals(
                Set.of(1L),
                fixture.indexes.search(
                        index,
                        compositeKey("John", "Smith")
                ),
                "First composite key was not indexed."
        );

        assertEquals(
                Set.of(2L),
                fixture.indexes.search(
                        index,
                        compositeKey("John", "Jones")
                ),
                "Second composite key was not indexed."
        );

        assertEquals(
                2L,
                fixture.indexes.getIndexSize(index),
                "Incorrect composite index size."
        );
    }

    private static void testDuplicateRecordIds() throws Exception {

        Fixture fixture = new Fixture("duplicate-record-ids");

        fixture.constraints.addUniqueConstraint("email");

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        records(
                                record("a@example.com", "a"),
                                record("b@example.com", "b")
                        ),
                        ids(1L, 1L)
                ),
                "Duplicate record IDs should be rejected."
        );

        assertEquals(
                0L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Duplicate IDs modified the index."
        );
    }

    private static void testMismatchedSizes() throws Exception {

        Fixture fixture = new Fixture("mismatched-sizes");

        fixture.constraints.addUniqueConstraint("email");

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        records(
                                record("a@example.com", "a"),
                                record("b@example.com", "b")
                        ),
                        ids(1L)
                ),
                "Mismatched batch sizes should be rejected."
        );

        assertEquals(
                0L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Mismatched batch modified the index."
        );
    }

    private static void testEmptyAndNull() throws Exception {

        Fixture fixture = new Fixture("empty-null");

        fixture.constraints.addUniqueConstraint("email");

        fixture.constraints.indexInsertedRecords(
                List.of(),
                List.of()
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        null,
                        List.of()
                ),
                "Null records list should be rejected."
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> fixture.constraints.indexInsertedRecords(
                        List.of(),
                        null
                ),
                "Null record IDs list should be rejected."
        );

        assertEquals(
                0L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Empty or null batch modified the index."
        );
    }

    private static void testSingleRecordCompatibility()
            throws Exception {

        Fixture fixture = new Fixture("single-compatibility");

        fixture.constraints.addUniqueConstraint("email");

        fixture.constraints.indexInsertedRecord(
                record("single@example.com", "single"),
                1L
        );

        assertEquals(
                Set.of(1L),
                fixture.indexes.search(
                        uniqueIndexName("email"),
                        compositeKey("single@example.com")
                ),
                "Existing single-record indexing changed behaviour."
        );

        fixture.constraints.indexInsertedRecords(
                records(
                        record("batch@example.com", "batch")
                ),
                ids(2L)
        );

        assertEquals(
                2L,
                fixture.indexes.getIndexSize(
                        uniqueIndexName("email")
                ),
                "Single and batch indexing did not coexist correctly."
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
        System.out.println("              TEST SUMMARY");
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