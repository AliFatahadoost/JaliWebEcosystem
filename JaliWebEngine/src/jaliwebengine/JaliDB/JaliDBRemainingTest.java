package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Instructions.*;
import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Templates.ConstraintsTemplates;
import jaliwebengine.JaliDB.Templates.DataTypeTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Templates.TableTemplates;
import jaliwebengine.JaliDB.JaliDBNetoworking.JaliDBRequestServer;
import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * JaliDB Remaining Systems Test Suite.
 *
 * Keep this separate from JaliDBMasterTest. It focuses on systems not
 * covered by the first 20-test suite:
 *
 * 1. SQL statement parsing and instruction compilation.
 * 2. Parameter separation and reserved-marker protection.
 * 3. Main instruction queue persistence and validation.
 * 4. Worker queue persistence, optimizer distribution and execution.
 * 5. Synchronous/asynchronous instruction submission.
 * 6. Database/table lifecycle and restart recovery.
 * 7. TLS server construction and lifecycle.
 *
 * Each test uses an isolated temporary directory.
 *
 * Important: this suite tests compilation/routing and the implemented
 * worker infrastructure. It does NOT claim that SELECT/UPDATE SQL is
 * fully executed end-to-end. The current source does not expose a single
 * public runQuery API, and JaliWebEngine.main is empty.
 */
public final class JaliDBRemainingTest {

    private static int passed;
    private static int failed;

    @FunctionalInterface
    private interface TestAction {
        void run(Path root) throws Exception;
    }

    private JaliDBRemainingTest() {
    }

    public static void main(String[] args) {
        passed = 0;
        failed = 0;

        System.out.println();
        System.out.println("==================================================");
        System.out.println("       JALIDB REMAINING SYSTEMS TEST SUITE");
        System.out.println("==================================================");

        System.out.println("\n--- SECTION A: SQL PARSING ---");
        runTest("A01 - CREATE DATABASE parses", JaliDBRemainingTest::parseCreateDatabase);
        runTest("A02 - DROP DATABASE parses", JaliDBRemainingTest::parseDropDatabase);
        runTest("A03 - CREATE TABLE parses columns", JaliDBRemainingTest::parseCreateTable);
        runTest("A04 - DROP TABLE parses", JaliDBRemainingTest::parseDropTable);
        runTest("A05 - TRUNCATE TABLE parses", JaliDBRemainingTest::parseTruncate);
        runTest("A06 - ALTER ADD COLUMN parses", JaliDBRemainingTest::parseAlterAdd);
        runTest("A07 - ALTER DROP COLUMN parses", JaliDBRemainingTest::parseAlterDrop);
        runTest("A08 - INSERT parses columns and values", JaliDBRemainingTest::parseInsert);
        runTest("A09 - UPDATE parses assignments and WHERE", JaliDBRemainingTest::parseUpdate);
        runTest("A10 - SELECT parses WHERE and ORDER BY", JaliDBRemainingTest::parseSelect);
        runTest("A11 - Malformed SQL is rejected", JaliDBRemainingTest::rejectMalformedSql);
        runTest("A12 - Unterminated backtick string is rejected", JaliDBRemainingTest::rejectUnterminatedString);

        System.out.println("\n--- SECTION B: COMPILATION & PARAMETER SAFETY ---");
        runTest("B01 - Pipeline maps INSERT to INSERT instruction", JaliDBRemainingTest::compileInsert);
        runTest("B02 - Pipeline maps SELECT to SELECT instruction", JaliDBRemainingTest::compileSelect);
        runTest("B03 - Pipeline maps ALTER ADD correctly", JaliDBRemainingTest::compileAlter);
        runTest("B04 - Parameter values remain separate from SQL", JaliDBRemainingTest::parameterSeparation);
        runTest("B05 - SQL-looking parameter remains data", JaliDBRemainingTest::parameterInjectionIsData);
        runTest("B06 - Placeholder inside backtick string is not parameter", JaliDBRemainingTest::questionMarkInsideString);
        runTest("B07 - Missing parameter is rejected", JaliDBRemainingTest::rejectMissingParameter);
        runTest("B08 - Extra parameter is rejected", JaliDBRemainingTest::rejectExtraParameter);
        runTest("B09 - Caller-supplied reserved marker is rejected", JaliDBRemainingTest::rejectReservedMarker);
        runTest("B10 - Compiled instruction passes validator", JaliDBRemainingTest::compiledInstructionValidates);

        System.out.println("\n--- SECTION C: MAIN QUEUE & PERSISTENCE ---");
        runTest("C01 - Main queue respects configured capacity", JaliDBRemainingTest::queueCapacity);
        runTest("C02 - Queue snapshot cannot mutate queue", JaliDBRemainingTest::queueSnapshotImmutable);
        runTest("C03 - Main instruction queue survives persistence reload", JaliDBRemainingTest::mainQueueRecovery);
        runTest("C04 - Corrupt instruction checksum is rejected atomically", JaliDBRemainingTest::corruptMainQueueRejected);
        runTest("C05 - Queue recovery rejects insufficient capacity atomically", JaliDBRemainingTest::mainQueueCapacityRecovery);
        runTest("C06 - Synchronous submission persists compiled instruction", JaliDBRemainingTest::synchronousSubmission);
        runTest("C07 - Async compilation persists submitted instruction", JaliDBRemainingTest::asyncSubmission);
        runTest("C08 - Concurrent async submissions are not lost", JaliDBRemainingTest::concurrentAsyncSubmission);
        runTest("C09 - Synchronous submission rejects a full queue", JaliDBRemainingTest::synchronousSubmissionHonorsCapacity);
        runTest("C10 - Async submission rejects a full queue", JaliDBRemainingTest::asyncSubmissionHonorsCapacity);

        System.out.println("\n--- SECTION D: WORKERS, OPTIMIZER & RECOVERY ---");
        runTest("D01 - Worker queue survives manager reconstruction", JaliDBRemainingTest::workerQueueRecovery);
        runTest("D02 - Optimizer distributes compatible instructions", JaliDBRemainingTest::optimizerDistribution);
        runTest("D03 - Optimizer preserves main queue if no worker exists", JaliDBRemainingTest::optimizerWithoutWorker);
        runTest("D04 - Worker executes and completes instruction", JaliDBRemainingTest::workerSuccessfulExecution);
        runTest("D05 - Worker retries failed instruction", JaliDBRemainingTest::workerRetry);
        runTest("D06 - Worker records permanently failed instruction", JaliDBRemainingTest::workerPermanentFailure);
        runTest("D07 - Worker manager registers and shuts down workers", JaliDBRemainingTest::workerManagerLifecycle);
        runTest("D08 - Execution engine dispatches registered handlers", JaliDBRemainingTest::executionEngineDispatch);
        runTest("D09 - Database handler creates and drops databases", JaliDBRemainingTest::databaseHandlerLifecycle);

        System.out.println("\n--- SECTION E: DATABASE & TABLE LIFECYCLE ---");
        runTest("E01 - Engine rejects database operations before initialize", JaliDBRemainingTest::engineRequiresInitialization);
        runTest("E02 - Database creation survives engine restart", JaliDBRemainingTest::databaseRestartRecovery);
        runTest("E03 - Duplicate database names are rejected case-insensitively", JaliDBRemainingTest::duplicateDatabaseRejected);
        runTest("E04 - Database drop survives engine restart", JaliDBRemainingTest::databaseDropRecovery);
        runTest("E05 - Table schema survives database restart", JaliDBRemainingTest::tableRestartRecovery);
        runTest("E06 - Dropped table stays dropped after restart", JaliDBRemainingTest::tableDropRecovery);

        System.out.println("\n--- SECTION F: TLS SERVER LIFECYCLE ---");
        runTest("F01 - TLS server starts and closes cleanly", JaliDBRemainingTest::tlsServerLifecycle);
        runTest("F02 - TLS server rejects invalid configuration", JaliDBRemainingTest::tlsServerRejectsInvalidConfiguration);

        System.out.println();
        System.out.println("==================================================");
        System.out.println("REMAINING SYSTEMS TEST RESULTS");
        System.out.println("TESTS PASSED: " + passed);
        System.out.println("TESTS FAILED: " + failed);
        System.out.println("TOTAL: " + (passed + failed));
        System.out.println("==================================================");

        if (failed != 0) {
            throw new AssertionError(
                    "Remaining systems suite failed. Inspect the failing tests."
            );
        }

        System.out.println("ALL REMAINING SYSTEM TESTS PASSED!");
    }

