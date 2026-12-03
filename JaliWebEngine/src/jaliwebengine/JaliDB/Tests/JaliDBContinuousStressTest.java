package jaliwebengine.JaliDB.Tests;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.JaliDBMainEngine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public final class JaliDBContinuousStressTest {

    private static final String DATABASE = "JALIDB_STRESS";

    private static final int INITIAL_TABLES = 10;
    private static final int MAX_TABLES = 300;
    private static final int MAX_WORKERS = 256;

    private static final int TABLE_GROWTH_AMOUNT = 5;
    private static final int TABLE_GROWTH_INTERVAL_SECONDS = 10;

    private static final int REPORT_INTERVAL_SECONDS = 5;
    private static final int DEFAULT_WORKERS = 4;

    private static final List<String> OPERATIONS = List.of(
            "INSERT", "SELECT", "UPDATE", "JOIN"
    );

    private static final List<String> STAGES = List.of(
            "TABLE_SELECTION",
            "TABLE_SELECTION_LOCK_WAIT",
            "SQL_BUILD",
            "ENGINE_RUN_QUERY",
            "TOTAL_OPERATION"
    );

    private static final AtomicLong totalAttempted = new AtomicLong();
    private static final AtomicLong totalCompleted = new AtomicLong();
    private static final AtomicLong totalFailed = new AtomicLong();

    private static final LongAdder intervalAttempted = new LongAdder();
    private static final LongAdder intervalCompleted = new LongAdder();
    private static final LongAdder intervalFailed = new LongAdder();

    private static final AtomicInteger inFlight = new AtomicInteger();
    private static final AtomicInteger peakInFlight = new AtomicInteger();

    private static final AtomicInteger targetWorkers =
            new AtomicInteger(DEFAULT_WORKERS);

    private static final AtomicInteger launchedWorkers =
            new AtomicInteger();

    private static final AtomicLong peakOpsPerSecond =
            new AtomicLong();

    private static final ThreadLocal<String> currentSql =
            new ThreadLocal<>();

    private static final Map<String, ConcurrentLinkedQueue<Long>>
            intervalLatenciesByOperation = new ConcurrentHashMap<>();

    private static final Map<String, LongAdder> totalByOperation =
            new ConcurrentHashMap<>();

    private static final Map<String, LongAdder> intervalCompletedByOperation =
            new ConcurrentHashMap<>();

    private static final Map<String, LongAdder> intervalFailedByOperation =
            new ConcurrentHashMap<>();

    private static final Map<String, StageMetrics> stageMetrics =
            new ConcurrentHashMap<>();

    private static final Map<String, LongAdder> tableSelectionCounts =
            new ConcurrentHashMap<>();

    /*
     * Only the table-creation thread modifies this list.
     *
     * Workers never access this mutable list directly.
     * They read the immutable volatile snapshot below.
     */
    private static final List<String> tables = new ArrayList<>();

    /*
     * Serializes table creation requests without blocking workers.
     *
     * In particular, engine.runQuery(CREATE TABLE ...) is never
     * executed while holding a lock required by table selection.
     */
    private static final Object tableCreationLock = new Object();

    /*
     * Workers read this snapshot without acquiring a monitor.
     *
     * Every published snapshot is immutable.
     */
    private static volatile List<String> tableSnapshot = List.of();

    private static volatile boolean running = true;

    private static Path temporaryDirectory;
    private static JaliDBMainEngine engine;

    private static ThreadPoolExecutor workerExecutor;
    private static ScheduledExecutorService scheduler;
    private static ScheduledExecutorService growthScheduler;

    private static long startTimeMillis;
    private static long stopTimeMillis;

    private static volatile long startTimeNanos;
    private static volatile long lastReportNanos;

    private JaliDBContinuousStressTest() {
    }

    public static void main(String[] args) throws Exception {

        try {

            initializeBenchmark();

            workerExecutor = new ThreadPoolExecutor(
                    0,
                    MAX_WORKERS,
                    60,
                    TimeUnit.SECONDS,
                    new SynchronousQueue<>()
            );

            scheduler = Executors.newSingleThreadScheduledExecutor();
            growthScheduler = Executors.newSingleThreadScheduledExecutor();

            startTimeMillis = System.currentTimeMillis();
            startTimeNanos = System.nanoTime();

            startWorkers(DEFAULT_WORKERS);
            startReporting();

            System.out.println();
            System.out.println("==============================================");
            System.out.println("       JALIDB CONTINUOUS STRESS TEST");
            System.out.println("==============================================");
            System.out.println("Database: " + DATABASE);
            System.out.println("Initial tables: " + INITIAL_TABLES);
            System.out.println("Maximum tables: " + MAX_TABLES);
            System.out.println("Initial workers: " + DEFAULT_WORKERS);
            System.out.println(
                    "Reporting interval: "
                            + REPORT_INTERVAL_SECONDS + " seconds"
            );
            System.out.println("Automatic growth: +5 tables every 10 seconds");
            System.out.println(
                    "Table selection: lock-free immutable snapshots"
            );
            System.out.println();
            printHelp();
            System.out.println();
            System.out.println("Benchmark is running. Enter commands below.");
            System.out.println();

            runConsole();

        } finally {

            shutdownBenchmark();
        }
    }

    // ---------------------------------------------------------
    // INITIALIZATION
    // ---------------------------------------------------------

    private static void initializeBenchmark() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-continuous-stress-");

        System.out.println("Temporary storage: " + temporaryDirectory);
        System.out.println("Initializing JaliDB...");

        engine = new JaliDBMainEngine(temporaryDirectory);
        engine.initialize();

        for (String operation : OPERATIONS) {

            intervalLatenciesByOperation.put(
                    operation,
                    new ConcurrentLinkedQueue<>()
            );

            totalByOperation.put(
                    operation,
                    new LongAdder()
            );

            intervalCompletedByOperation.put(
                    operation,
                    new LongAdder()
            );

            intervalFailedByOperation.put(
                    operation,
                    new LongAdder()
            );
        }

        for (String stage : STAGES) {
            stageMetrics.put(stage, new StageMetrics());
        }

        requireSuccess(engine.runQuery(
                "CREATE DATABASE " + DATABASE
        ));

        createTables(INITIAL_TABLES);

        System.out.println("JaliDB initialized successfully.");
    }

    private static void createTables(int requestedCount)
            throws Exception {

        if (requestedCount < 1 || requestedCount > MAX_TABLES) {
            throw new IllegalArgumentException(
                    "Table count must be between 1 and " + MAX_TABLES
            );
        }

        /*
         * Only table creators wait on this lock.
         *
         * Workers do not acquire it, so table creation cannot
         * stall table selection.
         */
        synchronized (tableCreationLock) {

            while (tables.size() < requestedCount) {

                if (!running && startTimeMillis > 0) {
                    return;
                }

                int tableNumber = tables.size() + 1;
                String tableName = tableName(tableNumber);

                String sql =
                        "CREATE TABLE " + tableName + " ("
                        + "ID NUMERIC PRIMARY KEY IDENTITY(1,1), "
                        + "VALUE_NUM NUMERIC, "
                        + "CATEGORY TEXT(40), "
                        + "PAYLOAD TEXT(200), "
                        + "SCORE NUMERIC"
                        + ")";

                /*
                 * Important:
                 * No worker-selection lock is held during this
                 * potentially expensive database operation.
                 */
                requireSuccess(engine.runQuery(DATABASE, sql));

                tables.add(tableName);

                /*
                 * Publish a new immutable snapshot.
                 * Workers immediately see the new table without
                 * needing to acquire tableCreationLock.
                 */
                tableSnapshot = List.copyOf(tables);

                System.out.println(
                        "[TABLES] Created " + tableName
                                + " (" + tableSnapshot.size()
                                + "/" + MAX_TABLES + ")"
                );
            }
        }
    }

    private static String tableName(int number) {
        return String.format("BENCH_TABLE_%03d", number);
    }

    // ---------------------------------------------------------
    // WORKER MANAGEMENT
    // ---------------------------------------------------------

    private static void startWorkers(int count) {

        if (count < 1 || count > MAX_WORKERS) {
            throw new IllegalArgumentException(
                    "Workers must be between 1 and " + MAX_WORKERS
            );
        }

        targetWorkers.set(count);

        int currentlyLaunched = launchedWorkers.get();

        while (currentlyLaunched < count) {

            int workerId = currentlyLaunched + 1;

            if (!launchedWorkers.compareAndSet(
                    currentlyLaunched,
                    workerId
            )) {
                currentlyLaunched = launchedWorkers.get();
                continue;
            }

            workerExecutor.execute(() -> workerLoop(workerId));

            currentlyLaunched = workerId;
        }

        System.out.println(
                "[WORKERS] Target worker count: " + count
        );
    }

    private static void workerLoop(int workerId) {

        while (running) {

            if (workerId > targetWorkers.get()) {
                sleepQuietly(50);
                continue;
            }

            performOneOperation();
        }
    }

    // ---------------------------------------------------------
    // OPERATION EXECUTION
    // ---------------------------------------------------------

    private static void performOneOperation() {

        String operation = chooseOperation();

        long started = System.nanoTime();

        currentSql.remove();

        totalAttempted.incrementAndGet();
        intervalAttempted.increment();

        int currentInFlight = inFlight.incrementAndGet();

        peakInFlight.accumulateAndGet(
                currentInFlight,
                Math::max
        );

        try {

            switch (operation) {

                case "INSERT":
                    performInsert();
                    break;

                case "SELECT":
                    performSelect();
                    break;

                case "UPDATE":
                    performUpdate();
                    break;

                case "JOIN":
                    performJoin();
                    break;

                default:
                    throw new IllegalStateException(
                            "Unknown operation: " + operation
                    );
            }

            totalCompleted.incrementAndGet();
            intervalCompleted.increment();

            intervalCompletedByOperation
                    .get(operation)
                    .increment();

        } catch (Exception exception) {

            totalFailed.incrementAndGet();
            intervalFailed.increment();

            intervalFailedByOperation
                    .get(operation)
                    .increment();

            if (totalFailed.get() <= 20) {

                System.err.println();
                System.err.println("[QUERY FAILURE] " + operation);
                System.err.println("SQL: " + currentSql.get());
                System.err.println("Error: " + exception.getMessage());
                exception.printStackTrace(System.err);
                System.err.println();
            }

        } finally {

            long elapsed = System.nanoTime() - started;

            recordStage("TOTAL_OPERATION", elapsed);

            intervalLatenciesByOperation
                    .get(operation)
                    .add(elapsed);

            totalByOperation
                    .get(operation)
                    .increment();

            currentSql.remove();

            inFlight.decrementAndGet();
        }
    }

    private static String chooseOperation() {

        int choice = ThreadLocalRandom.current().nextInt(100);

        if (choice < 35) {
            return "INSERT";
        }

        if (choice < 65) {
            return "SELECT";
        }

        if (choice < 85) {
            return "UPDATE";
        }

        return "JOIN";
    }

    // ---------------------------------------------------------
    // TABLE-SELECTION METRICS
    // ---------------------------------------------------------

    private static void recordTableSelection(long started) {

        recordStage(
                "TABLE_SELECTION",
                System.nanoTime() - started
        );

        /*
         * Table selection no longer acquires a shared lock.
         * This zero sample makes that explicit in the reports.
         */
        recordStage(
                "TABLE_SELECTION_LOCK_WAIT",
                0L
        );
    }

    // ---------------------------------------------------------
    // INSERT
    // ---------------------------------------------------------

    private static void performInsert() throws Exception {

        long stageStarted = System.nanoTime();

        String table = chooseTable();

        recordTableSelection(stageStarted);

        ThreadLocalRandom random = ThreadLocalRandom.current();

        int value = random.nextInt(1, 101);
        int score = random.nextInt(1, 1001);

        String category = randomCategory();
        String payload = randomPayload();

        stageStarted = System.nanoTime();

        String sql =
                "INSERT INTO " + table
                + " (VALUE_NUM, CATEGORY, PAYLOAD, SCORE) "
                + "VALUES ("
                + value + ", "
                + "`" + category + "`, "
                + "`" + payload + "`, "
                + score
                + ")";

        recordStage(
                "SQL_BUILD",
                System.nanoTime() - stageStarted
        );

        executeSql("INSERT", sql);
    }

    // ---------------------------------------------------------
    // SELECT
    // ---------------------------------------------------------

    private static void performSelect() throws Exception {

        long stageStarted = System.nanoTime();

        String table = chooseTable();

        recordTableSelection(stageStarted);

        ThreadLocalRandom random = ThreadLocalRandom.current();

        int minimumValue = random.nextInt(1, 80);
        int minimumScore = random.nextInt(1, 800);

        stageStarted = System.nanoTime();

        String sql =
                "SELECT ID, VALUE_NUM, CATEGORY, SCORE FROM "
                + table
                + " WHERE VALUE_NUM >= " + minimumValue
                + " AND SCORE >= " + minimumScore
                + " ORDER BY SCORE DESC";

        recordStage(
                "SQL_BUILD",
                System.nanoTime() - stageStarted
        );

        executeSql("SELECT", sql);
    }

    // ---------------------------------------------------------
    // UPDATE
    // ---------------------------------------------------------

    private static void performUpdate() throws Exception {

        long stageStarted = System.nanoTime();

        String table = chooseTable();

        recordTableSelection(stageStarted);

        ThreadLocalRandom random = ThreadLocalRandom.current();

        int value = random.nextInt(1, 101);
        int newScore = random.nextInt(1, 1001);

        stageStarted = System.nanoTime();

        String sql =
                "UPDATE " + table
                + " SET SCORE = " + newScore
                + " WHERE VALUE_NUM = " + value;

        recordStage(
                "SQL_BUILD",
                System.nanoTime() - stageStarted
        );

        executeSql("UPDATE", sql);
    }

    // ---------------------------------------------------------
    // JOIN
    // ---------------------------------------------------------

    private static void performJoin() throws Exception {

        long stageStarted = System.nanoTime();

        List<String> selectedTables = chooseDistinctTables(3);

        recordTableSelection(stageStarted);

        String first = selectedTables.get(0);
        String second = selectedTables.get(1);
        String third = selectedTables.get(2);

        int value = ThreadLocalRandom.current().nextInt(1, 101);

        stageStarted = System.nanoTime();

        String sql =
                "SELECT A.ID, B.ID, C.ID "
                + "FROM " + first + " A "
                + "INNER JOIN " + second + " B "
                + "ON A.VALUE_NUM = B.VALUE_NUM "
                + "INNER JOIN " + third + " C "
                + "ON B.VALUE_NUM = C.VALUE_NUM "
                + "WHERE A.VALUE_NUM = " + value
                + " ORDER BY A.ID";

        recordStage(
                "SQL_BUILD",
                System.nanoTime() - stageStarted
        );

        executeSql("JOIN", sql);
    }

    // ---------------------------------------------------------
    // SQL EXECUTION
    // ---------------------------------------------------------

    private static void executeSql(
            String operation,
            String sql
    ) throws Exception {

        currentSql.set(sql);

        long started = System.nanoTime();

        try {

            InstructionExecutionResult result =
                    engine.runQuery(DATABASE, sql);

            if (result == null) {
                throw new IllegalStateException(
                        operation + " returned a null execution result."
                );
            }

            if (!result.isSuccessful()) {

                throw new IllegalStateException(
                        operation + " failed: "
                                + (result.getMessage() == null
                                ? "Unknown execution error."
                                : result.getMessage())
                );
            }

        } finally {

            recordStage(
                    "ENGINE_RUN_QUERY",
                    System.nanoTime() - started
            );
        }
    }

    // ---------------------------------------------------------
    // TABLE SELECTION
    // ---------------------------------------------------------

    private static String chooseTable() {

        /*
         * One volatile read obtains a consistent immutable snapshot.
         * No synchronization is required here.
         */
        List<String> availableTables = tableSnapshot;

        return chooseTable(availableTables);
    }

    private static String chooseTable(List<String> availableTables) {

        if (availableTables.isEmpty()) {
            throw new IllegalStateException(
                    "No benchmark tables are available."
            );
        }

        int count = availableTables.size();

        int hotTableCount = Math.max(
                1,
                (int) Math.ceil(count * 0.10)
        );

        int selectedIndex;

        // 70% of operations target the hottest 10% of tables.
        if (ThreadLocalRandom.current().nextInt(100) < 70) {

            selectedIndex =
                    ThreadLocalRandom.current().nextInt(hotTableCount);

        } else {

            selectedIndex =
                    ThreadLocalRandom.current().nextInt(count);
        }

        String selectedTable = availableTables.get(selectedIndex);

        tableSelectionCounts
                .computeIfAbsent(
                        selectedTable,
                        key -> new LongAdder()
                )
                .increment();

        return selectedTable;
    }

    private static List<String> chooseDistinctTables(int required) {

        /*
         * Capture one snapshot for the entire JOIN selection.
         * This ensures all three tables are selected from the
         * same published table set.
         */
        List<String> availableTables = tableSnapshot;

        if (availableTables.size() < required) {
            throw new IllegalStateException(
                    "Not enough tables for JOIN workload."
            );
        }

        List<String> result = new ArrayList<>(required);

        while (result.size() < required) {

            String candidate = chooseTable(availableTables);

            if (!result.contains(candidate)) {
                result.add(candidate);
            }
        }

        return result;
    }

    // ---------------------------------------------------------
    // RANDOM DATA
    // ---------------------------------------------------------

    private static String randomCategory() {

        int value = ThreadLocalRandom.current().nextInt(5);

        switch (value) {
            case 0:
                return "BOOKS";
            case 1:
                return "ELECTRONICS";
            case 2:
                return "CLOTHING";
            case 3:
                return "FOOD";
            default:
                return "SPORTS";
        }
    }

    private static String randomPayload() {

        int value = ThreadLocalRandom.current().nextInt(1, 1000000);

        return "PAYLOAD_" + value;
    }

    // ---------------------------------------------------------
    // STAGE METRICS
    // ---------------------------------------------------------

    private static void recordStage(
            String stage,
            long elapsedNanos
    ) {

        StageMetrics metrics = stageMetrics.get(stage);

        if (metrics != null) {
            metrics.record(elapsedNanos);
        }
    }

    private static void printStageReports() {

        System.out.println();
        System.out.println("STAGE TIMINGS (CURRENT 5-SECOND WINDOW)");
        System.out.println(
                "Stage                  Samples       Avg ms       p50 ms"
                        + "       p95 ms       p99 ms       Max ms"
        );

        for (String stage : STAGES) {

            StageMetrics metrics = stageMetrics.get(stage);

            List<Long> samples = metrics.drainIntervalSamples();

            if (samples.isEmpty()) {

                System.out.printf(
                        "%-22s %7d %12s %12s %12s %12s %12s%n",
                        stage,
                        0,
                        "-",
                        "-",
                        "-",
                        "-",
                        "-"
                );

                continue;
            }

            samples.sort(Long::compareTo);

            long total = 0;
            long maximum = 0;

            for (long sample : samples) {
                total += sample;
                maximum = Math.max(maximum, sample);
            }

            long average = total / samples.size();

            System.out.printf(
                    "%-22s %7d %12.2f %12.2f %12.2f %12.2f %12.2f%n",
                    stage,
                    samples.size(),
                    nanosToMillis(average),
                    nanosToMillis(percentile(samples, 50)),
                    nanosToMillis(percentile(samples, 95)),
                    nanosToMillis(percentile(samples, 99)),
                    nanosToMillis(maximum)
            );
        }

        System.out.println();
        System.out.println("CUMULATIVE STAGE TIMINGS");

        System.out.println(
                "Stage                  Samples       Avg ms       Max ms"
        );

        for (String stage : STAGES) {

            StageMetrics metrics = stageMetrics.get(stage);

            long count = metrics.totalCount.sum();

            if (count == 0) {

                System.out.printf(
                        "%-22s %7d %12s %12s%n",
                        stage,
                        0,
                        "-",
                        "-"
                );

                continue;
            }

            double average =
                    metrics.totalNanos.sum() / (double) count;

            System.out.printf(
                    "%-22s %7d %12.2f %12.2f%n",
                    stage,
                    count,
                    nanosToMillis((long) average),
                    nanosToMillis(metrics.maximumNanos.get())
            );
        }
    }

    // ---------------------------------------------------------
    // REPORTING SCHEDULER
    // ---------------------------------------------------------

    private static void startReporting() {

        lastReportNanos = System.nanoTime();

        scheduler.scheduleWithFixedDelay(
                JaliDBContinuousStressTest::printIntervalReport,
                REPORT_INTERVAL_SECONDS,
                REPORT_INTERVAL_SECONDS,
                TimeUnit.SECONDS
        );

        growthScheduler.scheduleWithFixedDelay(
                JaliDBContinuousStressTest::growTablesAutomatically,
                TABLE_GROWTH_INTERVAL_SECONDS,
                TABLE_GROWTH_INTERVAL_SECONDS,
                TimeUnit.SECONDS
        );
    }

    private static void growTablesAutomatically() {

        if (!running) {
            return;
        }

        try {

            int currentCount = tableSnapshot.size();

            if (!running || currentCount >= MAX_TABLES) {
                return;
            }

            int newCount = Math.min(
                    MAX_TABLES,
                    currentCount + TABLE_GROWTH_AMOUNT
            );

            createTables(newCount);

        } catch (Exception exception) {

            if (running) {
                System.err.println(
                        "[TABLE GROWTH FAILURE] "
                                + exception.getMessage()
                );
            }
        }
    }

    // ---------------------------------------------------------
    // INTERVAL REPORT
    // ---------------------------------------------------------

    private static void printIntervalReport() {

        long reportTimeNanos = System.nanoTime();

        long previousReportNanos = lastReportNanos;
        lastReportNanos = reportTimeNanos;

        double intervalSeconds =
                (reportTimeNanos - previousReportNanos)
                        / 1_000_000_000.0;

        if (intervalSeconds <= 0) {
            intervalSeconds = REPORT_INTERVAL_SECONDS;
        }

        long started = intervalAttempted.sumThenReset();
        long completed = intervalCompleted.sumThenReset();
        long failed = intervalFailed.sumThenReset();

        long finished = completed + failed;

        double throughput = completed / intervalSeconds;

        peakOpsPerSecond.accumulateAndGet(
                Math.round(throughput),
                Math::max
        );

        int tableCount = tableSnapshot.size();

        long elapsedSeconds = Math.max(
                1,
                (reportTimeNanos - startTimeNanos)
                        / 1_000_000_000L
        );

        double failureRate = finished == 0
                ? 0.0
                : failed * 100.0 / finished;

        System.out.println();
        System.out.println(
                "=============================================================="
        );
        System.out.println(
                "                 JALIDB PERFORMANCE REPORT"
        );
        System.out.println(
                "=============================================================="
        );

        System.out.printf(
                "Elapsed: %ds | Window: %.2fs | Tables: %d/%d%n",
                elapsedSeconds,
                intervalSeconds,
                tableCount,
                MAX_TABLES
        );

        System.out.printf(
                "Workers: %d | Launched: %d | In-flight: %d | Peak in-flight: %d%n",
                targetWorkers.get(),
                launchedWorkers.get(),
                inFlight.get(),
                peakInFlight.get()
        );

        System.out.printf(
                "Started: %d | Completed: %d | Failed: %d | Failure rate: %.2f%%%n",
                started,
                completed,
                failed,
                failureRate
        );

        System.out.printf(
                "Window throughput: %.2f ops/sec | Peak window: %d ops/sec%n",
                throughput,
                peakOpsPerSecond.get()
        );

        printOperationReports();

        printStageReports();

        printHotTableReport();

        System.out.println(
                "Lifetime totals: attempted=" + totalAttempted.get()
                        + " | completed=" + totalCompleted.get()
                        + " | failed=" + totalFailed.get()
                        + " | in-flight=" + inFlight.get()
        );

        System.out.println(
                "=============================================================="
        );
    }

    private static void printOperationReports() {

        System.out.println();
        System.out.println("OPERATION LATENCY (CURRENT WINDOW)");

        for (String operation : OPERATIONS) {

            ConcurrentLinkedQueue<Long> queue =
                    intervalLatenciesByOperation.get(operation);

            List<Long> samples = new ArrayList<>();

            Long value;

            while ((value = queue.poll()) != null) {
                samples.add(value);
            }

            long completed =
                    intervalCompletedByOperation
                            .get(operation)
                            .sumThenReset();

            long failed =
                    intervalFailedByOperation
                            .get(operation)
                            .sumThenReset();

            if (samples.isEmpty()) {

                System.out.printf(
                        "%-8s completed=%d failed=%d | no latency samples%n",
                        operation,
                        completed,
                        failed
                );

                continue;
            }

            samples.sort(Long::compareTo);

            long total = 0;
            long maximum = 0;

            for (long sample : samples) {
                total += sample;
                maximum = Math.max(maximum, sample);
            }

            long average = total / samples.size();

            System.out.printf(
                    "%-8s completed=%d failed=%d | n=%d"
                            + " | avg=%.2f ms | p50=%.2f ms"
                            + " | p95=%.2f ms | p99=%.2f ms"
                            + " | max=%.2f ms%n",
                    operation,
                    completed,
                    failed,
                    samples.size(),
                    nanosToMillis(average),
                    nanosToMillis(percentile(samples, 50)),
                    nanosToMillis(percentile(samples, 95)),
                    nanosToMillis(percentile(samples, 99)),
                    nanosToMillis(maximum)
            );
        }
    }

    private static void printHotTableReport() {

        List<Map.Entry<String, LongAdder>> entries =
                new ArrayList<>(tableSelectionCounts.entrySet());

        entries.sort(
                Comparator.comparingLong(
                        (Map.Entry<String, LongAdder> entry) ->
                                entry.getValue().sum()
                ).reversed()
        );

        System.out.println();
        System.out.println("MOST SELECTED TABLES (LIFETIME)");

        if (entries.isEmpty()) {
            System.out.println("No table selections recorded.");
            return;
        }

        int limit = Math.min(10, entries.size());

        for (int i = 0; i < limit; i++) {

            Map.Entry<String, LongAdder> entry = entries.get(i);

            System.out.printf(
                    "  %-22s %d selections%n",
                    entry.getKey(),
                    entry.getValue().sum()
            );
        }
    }

    // ---------------------------------------------------------
    // STATISTICS
    // ---------------------------------------------------------

    private static long percentile(
            List<Long> sorted,
            int percentile
    ) {

        if (sorted.isEmpty()) {
            return 0;
        }

        int index = (int) Math.ceil(
                (percentile / 100.0) * sorted.size()
        ) - 1;

        index = Math.max(
                0,
                Math.min(index, sorted.size() - 1)
        );

        return sorted.get(index);
    }

    private static double nanosToMillis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static final class StageMetrics {

        private final ConcurrentLinkedQueue<Long> intervalSamples =
                new ConcurrentLinkedQueue<>();

        private final LongAdder totalCount = new LongAdder();
        private final LongAdder totalNanos = new LongAdder();

        private final AtomicLong maximumNanos = new AtomicLong();

        private void record(long elapsedNanos) {

            intervalSamples.add(elapsedNanos);

            totalCount.increment();
            totalNanos.add(elapsedNanos);

            maximumNanos.accumulateAndGet(
                    elapsedNanos,
                    Math::max
            );
        }

        private List<Long> drainIntervalSamples() {

            List<Long> samples = new ArrayList<>();

            Long value;

            while ((value = intervalSamples.poll()) != null) {
                samples.add(value);
            }

            return samples;
        }
    }

    // ---------------------------------------------------------
    // CONSOLE
    // ---------------------------------------------------------

    private static void runConsole() {

        Scanner scanner = new Scanner(System.in);

        while (running) {

            System.out.print("JaliDB> ");

            if (!scanner.hasNextLine()) {
                break;
            }

            String line = scanner.nextLine().trim();

            if (line.isEmpty()) {
                continue;
            }

            String[] parts = line.split("\\s+");

            String command = parts[0].toLowerCase();

            try {

                switch (command) {

                    case "workers":

                        if (parts.length != 2) {
                            System.out.println(
                                    "Usage: workers <1-" + MAX_WORKERS + ">"
                            );
                            break;
                        }

                        startWorkers(Integer.parseInt(parts[1]));
                        break;

                    case "tables":

                        if (parts.length != 2) {
                            System.out.println(
                                    "Usage: tables <1-" + MAX_TABLES + ">"
                            );
                            break;
                        }

                        createTables(Integer.parseInt(parts[1]));
                        break;

                    case "status":
                        printStatus();
                        break;

                    case "help":
                        printHelp();
                        break;

                    case "shutdown":

                        running = false;

                        System.out.println(
                                "Shutdown requested. Finishing active operations..."
                        );

                        return;

                    default:
                        System.out.println(
                                "Unknown command. Type help."
                        );
                }

            } catch (Exception exception) {

                System.out.println(
                        "Command failed: " + exception.getMessage()
                );
            }
        }
    }

    private static void printStatus() {

        int tableCount = tableSnapshot.size();

        System.out.println();
        System.out.println("JALIDB STRESS STATUS");
        System.out.println("Workers: " + targetWorkers.get());
        System.out.println("Launched workers: " + launchedWorkers.get());
        System.out.println("Tables: " + tableCount + "/" + MAX_TABLES);
        System.out.println("In-flight: " + inFlight.get());
        System.out.println("Peak in-flight: " + peakInFlight.get());
        System.out.println("Attempted: " + totalAttempted.get());
        System.out.println("Completed: " + totalCompleted.get());
        System.out.println("Failed: " + totalFailed.get());
        System.out.println("Peak ops/sec: " + peakOpsPerSecond.get());
        System.out.println();
    }

    private static void printHelp() {

        System.out.println("Available commands:");
        System.out.println("  workers <N>  - Change active workers (1-256)");
        System.out.println("  tables <N>   - Increase table count (1-300)");
        System.out.println("  status       - Show current benchmark totals");
        System.out.println("  help         - Show commands");
        System.out.println("  shutdown     - Stop workload and print final report");
    }

    // ---------------------------------------------------------
    // SHUTDOWN
    // ---------------------------------------------------------

    private static void shutdownBenchmark() {

        running = false;

        if (scheduler != null) {
            scheduler.shutdown();
        }

        if (growthScheduler != null) {
            growthScheduler.shutdown();
        }

        boolean growthStopped = true;
        boolean reportingStopped = true;

        try {

            if (growthScheduler != null) {
                growthStopped =
                        growthScheduler.awaitTermination(
                                30,
                                TimeUnit.SECONDS
                        );
            }

            if (scheduler != null) {
                reportingStopped =
                        scheduler.awaitTermination(
                                10,
                                TimeUnit.SECONDS
                        );
            }

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            growthStopped = false;
            reportingStopped = false;
        }

        if (!growthStopped && growthScheduler != null) {
            growthScheduler.shutdownNow();
        }

        boolean workersStopped = true;

        if (workerExecutor != null) {

            workerExecutor.shutdown();

            try {

                workersStopped =
                        workerExecutor.awaitTermination(
                                30,
                                TimeUnit.SECONDS
                        );

                if (!workersStopped) {

                    workerExecutor.shutdownNow();

                    workersStopped =
                            workerExecutor.awaitTermination(
                                    10,
                                    TimeUnit.SECONDS
                            );
                }

            } catch (InterruptedException exception) {

                Thread.currentThread().interrupt();

                workerExecutor.shutdownNow();
                workersStopped = false;
            }
        }

        stopTimeMillis = System.currentTimeMillis();

        boolean engineStopped = false;

        if (workersStopped && growthStopped && engine != null) {

            try {

                engine.shutdown();
                engineStopped = true;

            } catch (Exception exception) {

                System.err.println(
                        "JaliDB shutdown failed: "
                                + exception.getMessage()
                );
            }
        }

        printFinalReport();

        if (workersStopped && growthStopped && engineStopped) {

            try {

                deleteTemporaryDirectory();

                System.out.println(
                        "Temporary benchmark database removed."
                );

            } catch (Exception exception) {

                System.err.println(
                        "Could not remove temporary benchmark data: "
                                + exception.getMessage()
                );

                System.err.println(
                        "Temporary data remains at: "
                                + temporaryDirectory
                );
            }

        } else {

            System.err.println(
                    "Benchmark storage was preserved because shutdown "
                            + "did not complete cleanly."
            );

            System.err.println(
                    "Workers stopped: " + workersStopped
            );

            System.err.println(
                    "Growth task stopped: " + growthStopped
            );

            System.err.println(
                    "Reporting task stopped: " + reportingStopped
            );

            System.err.println(
                    "Temporary data location: " + temporaryDirectory
            );
        }
    }

    // ---------------------------------------------------------
    // FINAL REPORT
    // ---------------------------------------------------------

    private static void printFinalReport() {

        long elapsedMillis = Math.max(
                1,
                stopTimeMillis - startTimeMillis
        );

        double elapsedSeconds = elapsedMillis / 1000.0;

        long attempted = totalAttempted.get();
        long completed = totalCompleted.get();
        long failed = totalFailed.get();

        System.out.println();
        System.out.println("==================================================");
        System.out.println("             FINAL JALIDB REPORT");
        System.out.println("==================================================");

        System.out.printf("Runtime: %.2f seconds%n", elapsedSeconds);

        System.out.println("Total attempted: " + attempted);
        System.out.println("Total completed: " + completed);
        System.out.println("Total failed: " + failed);

        System.out.printf(
                "Average completed throughput: %.2f ops/sec%n",
                completed / elapsedSeconds
        );

        System.out.println(
                "Peak measured window throughput: "
                        + peakOpsPerSecond.get() + " ops/sec"
        );

        System.out.printf(
                "Failure rate: %.4f%%%n",
                attempted == 0 ? 0.0 : failed * 100.0 / attempted
        );

        System.out.println();
        System.out.println("OPERATIONS BY TYPE");

        for (String operation : OPERATIONS) {

            LongAdder counter = totalByOperation.get(operation);

            long count = counter == null ? 0 : counter.sum();

            System.out.printf(
                    "  %-8s %d attempts%n",
                    operation,
                    count
            );
        }

        System.out.println();
        System.out.println("Final table count: " + tableSnapshot.size());
        System.out.println("Operations still in flight: " + inFlight.get());
        System.out.println("Peak concurrent operations: " + peakInFlight.get());

        printStageReports();
        printHotTableReport();

        System.out.println("==================================================");
    }

    // ---------------------------------------------------------
    // HELPERS
    // ---------------------------------------------------------

    private static void requireSuccess(
            InstructionExecutionResult result
    ) {

        if (result == null) {
            throw new IllegalStateException(
                    "JaliDB returned a null execution result."
            );
        }

        if (!result.isSuccessful()) {
            throw new IllegalStateException(
                    result.getMessage() == null
                            ? "JaliDB query failed."
                            : result.getMessage()
            );
        }
    }

    private static void sleepQuietly(long millis) {

        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void deleteTemporaryDirectory() throws Exception {

        if (temporaryDirectory == null
                || !Files.exists(temporaryDirectory)) {
            return;
        }

        try (var paths = Files.walk(temporaryDirectory)) {

            paths.sorted(Comparator.reverseOrder())
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception exception) {
                            throw new RuntimeException(exception);
                        }
                    });
        }
    }
}