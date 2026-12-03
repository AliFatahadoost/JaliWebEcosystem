package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.stream.Stream;

public final class JaliDBIndexedSelectIntegrationTest {

    private static final String DATABASE = "indexed_select_test_db";
    private static final String TABLE = "indexed_records";

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private static int passed;
    private static int failed;

    private JaliDBIndexedSelectIntegrationTest() {
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("================================================");
        System.out.println("       JALIDB INDEXED SELECT INTEGRATION TEST");
        System.out.println("================================================");

        try {

            initialize();

            runTest(
                    "IS01 - Indexed UNIQUE literal lookup",
                    JaliDBIndexedSelectIntegrationTest::testLiteralLookup
            );

            runTest(
                    "IS02 - Parameterized UNIQUE lookup",
                    JaliDBIndexedSelectIntegrationTest::testParameterizedLookup
            );

            runTest(
                    "IS03 - Multiple indexed predicates with AND",
                    JaliDBIndexedSelectIntegrationTest::testMultipleIndexedPredicates
            );

            runTest(
                    "IS04 - Indexed lookup with residual WHERE filter",
                    JaliDBIndexedSelectIntegrationTest::testResidualFilter
            );

            runTest(
                    "IS05 - OR expression uses full scan correctly",
                    JaliDBIndexedSelectIntegrationTest::testOrExpression
            );

            runTest(
                    "IS06 - Missing indexed value returns zero rows",
                    JaliDBIndexedSelectIntegrationTest::testMissingValue
            );

            runTest(
                    "IS07 - Soft-deleted indexed record is excluded",
                    JaliDBIndexedSelectIntegrationTest::testSoftDeletedRecord
            );

        } finally {

            shutdownEngine();
            deleteTemporaryDirectory();
        }

        printSummary();

        if (failed > 0) {

            throw new AssertionError(
                    "Indexed SELECT integration tests failed: " + failed
            );
        }

        System.out.println();
        System.out.println("JALIDB INDEXED SELECT PIPELINE IS GREEN!");
    }

    // ========================================================
    // INITIALIZATION
    // ========================================================

    private static void initialize() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-indexed-select-");