    // ---------------------------------------------------------
    // Harness
    // ---------------------------------------------------------

    private static void runTest(String name, TestAction action) {
        Path root = null;
        try {
            root = Files.createTempDirectory("jalidb-remaining-");
            action.run(root);
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable error) {
            failed++;
            System.err.println("[FAIL] " + name);
            error.printStackTrace();
        } finally {
            if (root != null) {
                try {
                    deleteRecursively(root);
                } catch (Exception cleanupError) {
                    failed++;
                    System.err.println("[FAIL] Temporary directory cleanup");
                    cleanupError.printStackTrace();
                }
            }
        }
    }

    // ---------------------------------------------------------
    // Section A: SQL parsing
    // ---------------------------------------------------------

    private static void parseCreateDatabase(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse("CREATE DATABASE sales");
        assertEquals(SqlStatementParser.StatementType.CREATE_DATABASE,
                parsed.getType(), "Wrong statement type.");
        assertEquals("sales", parsed.getDatabaseName(), "Wrong database name.");
    }

    private static void parseDropDatabase(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse("DROP DATABASE sales");
        assertEquals(SqlStatementParser.StatementType.DROP_DATABASE,
                parsed.getType(), "Wrong statement type.");
        assertEquals("sales", parsed.getDatabaseName(), "Wrong database name.");
    }

    private static void parseCreateTable(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse(
                        "CREATE TABLE users (id Numeric(10), name Text(50))"
                );
        assertEquals(SqlStatementParser.StatementType.CREATE_TABLE,
                parsed.getType(), "Wrong statement type.");
        assertEquals("users", parsed.getTableName(), "Wrong table name.");
        assertEquals(2L, parsed.getColumnDefinitions().size(),
                "Expected two column definitions.");
    }

