package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Constraints.ConstraintFileManager;
import jaliwebengine.JaliDB.Constraints.ConstraintFileManager.ConstraintDefinition;
import jaliwebengine.JaliDB.Constraints.ConstraintFileManager.ConstraintType;
import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Storage.TableManager;
import jaliwebengine.JaliDB.Storage.TableStorage;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.DataTypeTemplates;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Comparator;

public class JaliDBTableManagerAutoIncrementTest {

    private static int passed = 0;
    private static int failed = 0;

    private interface TestAction {
        void execute(Path root) throws Exception;
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("========================================");
        System.out.println(" JALIDB TABLE MANAGER AUTO_INCREMENT");
        System.out.println("========================================");

        runTest("T01 - Normal INSERT persists sequence",
                JaliDBTableManagerAutoIncrementTest::testNormalInsertPersistence);

        runTest("T02 - Sequence survives manager reconstruction",
                JaliDBTableManagerAutoIncrementTest::testSequenceRecovery);

        runTest("T03 - Explicit ID advances persisted sequence",
                JaliDBTableManagerAutoIncrementTest::testExplicitIdAdvancement);

        runTest("T04 - Persistence failure prevents record insertion",
                JaliDBTableManagerAutoIncrementTest::testPersistenceFailure);

        System.out.println();
        System.out.println("========================================");
        System.out.println(" RESULTS");
        System.out.println("========================================");
        System.out.println("TESTS PASSED: " + passed);
        System.out.println("TESTS FAILED: " + failed);

        if (failed > 0) {
            throw new AssertionError(
                    "TableManager AUTO_INCREMENT tests failed."
            );
        }

        System.out.println();
        System.out.println(
                "ALL TABLE MANAGER AUTO_INCREMENT TESTS PASSED!"
        );
    }

    private static void testNormalInsertPersistence(Path root)
            throws Exception {

        Fixture fixture = createFixture(root);

        long recordId = fixture.manager.insert(row(null, "100"));

        assertEquals(0L, recordId,
                "Unexpected physical record ID.");

        DatabaseRecord record = fixture.manager.getRecord(recordId);

        assertEquals("10", record.getValue("id"),
                "AUTO_INCREMENT generated the wrong value.");

        long nextValue = loadNextValue(fixture.constraintFile);

        assertEquals(15L, nextValue,
                "Sequence advancement was not persisted.");

        System.out.println("    Generated ID: 10");
        System.out.println("    Persisted next value: " + nextValue);
    }

    private static void testSequenceRecovery(Path root)
            throws Exception {

        Fixture first = createFixture(root);

        first.manager.insert(row(null, "100"));
        first.manager.close();

        DirectoryManager tableDirectory =
                new DirectoryManager(root.resolve("table"));

        TableIndexManager indexes =
                new TableIndexManager(tableDirectory);

        ConstraintManager restoredConstraints =
                new ConstraintManager(indexes);

        // Reconstruct the schema-level AUTO_INCREMENT rule first.
        restoredConstraints.addAutoIncrementConstraint(
                "id",
                10,
                5
        );

        // Then restore its persisted runtime sequence position.
        first.constraintFile.restoreAutoIncrementState(
                restoredConstraints
        );

        TableStorage storage =
                new TableStorage(tableDirectory, columns());

        TableManager recoveredManager =
                new TableManager(
                        "users",
                        storage,
                        restoredConstraints,
                        indexes,
                        first.constraintFile
                );

        long recordId =
                recoveredManager.insert(row(null, "200"));

        DatabaseRecord record =
                recoveredManager.getRecord(recordId);

        assertEquals(
                "15",
                record.getValue("id"),
                "Recovered manager generated the wrong ID."
        );

        assertEquals(
                20L,
                loadNextValue(first.constraintFile),
                "Recovered sequence was not persisted."
        );

        System.out.println(
                "    Recovered next generated ID: "
                        + record.getValue("id")
        );

        System.out.println(
                "    Following persisted value: 20"
        );
    }

    private static void testExplicitIdAdvancement(Path root)
            throws Exception {

        Fixture fixture = createFixture(root);

        fixture.manager.insert(row("40", "100"));

        long nextValue = loadNextValue(fixture.constraintFile);

        assertEquals(45L, nextValue,
                "Explicit ID did not advance the sequence.");

        fixture.manager.insert(row(null, "200"));

        DatabaseRecord second = fixture.manager.getRecord(1);

        assertEquals("45", second.getValue("id"),
                "Generated ID after explicit ID is incorrect.");

        assertEquals(50L, loadNextValue(fixture.constraintFile),
                "Next sequence value was not persisted.");

        System.out.println("    Explicit ID: 40");
        System.out.println("    Following generated ID: 45");
        System.out.println("    Persisted next value: 50");
    }

