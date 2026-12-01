package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.JaliDBMainEngine;

import jaliwebengine.JaliDB.Instructions.JaliInstruction;
import jaliwebengine.JaliDB.Instructions.SqlInstructionBuilder;
import jaliwebengine.JaliDB.Instructions.SqlInstructionPipeline;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionEngine;
import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.Instructions.TableInstructionHandler;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectRecordReader;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public class JaliDBGODTest {

    private static final String DATABASE = "god_test_db";

    private static int passed = 0;
    private static int failed = 0;

    private final SqlInstructionBuilder builder;

    private JaliDBMainEngine integrationDatabase;
    private InstructionExecutionEngine integrationExecutionEngine;
    private SqlInstructionPipeline integrationPipeline;

    private Path integrationDirectory;

    public JaliDBGODTest() {
        this.builder = new SqlInstructionBuilder();
    }

    // =========================================================
    // MAIN TEST RUNNER
    // =========================================================

    public static void main(String[] args) {

        JaliDBGODTest suite = new JaliDBGODTest();

        System.out.println();
        System.out.println("==============================================");
        System.out.println("             JALIDB GOD TEST");
        System.out.println("==============================================");

        suite.runBuilderTests();

        suite.runSingleJoinExecutionTests();

        System.out.println();
        System.out.println("==============================================");
        System.out.println("              TEST SUMMARY");
        System.out.println("==============================================");

        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));

        System.out.println();

        if (failed == 0) {

            System.out.println("ALL TESTS PASSED!");
            System.out.println("JALIDB GOD TEST IS GREEN!");

        } else {

            System.out.println("TEST FAILURES DETECTED.");

            throw new AssertionError(
                    failed + " GOD TEST assertions failed."
            );
        }
    }

    // =========================================================
    // PHASE 1 - SQL INSTRUCTION BUILDER
    // =========================================================

    private void runBuilderTests() {

        System.out.println();
        System.out.println("----------------------------------------------");
        System.out.println("PHASE 1: SQL INSTRUCTION BUILDER");
        System.out.println("----------------------------------------------");

        runTest("B01 - Basic SELECT construction",
                this::testBasicSelect);

        runTest("B02 - SELECT wildcard",
                this::testSelectWildcard);

        runTest("B03 - SELECT WHERE metadata",
                this::testSelectWhere);

        runTest("B04 - SELECT ORDER BY metadata",
                this::testSelectOrderBy);

        runTest("B05 - Parameter forwarding",
                this::testParameterForwarding);

        runTest("B06 - INNER JOIN metadata",
                this::testInnerJoin);

        runTest("B07 - LEFT JOIN metadata",
                this::testLeftJoin);

        runTest("B08 - RIGHT JOIN metadata",
                this::testRightJoin);

        runTest("B09 - FULL JOIN metadata",
                this::testFullJoin);

        runTest("B10 - Multiple JOIN rejection",
                this::testMultipleJoinRejection);

        runTest("B11 - Compound JOIN condition rejection",
                this::testCompoundJoinRejection);

        runTest("B12 - INSERT instruction construction",
                this::testInsertConstruction);

        runTest("B13 - UPDATE instruction construction",
                this::testUpdateConstruction);

        runTest("B14 - Database context isolation",
                this::testDatabaseContextIsolation);

        runTest("B15 - Invalid SELECT rejection",
                this::testInvalidSelect);
    }

    // =========================================================
    // B01 - BASIC SELECT
    // =========================================================

    private void testBasicSelect() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT id, name FROM users",
                List.of(),
                DATABASE
        );

        assertEquals(
                JaliInstruction.Operation.SELECT,
                instruction.getOperation()
        );

        assertEquals(
                DATABASE,
                instruction.getDatabaseName()
        );

        assertEquals(
                "users",
                instruction.getTableName()
        );

        assertEquals(
                "2",
                instruction.getArgument("columnCount")
        );

        assertEquals(
                "id",
                instruction.getArgument("column.0")
        );

        assertEquals(
                "name",
                instruction.getArgument("column.1")
        );

        assertEquals(
                "false",
                instruction.getArgument("hasWhere")
        );
    }

    // =========================================================
    // B02 - SELECT WILDCARD
    // =========================================================

    private void testSelectWildcard() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT * FROM users",
                List.of(),
                DATABASE
        );

        assertEquals(
                "*",
                instruction.getArgument("column.0")
        );

        assertEquals(
                "1",
                instruction.getArgument("columnCount")
        );

        assertEquals(
                "users",
                instruction.getTableName()
        );
    }

    // =========================================================
    // B03 - SELECT WHERE
    // =========================================================

    private void testSelectWhere() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT id FROM users WHERE id = 42",
                List.of(),
                DATABASE
        );

        assertEquals(
                "true",
                instruction.getArgument("hasWhere")
        );

        assertEquals(
                "id = 42",
                instruction.getArgument("whereCondition")
        );
    }

    // =========================================================
    // B04 - SELECT ORDER BY
    // =========================================================

    private void testSelectOrderBy() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT id, name FROM users ORDER BY name DESC",
                List.of(),
                DATABASE
        );

        assertEquals(
                "1",
                instruction.getArgument("additionalClauseCount")
        );

        assertEquals(
                "ORDER BY",
                getClauseKey(instruction, 0)
        );

        assertEquals(
                "name DESC",
                getClauseValue(instruction, 0)
        );
    }

    // =========================================================
    // B05 - PARAMETER FORWARDING
    // =========================================================

    private void testParameterForwarding() throws Exception {

        List<String> parameters = List.of("42");

        JaliInstruction instruction = builder.build(
                "SELECT id FROM users WHERE id = ?",
                parameters,
                DATABASE
        );

        assertEquals(
                1,
                instruction.getParameters().size()
        );

        assertEquals(
                "42",
                instruction.getParameters().get(0)
        );

        assertEquals(
                "id = ?",
                instruction.getArgument("whereCondition")
        );
    }

    // =========================================================
    // B06 - INNER JOIN
    // =========================================================

    private void testInnerJoin() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT u.id, p.name "
                + "FROM users u "
                + "INNER JOIN profiles p "
                + "ON u.id = p.user_id",
                List.of(),
                DATABASE
        );

        assertJoinMetadata(
                instruction,
                "INNER",
                "profiles",
                "u",
                "p",
                "u.id",
                "p.user_id"
        );
    }

    // =========================================================
    // B07 - LEFT JOIN
    // =========================================================

    private void testLeftJoin() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT u.id, p.name "
                + "FROM users u "
                + "LEFT JOIN profiles p "
                + "ON u.id = p.user_id",
                List.of(),
                DATABASE
        );

        assertEquals(
                "LEFT",
                getAdditionalClause(instruction, "joinType")
        );
    }

    // =========================================================
    // B08 - RIGHT JOIN
    // =========================================================

    private void testRightJoin() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT u.id, p.name "
                + "FROM users u "
                + "RIGHT JOIN profiles p "
                + "ON u.id = p.user_id",
                List.of(),
                DATABASE
        );

        assertEquals(
                "RIGHT",
                getAdditionalClause(instruction, "joinType")
        );
    }

    // =========================================================
    // B09 - FULL JOIN
    // =========================================================

    private void testFullJoin() throws Exception {

        JaliInstruction instruction = builder.build(
                "SELECT u.id, p.name "
                + "FROM users u "
                + "FULL JOIN profiles p "
                + "ON u.id = p.user_id",
                List.of(),
                DATABASE
        );

        assertEquals(
                "FULL",
                getAdditionalClause(instruction, "joinType")
        );
    }

    // =========================================================
    // B10 - MULTIPLE JOIN REJECTION
    // =========================================================

    private void testMultipleJoinRejection() {

        assertThrows(
                UnsupportedOperationException.class,
                () -> builder.build(
                        "SELECT u.id "
                        + "FROM users u "
                        + "INNER JOIN profiles p "
                        + "ON u.id = p.user_id "
                        + "LEFT JOIN orders o "
                        + "ON u.id = o.user_id",
                        List.of(),
                        DATABASE
                )
        );
    }

    // =========================================================
    // B11 - COMPOUND JOIN CONDITION REJECTION
    // =========================================================

    private void testCompoundJoinRejection() {

        assertThrows(
                UnsupportedOperationException.class,
                () -> builder.build(
                        "SELECT u.id "
                        + "FROM users u "
                        + "INNER JOIN profiles p "
                        + "ON u.id = p.user_id "
                        + "AND u.active = p.active",
                        List.of(),
                        DATABASE
                )
        );
    }

    // =========================================================
    // B12 - INSERT CONSTRUCTION
    // =========================================================

    private void testInsertConstruction() throws Exception {

        JaliInstruction instruction = builder.build(
                "INSERT INTO users (id, name) "
                + "VALUES (10, `Alice`)",
                List.of(),
                DATABASE
        );

        assertEquals(
                JaliInstruction.Operation.INSERT,
                instruction.getOperation()
        );

        assertEquals(
                "users",
                instruction.getTableName()
        );

        assertEquals(
                "2",
                instruction.getArgument("columnCount")
        );

        assertEquals(
                "id",
                instruction.getArgument("column.0")
        );

        assertEquals(
                "name",
                instruction.getArgument("column.1")
        );

        assertEquals(
                "2",
                instruction.getArgument("valueCount")
        );

        assertEquals(
                "10",
                instruction.getArgument("value.0")
        );

        assertEquals(
                "`Alice`",
                instruction.getArgument("value.1")
        );
    }

    // =========================================================
    // B13 - UPDATE CONSTRUCTION
    // =========================================================

    private void testUpdateConstruction() throws Exception {

        JaliInstruction instruction = builder.build(
                "UPDATE users SET name = `Bob` WHERE id = 10",
                List.of(),
                DATABASE
        );

        assertEquals(
                JaliInstruction.Operation.UPDATE,
                instruction.getOperation()
        );

        assertEquals(
                "users",
                instruction.getTableName()
        );

        assertEquals(
                "1",
                instruction.getArgument("assignmentCount")
        );

        assertEquals(
                "name",
                instruction.getArgument("assignment.0.key")
        );

        assertEquals(
                "`Bob`",
                instruction.getArgument("assignment.0.value")
        );

        assertEquals(
                "true",
                instruction.getArgument("hasWhere")
        );
    }

    // =========================================================
    // B14 - DATABASE CONTEXT ISOLATION
    // =========================================================

    private void testDatabaseContextIsolation() throws Exception {

        JaliInstruction first = builder.build(
                "SELECT id FROM users",
                List.of(),
                "database_one"
        );

        JaliInstruction second = builder.build(
                "SELECT id FROM users",
                List.of(),
                "database_two"
        );

        assertEquals(
                "database_one",
                first.getDatabaseName()
        );

        assertEquals(
                "database_two",
                second.getDatabaseName()
        );

        assertEquals(
                "database_one",
                first.getDatabaseName()
        );
    }

    // =========================================================
    // B15 - INVALID SELECT
    // =========================================================

    private void testInvalidSelect() {

        assertThrows(
                IllegalArgumentException.class,
                () -> builder.build(
                        "SELECT FROM users",
                        List.of(),
                        DATABASE
                )
        );
    }

    // =========================================================
    // PHASE 2 - REAL SINGLE JOIN EXECUTION
    // =========================================================

    private void runSingleJoinExecutionTests() {

        System.out.println();
        System.out.println("----------------------------------------------");
        System.out.println("PHASE 2: REAL SQL JOIN EXECUTION");
        System.out.println("----------------------------------------------");

        try {

            initializeIntegrationFixture();

            runTest(
                    "J01 - INNER JOIN executes against stored records",
                    this::testInnerJoinExecution
            );

            runTest(
                    "J02 - LEFT JOIN preserves unmatched base records",
                    this::testLeftJoinExecution
            );

            runTest(
                    "J03 - RIGHT JOIN preserves unmatched joined records",
                    this::testRightJoinExecution
            );

            runTest(
                    "J04 - FULL JOIN preserves both unmatched sides",
                    this::testFullJoinExecution
            );

            runTest(
                    "J05 - JOIN WHERE parameter filtering",
                    this::testJoinWhereParameter
            );

        } catch (Exception exception) {

            failed++;

            System.out.println(
                    "[FAIL] JOIN integration fixture initialization"
            );

            exception.printStackTrace(System.out);

        } finally {

            closeIntegrationFixture();
        }
    }

    // =========================================================
    // INTEGRATION FIXTURE
    // =========================================================

    private void initializeIntegrationFixture() throws Exception {

        integrationDirectory =
                Files.createTempDirectory("jalidb-god-test-");

        integrationDatabase =
                new JaliDBMainEngine(integrationDirectory);

        integrationDatabase.initialize();

        integrationDatabase.createDatabase(DATABASE);

        integrationExecutionEngine =
                new InstructionExecutionEngine();

        TableInstructionHandler tableHandler =
                new TableInstructionHandler(integrationDatabase);

        tableHandler.registerWith(integrationExecutionEngine);

        integrationPipeline =
                new SqlInstructionPipeline();

        // -----------------------------------------------------
        // CREATE TABLES
        // -----------------------------------------------------

        executeAndRequireSuccess(
                "CREATE TABLE users ("
                + "id Numeric, "
                + "name Text"
                + ")"
        );

        executeAndRequireSuccess(
                "CREATE TABLE profiles ("
                + "user_id Numeric, "
                + "name Text"
                + ")"
        );

        // -----------------------------------------------------
        // INSERT USERS
        // -----------------------------------------------------

        executeAndRequireSuccess(
                "INSERT INTO users (id, name) "
                + "VALUES (1, `Alice`)"
        );

        executeAndRequireSuccess(
                "INSERT INTO users (id, name) "
                + "VALUES (2, `Bob`)"
        );

        executeAndRequireSuccess(
                "INSERT INTO users (id, name) "
                + "VALUES (3, `Carol`)"
        );

        // -----------------------------------------------------
        // INSERT PROFILES
        // -----------------------------------------------------

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name) "
                + "VALUES (1, `Alpha`)"
        );

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name) "
                + "VALUES (1, `Alpha2`)"
        );

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name) "
                + "VALUES (2, `Beta`)"
        );

        executeAndRequireSuccess(
                "INSERT INTO profiles (user_id, name) "
                + "VALUES (4, `Orphan`)"
        );
        
        // -----------------------------------------------------
        // TEMPORARY STORAGE DIAGNOSTICS
        // -----------------------------------------------------

        long storedUserCount =
                integrationDatabase.getTableRuntimeRegistry().execute(
                        integrationDatabase.getDatabase(DATABASE),
                        "users",
                        manager -> manager.getRecordCount()
                );

        long storedProfileCount =
                integrationDatabase.getTableRuntimeRegistry().execute(
                        integrationDatabase.getDatabase(DATABASE),
                        "profiles",
                        manager -> manager.getRecordCount()
                );

        System.out.println();
        System.out.println("[DIAGNOSTIC] Physical table record counts");
        System.out.println("[DIAGNOSTIC] users: " + storedUserCount);
        System.out.println("[DIAGNOSTIC] profiles: " + storedProfileCount);
        System.out.println();
        
        // -----------------------------------------------------
        // RECORD SNAPSHOT DIAGNOSTICS
        // -----------------------------------------------------

        SelectRecordReader diagnosticReader =
                new SelectRecordReader(integrationDatabase);

        List<DatabaseRecord> userSnapshot =
                diagnosticReader.snapshotTableRecords(
                        integrationDatabase.getDatabase(DATABASE),
                        "users"
                );

        List<DatabaseRecord> profileSnapshot =
                diagnosticReader.snapshotTableRecords(
                        integrationDatabase.getDatabase(DATABASE),
                        "profiles"
                );

        System.out.println();
        System.out.println("[DIAGNOSTIC] Snapshot record counts");
        System.out.println("[DIAGNOSTIC] users snapshot: " + userSnapshot.size());
        System.out.println("[DIAGNOSTIC] profiles snapshot: " + profileSnapshot.size());

        System.out.println("[DIAGNOSTIC] User snapshot contents:");

        for (DatabaseRecord record : userSnapshot) {
            System.out.println(record.getValues());
        }

        System.out.println("[DIAGNOSTIC] Profile snapshot contents:");

        for (DatabaseRecord record : profileSnapshot) {
            System.out.println(record.getValues());
        }

        System.out.println();
    }

    // =========================================================
    // SQL EXECUTION HELPERS
    // =========================================================

    private InstructionExecutionResult executeSql(
            String sql,
            String... parameters
    ) throws Exception {

        JaliInstruction instruction =
                integrationPipeline.compileInDatabase(
                        sql,
                        DATABASE,
                        parameters
                );

        return integrationExecutionEngine.execute(instruction);
    }

    private void executeAndRequireSuccess(
            String sql
    ) throws Exception {

        InstructionExecutionResult result =
                executeSql(sql);

        if (!result.isSuccessful()) {

            throw new AssertionError(
                    "SQL execution failed: "
                    + sql
                    + "\nReason: "
                    + result.getMessage()
            );
        }
    }

    private InstructionExecutionResult executeAndAssertSuccess(
            String sql,
            String... parameters
    ) throws Exception {

        InstructionExecutionResult result =
                executeSql(sql, parameters);

        if (!result.isSuccessful()) {

            throw new AssertionError(
                    "SQL execution failed: "
                    + result.getMessage()
            );
        }

        return result;
    }

    // =========================================================
    // J01 - INNER JOIN
    // =========================================================

    private void testInnerJoinExecution() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                        + "FROM users u "
                        + "INNER JOIN profiles p "
                        + "ON u.id = p.user_id"
                );

        assertEquals(
                3,
                result.getReturnedRowCount()
        );

        assertContainsRow(
                result,
                "u.id",
                "1",
                "p.name",
                "`Alpha`"
        );

        assertContainsRow(
                result,
                "u.id",
                "1",
                "p.name",
                "`Alpha2`"
        );

        assertContainsRow(
                result,
                "u.id",
                "2",
                "p.name",
                "`Beta`"
        );
    }

    // =========================================================
    // J02 - LEFT JOIN
    // =========================================================

    private void testLeftJoinExecution() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                        + "FROM users u "
                        + "LEFT JOIN profiles p "
                        + "ON u.id = p.user_id"
                );

        assertEquals(
                4,
                result.getReturnedRowCount()
        );

        assertContainsRow(
                result,
                "u.id",
                "3",
                "p.name",
                null
        );
    }

    // =========================================================
    // J03 - RIGHT JOIN
    // =========================================================

    private void testRightJoinExecution() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                        + "FROM users u "
                        + "RIGHT JOIN profiles p "
                        + "ON u.id = p.user_id"
                );

        assertEquals(
                4,
                result.getReturnedRowCount()
        );

        assertContainsRow(
                result,
                "p.name",
                "`Orphan`",
                "u.id",
                null
        );
    }

    // =========================================================
    // J04 - FULL JOIN
    // =========================================================

    private void testFullJoinExecution() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                        + "FROM users u "
                        + "FULL JOIN profiles p "
                        + "ON u.id = p.user_id"
                );

        assertEquals(
                5,
                result.getReturnedRowCount()
        );

        assertContainsRow(
                result,
                "u.id",
                "3",
                "p.name",
                null
        );

        assertContainsRow(
                result,
                "p.name",
                "`Orphan`",
                "u.id",
                null
        );
    }

    // =========================================================
    // J05 - PARAMETERIZED JOIN WHERE
    // =========================================================

    private void testJoinWhereParameter() throws Exception {

        InstructionExecutionResult result =
                executeAndAssertSuccess(
                        "SELECT u.id, p.name "
                        + "FROM users u "
                        + "INNER JOIN profiles p "
                        + "ON u.id = p.user_id "
                        + "WHERE p.name = ?",
                        "`Alpha`"
                );

        assertEquals(
                1,
                result.getReturnedRowCount()
        );

        assertContainsRow(
                result,
                "u.id",
                "1",
                "p.name",
                "`Alpha`"
        );
    }

    // =========================================================
    // RESULT ASSERTIONS
    // =========================================================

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

    // =========================================================
    // JOIN METADATA ASSERTIONS
    // =========================================================

    private void assertJoinMetadata(
            JaliInstruction instruction,
            String expectedType,
            String expectedTable,
            String expectedBaseAlias,
            String expectedJoinAlias,
            String expectedLeftColumn,
            String expectedRightColumn
    ) {

        assertEquals(
                JaliInstruction.Operation.SELECT,
                instruction.getOperation()
        );

        assertEquals(
                expectedType,
                getAdditionalClause(instruction, "joinType")
        );

        assertEquals(
                expectedTable,
                getAdditionalClause(instruction, "joinTable")
        );

        assertEquals(
                expectedBaseAlias,
                getAdditionalClause(instruction, "baseAlias")
        );

        assertEquals(
                expectedJoinAlias,
                getAdditionalClause(instruction, "joinAlias")
        );

        assertEquals(
                expectedLeftColumn,
                getAdditionalClause(instruction, "joinLeftColumn")
        );

        assertEquals(
                expectedRightColumn,
                getAdditionalClause(instruction, "joinRightColumn")
        );
    }

    // =========================================================
    // ADDITIONAL CLAUSE HELPERS
    // =========================================================

    private String getAdditionalClause(
            JaliInstruction instruction,
            String requestedKey
    ) {

        int count = Integer.parseInt(
                instruction.getArgument("additionalClauseCount")
        );

        for (int i = 0; i < count; i++) {

            String key = getClauseKey(instruction, i);

            if (key.equalsIgnoreCase(requestedKey)) {
                return getClauseValue(instruction, i);
            }
        }

        throw new AssertionError(
                "Additional clause not found: " + requestedKey
        );
    }

    private String getClauseKey(
            JaliInstruction instruction,
            int index
    ) {

        return instruction.getArgument(
                "additionalClause." + index + ".key"
        );
    }

    private String getClauseValue(
            JaliInstruction instruction,
            int index
    ) {

        return instruction.getArgument(
                "additionalClause." + index + ".value"
        );
    }

    // =========================================================
    // FIXTURE CLEANUP
    // =========================================================

    private void closeIntegrationFixture() {

        if (integrationDatabase != null) {

            try {

                integrationDatabase.shutdown();

            } catch (Exception exception) {

                System.out.println(
                        "[CLEANUP WARNING] "
                        + exception.getMessage()
                );
            }

            integrationDatabase = null;
        }

        if (integrationDirectory != null) {

            try {

                Files.walk(integrationDirectory)
                        .sorted(Comparator.reverseOrder())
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

            integrationDirectory = null;
        }
    }

    // =========================================================
    // TEST EXECUTION
    // =========================================================

    @FunctionalInterface
    private interface TestCase {
        void execute() throws Exception;
    }

    private void runTest(
            String testName,
            TestCase test
    ) {

        try {

            test.execute();

            passed++;

            System.out.println(
                    "[PASS] " + testName
            );

        } catch (Throwable exception) {

            failed++;

            System.out.println(
                    "[FAIL] " + testName
            );

            System.out.println(
                    "       " + exception.getMessage()
            );

            exception.printStackTrace(System.out);
        }
    }

    // =========================================================
    // ASSERTIONS
    // =========================================================

    private static void assertEquals(
            Object expected,
            Object actual
    ) {

        if (!Objects.equals(expected, actual)) {

            throw new AssertionError(
                    "Expected: " + expected
                    + " | Actual: " + actual
            );
        }
    }

    private static void assertThrows(
            Class<? extends Throwable> expectedType,
            TestCase action
    ) {

        try {

            action.execute();

        } catch (Throwable exception) {

            if (expectedType.isInstance(exception)) {
                return;
            }

            throw new AssertionError(
                    "Expected exception "
                    + expectedType.getSimpleName()
                    + " but received "
                    + exception.getClass().getSimpleName(),
                    exception
            );
        }

        throw new AssertionError(
                "Expected exception "
                + expectedType.getSimpleName()
                + " but no exception was thrown."
        );
    }
}