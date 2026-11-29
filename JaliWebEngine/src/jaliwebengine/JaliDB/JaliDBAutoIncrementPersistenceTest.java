package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Constraints.ConstraintFileManager;
import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public class JaliDBAutoIncrementPersistenceTest {

    private static int passed = 0;
    private static int failed = 0;

    @FunctionalInterface
    private interface TestAction {
        void execute(Path root) throws Exception;
    }

    private static void check(
            boolean condition,
            String message
    ) {
        if (!condition) {
            throw new AssertionError(message);
        }

        System.out.println("    " + message);
    }

    private static ConstraintManager createManager(
            Path root
    ) throws Exception {

        DirectoryManager directory =
                new DirectoryManager(root.resolve("table"));

        TableIndexManager indexes =
                new TableIndexManager(directory);

        ConstraintManager manager =
                new ConstraintManager(indexes);

        manager.addAutoIncrementConstraint("id", 10, 5);

        return manager;
    }

    private static ConstraintFileManager createFileManager(
            Path root
    ) {

        return new ConstraintFileManager(
                new FileManager(root.resolve("constraints.bin"))
        );
    }

    private static void test(
            String name,
            TestAction action
    ) throws Exception {

        Path root = Files.createTempDirectory(
                "JaliDB_ConstraintPersistence_"
        );

        try {
            action.execute(root);

            passed++;

            System.out.println("[PASS] " + name);

        } catch (Throwable exception) {

            failed++;

            System.out.println("[FAIL] " + name);

            exception.printStackTrace(System.out);

        } finally {

            deleteDirectory(root);
        }
    }

    private static void deleteDirectory(
            Path root
    ) throws Exception {

        if (!Files.exists(root)) {
            return;
        }

        try (var paths = Files.walk(root)) {

            for (Path path : paths
                    .sorted(Comparator.reverseOrder())
                    .toList()) {

                Files.deleteIfExists(path);
            }
        }
    }

    public static void main(String[] args) throws Exception {

        System.out.println();
        System.out.println("========================================");
        System.out.println(" JALIDB AUTO_INCREMENT PERSISTENCE TESTS");
        System.out.println("========================================");

        // P01: Save sequence state to disk.
        test("P01 - Save sequence state", root -> {

            ConstraintManager manager =
                    createManager(root);

            manager.prepareInsert(Collections.emptyMap());
            manager.prepareInsert(Collections.emptyMap());

            ConstraintFileManager fileManager =
                    createFileManager(root);

            fileManager.saveConstraints(
                    Collections.singletonList(
                            new ConstraintFileManager.ConstraintDefinition(
                                    ConstraintFileManager.ConstraintType.AUTO_INCREMENT,
                                    Collections.singletonList("id"),
                                    null,
                                    null,
                                    10,
                                    5,
                                    10
                            )
                    )
            );

            fileManager.saveAutoIncrementState(manager);

            List<ConstraintFileManager.ConstraintDefinition> loaded =
                    fileManager.loadConstraints();

            check(
                    loaded.size() == 1,
                    "One constraint was loaded"
            );

            check(
                    loaded.get(0).getNextValue() == 20,
                    "Persisted next value is 20"
            );
        });

        // P02: Restore sequence after creating a fresh manager.
        test("P02 - Restore sequence after reload", root -> {

            ConstraintManager original =
                    createManager(root.resolve("original"));

            original.prepareInsert(Collections.emptyMap());
            original.prepareInsert(Collections.emptyMap());

            ConstraintFileManager fileManager =
                    createFileManager(root);

            fileManager.saveConstraints(
                    Collections.singletonList(
                            new ConstraintFileManager.ConstraintDefinition(
                                    ConstraintFileManager.ConstraintType.AUTO_INCREMENT,
                                    Collections.singletonList("id"),
                                    null,
                                    null,
                                    10,
                                    5,
                                    10
                            )
                    )
            );

            fileManager.saveAutoIncrementState(original);

            ConstraintManager restored =
                    createManager(root.resolve("restored"));

            fileManager.restoreAutoIncrementState(restored);

            Map<String, String> record =
                    restored.prepareInsert(Collections.emptyMap());

            check(
                    "20".equals(record.get("id")),
                    "Next generated value after reload is 20"
            );

            check(
                    restored.getAutoIncrementNextValues().get("id") == 25,
                    "Following sequence value is 25"
            );
        });

        // P03: Preserve unrelated constraints.
        test("P03 - Preserve unrelated constraints", root -> {

            ConstraintManager manager =
                    createManager(root.resolve("manager"));

            manager.prepareInsert(Collections.emptyMap());

            ConstraintFileManager fileManager =
                    createFileManager(root);

            List<ConstraintFileManager.ConstraintDefinition> definitions =
                    new ArrayList<>();

            definitions.add(
                    new ConstraintFileManager.ConstraintDefinition(
                            ConstraintFileManager.ConstraintType.AUTO_INCREMENT,
                            Collections.singletonList("id"),
                            null,
                            null,
                            10,
                            5,
                            10
                    )
            );

            definitions.add(
                    new ConstraintFileManager.ConstraintDefinition(
                            ConstraintFileManager.ConstraintType.NOT_NULL,
                            Collections.singletonList("name"),
                            null,
                            null,
                            0,
                            0,
                            0
                    )
            );

            fileManager.saveConstraints(definitions);

            fileManager.saveAutoIncrementState(manager);

            List<ConstraintFileManager.ConstraintDefinition> loaded =
                    fileManager.loadConstraints();

            check(
                    loaded.size() == 2,
                    "Both constraint definitions remain present"
            );

            check(
                    loaded.get(1).getType()
                            == ConstraintFileManager.ConstraintType.NOT_NULL,
                    "NOT_NULL constraint was preserved"
            );
        });

        // P04: Reject mismatched runtime state.
        test("P04 - Reject missing runtime sequence", root -> {

            ConstraintManager manager =
                    createManager(root.resolve("manager"));

            ConstraintFileManager fileManager =
                    createFileManager(root);

            fileManager.saveConstraints(
                    Collections.singletonList(
                            new ConstraintFileManager.ConstraintDefinition(
                                    ConstraintFileManager.ConstraintType.AUTO_INCREMENT,
                                    Collections.singletonList("id"),
                                    null,
                                    null,
                                    10,
                                    5,
                                    10
                            )
                    )
            );

            ConstraintManager emptyManager =
                    new ConstraintManager(
                            new TableIndexManager(
                                    new DirectoryManager(root.resolve("empty"))
                            )
                    );

            boolean rejected = false;

            try {
                fileManager.saveAutoIncrementState(emptyManager);
            } catch (java.io.IOException expected) {
                rejected = true;
            }

            check(
                    rejected,
                    "Mismatched runtime and persisted state is rejected"
            );
        });

        // P05: Reject restoration into an incompatible manager.
        test("P05 - Reject incompatible restoration", root -> {

            ConstraintFileManager fileManager =
                    createFileManager(root);

            fileManager.saveConstraints(
                    Collections.singletonList(
                            new ConstraintFileManager.ConstraintDefinition(
                                    ConstraintFileManager.ConstraintType.AUTO_INCREMENT,
                                    Collections.singletonList("id"),
                                    null,
                                    null,
                                    10,
                                    5,
                                    20
                            )
                    )
            );

            ConstraintManager emptyManager =
                    new ConstraintManager(
                            new TableIndexManager(
                                    new DirectoryManager(root.resolve("empty"))
                            )
                    );

            boolean rejected = false;

            try {
                fileManager.restoreAutoIncrementState(emptyManager);
            } catch (java.io.IOException expected) {
                rejected = true;
            }

            check(
                    rejected,
                    "Restoring into a manager without the column is rejected"
            );
        });

        System.out.println();
        System.out.println("========================================");
        System.out.println(" RESULTS");
        System.out.println("========================================");

        System.out.println("TESTS PASSED: " + passed);
        System.out.println("TESTS FAILED: " + failed);

        if (failed > 0) {
            throw new AssertionError(
                    "AUTO_INCREMENT PERSISTENCE TESTS FAILED"
            );
        }

        System.out.println();
        System.out.println(
                "ALL AUTO_INCREMENT PERSISTENCE TESTS PASSED!"
        );
    }
}