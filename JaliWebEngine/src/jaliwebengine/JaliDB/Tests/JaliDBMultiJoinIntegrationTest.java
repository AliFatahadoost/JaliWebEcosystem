package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public final class JaliDBMultiJoinIntegrationTest {

    private static final String DATABASE =
            "multi_join_integration_db";

    private static int passed = 0;
    private static int failed = 0;

    private static Path temporaryDirectory;

    private static JaliDBMainEngine engine;

    private JaliDBMultiJoinIntegrationTest() {
    }


    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("     JALIDB MULTI-JOIN INTEGRATION TEST");
        System.out.println("==============================================");

        try {

            initializeEngine();
            initializeFixtures();

            run(
                    "I01 - Three-table INNER JOIN through public API",
                    JaliDBMultiJoinIntegrationTest::testThreeTableInnerJoin
            );

            run(
                    "I02 - Third JOIN references earlier tables with parameter",
                    JaliDBMultiJoinIntegrationTest::testParameterizedThirdJoin
            );

            run(
                    "I03 - LEFT JOIN preserves unmatched accumulated rows",
                    JaliDBMultiJoinIntegrationTest::testLeftJoin
            );

        } finally {

            shutdownEngine();
            deleteTemporaryDirectory();
        }

        printSummary();

        if (failed > 0) {

            throw new AssertionError(
                    failed + " multi-JOIN integration tests failed."
            );
        }

        System.out.println();
        System.out.println(
                "JALIDB MULTI-JOIN INTEGRATION TEST IS GREEN!"
        );
    }


    // ==================================================
    // INITIALIZATION
    // ==================================================

    private static void initializeEngine() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory(
                        "jalidb-multijoin-integration-"
                );

        engine =
                new JaliDBMainEngine(temporaryDirectory);

        engine.initialize();

        engine.createDatabase(DATABASE);

        System.out.println("[SETUP] Temporary storage created.");
        System.out.println("[SETUP] Database initialized.");
    }


    private static void initializeFixtures() throws Exception {

        executeSuccessfully(
                "CREATE TABLE accounts "
                        + "(id Numeric, name Text)"
        );

        executeSuccessfully(
                "CREATE TABLE profiles "
                        + "(account_id Numeric, tier Text)"
        );

        executeSuccessfully(
                "CREATE TABLE events "
                        + "(account_id Numeric, tier Text, code Text)"
        );

        // Accounts

        executeSuccessfully(
                "INSERT INTO accounts (id, name) "
                        + "VALUES (1, `Alice`)"
        );

        executeSuccessfully(
                "INSERT INTO accounts (id, name) "
                        + "VALUES (2, `Bob`)"
        );

        executeSuccessfully(
                "INSERT INTO accounts (id, name) "
                        + "VALUES (3, `Cara`)"
        );

        // Profiles

        executeSuccessfully(
                "INSERT INTO profiles (account_id, tier) "
                        + "VALUES (1, `gold`)"
        );

        executeSuccessfully(
                "INSERT INTO profiles (account_id, tier) "
                        + "VALUES (2, `silver`)"
        );

        executeSuccessfully(
                "INSERT INTO profiles (account_id, tier) "
                        + "VALUES (3, `bronze`)"
        );

        // Events

        executeSuccessfully(
                "INSERT INTO events (account_id, tier, code) "
                        + "VALUES (1, `gold`, `EV1`)"
        );

        executeSuccessfully(
                "INSERT INTO events (account_id, tier, code) "
                        + "VALUES (2, `bronze`, `EV2`)"
        );

        executeSuccessfully(
                "INSERT INTO events (account_id, tier, code) "
                        + "VALUES (3, `bronze`, `EV3`)"
        );

        System.out.println("[FIXTURE] Accounts: 3");
        System.out.println("[FIXTURE] Profiles: 3");
        System.out.println("[FIXTURE] Events: 3");
    }


    // ==================================================
    // I01 - THREE-TABLE INNER JOIN
    // ==================================================

    private static void testThreeTableInnerJoin()
            throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT a.id, a.name, p.tier, e.code "
                        + "FROM accounts a "
                        + "INNER JOIN profiles p "
                        + "ON a.id = p.account_id "
                        + "INNER JOIN events e "
                        + "ON a.id = e.account_id"
                );

        assertEquals(
                3,
                result.getReturnedRowCount(),
                "Expected three matching three-table JOIN rows."
        );

        assertRow(
                result,
                "a.id", "1",
                "a.name", "`Alice`",
                "p.tier", "`gold`",
                "e.code", "`EV1`"
        );

        assertRow(
                result,
                "a.id", "2",
                "a.name", "`Bob`",
                "p.tier", "`silver`",
                "e.code", "`EV2`"
        );

        assertRow(
                result,
                "a.id", "3",
                "a.name", "`Cara`",
                "p.tier", "`bronze`",
                "e.code", "`EV3`"
        );
    }


    // ==================================================
    // I02 - THIRD JOIN REFERENCES EARLIER TABLES
    // ==================================================

    private static void testParameterizedThirdJoin()
            throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT a.id, p.tier, e.code "
                        + "FROM accounts a "
                        + "INNER JOIN profiles p "
                        + "ON a.id = p.account_id "
                        + "INNER JOIN events e "
                        + "ON a.id = e.account_id "
                        + "AND p.tier = e.tier "
                        + "AND e.code = ?",
                        "EV3"
                );

        assertEquals(
                1,
                result.getReturnedRowCount(),
                "Expected exactly one parameter-matching row."
        );

        assertRow(
                result,
                "a.id", "3",
                "p.tier", "`bronze`",
                "e.code", "`EV3`"
        );
    }


    // ==================================================
    // I03 - LEFT JOIN
    // ==================================================

    private static void testLeftJoin()
            throws Exception {

        InstructionExecutionResult result =
                executeSuccessfully(
                        "SELECT a.id, a.name, p.tier, e.code "
                        + "FROM accounts a "
                        + "INNER JOIN profiles p "
                        + "ON a.id = p.account_id "
                        + "LEFT JOIN events e "
                        + "ON a.id = e.account_id "
                        + "AND p.tier = e.tier"
                );

        assertEquals(
                3,
                result.getReturnedRowCount(),
                "LEFT JOIN should preserve all three accounts, "
                        + "including the unmatched account."
        );

        assertRow(
                result,
                "a.id", "1",
                "e.code", "`EV1`"
        );

        assertRow(
                result,
                "a.id", "3",
                "e.code", "`EV3`"
        );

        assertRow(
                result,
                "a.id", "2",
                "e.code", null
        );
    }


    // ==================================================
    // QUERY EXECUTION
    // ==================================================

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

        assertSuccessful(result);

        return result;
    }


    private static void assertSuccessful(
            InstructionExecutionResult result
    ) {

        if (result == null) {

            throw new AssertionError(
                    "Execution result cannot be null."
            );
        }

        if (!result.isSuccessful()) {

            throw new AssertionError(
                    "SQL execution failed: " + result.getMessage()
            );
        }
    }


    // ==================================================
    // RESULT ASSERTIONS
    // ==================================================

    private static void assertRow(
            InstructionExecutionResult result,
            String... expectedValues
    ) {

        if (expectedValues.length % 2 != 0) {

            throw new IllegalArgumentException(
                    "Expected values must be supplied as column/value pairs."
            );
        }

        for (DatabaseRecord record : result.getRows()) {

            boolean matches = true;

            for (int i = 0; i < expectedValues.length; i += 2) {

                String column = expectedValues[i];

                String expected = expectedValues[i + 1];

                if (!record.containsColumn(column)) {
                    matches = false;
                    break;
                }

                String actual = record.getValue(column);

                if (expected == null
                        ? actual != null
                        : !expected.equals(actual)) {

                    matches = false;
                    break;
                }
            }

            if (matches) {
                return;
            }
        }

        StringBuilder message =
                new StringBuilder(
                        "Expected result row not found: "
                );

        for (int i = 0; i < expectedValues.length; i += 2) {

            message.append(expectedValues[i])
                    .append("=")
                    .append(expectedValues[i + 1])
                    .append(" ");
        }

        throw new AssertionError(message.toString());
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


    // ==================================================
    // TEST RUNNER
    // ==================================================

    @FunctionalInterface
    private interface TestAction {
        void execute() throws Exception;
    }


    private static void run(
            String name,
            TestAction action
    ) {

        try {

            action.execute();

            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            failed++;

            System.out.println("[FAIL] " + name);

            System.out.println(
                    "       "
                            + exception.getClass().getSimpleName()
                            + ": "
                            + exception.getMessage()
            );

            exception.printStackTrace(System.out);
        }
    }


    // ==================================================
    // CLEANUP
    // ==================================================

    private static void shutdownEngine() {

        if (engine != null && engine.isInitialized()) {

            try {

                engine.shutdown();

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP ERROR] "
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


    // ==================================================
    // SUMMARY
    // ==================================================

    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("     MULTI-JOIN INTEGRATION TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println("==============================================");
    }
}