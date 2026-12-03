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

public final class JaliDBIndexMutationIntegrationTest {

    private static final String DATABASE = "index_mutation_test_db";
    private static final String TABLE = "records";

    private static final String ORIGINAL_EMAIL =
            "original@example.com";

    private static final String UPDATED_EMAIL =
            "updated@example.com";

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private static int passed;
    private static int failed;

    private JaliDBIndexMutationIntegrationTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("================================================");
        System.out.println("     JALIDB INDEX MUTATION INTEGRATION TEST");
        System.out.println("================================================");

        try {

            initialize();

            runTest(
                    "IM01 - Inserted UNIQUE value is indexed",
                    JaliDBIndexMutationIntegrationTest::testInitialIndex
            );

            runTest(
                    "IM02 - UPDATE removes old UNIQUE index key",
                    JaliDBIndexMutationIntegrationTest::testOldKeyRemoved
            );

            runTest(
                    "IM03 - UPDATE creates new UNIQUE index key",
                    JaliDBIndexMutationIntegrationTest::testNewKeyCreated
            );

            runTest(
                    "IM04 - Old and new keys remain correct after restart",
                    JaliDBIndexMutationIntegrationTest::testRestartRecovery
            );

            runTest(
                    "IM05 - Soft-deleted record is excluded from indexed lookup",
                    JaliDBIndexMutationIntegrationTest::testSoftDelete
            );

            runTest(
                    "IM06 - Soft-deleted index entry does not return the record",
                    JaliDBIndexMutationIntegrationTest::testDeletedRecordAfterRestart
            );

        } finally {

            shutdownEngine();
            deleteTemporaryDirectory();
        }

        printSummary();

        if (failed > 0) {

            throw new AssertionError(
                    "Index mutation integration tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB INDEX MUTATION PIPELINE IS GREEN!");
    }