    private static void parseDropTable(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse("DROP TABLE users");
        assertEquals(SqlStatementParser.StatementType.DROP_TABLE,
                parsed.getType(), "Wrong statement type.");
        assertEquals("users", parsed.getTableName(), "Wrong table name.");
    }

    private static void parseTruncate(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse("TRUNCATE TABLE users");
        assertEquals(SqlStatementParser.StatementType.TRUNCATE_TABLE,
                parsed.getType(), "Wrong statement type.");
        assertEquals("users", parsed.getTableName(), "Wrong table name.");
    }

    private static void parseAlterAdd(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse(
                        "ALTER TABLE users ADD COLUMN age Numeric(10)"
                );
        assertEquals(SqlStatementParser.StatementType.ALTER_TABLE,
                parsed.getType(), "Wrong statement type.");
        assertEquals(SqlStatementParser.AlterOperation.ADD_COLUMN,
                parsed.getAlterOperation(), "Wrong ALTER operation.");
        assertEquals("age Numeric(10)", parsed.getColumnDefinition(),
                "Wrong added column definition.");
    }

    private static void parseAlterDrop(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse(
                        "ALTER TABLE users DROP COLUMN age"
                );
        assertEquals(SqlStatementParser.AlterOperation.DROP_COLUMN,
                parsed.getAlterOperation(), "Wrong ALTER operation.");
        assertEquals("age", parsed.getColumnDefinition(),
                "Wrong dropped column name.");
    }

    private static void parseInsert(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse(
                        "INSERT INTO users (id, name) VALUES (1, `Ada`)"
                );
        assertEquals(SqlStatementParser.StatementType.INSERT,
                parsed.getType(), "Wrong statement type.");
        assertEquals(2L, parsed.getColumns().size(),
                "Wrong INSERT column count.");
        assertEquals(2L, parsed.getValues().size(),
                "Wrong INSERT value count.");
        assertEquals("`Ada`", parsed.getValues().get(1),
                "Backtick value was not preserved.");
    }

    private static void parseUpdate(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse(
                        "UPDATE users SET name = `Ada`, age = 36 WHERE id = 1"
                );
        assertEquals(SqlStatementParser.StatementType.UPDATE,
                parsed.getType(), "Wrong statement type.");
        assertEquals(2L, parsed.getAssignments().size(),
                "Wrong assignment count.");
        assertTrue(parsed.hasWhere(), "WHERE clause was not parsed.");
        assertTrue(parsed.getWhereExpression() != null,
                "WHERE expression tree is missing.");
    }

    private static void parseSelect(Path root) throws Exception {
        SqlStatementParser.ParsedStatement parsed =
                new SqlStatementParser().parse(
                        "SELECT id, name FROM users WHERE age >= 18 ORDER BY id DESC"
                );
        assertEquals(SqlStatementParser.StatementType.SELECT,
                parsed.getType(), "Wrong statement type.");
        assertEquals("users", parsed.getTableName(), "Wrong table name.");
        assertEquals(2L, parsed.getColumns().size(),
                "Wrong SELECT column count.");
        assertTrue(parsed.hasWhere(), "WHERE clause missing.");
        assertTrue(parsed.getAdditionalClauses().containsKey("ORDER BY"),
                "ORDER BY clause missing.");
    }

