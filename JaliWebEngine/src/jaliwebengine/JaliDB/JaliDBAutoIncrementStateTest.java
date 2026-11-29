package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Constraints.ConstraintManager;
import jaliwebengine.JaliDB.Indexing.TableIndexManager;
import jaliwebengine.JaliUtils.DirectoryManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;

public class JaliDBAutoIncrementStateTest {

    private static int passed = 0;
    private static int failed = 0;

    private static ConstraintManager createManager(
            Path root
    ) throws Exception {

        DirectoryManager tableDirectory =
                new DirectoryManager(root.resolve("table"));

        TableIndexManager indexes =
                new TableIndexManager(tableDirectory);

        ConstraintManager manager =
                new ConstraintManager(indexes);

        manager.addAutoIncrementConstraint(
                "id",
                10,
                5
        );

        return manager;
    }

    private static void test(
            String name,
            TestAction action
    ) throws Exception {

        Path root = Files.createTempDirectory(
                "JaliDB_AutoIncrement_"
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
        System.out.println(" JALIDB AUTO_INCREMENT STATE TESTS");
        System.out.println("========================================");

        // A01: Initial sequence value.
        test("A01 - Initial sequence value", root -> {

            ConstraintManager manager =
                    createManager(root);

            Map<String, String> first =
                    manager.prepareInsert(
                            Collections.emptyMap()
                    );

            check(
                    "10".equals(first.get("id")),
                    "First generated value is 10"
            );
        });

        // A02: Sequence advancement.
        test("A02 - Sequence advancement", root -> {

            ConstraintManager manager =
                    createManager(root);

            Map<String, String> first =
                    manager.prepareInsert(
                            Collections.emptyMap()
                    );

            Map<String, String> second =
                    manager.prepareInsert(
                            Collections.emptyMap()
                    );

            check(
                    "10".equals(first.get("id")),
                    "First generated value is 10"
            );

            check(
                    "15".equals(second.get("id")),
                    "Second generated value is 15"
            );
        });

        // A03: State snapshot.
        test("A03 - Sequence state snapshot", root -> {

            ConstraintManager manager =
                    createManager(root);

            manager.prepareInsert(
                    Collections.emptyMap()
            );

            manager.prepareInsert(
                    Collections.emptyMap()
            );

            Map<String, Long> state =
                    manager.getAutoIncrementNextValues();

            check(
                    state.containsKey("id"),
                    "Snapshot contains the id column"
            );

            check(
                    Long.valueOf(20).equals(state.get("id")),
                    "Next sequence value is 20"
            );
        });

        // A04: State restoration.
        test("A04 - Sequence state restoration", root -> {

            ConstraintManager original =
                    createManager(root.resolve("original"));

            original.prepareInsert(
                    Collections.emptyMap()
            );

            original.prepareInsert(
                    Collections.emptyMap()
            );

            long savedNextValue =
                    original.getAutoIncrementNextValues()
                            .get("id");

            ConstraintManager restored =
                    createManager(root.resolve("restored"));

            restored.restoreAutoIncrementNextValue(
                    "id",
                    savedNextValue
            );

            Map<String, String> restoredRecord =
                    restored.prepareInsert(
                            Collections.emptyMap()
                    );

            check(
                    "20".equals(restoredRecord.get("id")),
                    "Restored sequence generates 20"
            );

            check(
                    Long.valueOf(25).equals(
                            restored.getAutoIncrementNextValues()
                                    .get("id")
                    ),
                    "Next value advances to 25"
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
                    "AUTO_INCREMENT STATE TESTS FAILED"
            );
        }

        System.out.println();
        System.out.println(
                "ALL AUTO_INCREMENT STATE TESTS PASSED!"
        );
    }
}