    // ========================================================
    // INITIALIZATION
    // ========================================================

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-index-mutation-");

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE);

        executeSuccessfully(
                "CREATE TABLE " + TABLE
                        + " ("
                        + "id Numeric, "
                        + "email Text UNIQUE, "
                        + "name Text"
                        + ")"
        );

        executeSuccessfully(
                "INSERT INTO " + TABLE
                        + " (id, email, name) "
                        + "VALUES "
                        + "(1, `" + ORIGINAL_EMAIL + "`, `IndexTestUser`)"
        );

        System.out.println("[SETUP] Temporary database initialized.");
        System.out.println("[SETUP] UNIQUE email index created.");
        System.out.println("[SETUP] Initial record inserted.");
    }

    // ========================================================
    // IM01 - INITIAL INDEX
    // ========================================================

    private static void testInitialIndex() throws Exception {

        assertIndexedLookup(
                ORIGINAL_EMAIL,
                List.of("1"),
                "Initial inserted value was not found through its index."
        );
    }

    // ========================================================
    // IM02 - OLD KEY REMOVAL
    // ========================================================

    private static void testOldKeyRemoved() throws Exception {

        executeSuccessfully(
                "UPDATE " + TABLE
                        + " SET email = `" + UPDATED_EMAIL + "`"
                        + " WHERE id = 1"
        );

        assertIndexedLookup(
                ORIGINAL_EMAIL,
                List.of(),
                "Old UNIQUE index key still returns the updated record."
        );
    }

    // ========================================================
    // IM03 - NEW KEY CREATION
    // ========================================================

    private static void testNewKeyCreated() throws Exception {

        assertIndexedLookup(
                UPDATED_EMAIL,
                List.of("1"),
                "New UNIQUE index key does not return the updated record."
        );

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT id, email FROM " + TABLE
                                + " WHERE email = `" + UPDATED_EMAIL + "`"
                );

        assertEquals(
                "`" + UPDATED_EMAIL + "`",
                result.getRows().get(0).getValue("email"),
                "Stored email does not match the updated value."
        );
    }

    // ========================================================
    // IM04 - RESTART RECOVERY
    // ========================================================

    private static void testRestartRecovery() throws Exception {

        shutdownEngine();

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        System.out.println("[RESTART] Engine restarted successfully.");

        assertIndexedLookup(
                ORIGINAL_EMAIL,
                List.of(),
                "Old UNIQUE key returned a record after restart."
        );

        assertIndexedLookup(
                UPDATED_EMAIL,
                List.of("1"),
                "Updated UNIQUE key was not recovered after restart."
        );
    }

    // ========================================================
    // IM05 - SOFT DELETE
    // ========================================================

    private static void testSoftDelete() throws Exception {

        executeOnTable(
                manager -> {

                    DatabaseRecord record =
                            manager.getRecord(0);

                    if (record == null) {

                        throw new AssertionError(
                                "Record to soft-delete does not exist."
                        );
                    }

                    Map<String, String> values =
                            new LinkedHashMap<>(record.getValues());

                    values.put(
                            "system_made_is_deleted",
                            "1"
                    );

                    manager.update(
                            0,
                            values
                    );

                    return null;
                }
        );

        assertIndexedLookup(
                UPDATED_EMAIL,
                List.of(),
                "Soft-deleted record was returned by indexed SELECT."
        );
    }

    // ========================================================
    // IM06 - SOFT DELETE AFTER RESTART
    // ========================================================

    private static void testDeletedRecordAfterRestart()
            throws Exception {

        shutdownEngine();

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        System.out.println(
                "[RESTART] Engine restarted after soft deletion."
        );

        assertIndexedLookup(
                UPDATED_EMAIL,
                List.of(),
                "Soft-deleted record returned after restart."
        );

        DatabaseRecord storedRecord =
                getRawRecord(0);

        assertEquals(
                "1",
                storedRecord.getValue("system_made_is_deleted"),
                "Soft-delete marker was not persisted."
        );
    }

    // ========================================================
    // INDEXED LOOKUP VERIFICATION
    // ========================================================

    /**
     * Compares a normal equality lookup against an equivalent
     * full-scan query.
     *
     * The OR condition prevents the current index planner from
     * selecting the equality predicate as an index candidate.
     */
    private static void assertIndexedLookup(
            String email,
            List<String> expectedIds,
            String message
    ) throws Exception {

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `" + email + "`"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE (email = `" + email + "`)"
                                + " OR id = -999"
                );

        List<String> indexedIds =
                extractIds(indexed);

        List<String> fullScanIds =
                extractIds(fullScan);

        assertEquals(
                expectedIds,
                indexedIds,
                message
        );

        assertEquals(
                fullScanIds,
                indexedIds,
                "Indexed lookup differs from full-scan result for: "
                        + email
        );
    }

    private static List<String> extractIds(
            InstructionExecutionResult result
    ) {

        return result.getRows()
                .stream()
                .map(record -> record.getValue("id"))
                .toList();
    }

    // ========================================================
    // SQL EXECUTION
    // ========================================================

    private static InstructionExecutionResult executeSuccessfully(
            String sql,
            String... parameters
    ) throws Exception {

        InstructionExecutionResult result =
                engine.runQuery(
                        DATABASE,
                        sql,
                        parameters
                );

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

        return result;
    }

    // ========================================================
    // TABLE RUNTIME
    // ========================================================

    @FunctionalInterface
    private interface TableOperation<T> {
        T execute(TableManager manager) throws Exception;
    }

    private static <T> T executeOnTable(
            TableOperation<T> operation
    ) throws Exception {

        return engine.getTableRuntimeRegistry().execute(
                engine.getDatabase(DATABASE),
                TABLE,
                operation::execute
        );
    }

    private static DatabaseRecord getRawRecord(
            long recordId
    ) throws Exception {

        return executeOnTable(
                manager -> manager.getRecord(recordId)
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
    // ENGINE SHUTDOWN
    // ========================================================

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

    // ========================================================
    // TEMPORARY DIRECTORY CLEANUP
    // ========================================================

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
        System.out.println("       INDEX MUTATION TEST SUMMARY");
        System.out.println("================================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println("================================================");
    }
}