    private static void rejectMalformedSql(Path root) throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new SqlStatementParser().parse("SELECT FROM"));
        assertThrows(IllegalArgumentException.class,
                () -> new SqlStatementParser().parse("INSERT INTO users VALUES (1)"));
        assertThrows(IllegalArgumentException.class,
                () -> new SqlStatementParser().parse("DROP DATABASE"));
        assertThrows(IllegalArgumentException.class,
                () -> new SqlStatementParser().parse("CREATE TABLE users ("));
    }

    private static void rejectUnterminatedString(Path root) throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new SqlStatementParser().parse(
                        "INSERT INTO users (name) VALUES (`unterminated)"
                ));
    }

    // ---------------------------------------------------------
    // Section B: compilation and parameter safety
    // ---------------------------------------------------------

    private static void compileInsert(Path root) throws Exception {
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "7"
        );
        assertEquals(JaliInstruction.Operation.INSERT,
                instruction.getOperation(), "Wrong instruction operation.");
        assertEquals("users", instruction.getTableName(), "Wrong table.");
        assertEquals(1L, instruction.getParameters().size(),
                "Parameter was not retained.");
    }

    private static void compileSelect(Path root) throws Exception {
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "SELECT id FROM users WHERE id = ?", "testdb", "7"
        );
        assertEquals(JaliInstruction.Operation.SELECT,
                instruction.getOperation(), "Wrong instruction operation.");
        assertTrue(instruction.getArgument("encodedSql").contains("enc(#1)"),
                "Encoded SQL does not contain parameter marker.");
    }

    private static void compileAlter(Path root) throws Exception {
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "ALTER TABLE users ADD COLUMN age Numeric(10)", "testdb"
        );
        assertEquals(JaliInstruction.Operation.ALTER_ADD_COLUMN,
                instruction.getOperation(), "Wrong ALTER operation.");
        assertEquals("ADD_COLUMN", instruction.getArgument("alterOperation"),
                "ALTER operation metadata is incorrect.");
    }

    private static void parameterSeparation(Path root) throws Exception {
        String first = "`Ada`";
        String second = "36";
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (name, age) VALUES (?, ?)",
                "testdb", first, second
        );

        assertTrue(!instruction.getArgument("encodedSql").contains(first),
                "Parameter value leaked into encoded SQL.");
        assertTrue(!instruction.getArgument("encodedSql").contains(second),
                "Numeric parameter leaked into encoded SQL.");
        assertEquals(first, instruction.getParameters().get(0),
                "First parameter order changed.");
        assertEquals(second, instruction.getParameters().get(1),
                "Second parameter order changed.");
    }

    private static void parameterInjectionIsData(Path root) throws Exception {
        String payload = "`); DROP DATABASE sales; --`";
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (name) VALUES (?)", "testdb", payload
        );

        assertEquals(payload, instruction.getParameters().get(0),
                "SQL-looking parameter was modified.");
        assertTrue(!instruction.getArgument("encodedSql").contains("DROP DATABASE"),
                "Parameter payload was interpolated into SQL.");
        assertTrue(instruction.getArgument("encodedSql").contains("enc(#1)"),
                "Placeholder marker is missing.");
    }

    private static void questionMarkInsideString(Path root) throws Exception {
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (name) VALUES (`why?`)", "testdb"
        );
        assertEquals(0L, instruction.getParameters().size(),
                "Question mark inside a string became a parameter.");
        assertTrue(instruction.getArgument("encodedSql").contains("`why?`"),
                "String literal was changed.");
    }

    private static void rejectMissingParameter(Path root) throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new SqlInstructionPipeline().compileInDatabase(
                        "INSERT INTO users (id) VALUES (?)", "testdb"
                ));
    }

    private static void rejectExtraParameter(Path root) throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new SqlInstructionPipeline().compileInDatabase(
                        "INSERT INTO users (id) VALUES (?)", "testdb", "1", "extra"
                ));
    }

    private static void rejectReservedMarker(Path root) throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> new SqlInstructionPipeline().compileInDatabase(
                        "INSERT INTO users (id) VALUES (enc(#1))", "testdb"
                ));
    }

    private static void compiledInstructionValidates(Path root) throws Exception {
        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "UPDATE users SET age = ? WHERE id = ?", "testdb", "30", "1"
        );
        new SqlInstructionValidator().validate(instruction);
        assertTrue(new SqlInstructionValidator().isValid(instruction),
                "Validator rejected a correctly compiled instruction.");
    }

    // ---------------------------------------------------------
    // Section C: main queue and persistence
    // ---------------------------------------------------------

    private static void queueCapacity(Path root) throws Exception {
        InstructionQueue queue = new InstructionQueue(1);
        assertTrue(queue.enqueue(sampleInstruction("1")),
                "First instruction should fit.");
        assertTrue(!queue.enqueue(sampleInstruction("2")),
                "Second instruction should be rejected at capacity.");
        assertEquals(1L, queue.size(), "Queue exceeded configured capacity.");
    }

    private static void queueSnapshotImmutable(Path root) throws Exception {
        InstructionQueue queue = new InstructionQueue();
        queue.enqueue(sampleInstruction("1"));
        List<JaliInstruction> snapshot = queue.snapshot();

        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.clear());
        assertEquals(1L, queue.size(),
                "Mutating snapshot changed the live queue.");
    }

    private static void mainQueueRecovery(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionQueue original = new InstructionQueue();
        original.enqueue(new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "123"
        ));
        persistence.save(original);

        InstructionQueue restored = new InstructionQueue();
        int loaded = persistence.loadInto(restored);

        assertEquals(1L, loaded, "Wrong number of instructions restored.");
        assertEquals(1L, restored.size(), "Restored queue size mismatch.");
        assertEquals("123", restored.peek().getParameters().get(0),
                "Restored parameter value mismatch.");
        assertEquals(JaliInstruction.Operation.INSERT,
                restored.peek().getOperation(), "Restored operation mismatch.");
    }

    private static void corruptMainQueueRejected(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        FileManager file = directory.createInnerFile("main.bin");
        InstructionFileManager persistence = new InstructionFileManager(file);

        InstructionQueue original = new InstructionQueue();
        original.enqueue(sampleInstruction("x"));
        persistence.save(original);

        byte[] bytes = file.readAllBytes();
        bytes[bytes.length - 1] ^= 0x01;
        file.overwriteAll(bytes);
        file.force(true);

        InstructionQueue destination = new InstructionQueue();
        assertThrows(IOException.class, () -> persistence.loadInto(destination));
        assertEquals(0L, destination.size(),
                "Corrupt file partially populated destination queue.");
    }

    private static void mainQueueCapacityRecovery(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionQueue source = new InstructionQueue();
        source.enqueue(sampleInstruction("1"));
        source.enqueue(sampleInstruction("2"));
        persistence.save(source);

        InstructionQueue tooSmall = new InstructionQueue(1);
        assertThrows(IOException.class, () -> persistence.loadInto(tooSmall));
        assertEquals(0L, tooSmall.size(),
                "Failed capacity check partially restored queue.");
    }

    private static void synchronousSubmission(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionQueue queue = new InstructionQueue();
        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionSubmissionManager submitter =
                new InstructionSubmissionManager(
                        new SqlInstructionPipeline(), queue, persistence
                );

        JaliInstruction submitted = submitter.submitInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "42"
        );

        assertEquals(1L, queue.size(), "Submission did not enter main queue.");
        assertTrue(persistence.getFileManager().getFileSize() > 0,
                "Submission was not persisted.");
        assertEquals(submitted.getInstructionId(),
                queue.peek().getInstructionId(),
                "Returned instruction differs from queued instruction.");
    }

    private static void asyncSubmission(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionQueue queue = new InstructionQueue();
        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionCompilationService service =
                new InstructionCompilationService(
                        new SqlInstructionPipeline(), queue, persistence, 2, 8
                );

        try {
            JaliInstruction result = service.submitAsyncInDatabase(
                    "INSERT INTO users (id) VALUES (?)", "testdb", "99"
            ).get(10, TimeUnit.SECONDS);

            assertEquals(1L, queue.size(), "Async instruction not queued.");
            assertEquals("99", result.getParameters().get(0),
                    "Async parameter was changed.");
            assertTrue(persistence.getFileManager().getFileSize() > 0,
                    "Async queue was not persisted.");
        } finally {
            service.shutdown();
            assertTrue(service.awaitTermination(10000),
                    "Compilation service did not terminate.");
        }
    }

    private static void concurrentAsyncSubmission(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionQueue queue = new InstructionQueue();
        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionCompilationService service =
                new InstructionCompilationService(
                        new SqlInstructionPipeline(), queue, persistence, 4, 32
                );

        try {
            List<CompletableFuture<JaliInstruction>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futures.add(service.submitAsyncInDatabase(
                        "INSERT INTO users (id) VALUES (?)",
                        "testdb", Integer.toString(i)
                ));
            }

            CompletableFuture.allOf(
                    futures.toArray(new CompletableFuture<?>[0])
            ).get(20, TimeUnit.SECONDS);

            assertEquals(20L, queue.size(),
                    "Concurrent compilation lost or duplicated submissions.");

            InstructionQueue restored = new InstructionQueue();
            persistence.loadInto(restored);
            assertEquals(20L, restored.size(),
                    "Persisted queue does not contain all submissions.");
        } finally {
            service.shutdown();
            assertTrue(service.awaitTermination(10000),
                    "Compilation service did not terminate.");
        }
    }


    private static void synchronousSubmissionHonorsCapacity(Path root)
            throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionQueue queue = new InstructionQueue(1);
        queue.enqueue(sampleInstruction("already queued"));

        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionSubmissionManager submitter =
                new InstructionSubmissionManager(
                        new SqlInstructionPipeline(), queue, persistence
                );

        assertThrows(IllegalStateException.class,
                () -> submitter.submitInDatabase(
                        "INSERT INTO users (id) VALUES (?)", "testdb", "2"
                ));
        assertEquals(1L, queue.size(),
                "Rejected submission changed the full queue.");
    }

    private static void asyncSubmissionHonorsCapacity(Path root)
            throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionQueue queue = new InstructionQueue(1);
        queue.enqueue(sampleInstruction("already queued"));

        InstructionFileManager persistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        InstructionCompilationService service =
                new InstructionCompilationService(
                        new SqlInstructionPipeline(), queue, persistence, 1, 4
                );

        try {
            CompletableFuture<JaliInstruction> future = service.submitAsyncInDatabase(
                    "INSERT INTO users (id) VALUES (?)", "testdb", "2"
            );

            assertThrows(Exception.class,
                    () -> future.get(10, TimeUnit.SECONDS));
            assertEquals(1L, queue.size(),
                    "Rejected async submission changed the full queue.");
        } finally {
            service.shutdown();
            assertTrue(service.awaitTermination(10000),
                    "Compilation service did not terminate.");
        }
    }

    // ---------------------------------------------------------
    // Section D: worker queues, optimizer and execution
    // ---------------------------------------------------------

    private static void workerQueueRecovery(Path root) throws Exception {
        DirectoryManager workersDirectory =
                new DirectoryManager(root.resolve("workers"));

        WorkerQueueManager first = new WorkerQueueManager(workersDirectory);
        first.registerWorker(7);

        JaliInstruction instruction = sampleInstruction("worker");
        instruction.assignWorker(7);
        first.getQueue(7).enqueue(instruction);
        first.saveWorkerQueue(7);

        WorkerQueueManager recovered = new WorkerQueueManager(
                new DirectoryManager(root.resolve("workers"))
        );
        recovered.registerWorker(7);

        assertTrue(recovered.hasWorker(7), "Worker ID was not restored.");
        assertEquals(1L, recovered.getQueue(7).size(),
                "Worker pending queue was not restored.");
        assertEquals(7L,
                recovered.getQueue(7).peek().getWorkerId().longValue(),
                "Restored instruction has the wrong worker ID.");
    }

    private static void optimizerDistribution(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        FileManager mainFile = directory.createInnerFile("main.bin");
        InstructionFileManager mainPersistence =
                new InstructionFileManager(mainFile);
        InstructionQueue mainQueue = new InstructionQueue();

        mainQueue.enqueue(new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "1"
        ));
        mainQueue.enqueue(new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "2"
        ));
        mainPersistence.save(mainQueue);

        WorkerQueueManager workers = new WorkerQueueManager(
                directory.createInnerDir("workers")
        );
        workers.registerWorker(1);
        workers.registerWorker(2);

        InstructionOptimizer optimizer = new InstructionOptimizer(
                mainQueue, mainPersistence, workers, 10
        );

        int moved = optimizer.optimizeOnce();

        assertEquals(2L, moved, "Optimizer did not distribute compatible batch.");
        assertEquals(0L, mainQueue.size(), "Main queue still contains distributed work.");
        assertEquals(2L, workers.getTotalPendingInstructions(),
                "Worker queues do not contain distributed work.");
        assertTrue(workers.getQueue(1).peek().getWorkerId() != null,
                "Distributed instruction was not assigned.");
    }

    private static void optimizerWithoutWorker(Path root) throws Exception {
        DirectoryManager directory = new DirectoryManager(root);
        InstructionQueue mainQueue = new InstructionQueue();
        InstructionFileManager mainPersistence =
                new InstructionFileManager(directory.createInnerFile("main.bin"));

        mainQueue.enqueue(new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "1"
        ));
        mainPersistence.save(mainQueue);

        WorkerQueueManager workers = new WorkerQueueManager(
                directory.createInnerDir("workers")
        );
        InstructionOptimizer optimizer = new InstructionOptimizer(
                mainQueue, mainPersistence, workers, 5
        );

        assertEquals(0L, optimizer.optimizeOnce(),
                "Optimizer should not dispatch without workers.");
        assertEquals(1L, mainQueue.size(),
                "Optimizer lost work when no worker was available.");
    }

    private static void workerSuccessfulExecution(Path root) throws Exception {
        WorkerQueueManager queues = new WorkerQueueManager(
                new DirectoryManager(root.resolve("workers"))
        );
        queues.registerWorker(1);

        JaliInstruction instruction = sampleInstruction("ok");
        instruction.assignWorker(1);
        queues.getQueue(1).enqueue(instruction);
        queues.saveWorkerQueue(1);

        AtomicInteger calls = new AtomicInteger();
        InstructionWorker worker = new InstructionWorker(
                1, queues,
                ignored -> {
                    calls.incrementAndGet();
                    return InstructionExecutionResult.success("done", 1);
                },
                2, 0
        );

        assertTrue(worker.executeNext(), "Worker did not process instruction.");
        assertEquals(1L, calls.get(), "Executor call count mismatch.");
        assertEquals(JaliInstruction.ExecutionStatus.COMPLETED,
                instruction.getStatus(), "Instruction not marked completed.");
        assertEquals(0L, worker.getPendingInstructionCount(),
                "Completed instruction remained pending.");
    }

    private static void workerRetry(Path root) throws Exception {
        WorkerQueueManager queues = new WorkerQueueManager(
                new DirectoryManager(root.resolve("workers"))
        );
        queues.registerWorker(1);

        JaliInstruction instruction = sampleInstruction("retry");
        instruction.assignWorker(1);
        queues.getQueue(1).enqueue(instruction);
        queues.saveWorkerQueue(1);

        AtomicInteger calls = new AtomicInteger();
        InstructionWorker worker = new InstructionWorker(
                1, queues,
                ignored -> {
                    if (calls.incrementAndGet() == 1) {
                        return InstructionExecutionResult.failure("temporary failure");
                    }
                    return InstructionExecutionResult.success("recovered", 1);
                },
                2, 0
        );

        worker.executeNext();

        assertEquals(1L, worker.getPendingInstructionCount(),
                "Failed instruction was not returned for retry.");

        // A retry must remain assigned to the same worker after reset.
        assertEquals(1L, queues.getQueue(1).peek().getWorkerId().longValue(),
                "Retry lost its worker assignment.");

        worker.executeNext();

        assertEquals(2L, calls.get(), "Instruction was not retried exactly once.");
        assertEquals(JaliInstruction.ExecutionStatus.COMPLETED,
                instruction.getStatus(), "Retried instruction did not complete.");
        assertEquals(0L, worker.getPendingInstructionCount(),
                "Retried instruction remains pending.");
    }

    private static void workerPermanentFailure(Path root) throws Exception {
        WorkerQueueManager queues = new WorkerQueueManager(
                new DirectoryManager(root.resolve("workers"))
        );
        queues.registerWorker(1);

        JaliInstruction instruction = sampleInstruction("permanent");
        instruction.assignWorker(1);
        queues.getQueue(1).enqueue(instruction);
        queues.saveWorkerQueue(1);

        InstructionWorker worker = new InstructionWorker(
                1, queues,
                ignored -> InstructionExecutionResult.failure("permanent failure"),
                1, 0
        );

        worker.executeNext();

        assertEquals(0L, worker.getPendingInstructionCount(),
                "Permanently failed instruction remains in active queue.");
        assertEquals(1L, worker.getFailedInstructions().size(),
                "Permanently failed instruction was not retained for inspection.");
        assertEquals(JaliInstruction.ExecutionStatus.FAILED,
                worker.getFailedInstructions().get(0).getStatus(),
                "Failed instruction status is incorrect.");
    }

    private static void workerManagerLifecycle(Path root) throws Exception {
        WorkerQueueManager queues = new WorkerQueueManager(
                new DirectoryManager(root.resolve("workers"))
        );
        queues.registerWorker(1);
        queues.registerWorker(2);

        InstructionWorkerManager manager = new InstructionWorkerManager(
                queues,
                ignored -> InstructionExecutionResult.success("ok"),
                2,
                5
        );

        manager.registerAllWorkers();
        assertEquals(2L, manager.getWorkerCount(),
                "Worker manager did not register both workers.");
        assertTrue(manager.hasWorker(1) && manager.hasWorker(2),
                "Registered worker IDs missing.");
        manager.shutdown();
        assertTrue(manager.areAllWorkersStopped(),
                "Worker manager did not stop all workers.");
    }


    private static void executionEngineDispatch(Path root) throws Exception {
        InstructionExecutionEngine engine = new InstructionExecutionEngine();
        AtomicInteger calls = new AtomicInteger();

        engine.registerHandler(
                JaliInstruction.Operation.INSERT,
                instruction -> {
                    calls.incrementAndGet();
                    return InstructionExecutionResult.success("handled", 1);
                }
        );

        JaliInstruction instruction = new SqlInstructionPipeline().compileInDatabase(
                "INSERT INTO users (id) VALUES (?)", "testdb", "5"
        );

        InstructionExecutionResult result = engine.execute(instruction);

        assertTrue(result.isSuccessful(), "Registered handler did not succeed.");
        assertEquals(1L, result.getAffectedRows(),
                "Execution result affected-row count mismatch.");
        assertEquals(1L, calls.get(), "Handler was not called exactly once.");

        engine.unregisterHandler(JaliInstruction.Operation.INSERT);
        assertThrows(UnsupportedOperationException.class,
                () -> engine.execute(instruction));
    }

    private static void databaseHandlerLifecycle(Path root) throws Exception {
        JaliDBMainEngine databaseEngine =
                new JaliDBMainEngine(root.resolve("engine"));
        databaseEngine.initialize();

        try {
            InstructionExecutionEngine execution =
                    new InstructionExecutionEngine();
            DatabaseInstructionHandler handler =
                    new DatabaseInstructionHandler(databaseEngine);
            handler.registerWith(execution);

            JaliInstruction create = new SqlInstructionPipeline().compile(
                    "CREATE DATABASE HandlerDB"
            );

            InstructionExecutionResult created = execution.execute(create);
            assertTrue(created.isSuccessful(),
                    "Database handler failed to create database.");
            assertTrue(databaseEngine.getDatabase("HandlerDB") != null,
                    "Database handler did not persist database creation.");

            JaliInstruction drop = new SqlInstructionPipeline().compile(
                    "DROP DATABASE HandlerDB"
            );

            InstructionExecutionResult dropped = execution.execute(drop);
            assertTrue(dropped.isSuccessful(),
                    "Database handler failed to drop database.");
            assertThrows(IllegalArgumentException.class,
                    () -> databaseEngine.getDatabase("HandlerDB"));
        } finally {
            databaseEngine.shutdown();
        }
    }

    // ---------------------------------------------------------
    // Section E: database and table lifecycle
    // ---------------------------------------------------------

    private static void engineRequiresInitialization(Path root) throws Exception {
        JaliDBMainEngine engine = new JaliDBMainEngine(root.resolve("db"));
        assertThrows(IllegalStateException.class,
                () -> engine.createDatabase("sales"));
        assertThrows(IllegalStateException.class,
                () -> engine.getDatabases());
    }

    private static void databaseRestartRecovery(Path root) throws Exception {
        Path storage = root.resolve("engine");

        JaliDBMainEngine first = new JaliDBMainEngine(storage);
        first.initialize();
        first.createDatabase("Sales");
        first.shutdown();

        JaliDBMainEngine second = new JaliDBMainEngine(storage);
        second.initialize();
        try {
            assertTrue(second.getDatabase("sales") != null,
                    "Database was not recovered case-insensitively.");
            assertEquals(1L, second.getDatabases().size(),
                    "Recovered database count mismatch.");
        } finally {
            second.shutdown();
        }
    }

    private static void duplicateDatabaseRejected(Path root) throws Exception {
        JaliDBMainEngine engine = new JaliDBMainEngine(root.resolve("engine"));
        engine.initialize();
        try {
            engine.createDatabase("Sales");
            assertThrows(IllegalArgumentException.class,
                    () -> engine.createDatabase("sales"));
            assertEquals(1L, engine.getDatabases().size(),
                    "Duplicate database changed registry.");
        } finally {
            engine.shutdown();
        }
    }

    private static void databaseDropRecovery(Path root) throws Exception {
        Path storage = root.resolve("engine");

        JaliDBMainEngine first = new JaliDBMainEngine(storage);
        first.initialize();
        first.createDatabase("Temporary");
        first.dropDatabase("Temporary");
        first.shutdown();

        JaliDBMainEngine second = new JaliDBMainEngine(storage);
        second.initialize();
        try {
            assertEquals(0L, second.getDatabases().size(),
                    "Dropped database reappeared after restart.");
            assertThrows(IllegalArgumentException.class,
                    () -> second.getDatabase("Temporary"));
        } finally {
            second.shutdown();
        }
    }

    private static void tableRestartRecovery(Path root) throws Exception {
        Path storage = root.resolve("engine");

        JaliDBMainEngine first = new JaliDBMainEngine(storage);
        first.initialize();
        first.createDatabase("App");
        DataBaseTemplates db = first.getDatabase("App");
        db.createTable(
                "Customers",
                Collections.singletonList(numericColumn("id")),
                Collections.<ConstraintsTemplates>emptyList()
        );
        first.shutdown();

        JaliDBMainEngine second = new JaliDBMainEngine(storage);
        second.initialize();
        try {
            TableTemplates table = second.getDatabase("App").getTable("customers");
            assertEquals("Customers", table.getTableName(),
                    "Recovered table name mismatch.");
            assertTrue(second.getDatabase("App").hasTable("CUSTOMERS"),
                    "Table registry did not recover.");
        } finally {
            second.shutdown();
        }
    }

    private static void tableDropRecovery(Path root) throws Exception {
        Path storage = root.resolve("engine");

        JaliDBMainEngine first = new JaliDBMainEngine(storage);
        first.initialize();
        first.createDatabase("App");
        DataBaseTemplates db = first.getDatabase("App");
        db.createTable(
                "Temporary",
                Collections.singletonList(numericColumn("id")),
                Collections.<ConstraintsTemplates>emptyList()
        );
        db.dropTable("Temporary");
        first.shutdown();

        JaliDBMainEngine second = new JaliDBMainEngine(storage);
        second.initialize();
        try {
            DataBaseTemplates recovered = second.getDatabase("App");
            assertTrue(!recovered.hasTable("Temporary"),
                    "Dropped table reappeared after restart.");
            assertThrows(IllegalArgumentException.class,
                    () -> recovered.getTable("Temporary"));
        } finally {
            second.shutdown();
        }
    }

    // ---------------------------------------------------------
    // Section F: TLS server lifecycle
    // ---------------------------------------------------------

    private static void tlsServerLifecycle(Path root) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, null, null);

        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }

        JaliDBRequestServer server = new JaliDBRequestServer(
                context,
                port,
                4,
                2,
                8,
                4096,
                5000,
                5000,
                (username, password) -> "tester".equals(username)
                        && "secret".equals(new String(password)),
                query -> "OK:" + query
        );

        try {
            server.start();
            assertTrue(server.isRunning(), "TLS server did not enter running state.");
            assertEquals(port, server.getPort(), "Configured port mismatch.");
        } finally {
            server.close();
        }

        assertTrue(!server.isRunning(), "TLS server remained running after close.");
    }

    private static void tlsServerRejectsInvalidConfiguration(Path root)
            throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, null, null);

        assertThrows(IllegalArgumentException.class,
                () -> new JaliDBRequestServer(
                        context, 0, 4, 2, 8, 4096, 5000, 5000,
                        (u, p) -> true, q -> "ok"
                ));

        assertThrows(IllegalArgumentException.class,
                () -> new JaliDBRequestServer(
                        context, 12345, 0, 2, 8, 4096, 5000, 5000,
                        (u, p) -> true, q -> "ok"
                ));
    }

    // ---------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------

    private static JaliInstruction sampleInstruction(String parameter) {
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("statementType", "INSERT");
        arguments.put("encodedSql", "INSERT INTO users (id) VALUES (enc(#1))");

        return new JaliInstruction(
                JaliInstruction.Operation.INSERT,
                "testdb",
                "users",
                arguments,
                Collections.singletonList(parameter)
        );
    }

    private static ColumnTemplates numericColumn(String name)
            throws Exception {
        return new ColumnTemplates(
                name,
                DataTypeTemplates.loadDataTypeFromMetaData("Numeric(10)")
        );
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(
                    message + " Expected " + expected + ", got " + actual
            );
        }
    }

    private static void assertEquals(String expected, String actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                    message + " Expected " + expected + ", got " + actual
            );
        }
    }

    private static void assertEquals(
            Object expected,
            Object actual,
            String message
    ) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                    message + " Expected " + expected + ", got " + actual
            );
        }
    }

    private static void assertThrows(
            Class<? extends Throwable> expected,
            ThrowingRunnable action
    ) throws Exception {
        try {
            action.run();
        } catch (Throwable actual) {
            if (expected.isInstance(actual)) {
                return;
            }
            throw new AssertionError(
                    "Expected " + expected.getSimpleName()
                            + " but received " + actual.getClass().getSimpleName(),
                    actual
            );
        }
        throw new AssertionError(
                "Expected " + expected.getSimpleName() + " but no exception occurred."
        );
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception error) {
                    throw new RuntimeException(error);
                }
            });
        }
    }
}

