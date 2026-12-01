package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Execution.SelectMultiJoinExecutor;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinDefinition;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.JoinType;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinResolver.TableSchema;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class JaliDBMultiJoinExecutorTest {

    private static int passed = 0;
    private static int failed = 0;

    private final SelectJoinResolver resolver =
            new SelectJoinResolver();

    private final SelectMultiJoinExecutor executor =
            new SelectMultiJoinExecutor();

    private final TableSchema accounts =
            schema("accounts", "a", "id", "name");

    private final TableSchema profiles =
            schema("profiles", "p", "account_id", "tier");

    private final TableSchema events =
            schema("events", "e", "account_id", "tier", "code");


    public static void main(String[] args) throws Exception {

        JaliDBMultiJoinExecutorTest suite =
                new JaliDBMultiJoinExecutorTest();

        System.out.println();
        System.out.println("==============================================");
        System.out.println("       JALIDB MULTI-JOIN EXECUTOR TEST");
        System.out.println("==============================================");

        suite.runTest(
                "M01 - Three-table chained INNER JOIN",
                suite::testThreeTableInnerJoin
        );

        suite.runTest(
                "M02 - Third JOIN references multiple earlier tables",
                suite::testThirdJoinReferencesEarlierTables
        );

        suite.runTest(
                "M03 - LEFT JOIN preserves unmatched accumulated rows",
                suite::testLeftJoin
        );

        suite.runTest(
                "M04 - RIGHT JOIN preserves earlier qualified NULL columns",
                suite::testRightJoin
        );

        suite.runTest(
                "M05 - FULL JOIN preserves both unmatched sides",
                suite::testFullJoin
        );

        suite.runTest(
                "M06 - Aliases and ambiguous columns",
                suite::testAliasesAndAmbiguity
        );

        suite.runTest(
                "M07 - Parameterized ON condition",
                suite::testParameterizedOn
        );

        suite.runTest(
                "M08 - SQL NULL does not match SQL NULL",
                suite::testNullDoesNotMatch
        );

        suite.runTest(
                "M09 - Simple equality resolves earlier table columns",
                suite::testSimpleEqualityResolution
        );

        printSummary();

        if (failed > 0) {
            throw new AssertionError(
                    failed + " multi-JOIN tests failed."
            );
        }
    }


    // =====================================================
    // M01 - THREE-TABLE INNER JOIN
    // =====================================================

    private void testThreeTableInnerJoin() {

        List<Map<String, String>> firstStage =
                executeFirstJoin(JoinType.INNER);

        TableSchema eventSchema =
                schema("events", "e",
                        "account_id", "tier", "code");

        JoinDefinition definition =
            resolve(
                    JoinType.INNER,
                    "events",
                    "e",
                    "a.id = e.account_id",
                    Arrays.asList(accounts, profiles),
                    eventSchema
            );

        List<Map<String, String>> result =
                executor.execute(
                        firstStage,
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold",
                                        "code", "EV1"
                                ),
                                record(
                                        "account_id", "2",
                                        "tier", "silver",
                                        "code", "EV2"
                                )
                        ),
                        definition,
                        Arrays.asList(accounts, profiles),
                        eventSchema,
                        List.of()
                );

        assertEquals(2, result.size(),
                "Expected two chained JOIN results.");

        assertRowValue(result, "a.id", "1");
        assertRowValue(result, "e.code", "EV1");
        assertRowValue(result, "p.tier", "gold");

        assertRowValue(result, "a.id", "2");
        assertRowValue(result, "e.code", "EV2");
    }


    // =====================================================
    // M02 - THIRD JOIN REFERENCES EARLIER TABLES
    // =====================================================

    private void testThirdJoinReferencesEarlierTables() {

        List<Map<String, String>> firstStage =
                executeFirstJoin(JoinType.INNER);

        TableSchema eventSchema =
                schema("events", "e",
                        "account_id", "tier", "code");

        JoinDefinition definition =
        resolve(
                JoinType.INNER,
                "events",
                "e",
                "a.id = e.account_id AND p.tier = e.tier",
                Arrays.asList(accounts, profiles),
                eventSchema
        );

        List<Map<String, String>> result =
                executor.execute(
                        firstStage,
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold",
                                        "code", "MATCH"
                                ),
                                record(
                                        "account_id", "1",
                                        "tier", "silver",
                                        "code", "WRONG"
                                )
                        ),
                        definition,
                        Arrays.asList(accounts, profiles),
                        eventSchema,
                        List.of()
                );

        assertEquals(1, result.size(),
                "Only the row matching both earlier tables should remain.");

        assertRowValue(result, "a.id", "1");
        assertRowValue(result, "p.tier", "gold");
        assertRowValue(result, "e.code", "MATCH");
    }


    // =====================================================
    // M03 - LEFT JOIN
    // =====================================================

    private void testLeftJoin() {

        List<Map<String, String>> firstStage =
                executeFirstJoin(JoinType.INNER);

        TableSchema eventSchema =
                schema("events", "e",
                        "account_id", "tier", "code");

        JoinDefinition definition =
        resolve(
                JoinType.LEFT, // RIGHT in M04, FULL in M05
                "events",
                "e",
                "a.id = e.account_id",
                Arrays.asList(accounts, profiles),
                eventSchema
        );

        List<Map<String, String>> result =
                executor.execute(
                        firstStage,
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold",
                                        "code", "EV1"
                                )
                        ),
                        definition,
                        Arrays.asList(accounts, profiles),
                        eventSchema,
                        List.of()
                );

        assertEquals(2, result.size(),
                "LEFT JOIN should preserve both accumulated rows.");

        assertRowValue(result, "a.id", "1");
        assertRowValue(result, "e.code", "EV1");

        assertRowValue(result, "a.id", "2");
        assertRowValue(result, "e.code", null);
    }


    // =====================================================
    // M04 - RIGHT JOIN
    // =====================================================

    private void testRightJoin() {

        List<Map<String, String>> firstStage =
                executeFirstJoin(JoinType.INNER);

        TableSchema eventSchema =
                schema("events", "e",
                        "account_id", "tier", "code");

        JoinDefinition definition =
        resolve(
                JoinType.RIGHT, // RIGHT in M04, FULL in M05
                "events",
                "e",
                "a.id = e.account_id",
                Arrays.asList(accounts, profiles),
                eventSchema
        );

        List<Map<String, String>> result =
                executor.execute(
                        firstStage,
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold",
                                        "code", "EV1"
                                ),
                                record(
                                        "account_id", "99",
                                        "tier", "bronze",
                                        "code", "ORPHAN"
                                )
                        ),
                        definition,
                        Arrays.asList(accounts, profiles),
                        eventSchema,
                        List.of()
                );

        assertEquals(2, result.size(),
                "RIGHT JOIN should preserve the unmatched event.");

        Map<String, String> orphan =
                findRow(result, "e.code", "ORPHAN");

        assertNotNull(orphan,
                "Unmatched event row should exist.");

        assertContains(orphan, "accounts.id");
        assertContains(orphan, "a.id");
        assertContains(orphan, "profiles.account_id");
        assertContains(orphan, "p.account_id");

        assertEquals(null, orphan.get("accounts.id"),
                "Earlier table's qualified ID should be NULL.");

        assertEquals(null, orphan.get("a.id"),
                "Earlier table's alias-qualified ID should be NULL.");

        assertEquals(null, orphan.get("profiles.account_id"),
                "Second earlier table's qualified column should be NULL.");

        assertEquals(null, orphan.get("p.account_id"),
                "Second earlier table's alias-qualified column should be NULL.");

        assertEquals("ORPHAN", orphan.get("e.code"),
                "New table's value should be preserved.");
    }


    // =====================================================
    // M05 - FULL JOIN
    // =====================================================

    private void testFullJoin() {

        List<Map<String, String>> firstStage =
                executeFirstJoin(JoinType.INNER);

        TableSchema eventSchema =
                schema("events", "e",
                        "account_id", "tier", "code");

        JoinDefinition definition =
        resolve(
                JoinType.FULL, // RIGHT in M04, FULL in M05
                "events",
                "e",
                "a.id = e.account_id",
                Arrays.asList(accounts, profiles),
                eventSchema
        );

        List<Map<String, String>> result =
                executor.execute(
                        firstStage,
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold",
                                        "code", "EV1"
                                ),
                                record(
                                        "account_id", "99",
                                        "tier", "bronze",
                                        "code", "ORPHAN"
                                )
                        ),
                        definition,
                        Arrays.asList(accounts, profiles),
                        eventSchema,
                        List.of()
                );

        assertEquals(3, result.size(),
        "FULL JOIN should preserve matched and both unmatched rows.");

        Map<String, String> matched =
                findRow(result, "e.code", "EV1");

        assertNotNull(matched,
                "Matched row should be preserved.");

        Map<String, String> unmatchedExisting =
                findRow(result, "a.id", "2");

        assertNotNull(unmatchedExisting,
                "Unmatched accumulated row should be preserved.");

        assertEquals(null, unmatchedExisting.get("e.code"),
                "New table columns should be NULL for unmatched existing rows.");

        Map<String, String> unmatchedNew =
                findRow(result, "e.code", "ORPHAN");

        assertNotNull(unmatchedNew,
                "Unmatched new-table row should be preserved.");

        assertEquals(null, unmatchedNew.get("a.id"),
                "Earlier table columns should be NULL.");

        assertEquals(null, unmatchedNew.get("p.account_id"),
                "All earlier table aliases should be NULL.");
    }


    // =====================================================
    // M06 - ALIASES AND AMBIGUOUS COLUMNS
    // =====================================================

    private void testAliasesAndAmbiguity() {

        TableSchema accountSchema =
                schema("accounts", "customer",
                        "id", "name");

        TableSchema profileSchema =
                schema("profiles", "profile",
                        "account_id", "name");

        List<TableSchema> existing =
                List.of(accountSchema);

        JoinDefinition definition =
                resolve(
                        JoinType.INNER,
                        "profiles",
                        "profile",
                        "customer.id = profile.account_id",
                        existing,
                        profileSchema
                );

        List<Map<String, String>> result =
                executor.execute(
                        List.of(
                                row(
                                        "accounts.id", "1",
                                        "customer.id", "1",
                                        "accounts.name", "Alice",
                                        "customer.name", "Alice",
                                        "id", "1"
                                )
                        ),
                        records(
                                record(
                                        "account_id", "1",
                                        "name", "Profile A"
                                )
                        ),
                        definition,
                        existing,
                        profileSchema,
                        List.of()
                );

        assertEquals(1, result.size(),
                "Qualified aliases should resolve correctly.");

        assertRowValue(result, "customer.id", "1");
        assertRowValue(result, "profile.account_id", "1");

        assertThrows(
                () -> resolve(
                        JoinType.INNER,
                        "profiles",
                        "profile",
                        "name = profile.account_id",
                        existing,
                        profileSchema
                ),
                "Ambiguous unqualified column should be rejected."
        );
    }


    // =====================================================
    // M07 - PARAMETERIZED ON CONDITION
    // =====================================================

    private void testParameterizedOn() {

        JoinDefinition definition =
                resolve(
                        JoinType.INNER,
                        "profiles",
                        "p",
                        "a.id = p.account_id AND p.tier = enc(#1)"
                );

        List<Map<String, String>> result =
                executor.execute(
                        baseRows(),
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold"
                                ),
                                record(
                                        "account_id", "1",
                                        "tier", "silver"
                                )
                        ),
                        definition,
                        List.of(accounts),
                        profiles,
                        List.of("gold")
                );

        assertEquals(1, result.size(),
                "Only the row matching the parameter should be returned.");

        assertRowValue(result, "p.tier", "gold");
    }


    // =====================================================
    // M08 - SQL NULL DOES NOT MATCH SQL NULL
    // =====================================================

    private void testNullDoesNotMatch() {

        JoinDefinition definition =
                resolve(
                        JoinType.INNER,
                        "profiles",
                        "p",
                        "a.id = p.account_id"
                );

        List<Map<String, String>> result =
                executor.execute(
                        List.of(
                                row(
                                        "accounts.id", null,
                                        "a.id", null,
                                        "id", null,
                                        "accounts.name", "Unknown",
                                        "a.name", "Unknown",
                                        "name", "Unknown"
                                )
                        ),
                        records(
                                record(
                                        "account_id", null,
                                        "tier", "gold"
                                )
                        ),
                        definition,
                        List.of(accounts),
                        profiles,
                        List.of()
                );

        assertEquals(0, result.size(),
                "SQL equality must not match NULL with NULL.");
    }


    // =====================================================
    // M09 - SIMPLE EQUALITY RESOLUTION
    // =====================================================

    private void testSimpleEqualityResolution() {

        Map<String, String> clauses =
                new LinkedHashMap<>();

        clauses.put("joinType", "INNER");
        clauses.put("joinTable", "profiles");
        clauses.put("joinAlias", "p");
        clauses.put("joinLeftColumn", "a.id");
        clauses.put("joinRightColumn", "p.account_id");

        JoinDefinition definition =
                resolver.resolve(
                        clauses,
                        List.of(accounts),
                        profiles
                );

        List<Map<String, String>> result =
                executor.execute(
                        baseRows(),
                        records(
                                record(
                                        "account_id", "1",
                                        "tier", "gold"
                                )
                        ),
                        definition,
                        List.of(accounts),
                        profiles,
                        List.of()
                );

        assertEquals(1, result.size(),
                "Simple equality JOIN should produce one match.");

        assertRowValue(result, "a.id", "1");
        assertRowValue(result, "p.account_id", "1");
    }


    // =====================================================
    // SHARED FIXTURES
    // =====================================================

    private List<Map<String, String>> executeFirstJoin(
            JoinType joinType
    ) {

        JoinDefinition definition =
                resolve(
                        joinType,
                        "profiles",
                        "p",
                        "a.id = p.account_id"
                );

        return executor.execute(
                baseRows(),
                records(
                        record(
                                "account_id", "1",
                                "tier", "gold"
                        ),
                        record(
                                "account_id", "2",
                                "tier", "silver"
                        )
                ),
                definition,
                List.of(accounts),
                profiles,
                List.of()
        );
    }


    private List<Map<String, String>> baseRows() {

        List<Map<String, String>> rows =
                new ArrayList<>();

        rows.add(
                row(
                        "accounts.id", "1",
                        "a.id", "1",
                        "accounts.name", "Alice",
                        "a.name", "Alice",
                        "id", "1",
                        "name", "Alice"
                )
        );

        rows.add(
                row(
                        "accounts.id", "2",
                        "a.id", "2",
                        "accounts.name", "Bob",
                        "a.name", "Bob",
                        "id", "2",
                        "name", "Bob"
                )
        );

        return rows;
    }


    private JoinDefinition resolve(
            JoinType joinType,
            String tableName,
            String alias,
            String onExpression
    ) {

        return resolve(
                joinType,
                tableName,
                alias,
                onExpression,
                List.of(accounts),
                profiles
        );
    }


    private JoinDefinition resolve(
            JoinType joinType,
            String tableName,
            String alias,
            String onExpression,
            List<TableSchema> existingTables,
            TableSchema joinedTable
    ) {

        Map<String, String> clauses =
                new LinkedHashMap<>();

        clauses.put(
                "joinType",
                joinType.name()
        );

        clauses.put(
                "joinTable",
                tableName
        );

        clauses.put(
                "joinAlias",
                alias
        );

        clauses.put(
                "joinOnExpression",
                onExpression
        );

        return resolver.resolve(
                clauses,
                existingTables,
                joinedTable
        );
    }


    private static TableSchema schema(
            String tableName,
            String alias,
            String... columns
    ) {

        Map<String, String> values =
                new LinkedHashMap<>();

        for (String column : columns) {
            values.put(column.toLowerCase(), column);
        }

        return new TableSchema(
                tableName,
                alias,
                values
        );
    }


    private static DatabaseRecord record(
            String... values
    ) {

        Map<String, String> map =
                new LinkedHashMap<>();

        for (int i = 0; i < values.length; i += 2) {
            map.put(values[i], values[i + 1]);
        }

        return new DatabaseRecord(map);
    }


    private static List<DatabaseRecord> records(
            DatabaseRecord... records
    ) {

        return Arrays.asList(records);
    }


    private static Map<String, String> row(
            String... values
    ) {

        Map<String, String> map =
                new LinkedHashMap<>();

        for (int i = 0; i < values.length; i += 2) {
            map.put(values[i].toLowerCase(), values[i + 1]);
        }

        return map;
    }


    // =====================================================
    // ASSERTIONS
    // =====================================================

    private static void assertRowValue(
            List<Map<String, String>> rows,
            String key,
            String expected
    ) {

        for (Map<String, String> row : rows) {

            if (row.containsKey(key.toLowerCase())
                    && equals(expected, row.get(key.toLowerCase()))) {
                return;
            }
        }

        throw new AssertionError(
                "Expected a row containing "
                        + key + " = " + expected
        );
    }


    private static Map<String, String> findRow(
            List<Map<String, String>> rows,
            String key,
            String expected
    ) {

        for (Map<String, String> row : rows) {

            if (row.containsKey(key.toLowerCase())
                    && equals(expected, row.get(key.toLowerCase()))) {
                return row;
            }
        }

        return null;
    }


    private static void assertContains(
            Map<String, String> row,
            String key
    ) {

        if (!row.containsKey(key.toLowerCase())) {
            throw new AssertionError(
                    "Expected result to contain key: " + key
            );
        }
    }


    private static void assertNotNull(
            Object value,
            String message
    ) {

        if (value == null) {
            throw new AssertionError(message);
        }
    }


    private static void assertEquals(
            Object expected,
            Object actual,
            String message
    ) {

        if (!equals(expected, actual)) {
            throw new AssertionError(
                    message
                            + " Expected: " + expected
                            + ", actual: " + actual
            );
        }
    }


    private static boolean equals(
            Object first,
            Object second
    ) {

        return first == null
                ? second == null
                : first.equals(second);
    }


    private static void assertThrows(
            Runnable action,
            String message
    ) {

        try {
            action.run();

        } catch (RuntimeException expected) {
            return;
        }

        throw new AssertionError(message);
    }


    // =====================================================
    // TEST RUNNER
    // =====================================================

    private void runTest(
            String name,
            Runnable test
    ) {

        try {

            test.run();

            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            failed++;

            System.out.println("[FAIL] " + name);

            System.out.println(
                    "       " + exception.getMessage()
            );
        }
    }


    private static void printSummary() {

        System.out.println();
        System.out.println("==============================================");
        System.out.println("PASSED: " + passed);
        System.out.println("FAILED: " + failed);
        System.out.println("TOTAL:  " + (passed + failed));
        System.out.println("==============================================");
    }
}