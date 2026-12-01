package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.Comparator;
import java.util.Objects;

public class JaliDBCompoundJoinTest {

    private static final String DATABASE =
            "compound_join_test";

    private static JaliDBMainEngine engine;

    private static Path storageDirectory;

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {

        JaliDBCompoundJoinTest suite =
                new JaliDBCompoundJoinTest();

        System.out.println();
        System.out.println("==============================================");
        System.out.println("        JALIDB COMPOUND JOIN TEST");
        System.out.println("==============================================");

        try {

            suite.initialize();

            suite.runTest(
                    "C01 - Simple equality JOIN regression",
                    suite::testSimpleEqualityJoin
            );

            suite.runTest(
                    "C02 - Compound AND condition",
                    suite::testAndCondition
            );

            suite.runTest(
                    "C03 - Compound OR condition",
                    suite::testOrCondition
            );

            suite.runTest(
                    "C04 - Parenthesized compound condition",
                    suite::testParenthesizedCondition
            );

            suite.runTest(
                    "C05 - Parameterized ON condition",
                    suite::testParameterizedOn
            );

            suite.runTest(
                    "C06 - Parameterized ON and WHERE together",
                    suite::testParameterizedOnAndWhere
            );

            suite.runTest(
                    "C07 - LEFT JOIN preserves unmatched base records",
                    suite::testLeftJoinPreservation
            );

            suite.runTest(
                    "C08 - RIGHT JOIN preserves unmatched joined records",
                    suite::testRightJoinPreservation
            );

            suite.runTest(
                    "C09 - FULL JOIN preserves both unmatched sides",
                    suite::testFullJoinPreservation
            );

            suite.runTest(
                    "C10 - Failed ON condition does not count as a match",
                    suite::testFailedOnConditionDoesNotMatch
            );

        } catch (Exception exception) {

            failed++;

            System.out.println();
            System.out.println(
                    "[FATAL] Test initialization or execution failed."
            );

            exception.printStackTrace(System.out);

        } finally {

            cleanup();
            printSummary();
        }

        if (failed > 0) {
            throw new AssertionError(
                    failed + " compound JOIN tests failed."
            );
        }
    }

    // =====================================================
    // INITIALIZATION
    // =====================================================

