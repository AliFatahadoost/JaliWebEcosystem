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
import java.util.concurrent.CountDownLatch;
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

    private static final int DEFAULT_WORKERS = 4;

    private static final AtomicLong totalAttempted = new AtomicLong();
    private static final AtomicLong totalCompleted = new AtomicLong();
    private static final AtomicLong totalFailed = new AtomicLong();

    private static final LongAdder intervalAttempted = new LongAdder();
    private static final LongAdder intervalCompleted = new LongAdder();
    private static final LongAdder intervalFailed = new LongAdder();

    private static final ThreadLocal<String> currentSql =
            new ThreadLocal<>();
    
    

    private static final AtomicInteger inFlight = new AtomicInteger();
    private static final AtomicInteger targetWorkers =
            new AtomicInteger(DEFAULT_WORKERS);
    private static final AtomicInteger launchedWorkers =
            new AtomicInteger();

    private static final AtomicLong peakOpsPerSecond =
            new AtomicLong();

    private static final Map<String, ConcurrentLinkedQueue<Long>>
        intervalLatenciesByOperation = new ConcurrentHashMap<>();

    private static final Map<String, LongAdder> totalByOperation =
            new ConcurrentHashMap<>();

    private static final Map<String, LongAdder> intervalByOperation =
            new ConcurrentHashMap<>();

    private static final List<String> tables =
            new ArrayList<>();

    private static final Object tableLock = new Object();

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

    private static final AtomicLong lastGrowthTime =
            new AtomicLong(System.currentTimeMillis());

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
            System.out.println("Automatic growth: +5 tables every 10 seconds");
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

    private static void initializeBenchmark() throws Exception {

        temporaryDirectory =
                Files.createTempDirectory("jalidb-continuous-stress-");

        System.out.println("Temporary storage: " + temporaryDirectory);
        System.out.println("Initializing JaliDB...");

        engine = new JaliDBMainEngine(temporaryDirectory);
        engine.initialize();

        intervalLatenciesByOperation.put(
                "INSERT",
                new ConcurrentLinkedQueue<>()
        );

        intervalLatenciesByOperation.put(
                "SELECT",
                new ConcurrentLinkedQueue<>()
        );

        intervalLatenciesByOperation.put(
                "UPDATE",
                new ConcurrentLinkedQueue<>()
        );

        intervalLatenciesByOperation.put(
                "JOIN",
                new ConcurrentLinkedQueue<>()
        );
        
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

        synchronized (tableLock) {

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

                requireSuccess(engine.runQuery(DATABASE, sql));

                tables.add(tableName);

                System.out.println(
                        "[TABLES] Created " + tableName
                                + " (" + tables.size() + "/" + MAX_TABLES + ")"
                );
            }
        }
    }

    private static String tableName(int number) {
        return String.format("BENCH_TABLE_%03d", number);
    }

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

    private static void performOneOperation() {

        String operation = chooseOperation();

        long started = System.nanoTime();

        currentSql.remove();

        totalAttempted.incrementAndGet();
        intervalAttempted.increment();

        inFlight.incrementAndGet();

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

        } catch (Exception exception) {

            totalFailed.incrementAndGet();
            intervalFailed.increment();

            if (totalFailed.get() <= 20) {

                System.err.println();
                System.err.println("[QUERY FAILURE] " + operation);
                System.err.println("SQL: " + currentSql.get());
                System.err.println("Error: " + exception.getMessage());
                System.err.println();

                exception.printStackTrace(System.err);
            }

        } finally {

            long elapsed = System.nanoTime() - started;

            ConcurrentLinkedQueue<Long> operationLatencies =
                    intervalLatenciesByOperation.get(operation);

            if (operationLatencies != null) {
                operationLatencies.add(elapsed);
            }

            totalByOperation
                    .computeIfAbsent(operation, key -> new LongAdder())
                    .increment();

            intervalByOperation
                    .computeIfAbsent(operation, key -> new LongAdder())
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

    private static void performInsert() throws Exception {

        String table = chooseTable();

        ThreadLocalRandom random = ThreadLocalRandom.current();

        int value = random.nextInt(1, 101);
        int score = random.nextInt(1, 1001);

        String category = randomCategory();
        String payload = randomPayload();

        String sql =
                "INSERT INTO " + table
                + " (VALUE_NUM, CATEGORY, PAYLOAD, SCORE) "
                + "VALUES ("
                + value + ", "
                + "`" + category + "`, "
                + "`" + payload + "`, "
                + score
                + ")";

        executeSql("INSERT", sql);
    }

    private static void executeSql(
            String operation,
            String sql
    ) throws Exception {

        currentSql.set(sql);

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
    }
    
    private static void performSelect() throws Exception {

        String table = chooseTable();

        ThreadLocalRandom random = ThreadLocalRandom.current();

        int minimumValue = random.nextInt(1, 80);
        int minimumScore = random.nextInt(1, 800);

        String sql =
                "SELECT ID, VALUE_NUM, CATEGORY, SCORE FROM "
                + table
                + " WHERE VALUE_NUM >= " + minimumValue
                + " AND SCORE >= " + minimumScore
                + " ORDER BY SCORE DESC";

        executeSql("SELECT", sql);
    }

    private static void performUpdate() throws Exception {

        String table = chooseTable();

        ThreadLocalRandom random = ThreadLocalRandom.current();

        int value = random.nextInt(1, 101);
        int newScore = random.nextInt(1, 1001);

        String sql =
                "UPDATE " + table
                + " SET SCORE = " + newScore
                + " WHERE VALUE_NUM = " + value;

        executeSql("UPDATE", sql);
    }

    private static void performJoin() throws Exception {

        List<String> selectedTables = chooseDistinctTables(3);

        String first = selectedTables.get(0);
        String second = selectedTables.get(1);
        String third = selectedTables.get(2);

        int value = ThreadLocalRandom.current().nextInt(1, 101);

        String sql =
                "SELECT A.ID, B.ID, C.ID "
                + "FROM " + first + " A "
                + "INNER JOIN " + second + " B "
                + "ON A.VALUE_NUM = B.VALUE_NUM "
                + "INNER JOIN " + third + " C "
                + "ON B.VALUE_NUM = C.VALUE_NUM "
                + "WHERE A.VALUE_NUM = " + value
                + " ORDER BY A.ID";

        executeSql("JOIN", sql);
    }

    private static String chooseTable() {

        synchronized (tableLock) {

            if (tables.isEmpty()) {
                throw new IllegalStateException(
                        "No benchmark tables are available."
                );
            }

            int count = tables.size();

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

            return tables.get(selectedIndex);
        }
    }

    private static List<String> chooseDistinctTables(int required) {

        synchronized (tableLock) {

            if (tables.size() < required) {
                throw new IllegalStateException(
                        "Not enough tables for JOIN workload."
                );
            }

            List<String> result = new ArrayList<>(required);

            while (result.size() < required) {

                String candidate = chooseTable();

                if (!result.contains(candidate)) {
                    result.add(candidate);
                }
            }

            return result;
        }
    }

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

    private static void startReporting() {

        lastReportNanos = System.nanoTime();

        /*
         * Fixed delay prevents the scheduler from producing
         * multiple catch-up reports after a delayed execution.
         */
        scheduler.scheduleWithFixedDelay(
                JaliDBContinuousStressTest::printSecondReport,
                1,
                1,
                TimeUnit.SECONDS
        );

        /*
         * Table growth remains independent of reporting.
         */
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

            int currentCount;

            synchronized (tableLock) {
                currentCount = tables.size();
            }

            if (!running || currentCount >= MAX_TABLES) {
                return;
            }

            int newCount = Math.min(
                    MAX_TABLES,
                    currentCount + TABLE_GROWTH_AMOUNT
            );

            createTables(newCount);

            lastGrowthTime.set(System.currentTimeMillis());

        } catch (Exception exception) {

            if (running) {
                System.err.println(
                        "[TABLE GROWTH FAILURE] "
                                + exception.getMessage()
                );
            }
        }
    }

    private static void printSecondReport() {

        long reportTimeNanos = System.nanoTime();

        long previousReportNanos = lastReportNanos;
        lastReportNanos = reportTimeNanos;

        double intervalSeconds =
                (reportTimeNanos - previousReportNanos)
                        / 1_000_000_000.0;

        if (intervalSeconds <= 0) {
            intervalSeconds = 1.0;
        }

        /*
         * Started operations and finished operations are
         * deliberately reported separately.
         */
        long started = intervalAttempted.sumThenReset();
        long completed = intervalCompleted.sumThenReset();
        long failed = intervalFailed.sumThenReset();

        long finished = completed + failed;

        /*
         * Calculate actual throughput using the measured
         * reporting interval, not an assumed one second.
         */
        long completedOpsPerSecond = Math.round(
                completed / intervalSeconds
        );

        peakOpsPerSecond.accumulateAndGet(
                completedOpsPerSecond,
                Math::max
        );

        /*
        * Collect and calculate latency independently for
        * INSERT, SELECT, UPDATE and JOIN.
        */
       Map<String, String> latencyReports = new ConcurrentHashMap<>();

       for (String operation : List.of(
               "INSERT", "SELECT", "UPDATE", "JOIN"
       )) {

           ConcurrentLinkedQueue<Long> operationQueue =
                   intervalLatenciesByOperation.get(operation);

           List<Long> latencies = new ArrayList<>();

           Long latency;

           if (operationQueue != null) {
               while ((latency = operationQueue.poll()) != null) {
                   latencies.add(latency);
               }
           }

           if (latencies.isEmpty()) {
               latencyReports.put(
                       operation,
                       "no completed samples"
               );

               continue;
           }

           latencies.sort(Long::compareTo);

           long totalLatency = 0;
           long maximumLatency = 0;

           for (long value : latencies) {
               totalLatency += value;
               maximumLatency = Math.max(maximumLatency, value);
           }

           long averageLatency = totalLatency / latencies.size();

           long p50 = percentile(latencies, 50);
           long p95 = percentile(latencies, 95);
           long p99 = percentile(latencies, 99);

           latencyReports.put(
                   operation,
                   String.format(
                           "n=%d | avg=%.2f ms | p50=%.2f ms | p95=%.2f ms | p99=%.2f ms | max=%.2f ms",
                           latencies.size(),
                           nanosToMillis(averageLatency),
                           nanosToMillis(p50),
                           nanosToMillis(p95),
                           nanosToMillis(p99),
                           nanosToMillis(maximumLatency)
                   )
           );
       }

        int tableCount;

        synchronized (tableLock) {
            tableCount = tables.size();
        }

        long elapsedSeconds = Math.max(
                1,
                (reportTimeNanos - startTimeNanos)
                        / 1_000_000_000L
        );

        double intervalFailureRate = finished == 0
                ? 0.0
                : failed * 100.0 / finished;

        System.out.println();

        System.out.println(
                "-------------------- LIVE REPORT --------------------"
        );

        System.out.printf(
                "Elapsed: %ds | Interval: %.2fs | Tables: %d/%d | Workers: %d | In-flight: %d%n",
                elapsedSeconds,
                intervalSeconds,
                tableCount,
                MAX_TABLES,
                targetWorkers.get(),
                inFlight.get()
        );

        System.out.printf(
                "Started: %d | Completed: %d | Failed: %d | Finished: %d | Interval failures: %.2f%%%n",
                started,
                completed,
                failed,
                finished,
                intervalFailureRate
        );

        System.out.printf(
                "Throughput: %.2f completed ops/sec | Peak: %d ops/sec%n",
                completed / intervalSeconds,
                peakOpsPerSecond.get()
        );

        System.out.println("Latency by operation:");

        for (String operation : List.of(
                "INSERT", "SELECT", "UPDATE", "JOIN"
        )) {

            System.out.println(
                    "  " + operation + ": "
                            + latencyReports.get(operation)
            );
        }

        System.out.printf(
                "Lifetime: started %d | completed %d | failed %d | in-flight %d%n",
                totalAttempted.get(),
                totalCompleted.get(),
                totalFailed.get(),
                inFlight.get()
        );

        System.out.print("Finished operations by type: ");

        boolean first = true;

        for (String operation : List.of(
                "INSERT", "SELECT", "UPDATE", "JOIN"
        )) {

            LongAdder counter = intervalByOperation.get(operation);

            long count = counter == null
                    ? 0
                    : counter.sumThenReset();

            if (!first) {
                System.out.print(" | ");
            }

            System.out.print(operation + "=" + count);

            first = false;
        }

        System.out.println();

        System.out.println(
                "-----------------------------------------------------"
        );
    }

    private static long percentile(List<Long> sorted, int percentile) {

        if (sorted.isEmpty()) {
            return 0;
        }

        int index = (int) Math.ceil(
                (percentile / 100.0) * sorted.size()
        ) - 1;

        index = Math.max(0, Math.min(index, sorted.size() - 1));

        return sorted.get(index);
    }

    private static double nanosToMillis(long nanos) {
        return nanos / 1_000_000.0;
    }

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

        int tableCount;

        synchronized (tableLock) {
            tableCount = tables.size();
        }

        System.out.println();
        System.out.println("JALIDB STRESS STATUS");
        System.out.println("Workers: " + targetWorkers.get());
        System.out.println("Tables: " + tableCount + "/" + MAX_TABLES);
        System.out.println("In-flight: " + inFlight.get());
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

    private static void shutdownBenchmark() {

        // First prevent all workers and growth tasks from
        // scheduling additional operations.
        running = false;

        // Stop reporting and table growth independently.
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

        // Do not shut down the database while a table-growth
        // task might still be using it.
        if (!growthStopped && growthScheduler != null) {
            growthScheduler.shutdownNow();
        }

        // Let existing worker queries finish.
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

        // Record the end time after the workload has drained.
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
                "Peak measured one-second throughput: "
                        + peakOpsPerSecond.get() + " ops/sec"
        );

        System.out.printf(
                "Failure rate: %.4f%%%n",
                attempted == 0 ? 0.0 : failed * 100.0 / attempted
        );

        System.out.println("Operations by type:");

        for (String operation : List.of(
                "INSERT", "SELECT", "UPDATE", "JOIN"
        )) {

            LongAdder counter = totalByOperation.get(operation);

            long count = counter == null ? 0 : counter.sum();

            System.out.printf(
                    "  %-8s %d%n",
                    operation,
                    count
            );
        }

        int tableCount;

        synchronized (tableLock) {
            tableCount = tables.size();
        }

        System.out.println("Final table count: " + tableCount);
        System.out.println("Operations still in flight: " + inFlight.get());

        System.out.println("==================================================");
    }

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