    private static void testPersistenceFailure(Path root)
            throws Exception {

        DirectoryManager tableDirectory =
                new DirectoryManager(root.resolve("table"));

        TableStorage storage =
                new TableStorage(tableDirectory, columns());

        TableIndexManager indexes =
                new TableIndexManager(tableDirectory);

        ConstraintManager constraints =
                new ConstraintManager(indexes);

        constraints.addAutoIncrementConstraint("id", 10, 5);

        /*
         * A directory at the expected file path causes
         * constraint-state reading/writing to fail.
         */
        Path invalidConstraintPath = root.resolve("constraints.bin");

        Files.createDirectories(invalidConstraintPath);

        ConstraintFileManager brokenFileManager =
                new ConstraintFileManager(
                        new FileManager(invalidConstraintPath)
                );

        TableManager manager =
                new TableManager(
                        "users",
                        storage,
                        constraints,
                        indexes,
                        brokenFileManager
                );

        boolean rejected = false;

        try {
            manager.insert(row(null, "100"));
        } catch (Exception expected) {
            rejected = true;
        }

        assertTrue(rejected,
                "INSERT succeeded despite persistence failure.");

        assertEquals(0L, manager.getRecordCount(),
                "A record was written despite persistence failure.");

        System.out.println(
                "    Persistence failure rejected the INSERT."
        );
        System.out.println(
                "    Physical record count remains zero."
        );
    }

    private static Fixture createFixture(Path root)
            throws Exception {

        DirectoryManager tableDirectory =
                new DirectoryManager(root.resolve("table"));

        TableStorage storage =
                new TableStorage(tableDirectory, columns());

        TableIndexManager indexes =
                new TableIndexManager(tableDirectory);

        ConstraintManager constraints =
                new ConstraintManager(indexes);

        constraints.addAutoIncrementConstraint("id", 10, 5);

        ConstraintFileManager constraintFile =
                new ConstraintFileManager(
                        new FileManager(root.resolve("constraints.bin"))
                );

        constraintFile.saveConstraints(
                List.of(
                        new ConstraintDefinition(
                                ConstraintType.AUTO_INCREMENT,
                                List.of("id"),
                                null,
                                null,
                                10,
                                5,
                                10
                        )
                )
        );

        TableManager manager =
                new TableManager(
                        "users",
                        storage,
                        constraints,
                        indexes,
                        constraintFile
                );

        return new Fixture(manager, constraintFile);
    }

    private static long loadNextValue(
            ConstraintFileManager manager
    ) throws Exception {

        for (ConstraintDefinition definition
                : manager.loadConstraints()) {

            if (definition.getType()
                    == ConstraintType.AUTO_INCREMENT) {

                return definition.getNextValue();
            }
        }

        throw new AssertionError(
                "AUTO_INCREMENT definition was not persisted."
        );
    }

    private static List<ColumnTemplates> columns()
            throws Exception {

        return Arrays.asList(
                new ColumnTemplates(
                        "id",
                        DataTypeTemplates.loadDataTypeFromMetaData(
                                "Numeric(10)"
                        )
                ),
                new ColumnTemplates(
                        "score",
                        DataTypeTemplates.loadDataTypeFromMetaData(
                                "Numeric(10)"
                        )
                )
        );
    }

    private static Map<String, String> row(
            String id,
            String score
    ) {

        Map<String, String> values = new LinkedHashMap<>();

        values.put("id", id);
        values.put("score", score);

        return values;
    }

    private static void runTest(
            String name,
            TestAction action
    ) throws Exception {

        Path root = Files.createTempDirectory("jalidb-auto-insert-");

        try {

            action.execute(root);

            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable error) {

            failed++;

            System.out.println("[FAIL] " + name);
            error.printStackTrace();

        } finally {

            try (var paths = Files.walk(root)) {

                paths.sorted(Comparator.reverseOrder())
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (Exception ignored) {
                            }
                        });
            }
        }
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
            long expected,
            long actual,
            String message
    ) {

        if (expected != actual) {
            throw new AssertionError(
                    message + " Expected: " + expected
                            + ", actual: " + actual
            );
        }
    }

    private static void assertEquals(
            String expected,
            String actual,
            String message
    ) {

        if (expected == null
                ? actual != null
                : !expected.equals(actual)) {

            throw new AssertionError(
                    message + " Expected: " + expected
                            + ", actual: " + actual
            );
        }
    }

    private static final class Fixture {

        final TableManager manager;
        final ConstraintFileManager constraintFile;

        Fixture(
                TableManager manager,
                ConstraintFileManager constraintFile
        ) {
            this.manager = manager;
            this.constraintFile = constraintFile;
        }
    }
}