    private void initialize() throws Exception {

        storageDirectory =
                Files.createTempDirectory(
                        "jalidb-compound-join-test-"
                );

        engine =
                new JaliDBMainEngine(storageDirectory);

        engine.initialize();

        /*
         * Create the test database through the actual
         * database-level SQL execution pipeline.
         */
        requireSuccess(
                engine.runQuery(
                        "CREATE DATABASE " + DATABASE
                )
        );

        /*
         * Create tables.
         */
        executeAndRequireSuccess(
                "CREATE TABLE users ("
                        + "id Numeric, "
                        + "name Text, "
                        + "active Numeric"
                        + ")"
        );

        executeAndRequireSuccess(
                "CREATE TABLE profiles ("
                        + "user_id Numeric, "
                        + "name Text, "
                        + "active Numeric"
                        + ")"
        );

        /*
         * Insert users.
         */
        executeAndRequireSuccess(
                "INSERT INTO users (id, name, active) "
                        + "VALUES (1, `Alice`, 1)"
        );

        executeAndRequireSuccess(
                "INSERT INTO users (id, name, active) "
                        + "VALUES (2, `Bob`, 0)"
        );

        executeAndRequireSuccess(
                "INSERT INTO users (id, name, active) "
                        + "VALUES (3, `Carol`, 1)"
        );

        /*
         * Insert profiles.
         */
        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name, active) "
                        + "VALUES (1, `Alpha`, 1)"
        );

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name, active) "
                        + "VALUES (1, `AlphaInactive`, 0)"
        );

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name, active) "
                        + "VALUES (2, `Beta`, 1)"
        );

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name, active) "
                        + "VALUES (4, `Orphan`, 1)"
        );

        System.out.println();
        System.out.println("[FIXTURE] Temporary database initialized.");
        System.out.println("[FIXTURE] Users: 3");
        System.out.println("[FIXTURE] Profiles: 4");
        System.out.println();
    }

    // =====================================================
    // C01 - SIMPLE EQUALITY JOIN
    // =====================================================

    private void testSimpleEqualityJoin() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "INNER JOIN profiles p "
                                + "ON u.id = p.user_id"
                );

        assertRowCount(result, 3);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`AlphaInactive`"
        );

        assertContainsRow(
                result,
                "u.id", "2",
                "p.name", "`Beta`"
        );
    }

    // =====================================================
    // C02 - AND CONDITION
    // =====================================================

    private void testAndCondition() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "INNER JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active"
                );

        assertRowCount(result, 1);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );
    }

    // =====================================================
    // C03 - OR CONDITION
    // =====================================================

    private void testOrCondition() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "INNER JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "OR p.name = `Orphan`"
                );

        /*
         * Three equality matches plus three matches
         * against the Orphan profile.
         */
        assertRowCount(result, 6);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Orphan`"
        );

        assertContainsRow(
                result,
                "u.id", "2",
                "p.name", "`Orphan`"
        );

        assertContainsRow(
                result,
                "u.id", "3",
                "p.name", "`Orphan`"
        );
    }

    // =====================================================
    // C04 - PARENTHESIZED CONDITION
    // =====================================================

    private void testParenthesizedCondition() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "INNER JOIN profiles p "
                                + "ON (u.id = p.user_id "
                                + "AND u.active = p.active) "
                                + "OR p.name = `Orphan`"
                );

        /*
         * One active equality match plus three Orphan matches.
         */
        assertRowCount(result, 4);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );

        assertContainsRow(
                result,
                "u.id", "3",
                "p.name", "`Orphan`"
        );
    }

    // =====================================================
    // C05 - PARAMETERIZED ON
    // =====================================================

    private void testParameterizedOn() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "INNER JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active "
                                + "AND u.active = ?",
                        "1"
                );

        assertRowCount(result, 1);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );
    }

    // =====================================================
    // C06 - PARAMETERIZED ON AND WHERE
    // =====================================================

    private void testParameterizedOnAndWhere()
            throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "INNER JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active "
                                + "AND u.active = ? "
                                + "WHERE p.name = ?",
                        "1",
                        "`Alpha`"
                );

        assertRowCount(result, 1);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );
    }

    // =====================================================
    // C07 - LEFT JOIN PRESERVATION
    // =====================================================

    private void testLeftJoinPreservation()
            throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "LEFT JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active"
                );

        /*
         * Alice matches Alpha.
         * Bob and Carol must remain as unmatched base rows.
         */
        assertRowCount(result, 3);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );

        assertContainsRow(
                result,
                "u.id", "2",
                "p.name", null
        );

        assertContainsRow(
                result,
                "u.id", "3",
                "p.name", null
        );
    }

    // =====================================================
    // C08 - RIGHT JOIN PRESERVATION
    // =====================================================

    private void testRightJoinPreservation()
            throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "RIGHT JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active"
                );

        /*
         * Alpha matches Alice.
         * AlphaInactive, Beta and Orphan must remain.
         */
        assertRowCount(result, 4);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );

        assertContainsRow(
                result,
                "u.id", null,
                "p.name", "`AlphaInactive`"
        );

        assertContainsRow(
                result,
                "u.id", null,
                "p.name", "`Beta`"
        );

        assertContainsRow(
                result,
                "u.id", null,
                "p.name", "`Orphan`"
        );
    }

    // =====================================================
    // C09 - FULL JOIN PRESERVATION
    // =====================================================

    private void testFullJoinPreservation()
            throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "FULL JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active"
                );

        /*
         * One matched pair.
         * Two unmatched users.
         * Three unmatched profiles.
         */
        assertRowCount(result, 6);

        assertContainsRow(
                result,
                "u.id", "1",
                "p.name", "`Alpha`"
        );

        assertContainsRow(
                result,
                "u.id", "2",
                "p.name", null
        );

        assertContainsRow(
                result,
                "u.id", "3",
                "p.name", null
        );

        assertContainsRow(
                result,
                "u.id", null,
                "p.name", "`AlphaInactive`"
        );

        assertContainsRow(
                result,
                "u.id", null,
                "p.name", "`Beta`"
        );

        assertContainsRow(
                result,
                "u.id", null,
                "p.name", "`Orphan`"
        );
    }

    // =====================================================
    // C10 - FAILED ON MUST NOT COUNT AS MATCHED
    // =====================================================

    private void testFailedOnConditionDoesNotMatch()
            throws Exception {

        /*
         * Bob has a profile with the same user_id,
         * but the active values differ.
         *
         * Therefore the ON condition must fail.
         */
        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "LEFT JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active"
                );

        assertRowCount(result, 3);

        assertContainsRow(
                result,
                "u.id", "2",
                "p.name", null
        );

        /*
         * The Beta profile must also remain unmatched
         * when using RIGHT JOIN.
         */
        InstructionExecutionResult rightResult =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                                + "FROM users u "
                                + "RIGHT JOIN profiles p "
                                + "ON u.id = p.user_id "
                                + "AND u.active = p.active"
                );

        assertContainsRow(
                rightResult,
                "u.id", null,
                "p.name", "`Beta`"
        );
    }

    // =====================================================
    // SQL EXECUTION HELPERS
    // =====================================================

    private InstructionExecutionResult executeSql(
            String sql,
            String... parameters
    ) throws Exception {

        return engine.runQuery(
                DATABASE,
                sql,
                parameters
        );
    }

    private InstructionExecutionResult executeAndAssertSuccess(
            String sql,
            String... parameters
    ) throws Exception {

        InstructionExecutionResult result =
                executeSql(sql, parameters);

        requireSuccess(result);

        return result;
    }

    private void executeAndRequireSuccess(
            String sql
    ) throws Exception {

        requireSuccess(
                executeSql(sql)
        );
    }

    private void requireSuccess(
            InstructionExecutionResult result
    ) {

        if (result == null) {
            throw new AssertionError(
                    "JaliDB returned a null execution result."
            );
        }

        if (!result.isSuccessful()) {
            throw new AssertionError(
                    "SQL execution failed: "
                            + result.getMessage()
            );
        }
    }

    // =====================================================
    // ASSERTIONS
    // =====================================================

    private void assertRowCount(
            InstructionExecutionResult result,
            int expected
    ) {

        int actual = result.getReturnedRowCount();

        if (actual != expected) {
            throw new AssertionError(
                    "Expected " + expected
                            + " rows but received " + actual
                            + ". Result: " + result.getMessage()
            );
        }
    }

    private void assertContainsRow(
            InstructionExecutionResult result,
            String firstColumn,
            String firstExpected,
            String secondColumn,
            String secondExpected
    ) {

        for (DatabaseRecord record : result.getRows()) {

            String firstActual =
                    record.getValue(firstColumn);

            String secondActual =
                    record.getValue(secondColumn);

            if (Objects.equals(firstExpected, firstActual)
                    && Objects.equals(secondExpected, secondActual)) {

                return;
            }
        }

        throw new AssertionError(
                "Expected row not found: "
                        + firstColumn + "=" + firstExpected
                        + ", "
                        + secondColumn + "=" + secondExpected
        );
    }

    // =====================================================
    // TEST RUNNER
    // =====================================================

    private void runTest(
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

        if (engine != null && engine.isInitialized()) {

            try {
                engine.shutdown();
            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] Engine shutdown: "
                                + exception.getMessage()
                );
            }
        }

        if (storageDirectory != null) {

            try (var paths = Files.walk(storageDirectory)) {

                paths.sorted(Comparator.reverseOrder())
                        .forEach(path -> {

                            try {
                                Files.deleteIfExists(path);
                            } catch (Exception exception) {

                                System.out.println(
                                        "[CLEANUP WARNING] "
                                                + exception.getMessage()
                                );
                            }
                        });

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] Storage cleanup: "
                                + exception.getMessage()
                );
            }
        }
    }

    // =====================================================
    // SUMMARY
    // =====================================================

    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("       COMPOUND JOIN TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println("==============================================");

        if (failed == 0) {

            System.out.println(
                    "JALIDB COMPOUND JOIN TEST IS GREEN!"
            );

        } else {

            System.out.println(
                    "JALIDB COMPOUND JOIN NEEDS ATTENTION."
            );
        }

        System.out.println("==============================================");
    }

    @FunctionalInterface
    private interface TestOperation {
        void execute() throws Exception;
    }
}