        engine = new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE);

        executeSuccessfully(
                "CREATE TABLE " + TABLE
                        + " ("
                        + "id Numeric, "
                        + "email Text UNIQUE, "
                        + "code Text UNIQUE, "
                        + "category Text, "
                        + "score Numeric"
                        + ")"
        );

        executeSuccessfully(
                "INSERT INTO " + TABLE
                        + " (id, email, code, category, score) "
                        + "VALUES "
                        + "(1, `alpha@example.com`, `A001`, `red`, 10), "
                        + "(2, `beta@example.com`, `B002`, `blue`, 20), "
                        + "(3, `gamma@example.com`, `C003`, `green`, 30), "
                        + "(4, `delta@example.com`, `D004`, `blue`, 40)"
        );

        System.out.println("[SETUP] Temporary database initialized.");
        System.out.println("[SETUP] Four test records inserted.");
        System.out.println("[SETUP] UNIQUE indexes created.");
    }

    // ========================================================
    // IS01 - LITERAL INDEXED LOOKUP
    // ========================================================

    private static void testLiteralLookup() throws Exception {

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `alpha@example.com`"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE (email = `alpha@example.com`)"
                                + " OR id = -999"
                );

        assertSameRows(
                indexed,
                fullScan,
                "Literal UNIQUE lookup differs from full scan."
        );

        assertRowIds(
                indexed,
                List.of("1"),
                "Incorrect indexed literal lookup result."
        );
    }

    // ========================================================
    // IS02 - PARAMETERIZED INDEXED LOOKUP
    // ========================================================

    private static void testParameterizedLookup() throws Exception {

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = ?",
                        "beta@example.com"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE (email = `beta@example.com`)"
                                + " OR id = -999"
                );

        assertSameRows(
                indexed,
                fullScan,
                "Parameterized UNIQUE lookup differs from full scan."
        );

        assertRowIds(
                indexed,
                List.of("2"),
                "Incorrect parameterized UNIQUE lookup result."
        );
    }

    // ========================================================
    // IS03 - MULTIPLE INDEXED PREDICATES
    // ========================================================

    private static void testMultipleIndexedPredicates()
            throws Exception {

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `gamma@example.com`"
                                + " AND code = `C003`"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE ("
                                + "email = `gamma@example.com`"
                                + " AND code = `C003`"
                                + ") OR id = -999"
                );

        assertSameRows(
                indexed,
                fullScan,
                "Multiple-index intersection differs from full scan."
        );

        assertRowIds(
                indexed,
                List.of("3"),
                "Incorrect result from multiple indexed predicates."
        );
    }

    // ========================================================
    // IS04 - INDEXED LOOKUP WITH RESIDUAL FILTER
    // ========================================================

    private static void testResidualFilter() throws Exception {

        /*
         * The email predicate can use a UNIQUE index.
         *
         * The category predicate is not indexed.
         * The complete WHERE expression must still be evaluated
         * after retrieving the index candidate.
         */

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `alpha@example.com`"
                                + " AND category = `blue`"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE ("
                                + "email = `alpha@example.com`"
                                + " AND category = `blue`"
                                + ") OR id = -999"
                );

        assertSameRows(
                indexed,
                fullScan,
                "Residual WHERE evaluation differs from full scan."
        );

        assertRowIds(
                indexed,
                List.of(),
                "Residual WHERE filter should have rejected the candidate."
        );
    }

    // ========================================================
    // IS05 - OR EXPRESSION
    // ========================================================

    private static void testOrExpression() throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `alpha@example.com`"
                                + " OR email = `gamma@example.com`"
                );

        assertRowIds(
                result,
                List.of("1", "3"),
                "OR expression returned incorrect rows."
        );
    }

    // ========================================================
    // IS06 - MISSING INDEXED VALUE
    // ========================================================

    private static void testMissingValue() throws Exception {

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `missing@example.com`"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE (email = `missing@example.com`)"
                                + " OR id = -999"
                );

        assertSameRows(
                indexed,
                fullScan,
                "Missing-value indexed lookup differs from full scan."
        );

        assertEquals(
                0,
                indexed.getReturnedRowCount(),
                "Missing UNIQUE value should return zero rows."
        );
    }

    // ========================================================
    // IS07 - SOFT-DELETED INDEXED RECORD
    // ========================================================

    private static void testSoftDeletedRecord() throws Exception {

        final long deletedRecordId = 1;

        executeOnTable(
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

        InstructionExecutionResult indexed =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `beta@example.com`"
                );

        InstructionExecutionResult fullScan =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE (email = `beta@example.com`)"
                                + " OR id = -999"
                );

        assertSameRows(
                indexed,
                fullScan,
                "Soft-delete handling differs between indexed and full scan."
        );

        assertEquals(
                0,
                indexed.getReturnedRowCount(),
                "Soft-deleted indexed record must not be returned."
        );

        /*
         * Other indexed records must remain accessible.
         */
        InstructionExecutionResult activeLookup =
                executeSuccessfully(
                        "SELECT id FROM " + TABLE
                                + " WHERE email = `alpha@example.com`"
                );

        assertRowIds(
                activeLookup,
                List.of("1"),
                "An unrelated indexed record became inaccessible."
        );
    }

    // ========================================================
    // SQL HELPERS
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
    // TABLE RUNTIME HELPERS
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

    // ========================================================
    // RESULT ASSERTIONS
    // ========================================================

    private static void assertSameRows(
            InstructionExecutionResult first,
            InstructionExecutionResult second,
            String message
    ) {

        List<String> firstIds = extractIds(first);
        List<String> secondIds = extractIds(second);

        assertEquals(
                secondIds,
                firstIds,
                message
        );
    }

    private static void assertRowIds(
            InstructionExecutionResult result,
            List<String> expectedIds,
            String message
    ) {

        List<String> actualIds = extractIds(result);

        assertEquals(
                expectedIds,
                actualIds,
                message
        );
    }

    private static List<String> extractIds(
            InstructionExecutionResult result
    ) {

        List<String> ids = new ArrayList<>();

        for (DatabaseRecord record : result.getRows()) {

            ids.add(
                    record.getValue("id")
            );
        }

        return ids;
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
                        "[CLEANUP WARNING] "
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
        System.out.println("        INDEXED SELECT TEST SUMMARY");
        System.out.println("================================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println("================================================");
    }
}